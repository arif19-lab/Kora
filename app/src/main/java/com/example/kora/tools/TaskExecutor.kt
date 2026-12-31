package com.example.kora.tools

import com.example.kora.KoraApp
import com.example.kora.accessibility.Decision2Client
import com.example.kora.accessibility.KoraAccessibilityService
import com.example.kora.core.ExecutorProviderSettings
import com.example.kora.core.KoraLog
import com.example.kora.overlay.AgentHudOverlay
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * Two-Brain Task Executor (Clean multi-turn tool-calling loop):
 * - When a custom OpenAI-compatible provider is active, maintains real `system` + `user` +
 *   `assistant(tool_calls)` + `tool(result)` conversation history so reasoning/coding models
 *   never lose track of completed steps or loop.
 * - Falls back seamlessly to Gemini `Decision2Client.planNextStep()` if no custom provider is active
 *   or if the custom provider errors.
 */
object TaskExecutor {
    private val json = Json { ignoreUnknownKeys = true }
    private val allowedTools = setOf(
        "open_app",
        "close_app",
        "list_apps",
        "screen_look",
        "press",
        "press_sequence",
        "tap_at",
        "type_text",
        "scroll",
        "swipe",
        "wait_for_element",
        "system_action",
        "device_control",
        "device_lock_state",
        "unlock_device",
        "lock_device",
        "read_notifications",
        "device_status",
        "app_details",
        "screen_visual",
        "tap_visual",
    )

    val specs: List<ToolSpec> = listOf(
        ToolSpec(
            name = "execute_goal",
            description = "Run a multi-step UI goal autonomously using the fast Executor loop (clears intermediate prompts, waits for installs/loading, and verifies the final screen before returning).",
            params = listOf(
                ParamSpec("goal", "STRING", "Clear end-to-end goal in plain English.", required = true),
                ParamSpec("max_steps", "INTEGER", "Optional safety cap (1 to 200). Omit to run automatically until verified complete or stopped.", required = false),
            ),
        ),
    )

