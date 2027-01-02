package com.example.kora.live

import android.content.Context
import com.example.kora.core.AppMemory
import com.example.kora.core.ExecutorProviderSettings
import com.example.kora.core.KoraLog
import com.example.kora.core.KoraSettings
import com.example.kora.overlay.AgentHudOverlay
import com.example.kora.tools.KoraToolRegistry
import com.example.kora.tools.TaskExecutor
import com.example.kora.tools.boolArg
import com.example.kora.tools.strArg
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.util.UUID

/**
 * Clean text chat + autonomous tool-calling session for the Home screen
 * with full multi-session history persisted across app restarts and `New chat`.
 */
object HomeChatSession {
    data class ChatAttachment(
        val name: String,
        val isImage: Boolean,
        val mimeType: String,
        val base64: String? = null,
        val textSnippet: String? = null,
    )

    data class SavedChat(
        val id: String,
        val title: String,
        val updatedAtMs: Long,
        val messages: List<TranscriptEntry>,
        val pinned: Boolean = false,
        val archived: Boolean = false,
        val titleGenerated: Boolean = false,
    )

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _messages = MutableStateFlow<List<TranscriptEntry>>(emptyList())
    val messages: StateFlow<List<TranscriptEntry>> = _messages.asStateFlow()
    private val _sessions = MutableStateFlow<List<SavedChat>>(emptyList())
    val sessions: StateFlow<List<SavedChat>> = _sessions.asStateFlow()
    private val _activeSessionId = MutableStateFlow<String?>(null)
    val activeSessionId: StateFlow<String?> = _activeSessionId.asStateFlow()
    private val _busy = MutableStateFlow(false)
    val busy: StateFlow<Boolean> = _busy.asStateFlow()
    private val _liveThinking = MutableStateFlow("")
    val liveThinking: StateFlow<String> = _liveThinking.asStateFlow()
    private val _liveReply = MutableStateFlow("")
    val liveReply: StateFlow<String> = _liveReply.asStateFlow()

    private val conversation = mutableListOf<JsonElement>()
    private var activeJob: Job? = null

    private const val PREFS = "kora_home_chat"
    private const val KEY_SESSIONS = "sessions"
    private const val KEY_ACTIVE_ID = "active_id"
    private const val KEY_MESSAGES_LEGACY = "messages"
    private const val MAX_SESSIONS = 30
    private const val MAX_SAVED_MESSAGES = 100
    private const val MAX_CHAT_TOOL_TURNS = 25
    private val json = Json { ignoreUnknownKeys = true }

    @Volatile
    private var appCtx: Context? = null