    suspend fun runGoal(
        service: KoraAccessibilityService,
        runtime: ToolRuntime,
        args: JsonObject,
        onState: (ExecutionState) -> Unit = {},
    ): JsonObject {
        val goal = args.strArg("goal")
        if (goal.isEmpty()) return runtime.incident("invalid_args", "Missing goal", "Pass a clear goal string.")
        val lifecycle = ExecutionStateTracker(onChange = onState)
        val ctx = KoraApp.instance
        if (!ExecutorProviderSettings.isExecutorAllowed(ctx)) {
            ExecutorProviderSettings.recordLastRun(
                ok = false,
                providerUsed = "disabled",
                goal = goal,
                steps = 0,
                reason = "Executor model is turned off in Settings > Provider",
            status = ExecutionState.FAILED.name,
            )
            return buildJsonObject {
                put("ok", false)
                lifecycle.move(ExecutionState.FAILED)
                put("status", lifecycle.state.name)
                put("goal", goal)
                put("error", "executor_disabled")
                put("note", "Executor model is turned off in Settings > Provider. Handle the request directly with your own tools.")
            }
        }

        val customProvider = ExecutorProviderSettings.activeConfig(ctx)
        var providerUsed = customProvider?.let { "${it.name}/${it.model}" } ?: "Gemini (default)"
        val providersUsed = linkedSetOf<String>()
        var fallbackReason = ""
        val startedAtMs = System.currentTimeMillis()
        val baseTools = ExecutorProviderSettings.executorToolsSchema()
        val mcpTools = com.example.kora.mcp.McpClientManager.openAiToolSchemas()
        val toolsSchema = buildJsonArray {
            baseTools.forEach { add(it) }
            mcpTools.forEach { add(it) }
        }
        val maxSteps = args.intArg("max_steps")?.coerceIn(1, 200) ?: 200

        AgentHudOverlay.resetCancel()
        lifecycle.move(ExecutionState.OBSERVING)
        val trace = mutableListOf<String>()
        val uiTrace = mutableListOf<String>()
        var doneSummary = ""
        var failureReason = ""
        var verifiedDone = false
        var stoppedByUser = false
        var noProgressStreak = 0
        var lastSnap = ScreenTools.observe(service, runtime).first

        // Real multi-turn conversation history for OpenAI-compatible providers (for quick access).
        val conversation = mutableListOf<JsonElement>(
            buildJsonObject {
                put("role", "system")
                put(
                    "content",
                    "You are Kora's Android UI Executor. Complete the user's goal step by step using the provided tools. " +
                        "Remember every step you already completed in this conversation — NEVER repeat a sub-page you already visited and returned from. " +
                        "Use labels only when they identify one control. If visible labels repeat across controls or picker wheels, use the intended fresh #index with expected_label(s); never guess the first same-text match. " +
                        "After an action, inspect the returned live screen and call done as soon as the requested postcondition is visible. Never tap again just to verify or repeat a successful step; if an action has no visible effect, re-observe and re-plan. For picker/wheel controls, target the child value element rather than the scrollable parent, and do not tap a value that is already selected. " +
                        "For volume/brightness/wifi/bluetooth/DND, prefer device_control directly. " +
                        "Call done only after the expected result is visible in the current screen. Include visible text proving the result; never invent evidence. Numeric grouping separators in screen values (for example 8,892) may be ignored when matching the same number (8892).",
                )
            },
            buildJsonObject {
                put("role", "user")
                put("content", "Goal: $goal\n\nLIVE SCREEN:\n${lastSnap.formatCompact().take(5_000)}")
            },
        )

        for (step in 1..maxSteps) {
            if (AgentHudOverlay.isCancelled()) {
                stoppedByUser = true
                failureReason = "Stopped by user via HUD Stop button at step $step"
                lifecycle.move(ExecutionState.CANCELLED)
                break
            }
            lifecycle.move(ExecutionState.PLANNING)
            lastSnap = ScreenTools.observe(service, runtime).first
            val beforeSig = lastSnap.signature
            val compact = lastSnap.formatCompact()

            val facts = kotlinx.coroutines.withTimeoutOrNull(5_000L) {
                Decision2Client.analyzeScreenState(ctx, goal, compact, completedSteps = trace)
            } ?: Decision2Client.ScreenFacts()
            AgentHudOverlay.show(ctx, "Goal ($step): thinking...")
            val nativeCall = if (customProvider != null) {
                val started = System.currentTimeMillis()
                kotlinx.coroutines.withTimeoutOrNull(45_000L) {
                    ExecutorProviderSettings.nextToolTurn(
                        config = customProvider,
                        messages = compactConversation(conversation),
                        tools = toolsSchema,
                        maxTokens = 1_024,
                        temperature = 0.0,
                    )
                }?.also {
                    providerUsed = "${customProvider.name}/${customProvider.model}"
                    KoraLog.warn(
                        "decision2",
                        "nextToolTurn OK (${customProvider.name}/${customProvider.model}, ${it.name}, ${System.currentTimeMillis() - started}ms)",
                    )
                } ?: run {
                    val reason = ExecutorProviderSettings.lastFailureReason.ifBlank { "${customProvider.name}: timeout (45s)" }
                    fallbackReason = reason
                    KoraLog.warn("executor", "Fallback from ${customProvider.name}/${customProvider.model} -> Gemini: $reason")
                    null
                }
            } else null

            val parsed: JsonObject
            val stepProvider: String
            if (nativeCall != null) {
                parsed = nativeCall.argsJson
                stepProvider = providerUsed
                providersUsed += stepProvider
            } else {
                // Seamless fallback directly to Gemini planner (custom provider was already attempted above).
                val raw = kotlinx.coroutines.withTimeoutOrNull(18_000L) {
                    Decision2Client.planNextStep(
                        ctx,
                        goal,
                        compact,
                        trace,
                        decisionHint = facts.toHint(),
                        allowCustomProvider = customProvider == null,
                    )
                } ?: run {
                    noProgressStreak++
                    trace += "$step:plan_timeout"
                    uiTrace += "$step: timeout"
                    failureReason = "Executor planner timed out at step $step"
                    if (noProgressStreak >= 5) break
                    continue
                }
                providerUsed = Decision2Client.lastExecutorProviderUsed
                stepProvider = providerUsed
                providersUsed += stepProvider
                parsed = parseActionJson(raw) ?: run {
                    KoraLog.warn("executor", "Unparseable action at step $step: ${raw.take(160)}")
                    noProgressStreak++
                    trace += "$step:bad_json"
                    uiTrace += "$step: bad_json [$stepProvider]"
                    failureReason = "Executor returned unparseable action JSON at step $step"
                    if (noProgressStreak >= 5) break
                    continue
                }
            }

            if (AgentHudOverlay.isCancelled()) {
                stoppedByUser = true
                failureReason = "Stopped by user before step $step was dispatched"
                lifecycle.move(ExecutionState.CANCELLED)
                break
            }
            val tool = parsed.strArg("tool")
            if (tool == "done") {
                // A model's done claim is not proof; require literal evidence in a fresh accessibility snapshot.
                lifecycle.move(ExecutionState.VERIFYING)
                val settle = runtime.awaitScreenSettled(service, lastSnap.signature)
                lastSnap = ScreenTools.observe(service, runtime).first
                val evidence = parsed.strArg("evidence")
                if (settle.settled && !ToolRuntime.isLoadingScreen(lastSnap) && hasVisibleEvidence(goal, evidence, lastSnap)) {
                    verifiedDone = true
                    doneSummary = parsed.strArg("summary").ifEmpty { "Completed" }
                    lifecycle.move(ExecutionState.VERIFIED)
                    uiTrace += "$step: done (visible evidence) [$stepProvider]"
                    break
                }
                lifecycle.move(ExecutionState.PLANNING)
                trace += "$step:done_rejected"
                uiTrace += "$step: done_rejected [$stepProvider]"
                conversation += buildJsonObject {
                    put("role", "user")
                    put("content", "The done claim was rejected: the live screen must be settled and the non-empty evidence must match visible UI text exactly. Continue the goal or provide exact visible evidence.\n\nLIVE SCREEN:\n${lastSnap.formatCompact().take(4_000)}")
                }
                continue
            }
            if (!tool.startsWith("mcp__") && tool !in allowedTools) {
                trace += "blocked:$tool"
                uiTrace += "$step: blocked($tool) [$stepProvider]"
                failureReason = "Disallowed tool requested: $tool"
                lifecycle.move(ExecutionState.FAILED)
                break
            }

            lifecycle.move(ExecutionState.EXECUTING)
            AgentHudOverlay.show(ctx, "Goal ($step): $tool")
            val outcome = KoraToolRegistry.execute(tool, parsed)
            lifecycle.move(ExecutionState.WAITING)
            val ok = outcome.response["ok"]?.toString() == "true"
            val detail = parsed.strArg("expected_label")
                .ifEmpty { parsed.strArg("name") }
                .ifEmpty { parsed.strArg("text") }
                .ifEmpty { parsed.strArg("action") }
                .ifEmpty { parsed["targets"]?.toString().orEmpty() }
                .ifEmpty { parsed.strArg("direction") }
            trace += "$step:$tool(${detail.take(28)})->${if (ok) "ok" else "fail"}"
            uiTrace += "$step: $tool(${detail.take(28)}) · ${if (ok) "ok" else "fail"} [$stepProvider]"
            if (!ok) {
                failureReason = outcome.response["error"]?.toString()?.trim('"') ?: "$tool failed at step $step"
                if (failureReason.contains("approval_denied_or_timed_out")) {
                    stoppedByUser = AgentHudOverlay.isCancelled()
                    lifecycle.move(if (stoppedByUser) ExecutionState.CANCELLED else ExecutionState.FAILED)
                    break
                }
            }

            lastSnap = ScreenTools.observe(service, runtime).first
            lifecycle.move(ExecutionState.OBSERVING)
            // Append real assistant(tool_calls) + tool(result) messages so the model sees its exact history.
            if (customProvider != null && nativeCall?.fromNativeToolCall == true) {
                val argsWithoutTool = buildJsonObject {
                    parsed.forEach { (k, v) -> if (k != "tool") put(k, v) }
                }
                conversation += buildJsonObject {
                    put("role", "assistant")
                    put("tool_calls", buildJsonArray {
                        add(buildJsonObject {
                            put("id", nativeCall.callId)
                            put("type", "function")
                            put("function", buildJsonObject {
                                put("name", tool)
                                put("arguments", argsWithoutTool.toString())
                            })
                        })
                    })
                }
                conversation += buildJsonObject {
                    put("role", "tool")
                    put("tool_call_id", nativeCall.callId)
                    put(
                        "content",
                        buildJsonObject {
                            put("ok", ok)
                            outcome.response["error"]?.let { put("error", it) }
                            put("app", lastSnap.packageName)
                            put("screen", lastSnap.formatCompact().take(4_000))
                        }.toString(),
                    )
                }
            } else {
                conversation += buildJsonObject {
                    put("role", "assistant")
                    put("content", parsed.toString())
                }
                conversation += buildJsonObject {
                    put("role", "user")
                    put(
                        "content",
                        "Step $step result: ok=$ok. Completed so far: ${trace.joinToString(" | ")}\n\nLIVE SCREEN:\n${lastSnap.formatCompact().take(4_000)}",
                    )
                }
            }

            val progressed = ok && (lastSnap.signature != beforeSig || tool in setOf("device_control", "read_notifications", "device_status", "app_details", "wait_for_element"))
            if (progressed) noProgressStreak = 0 else noProgressStreak++
            if (noProgressStreak >= 5) {
                failureReason = failureReason.ifEmpty { "Stopped after 5 steps with no screen progress" }
                break
            }
        }

        if (!verifiedDone && failureReason.isEmpty()) {
            failureReason = if (stoppedByUser) "Stopped before completion was verified" else "Goal was not confirmed complete with visible evidence within ${trace.size} steps"
        }
        if (!verifiedDone && !stoppedByUser && lifecycle.state !in setOf(ExecutionState.FAILED, ExecutionState.CANCELLED)) {
            lifecycle.move(if (failureReason.isNotEmpty() && !failureReason.startsWith("Goal was not confirmed")) ExecutionState.FAILED else ExecutionState.UNVERIFIED)
        } else if (stoppedByUser && lifecycle.state != ExecutionState.CANCELLED) {
            lifecycle.move(ExecutionState.CANCELLED)
        }
        ExecutorProviderSettings.recordLastRun(
            ok = verifiedDone,
            providerUsed = providerUsed,
            goal = goal,
            steps = trace.size,
            reason = when {
                verifiedDone && fallbackReason.isNotEmpty() -> "${doneSummary.ifEmpty { "Completed" }} (fallback: $fallbackReason)"
                verifiedDone -> doneSummary.ifEmpty { "Completed" }
                else -> failureReason
            },
            status = lifecycle.state.name,
            durationMs = System.currentTimeMillis() - startedAtMs,
            trace = uiTrace,
            providersUsed = providersUsed.toList(),
        )

        AgentHudOverlay.complete(
            ctx,
            when {
                stoppedByUser -> "Goal stopped"
                verifiedDone -> "Goal complete"
                else -> "Goal ended (${trace.size} steps)"
            },
        )
        return buildJsonObject {
            put("ok", verifiedDone)
            put("status", lifecycle.state.name)
            put("provider_used", providerUsed)
            if (fallbackReason.isNotEmpty()) put("fallback_reason", fallbackReason)
            put("goal", goal)
            put("steps_taken", trace.size)
            put("stopped_by_user", stoppedByUser)
            if (doneSummary.isNotEmpty()) put("summary", doneSummary)
            if (!verifiedDone && failureReason.isNotEmpty()) put("failure_reason", failureReason)
            put("trace", buildJsonArray { trace.forEach { add(JsonPrimitive(it)) } })
            put("app", lastSnap.packageName)
            put("screen", lastSnap.formatCompact())
        }
    }