    @Volatile
    private var loaded = false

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
    )

    fun ensureLoaded(context: Context) {
        if (appCtx == null) appCtx = context.applicationContext
        if (loaded) return
        synchronized(this) {
            if (loaded) return
            loaded = true
            val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            var restored = decodeSessions(prefs.getString(KEY_SESSIONS, "").orEmpty())
            // Migrate legacy single-list history if present.
            if (restored.isEmpty()) {
                val legacy = decodeMessages(prefs.getString(KEY_MESSAGES_LEGACY, "").orEmpty())
                if (legacy.isNotEmpty()) {
                    val id = UUID.randomUUID().toString()
                    restored = listOf(
                        SavedChat(
                            id = id,
                            title = makeTitle(legacy),
                            updatedAtMs = legacy.last().ts,
                            messages = legacy,
                        ),
                    )
                }
            }
            _sessions.value = restored
            val savedActive = prefs.getString(KEY_ACTIVE_ID, null)
            val active = restored.firstOrNull { it.id == savedActive } ?: restored.firstOrNull()
            if (active != null && savedActive != "") {
                _activeSessionId.value = active.id
                _messages.value = active.messages
                rebuildConversation(active.messages)
            }
        }
    }

    /** Save current chat to history (if non-empty) and start a fresh blank conversation. */
    fun startNewChat() {
        activeJob?.cancel()
        activeJob = null
        _busy.value = false
        persistCurrentToSessions()
        _activeSessionId.value = null
        _messages.value = emptyList()
        conversation.clear()
        saveActiveId("")
    }

    /** Switch to a saved conversation from the sidebar drawer. */
    fun openSession(id: String) {
        if (id == _activeSessionId.value) return
        activeJob?.cancel()
        activeJob = null
        _busy.value = false
        persistCurrentToSessions()
        val target = _sessions.value.firstOrNull { it.id == id } ?: return
        _activeSessionId.value = target.id
        _messages.value = target.messages
        rebuildConversation(target.messages)
        saveActiveId(target.id)
    }

    /** Remove a single saved conversation from history. */
    fun deleteSession(id: String) {
        val updated = _sessions.value.filterNot { it.id == id }
        _sessions.value = updated
        persistSessions(updated)
        if (_activeSessionId.value == id) {
            activeJob?.cancel()
            activeJob = null
            _busy.value = false
            _activeSessionId.value = null
            _messages.value = emptyList()
            conversation.clear()
            saveActiveId("")
        }
    }

    fun togglePin(id: String) {
        val updated = sortSessions(
            _sessions.value.map { if (it.id == id) it.copy(pinned = !it.pinned) else it },
        )
        _sessions.value = updated
        persistSessions(updated)
    }

    fun renameSession(id: String, newTitle: String) {
        val clean = newTitle.trim().take(60)
        if (clean.isEmpty()) return
        val updated = _sessions.value.map { if (it.id == id) it.copy(title = clean, titleGenerated = true) else it }
        _sessions.value = updated
        persistSessions(updated)
    }

    fun deleteSessions(ids: Set<String>) {
        if (ids.isEmpty()) return
        val updated = _sessions.value.filterNot { it.id in ids }
        _sessions.value = updated
        persistSessions(updated)
        if (_activeSessionId.value in ids) {
            activeJob?.cancel()
            activeJob = null
            _busy.value = false
            _activeSessionId.value = null
            _messages.value = emptyList()
            conversation.clear()
            saveActiveId("")
        }
    }

    fun archiveSessions(ids: Set<String>, archive: Boolean) {
        if (ids.isEmpty()) return
        val updated = sortSessions(
            _sessions.value.map {
                if (it.id in ids) it.copy(archived = archive, pinned = if (archive) false else it.pinned) else it
            },
        )
        _sessions.value = updated
        persistSessions(updated)
        if (archive && _activeSessionId.value in ids) {
            _activeSessionId.value = null
            _messages.value = emptyList()
            conversation.clear()
            saveActiveId("")
        }
    }

    fun toggleArchive(id: String) {
        val updated = sortSessions(
            _sessions.value.map { if (it.id == id) it.copy(archived = !it.archived, pinned = if (!it.archived) false else it.pinned) else it },
        )
        _sessions.value = updated
        persistSessions(updated)
        if (_activeSessionId.value == id && updated.firstOrNull { it.id == id }?.archived == true) {
            _activeSessionId.value = null
            _messages.value = emptyList()
            conversation.clear()
            saveActiveId("")
        }
    }

    private fun sortSessions(list: List<SavedChat>): List<SavedChat> =
        list.sortedWith(compareByDescending<SavedChat> { it.pinned }.thenByDescending { it.updatedAtMs })

    /** Clear every saved conversation and active chat (Settings > Clear chat). */
    fun clearAll() {
        activeJob?.cancel()
        activeJob = null
        _busy.value = false
        _activeSessionId.value = null
        _messages.value = emptyList()
        _sessions.value = emptyList()
        conversation.clear()
        appCtx?.getSharedPreferences(PREFS, Context.MODE_PRIVATE)?.edit()
            ?.remove(KEY_SESSIONS)
            ?.remove(KEY_ACTIVE_ID)
            ?.remove(KEY_MESSAGES_LEGACY)
            ?.apply()
    }

    fun send(context: Context, rawText: String, attachments: List<ChatAttachment> = emptyList()) {
        val text = rawText.trim()
        if (text.isEmpty() && attachments.isEmpty()) return
        val appCtx = context.applicationContext
        ensureLoaded(appCtx)
        val isFirstMsg = _messages.value.isEmpty()
        if (_activeSessionId.value == null) {
            _activeSessionId.value = UUID.randomUUID().toString()
        }
        val attachLabel = attachments.joinToString(" ") {
            if (it.isImage) "[Photo: ${it.name}]" else "[File: ${it.name}]"
        }
        val displayText = listOf(attachLabel, text).filter { it.isNotBlank() }.joinToString("\n")
        append("user", displayText)
        if (isFirstMsg) {
            maybeGenerateAiTitle(appCtx, text.ifBlank { attachLabel }, "")
        }

        activeJob?.cancel()
        activeJob = scope.launch {
            _busy.value = true
            AgentHudOverlay.resetCancel()
            try {
                runTurn(appCtx, text, attachments)
            } catch (e: kotlinx.coroutines.CancellationException) {
                AgentHudOverlay.hide()
                throw e
            } catch (e: Exception) {
                KoraLog.warn("chat", "HomeChatSession failed: ${e.message}")
                append("agent", "Something went wrong: ${e.message ?: "unknown error"}")
                AgentHudOverlay.hide()
            } finally {
                _liveThinking.value = ""
                _liveReply.value = ""
                _busy.value = false
            }
        }
    }

    private suspend fun runTurn(ctx: Context, userText: String, attachments: List<ChatAttachment> = emptyList()) {
        if (conversation.isEmpty()) {
            val memory = runCatching { AppMemory.summaryForPrompt() }.getOrDefault("")
            val systemText = buildString {
                appendLine("You are Kora, an intelligent Android assistant.")
                appendLine("Reply naturally in the user's language (Bangla, Banglish, or English).")
                appendLine("Only skip tools for pure greetings or small talk (hi, how are you, thanks). For any question about saved memory/personal info, files, exact time, live web facts, or device state, ALWAYS call the matching tool BEFORE answering.")
                appendLine("Observe the current screen before acting. A tool result ok=true means the action was accepted, not that the user's goal is complete. Re-observe and verify the expected result before reporting completion. If a tool says approval was denied or timed out, do not retry the action and do not claim success.")
                appendLine("For volume/brightness/wifi/bluetooth/DND/flashlight use device_control directly.")
                appendLine("Never make payments or delete user data.")
                if (memory.isNotBlank()) {
                    appendLine()
                    appendLine(memory.take(1_500))
                }
                val mcpSummary = com.example.kora.mcp.McpClientManager.promptSummary()
                if (mcpSummary.isNotBlank()) {
                    appendLine()
                    appendLine(mcpSummary)
                }
            }
            conversation += buildJsonObject {
                put("role", "system")
                put("content", systemText)
            }
        }
        val fileNotes = attachments.filter { !it.isImage }.joinToString("\n\n") { f ->
            if (!f.textSnippet.isNullOrBlank()) "[Attached file: ${f.name}]\n${f.textSnippet}"
            else "[Attached file: ${f.name} (${f.mimeType})]"
        }
        val combinedText = listOf(userText, fileNotes).filter { it.isNotBlank() }.joinToString("\n\n")
        val images = attachments.filter { it.isImage && !it.base64.isNullOrBlank() }
        conversation += if (images.isNotEmpty()) {
            buildJsonObject {
                put("role", "user")
                put("content", buildJsonArray {
                    if (combinedText.isNotBlank()) {
                        add(buildJsonObject {
                            put("type", "text")
                            put("text", combinedText)
                        })
                    }
                    images.forEach { img ->
                        add(buildJsonObject {
                            put("type", "image_url")
                            put("image_url", buildJsonObject {
                                put("url", "data:${img.mimeType};base64,${img.base64}")
                            })
                        })
                    }
                })
            }
        } else {
            buildJsonObject {
                put("role", "user")
                put("content", combinedText)
            }
        }

        val baseTools = ExecutorProviderSettings.executorToolsSchema()
        val mcpTools = com.example.kora.mcp.McpClientManager.openAiToolSchemas()
        val tools = buildJsonArray {
            baseTools.forEach { add(it) }
            mcpTools.forEach { add(it) }
        }
        val custom = ExecutorProviderSettings.activeConfig(ctx)
        val geminiKey = KoraSettings(ctx).config.value.apiKey.trim()
        val geminiCandidates = if (geminiKey.isNotEmpty()) {
            val preferred = ExecutorProviderSettings.geminiExecutorModel.value.ifBlank { "gemini-2.5-flash" }
            val ordered = (listOf(preferred) + ExecutorProviderSettings.geminiExecutorQuickModels).distinct()
            ordered.map { ExecutorProviderSettings.geminiOpenAiConfig(geminiKey, it) }
        } else emptyList()

        if (custom == null && geminiCandidates.isEmpty()) {
            append("agent", "Add a Gemini API key or configure a Provider in Settings first.")
            return
        }

        var usedHud = false
        val startedAtMs = System.currentTimeMillis()
        val trace = mutableListOf<String>()
        val providersUsed = mutableListOf<String>()
        var lastUsedProvider = ""
        for (step in 1..MAX_CHAT_TOOL_TURNS) {
            if (AgentHudOverlay.isCancelled()) {
                append("agent", "Stopped.")
                AgentHudOverlay.complete(ctx, "Stopped")
                return
            }

            val messagesPayload = TaskExecutor.compactConversation(conversation)
            var turn: ExecutorProviderSettings.ChatTurnResult? = null
            var usedProvider = ""
            _liveThinking.value = ""
            _liveReply.value = ""

            if (custom != null) {
                val res = withTimeoutOrNull(45_000L) {
                    ExecutorProviderSettings.nextChatTurn(
                        config = custom,
                        messages = messagesPayload,
                        tools = tools,
                        maxTokens = 1_024,
                        temperature = 0.2,
                        respectCooldown = true,
                        onDelta = { t, r ->
                            _liveThinking.value = t
                            _liveReply.value = r
                        },
                    )
                }
                if (res != null) {
                    turn = res
                    usedProvider = "${custom.name}/${custom.model}"
                }
            }

            if (turn == null) {
                if (custom != null) {
                    val reason = ExecutorProviderSettings.lastFailureReason.ifBlank { "${custom.name}: timeout or empty response" }
                    KoraLog.warn("chat", "Fallback from ${custom.name}/${custom.model} -> Gemini: $reason")
                }
                _liveThinking.value = ""
                _liveReply.value = ""
                for (g in geminiCandidates) {
                    val res = withTimeoutOrNull(35_000L) {
                        ExecutorProviderSettings.nextChatTurn(
                            config = g,
                            messages = messagesPayload,
                            tools = tools,
                            maxTokens = 1_024,
                            temperature = 0.2,
                            respectCooldown = false,
                            onDelta = { t, r ->
                                _liveThinking.value = t
                                _liveReply.value = r
                            },
                        )
                    }
                    if (res != null) {
                        turn = res
                        usedProvider = "Gemini/${g.model}"
                        break
                    }
                }
            }

            if (turn == null) {
                ExecutorProviderSettings.recordLastRun(
                    ok = false,
                    providerUsed = lastUsedProvider.ifEmpty { custom?.let { "${it.name}/${it.model}" } ?: "Gemini" },
                    goal = "Chat: ${userText.take(70)}",
                    steps = trace.size,
                    reason = "Could not reach any model (check API key, credits, or cooldown)",
                    durationMs = System.currentTimeMillis() - startedAtMs,
                    trace = trace,
                    providersUsed = providersUsed,
                )
                append("agent", "Could not reach any model right now. Check your API key or Provider credits.")
                if (usedHud) AgentHudOverlay.hide()
                return
            }

            if (usedProvider.isNotBlank()) {
                lastUsedProvider = usedProvider
                if (providersUsed.lastOrNull() != usedProvider) providersUsed += usedProvider
            }
            val shortModel = usedProvider.substringAfterLast('/').removeSuffix(":free")
            val fellBack = custom != null && usedProvider.startsWith("Gemini/")

            when (turn) {
                is ExecutorProviderSettings.ChatTurnResult.Text -> {
                    val reply = turn.text.ifBlank { "Done." }
                    val attrReply = if (fellBack) "[Executed by $usedProvider, fallback from ${custom?.name}/${custom?.model}]\n$reply" else reply
                    conversation += buildJsonObject {
                        put("role", "assistant")
                        put("content", attrReply)
                    }
                    append("agent", reply, thinking = turn.thinking, model = shortModel)
                    ExecutorProviderSettings.recordLastRun(
                        ok = true,
                        providerUsed = usedProvider,
                        goal = "Chat: ${userText.take(70)}",
                        steps = maxOf(1, trace.size),
                        reason = if (fellBack) "Fallback from ${custom?.name}: ${ExecutorProviderSettings.lastFailureReason.ifBlank { "error/cooldown" }}" else "Chat reply OK",
                        durationMs = System.currentTimeMillis() - startedAtMs,
                        trace = trace,
                        providersUsed = providersUsed,
                    )
                    com.example.kora.core.PersonalMemory.extractFromTurnAsync(ctx, userText, reply)
                    if (usedHud) AgentHudOverlay.complete(ctx, if (shortModel.isNotEmpty()) "Done · $shortModel" else "Done")
                    KoraLog.warn("chat", "reply OK ($usedProvider, step=$step)")
                    return
                }
                is ExecutorProviderSettings.ChatTurnResult.ToolCall -> {
                    val call = turn.call
                    val tool = call.name
                    if (tool == "done") {
                        val summary = call.argsJson.strArg("summary").ifEmpty { "Done." }
                        conversation += buildJsonObject {
                            put("role", "assistant")
                            put("content", summary)
                        }
                        append("agent", summary, thinking = turn.thinking, model = shortModel)
                        ExecutorProviderSettings.recordLastRun(
                            ok = true,
                            providerUsed = usedProvider,
                            goal = "Chat: ${userText.take(70)}",
                            steps = maxOf(1, trace.size),
                            reason = if (fellBack) "Fallback from ${custom?.name}" else "Done",
                            durationMs = System.currentTimeMillis() - startedAtMs,
                            trace = trace,
                            providersUsed = providersUsed,
                        )
                        if (usedHud) AgentHudOverlay.complete(ctx, if (shortModel.isNotEmpty()) "Done · $shortModel" else "Done")
                        return
                    }
                    val isMcpTool = tool.startsWith("mcp__")
                    if (!isMcpTool && tool !in allowedTools) {
                        append("agent", "Skipped unsupported tool: $tool")
                        if (usedHud) AgentHudOverlay.hide()
                        return
                    }
                    usedHud = true
                    AgentHudOverlay.show(ctx, "Chat ($step): $tool")
                    val mcpResult = if (isMcpTool) {
                        val screen = com.example.kora.accessibility.KoraAccessibilityService.instance?.let { service ->
                            runCatching { service.snapshot() }.getOrNull()
                        }
                        val userAuthorizedDeletion = call.argsJson.boolArg("user_authorized") == true
                        val risk = com.example.kora.tools.ActionRiskPolicy.approvalReason(tool, call.argsJson, screen, userAuthorizedDeletion)
                        if (risk != null && !KoraToolRegistry.requestRiskApproval(risk)) {
                            buildJsonObject {
                                put("ok", false)
                                put("error", "approval_denied_or_timed_out")
                                put("requires_confirmation", true)
                                put("note", "The user did not approve this action. Do not retry it or treat it as completed.")
                            }
                        } else {
                            com.example.kora.mcp.McpClientManager.callMcpTool(tool, call.argsJson)
                        }
                    } else null
                    val outcomeResponse = mcpResult ?: KoraToolRegistry.execute(
                        tool,
                        call.argsJson,
                        call.argsJson.boolArg("user_authorized") == true,
                    ).response
                    if (mcpResult != null && outcomeResponse["error"]?.toString()?.trim('"') == "approval_denied_or_timed_out") {
                        append("agent", "Action was not approved, so I stopped this turn without retrying it.")
                        AgentHudOverlay.hide()
                        return
                    }
                    val ok = outcomeResponse["ok"]?.toString() == "true"
                    val label = call.argsJson.strArg("expected_label")
                        .ifEmpty { call.argsJson.strArg("name") }
                        .ifEmpty { call.argsJson.strArg("action") }
                        .ifEmpty { call.argsJson.strArg("text") }
                    trace += "$step:$tool${if (label.isNotEmpty()) "($label)" else ""}->${if (ok) "ok" else "fail"}"
                    val modelTag = if (shortModel.isNotEmpty()) " · $shortModel" else ""
                    append("tool", "$tool${if (label.isNotEmpty()) " ($label)" else ""} · ${if (ok) "ok" else "fail"}$modelTag", thinking = turn.thinking)

                    val argsWithoutTool = buildJsonObject {
                        call.argsJson.forEach { (k, v) -> if (k != "tool") put(k, v) }
                    }
                    if (call.fromNativeToolCall) {
                        conversation += buildJsonObject {
                            put("role", "assistant")
                            put("tool_calls", buildJsonArray {
                                add(buildJsonObject {
                                    put("id", call.callId)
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
                            put("tool_call_id", call.callId)
                            put("content", outcomeResponse.toString().take(4_500))
                        }
                    } else {
                        conversation += buildJsonObject {
                            put("role", "assistant")
                            put("content", call.argsJson.toString())
                        }
                        conversation += buildJsonObject {
                            put("role", "user")
                            put("content", "Tool '$tool' result: ${outcomeResponse.toString().take(4_500)}")
                        }
                    }
                }
            }
        }
        append("agent", "Stopped after $MAX_CHAT_TOOL_TURNS tool steps.")
        AgentHudOverlay.complete(ctx, "Ended ($MAX_CHAT_TOOL_TURNS steps)")
    }

    private fun append(role: String, text: String, thinking: String = "", model: String = "") {
        val updated = (_messages.value + TranscriptEntry(role, text, thinking = thinking.take(8_000), model = model.take(60)))
            .takeLast(MAX_SAVED_MESSAGES)
        _messages.value = updated
        persistCurrentToSessions()
    }

    private fun maybeGenerateAiTitle(ctx: Context, userText: String, replyText: String) {
        val id = _activeSessionId.value ?: return
        val current = _sessions.value.firstOrNull { it.id == id } ?: return
        if (current.titleGenerated) return
        scope.launch {
            val prompt = buildJsonArray {
                add(buildJsonObject {
                    put("role", "system")
                    put("content", "Write a short 2-5 word title for this chat message. Return ONLY the title text, no quotes or punctuation.")
                })
                add(buildJsonObject {
                    put(
                        "role",
                        "user",
                    )
                    put(
                        "content",
                        if (replyText.isBlank()) userText.take(240)
                        else "User: ${userText.take(200)}\nAssistant: ${replyText.take(200)}",
                    )
                })
            }
            val custom = ExecutorProviderSettings.activeConfig(ctx)
            val geminiKey = KoraSettings(ctx).config.value.apiKey.trim()
            val candidates = buildList {
                if (custom != null) add(custom to true)
                if (geminiKey.isNotEmpty()) {
                    add(ExecutorProviderSettings.geminiOpenAiConfig(geminiKey, "gemini-flash-lite-latest") to false)
                }
            }
            for ((cand, checkCooldown) in candidates) {
                val res = withTimeoutOrNull(10_000L) {
                    ExecutorProviderSettings.nextChatTurn(
                        config = cand,
                        messages = prompt,
                        tools = buildJsonArray {},
                        maxTokens = 80,
                        temperature = 0.2,
                        respectCooldown = checkCooldown,
                    )
                }
                val rawTitle = (res as? ExecutorProviderSettings.ChatTurnResult.Text)?.text.orEmpty()
                val clean = rawTitle
                    .replace(Regex("(?s)<think>.*?</think>"), "")
                    .replace("\"", "")
                    .replace("'", "")
                    .replace('\n', ' ')
                    .trim()
                    .trimEnd('.', '!', '?')
                    .take(42)
                if (clean.length >= 2 &&
                    !clean.equals("null", ignoreCase = true) &&
                    !clean.equals("none", ignoreCase = true) &&
                    !clean.equals("undefined", ignoreCase = true)
                ) {
                    val updated = _sessions.value.map {
                        if (it.id == id && !it.titleGenerated) it.copy(title = clean, titleGenerated = true) else it
                    }
                    _sessions.value = updated
                    persistSessions(updated)
                    KoraLog.warn("chat", "AI title OK (${cand.name}): $clean")
                    return@launch
                }
            }
        }
    }

    private fun persistCurrentToSessions() {
        val msgs = _messages.value
        if (msgs.isEmpty()) return
        val id = _activeSessionId.value ?: UUID.randomUUID().toString().also { _activeSessionId.value = it }
        val existing = _sessions.value.firstOrNull { it.id == id }
        val entry = SavedChat(
            id = id,
            title = existing?.title?.takeIf { it.isNotBlank() } ?: makeTitle(msgs),
            updatedAtMs = msgs.last().ts,
            messages = msgs,
            pinned = existing?.pinned ?: false,
            archived = false,
            titleGenerated = existing?.titleGenerated ?: false,
        )
        val updated = sortSessions(
            (listOf(entry) + _sessions.value.filterNot { it.id == id }).take(MAX_SESSIONS),
        )
        _sessions.value = updated
        persistSessions(updated)
        saveActiveId(id)
    }

    private fun rebuildConversation(msgs: List<TranscriptEntry>) {
        conversation.clear()
        val usable = msgs.filter { it.role == "user" || it.role == "agent" || it.role == "tool" }
        if (usable.isEmpty()) return
        val recentCount = 40
        val older = if (usable.size > recentCount) usable.dropLast(recentCount) else emptyList()
        val recent = usable.takeLast(recentCount)

        if (older.isNotEmpty()) {
            val summary = buildString {
                appendLine("[Earlier conversation context — condensed]")
                for (e in older) {
                    val tag = when (e.role) {
                        "user" -> "User"
                        "tool" -> "Tool"
                        else -> "Assistant"
                    }
                    val snippet = e.text.replace('\n', ' ').trim().take(160)
                    if (snippet.isNotEmpty()) appendLine("$tag: $snippet")
                    if (length >= 3_000) break
                }
            }.trim()
            conversation += buildJsonObject {
                put("role", "system")
                put("content", summary)
            }
        }

        recent.forEach { entry ->
            when (entry.role) {
                "user" -> conversation += buildJsonObject {
                    put("role", "user")
                    put("content", entry.text)
                }
                "tool" -> conversation += buildJsonObject {
                    put("role", "assistant")
                    put("content", "[Action: ${entry.text.take(180)}]")
                }
                else -> conversation += buildJsonObject {
                    put("role", "assistant")
                    put("content", entry.text)
                }
            }
        }
    }

    private fun makeTitle(msgs: List<TranscriptEntry>): String =
        (msgs.firstOrNull { it.role == "user" }?.text ?: msgs.first().text)
            .replace('\n', ' ')
            .trim()
            .take(48)
            .ifBlank { "Conversation" }

    private fun saveActiveId(id: String) {
        appCtx?.getSharedPreferences(PREFS, Context.MODE_PRIVATE)?.edit()
            ?.putString(KEY_ACTIVE_ID, id)
            ?.apply()
    }

    private fun persistSessions(list: List<SavedChat>) {
        appCtx?.getSharedPreferences(PREFS, Context.MODE_PRIVATE)?.edit()
            ?.putString(KEY_SESSIONS, encodeSessions(list))
            ?.apply()
    }

    private fun encodeSessions(list: List<SavedChat>): String = buildJsonArray {
        list.take(MAX_SESSIONS).forEach { s ->
            add(buildJsonObject {
                put("id", s.id)
                put("title", s.title)
                put("updatedAtMs", s.updatedAtMs)
                if (s.pinned) put("pinned", true)
                if (s.archived) put("archived", true)
                if (s.titleGenerated) put("titleGenerated", true)
                put("messages", buildJsonArray {
                    s.messages.takeLast(MAX_SAVED_MESSAGES).forEach { e ->
                        add(buildJsonObject {
                            put("role", e.role)
                            put("text", e.text)
                            put("ts", e.ts)
                            if (e.thinking.isNotEmpty()) put("thinking", e.thinking)
                            if (e.model.isNotEmpty()) put("model", e.model)
                        })
                    }
                })
            })
        }
    }.toString()

    private fun decodeSessions(raw: String): List<SavedChat> {
        if (raw.isBlank()) return emptyList()
        return runCatching {
            val arr = json.parseToJsonElement(raw) as? JsonArray ?: return emptyList()
            val list = arr.mapNotNull { el ->
                val obj = el as? JsonObject ?: return@mapNotNull null
                val id = (obj["id"] as? JsonPrimitive)?.content ?: return@mapNotNull null
                val title = (obj["title"] as? JsonPrimitive)?.content.orEmpty().ifBlank { "Conversation" }
                val updatedAtMs = (obj["updatedAtMs"] as? JsonPrimitive)?.content?.toLongOrNull() ?: 0L
                val pinned = (obj["pinned"] as? JsonPrimitive)?.content?.toBooleanStrictOrNull() ?: false
                val archived = (obj["archived"] as? JsonPrimitive)?.content?.toBooleanStrictOrNull() ?: false
                val titleGenerated = (obj["titleGenerated"] as? JsonPrimitive)?.content?.toBooleanStrictOrNull() ?: false
                val msgsArr = obj["messages"] as? JsonArray ?: return@mapNotNull null
                val msgs = msgsArr.mapNotNull { mEl -> decodeEntry(mEl as? JsonObject) }.takeLast(MAX_SAVED_MESSAGES)
                if (msgs.isEmpty()) null else SavedChat(id, title, updatedAtMs, msgs, pinned, archived, titleGenerated)
            }.take(MAX_SESSIONS)
            sortSessions(list)
        }.getOrDefault(emptyList())
    }

    private fun decodeMessages(raw: String): List<TranscriptEntry> {
        if (raw.isBlank()) return emptyList()
        return runCatching {
            val arr = json.parseToJsonElement(raw) as? JsonArray ?: return emptyList()
            arr.mapNotNull { el -> decodeEntry(el as? JsonObject) }.takeLast(MAX_SAVED_MESSAGES)
        }.getOrDefault(emptyList())
    }

    private fun decodeEntry(obj: JsonObject?): TranscriptEntry? {
        obj ?: return null
        val role = (obj["role"] as? JsonPrimitive)?.content ?: return null
        val text = (obj["text"] as? JsonPrimitive)?.content ?: return null
        val ts = (obj["ts"] as? JsonPrimitive)?.content?.toLongOrNull() ?: System.currentTimeMillis()
        val thinking = (obj["thinking"] as? JsonPrimitive)?.content.orEmpty()
        val model = (obj["model"] as? JsonPrimitive)?.content.orEmpty()
        return TranscriptEntry(role, text, ts, thinking, model)
    }
}