    /**
     * Keep full LIVE SCREEN only on the newest observation; older steps keep only
     * compact {ok, app, error} / trace so tokens never snowball into HTTP 413/429.
     */
    internal fun compactConversation(conversation: List<JsonElement>): kotlinx.serialization.json.JsonArray {
        val lastScreenIdx = conversation.indexOfLast { el ->
            val role = (el as? JsonObject)?.get("role")?.let { (it as? JsonPrimitive)?.content }
            role == "tool" || role == "user"
        }
        return buildJsonArray {
            conversation.forEachIndexed { idx, el ->
                val obj = el as? JsonObject ?: run {
                    add(el)
                    return@forEachIndexed
                }
                val role = (obj["role"] as? JsonPrimitive)?.content
                if (idx == lastScreenIdx || (role != "tool" && role != "user")) {
                    add(obj)
                    return@forEachIndexed
                }
                val rawContent = (obj["content"] as? JsonPrimitive)?.content.orEmpty()
                val newContent = if (role == "tool") {
                    runCatching {
                        val parsed = json.parseToJsonElement(rawContent) as? JsonObject
                        buildJsonObject {
                            parsed?.get("ok")?.let { put("ok", it) }
                            parsed?.get("error")?.let { put("error", it) }
                            parsed?.get("app")?.let { put("app", it) }
                        }.toString()
                    }.getOrDefault("{\"ok\":true}")
                } else {
                    val marker = rawContent.indexOf("\n\nLIVE SCREEN:")
                    if (marker >= 0) rawContent.substring(0, marker) else rawContent
                }
                add(buildJsonObject {
                    obj.forEach { (k, v) -> if (k == "content") put("content", newContent) else put(k, v) }
                })
            }
        }
    }

    internal fun parseActionJson(raw: String): JsonObject? {
        val cleaned = raw.trim()
            .replace(Regex("(?s)<think>.*?</think>"), "")
            .removePrefix("```json")
            .removePrefix("```")
            .removeSuffix("```")
            .trim()
        val start = cleaned.indexOf('{')
        val end = cleaned.lastIndexOf('}')
        if (start < 0 || end <= start) return null
        return runCatching {
            json.parseToJsonElement(cleaned.substring(start, end + 1)) as? JsonObject
        }.getOrNull()
    }

    internal fun hasVisibleEvidence(
        goal: String,
        evidence: String,
        screen: com.example.kora.accessibility.ScreenSnapshot,
    ): Boolean {
        val expected = normalizeVisibleEvidence(evidence)
        val observedLabels = screen.elements.map { element ->
            normalizeVisibleEvidence(
                listOfNotNull(element.label, element.role, element.checked?.let { if (it) "on" else "off" }, element.progress)
                    .joinToString(" "),
            )
        }
        val stopWords = setOf("send", "post", "share", "delete", "remove", "purchase", "buy", "pay", "order", "book", "submit", "open", "close", "tap", "click", "turn", "set", "change", "the", "this", "that", "please", "with", "from", "into", "app", "screen")
        val goalTokens = Regex("[a-z0-9\\u0980-\\u09ff]+")
            .findAll(goal.lowercase())
            .map { it.value }
            .filter { it !in stopWords && it.length >= 2 }
            .toSet()
        val evidenceTokens = Regex("[a-z0-9\\u0980-\\u09ff]+")
            .findAll(expected)
            .map { it.value }
            .distinct()
            .toList()
        val stateTokens = setOf("on", "off", "enabled", "disabled", "active", "inactive", "connected", "disconnected")
        val goalRequestsState = goalTokens.any { it in stateTokens }
        val subjectTokens = evidenceTokens.filterNot { it in stateTokens }
        val requestedStateTokens = evidenceTokens.filter { it in stateTokens }
        val stateBoundElements = screen.elements.filter { element ->
            val stateInLabel = requestedStateTokens.any { hasVisibleToken(element.label, it) }
            val stateInCheckedValue = element.checked?.let { checked ->
                requestedStateTokens.any { token -> token == if (checked) "on" else "off" }
            } == true
            subjectTokens.isNotEmpty() && subjectTokens.all { hasVisibleToken(element.label, it) } &&
                (stateInLabel || stateInCheckedValue)
        }
        val opposingStates = when {
            requestedStateTokens.any { it in setOf("off", "disabled", "inactive", "disconnected") } ->
                setOf("on", "enabled", "active", "connected")
            requestedStateTokens.any { it in setOf("on", "enabled", "active", "connected") } ->
                setOf("off", "disabled", "inactive", "disconnected")
            else -> emptySet()
        }
        val contradictoryStateNearby = stateBoundElements.any { subject ->
            screen.elements.any { candidate ->
                opposingStates.any { hasVisibleToken(candidate.label, it) } &&
                    kotlin.math.abs((candidate.bounds.top + candidate.bounds.bottom) / 2 - (subject.bounds.top + subject.bounds.bottom) / 2) <= 220 &&
                    kotlin.math.abs((candidate.bounds.left + candidate.bounds.right) / 2 - (subject.bounds.left + subject.bounds.right) / 2) <= 600
            }
        }
        val evidenceHasRequestedState = stateBoundElements.isNotEmpty() && !contradictoryStateNearby
        val directlyVisible = observedLabels.any { expected in it }
        val nearbyVisible = evidenceTokens.isNotEmpty() && screen.elements.indices.any { anchorIndex ->
            evidenceTokens.all { token ->
                screen.elements.indices.any { candidateIndex ->
                    val candidate = screen.elements[candidateIndex]
                    val anchor = screen.elements[anchorIndex]
                    hasVisibleToken(observedLabels[candidateIndex], token) &&
                        kotlin.math.abs((candidate.bounds.top + candidate.bounds.bottom) / 2 - (anchor.bounds.top + anchor.bounds.bottom) / 2) <= 220 &&
                        kotlin.math.abs((candidate.bounds.left + candidate.bounds.right) / 2 - (anchor.bounds.left + anchor.bounds.right) / 2) <= 600
                }
            }
        }
        return expected.isNotEmpty() && (directlyVisible || nearbyVisible) &&
            goalTokens.intersect(evidenceTokens.toSet()).isNotEmpty() &&
            (!goalRequestsState || evidenceHasRequestedState)
    }

    private fun normalizeVisibleEvidence(text: String): String = text.trim().lowercase()
        .replace(Regex("(?<=\\d),(?=\\d{3}(?:\\D|$))"), "")
        .replace(Regex("\\s+"), " ")

    private fun hasVisibleToken(label: String, token: String): Boolean =
        normalizeVisibleEvidence(label).split(Regex("[^a-z0-9\\u0980-\\u09ff]+")).contains(token)
}
