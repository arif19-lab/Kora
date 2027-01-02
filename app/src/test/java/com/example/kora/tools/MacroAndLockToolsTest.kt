package com.example.kora.tools

import com.example.kora.core.AppMemory
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MacroAndLockToolsTest {
    @Test
    fun lockAndHudToolsAreRegisteredAndManualMacrosRemoved() {
        for (name in listOf("device_lock_state", "unlock_device", "lock_device", "finish_task", "agent_hud", "wait_for_element", "execute_goal")) {
            assertTrue("Missing tool: $name", KoraToolRegistry.isTool(name))
        }
        for (removed in listOf("macro_start_recording", "macro_stop_recording", "macro_run")) {
            assertFalse("Manual macro tool should be removed: $removed", KoraToolRegistry.isTool(removed))
        }
    }

    @Test
    fun appMemorySnapshotRoundTripWithPathsAndExcluded() {
        val original = AppMemory.MemorySnapshot(
            apps = listOf(
                AppMemory.AppEntry(
                    packageName = "com.android.settings",
                    appName = "Settings",
                    actions = listOf(
                        AppMemory.ActionEntry("Display", count = 3, misses = 1, lastUsedMs = 1000L, zone = "mid-left"),
                    ),
                    paths = listOf(
                        AppMemory.NavEdge("Settings", "Display", "Dark theme", count = 2, lastUsedMs = 1500L),
                    ),
                    lastUpdatedMs = 2000L,
                ),
            ),
            excluded = setOf("com.example.bank"),
        )
        val decoded = AppMemory.decodeSnapshot(AppMemory.encodeSnapshot(original))
        assertEquals(original, decoded)
    }

    @Test
    fun appMemoryDecodesLegacyArrayFormat() {
        val legacy = """[{"packageName":"com.coloros.calculator","appName":"Calculator","lastUpdatedMs":10,"actions":[{"label":"Clear","count":2,"lastUsedMs":10}]}]"""
        val decoded = AppMemory.decodeSnapshot(legacy)
        assertEquals(1, decoded.apps.size)
        assertEquals("Clear", decoded.apps.first().actions.first().label)
        assertTrue(decoded.excluded.isEmpty())
    }

    @Test
    fun staleEntryAutoPrunesAfterRepeatedMisses() {
        var actions = listOf(AppMemory.ActionEntry("OldButton", count = 1, misses = 0, lastUsedMs = 10L))
        actions = AppMemory.pruneOrMiss(actions, "OldButton")
        assertEquals(1, actions.size)
        assertEquals(1, actions.first().misses)
        actions = AppMemory.pruneOrMiss(actions, "OldButton")
        assertEquals(1, actions.size)
        actions = AppMemory.pruneOrMiss(actions, "OldButton")
        assertTrue(actions.isEmpty())
    }

    @Test
    fun privacyDetectsSensitivePackagesAndExtractsControls() {
        assertTrue(AppMemory.isSensitivePackage("com.bKash.customerapp"))
        assertTrue(AppMemory.isSensitivePackage("com.redotpay"))
        assertFalse(AppMemory.isSensitivePackage("com.coloros.calculator"))

        val screen = """
            app: com.coloros.calculator (1080x2400, 5 items)
            #1 button: "Scientific" (top-center)
            #2 button: "Password" (top-right)
            #3 text: "789+456" [input] (top-center)
            #4 button: "Clear" (mid-left)
            #5 button: "WhatsApp has 1 notification" (top-left)
        """.trimIndent()
        assertEquals(
            listOf("Scientific" to "top-center", "Clear" to "mid-left"),
            AppMemory.extractControlsFromScreen(screen),
        )
        assertEquals(null, AppMemory.extractScreenAnchor(screen))
    }

    @Test
    fun extractScreenAnchorPrefersTextHeaderOverBackButton() {
        val screen = """
            app: com.coloros.calculator (1080x2400, 3 items)
            #1 button: "Back" (top-left)
            #2 switch: "Off" [OFF] (top-right)
            #3 text: "Settings" (top-center)
        """.trimIndent()
        assertEquals("Settings", AppMemory.extractScreenAnchor(screen))
    }

    @Test
    fun duplicateSubmitGuardBlocksRedundantSearchPress() {
        val rt = ToolRuntime()
        rt.recordSubmitted("com.android.vending", nowMs = 1_000L)
        assertTrue(rt.isDuplicateSubmitPress("com.android.vending", "Search", nowMs = 2_000L))
        assertFalse(rt.isDuplicateSubmitPress("com.android.vending", "Search", nowMs = 5_000L))
        assertFalse(rt.isDuplicateSubmitPress("com.coloros.calculator", "Search", nowMs = 2_000L))
        assertFalse(rt.isDuplicateSubmitPress("com.android.vending", "Install", nowMs = 2_000L))
    }

    @Test
    fun openAppTokenMatchResolvesGooglePlayStore() {
        val apps = listOf(
            "Play Store" to "com.android.vending",
            "Theme Store" to "com.oplus.themestore",
            "Calculator" to "com.coloros.calculator",
        )
        assertEquals("Play Store" to "com.android.vending", SystemTools.matchByTokens(apps, "Google Play Store"))
        assertEquals("Calculator" to "com.coloros.calculator", SystemTools.matchByTokens(apps, "Calculator app"))
    }

    @Test
    fun taskExecutorParsesFencedActionJson() {
        val raw = "```json\n{\"tool\":\"press\",\"number\":\"8\",\"expected_label\":\"Allow\"}\n```"
        val parsed = TaskExecutor.parseActionJson(raw)
        assertEquals("press", parsed?.strArg("tool"))
        assertEquals("8", parsed?.strArg("number"))
        assertEquals("Allow", parsed?.strArg("expected_label"))
    }

    @Test
    fun executorProviderParsersWorkCleanly() {
        assertEquals(
            "https://openrouter.ai/api/v1",
            com.example.kora.core.ExecutorProviderSettings.normalizeBaseUrl("https://openrouter.ai/api/v1/chat/completions/"),
        )
        val models = com.example.kora.core.ExecutorProviderSettings.parseModelInfosJson(
            """{"data":[{"id":"demo/vision-r1:free","context_length":131072,"architecture":{"input_modalities":["text","image"]},"supported_parameters":["tools","reasoning"]},{"id":"llama-3.3-70b"}]}""",
        )
        assertEquals(listOf("demo/vision-r1:free", "llama-3.3-70b"), models.map { it.id })
        val first = models.first()
        assertTrue(first.isFree)
        assertTrue(first.vision)
        assertTrue(first.reasoning)
        assertTrue(first.toolCall)
        assertEquals("131K", first.contextLabel)
        val content = com.example.kora.core.ExecutorProviderSettings.parseChatCompletionContent(
            """{"choices":[{"message":{"content":"{\"tool\":\"done\"}"}}]}""",
        )
        assertEquals("""{"tool":"done"}""", content)

        val toolCall = com.example.kora.core.ExecutorProviderSettings.parseToolCallOrContent(
            """{"choices":[{"message":{"tool_calls":[{"function":{"name":"press","arguments":"{\"number\":\"8\",\"expected_label\":\"Allow\"}"}}]}}]}""",
        )
        assertEquals("""{"tool":"press","number":"8","expected_label":"Allow"}""", toolCall)
    }

    @Test
    fun compactConversationTrimsOnlyOldScreens() {
        val conv = listOf<kotlinx.serialization.json.JsonElement>(
            kotlinx.serialization.json.buildJsonObject {
                put("role", kotlinx.serialization.json.JsonPrimitive("system"))
                put("content", kotlinx.serialization.json.JsonPrimitive("sys"))
            },
            kotlinx.serialization.json.buildJsonObject {
                put("role", kotlinx.serialization.json.JsonPrimitive("user"))
                put("content", kotlinx.serialization.json.JsonPrimitive("Goal: test\n\nLIVE SCREEN:\nold-screen-1"))
            },
            kotlinx.serialization.json.buildJsonObject {
                put("role", kotlinx.serialization.json.JsonPrimitive("tool"))
                put("tool_call_id", kotlinx.serialization.json.JsonPrimitive("c1"))
                put("content", kotlinx.serialization.json.JsonPrimitive("""{"ok":true,"app":"com.android.settings","screen":"old-screen-2"}"""))
            },
            kotlinx.serialization.json.buildJsonObject {
                put("role", kotlinx.serialization.json.JsonPrimitive("tool"))
                put("tool_call_id", kotlinx.serialization.json.JsonPrimitive("c2"))
                put("content", kotlinx.serialization.json.JsonPrimitive("""{"ok":true,"app":"com.android.settings","screen":"latest-screen"}"""))
            },
        )
        val out = TaskExecutor.compactConversation(conv)
        val user1 = (out[1] as kotlinx.serialization.json.JsonObject)["content"].toString()
        val tool1 = (out[2] as kotlinx.serialization.json.JsonObject)["content"].toString()
        val tool2 = (out[3] as kotlinx.serialization.json.JsonObject)["content"].toString()
        assertFalse(user1.contains("old-screen-1"))
        assertTrue(user1.contains("Goal: test"))
        assertFalse(tool1.contains("old-screen-2"))
        assertTrue(tool1.contains("com.android.settings"))
        assertTrue(tool2.contains("latest-screen"))
    }

    @Test
    fun flattenToolCallsForFallbackRemovesToolCallsForGemini() {
        val msgs = kotlinx.serialization.json.buildJsonArray {
            add(kotlinx.serialization.json.buildJsonObject {
                put("role", kotlinx.serialization.json.JsonPrimitive("user"))
                put("content", kotlinx.serialization.json.JsonPrimitive("check memory"))
            })
            add(kotlinx.serialization.json.buildJsonObject {
                put("role", kotlinx.serialization.json.JsonPrimitive("assistant"))
                put("tool_calls", kotlinx.serialization.json.buildJsonArray {
                    add(kotlinx.serialization.json.buildJsonObject {
                        put("id", kotlinx.serialization.json.JsonPrimitive("c1"))
                        put("type", kotlinx.serialization.json.JsonPrimitive("function"))
                        put("function", kotlinx.serialization.json.buildJsonObject {
                            put("name", kotlinx.serialization.json.JsonPrimitive("mcp__memory__memory_search"))
                            put("arguments", kotlinx.serialization.json.JsonPrimitive("{}"))
                        })
                    })
                })
            })
            add(kotlinx.serialization.json.buildJsonObject {
                put("role", kotlinx.serialization.json.JsonPrimitive("tool"))
                put("tool_call_id", kotlinx.serialization.json.JsonPrimitive("c1"))
                put("content", kotlinx.serialization.json.JsonPrimitive("""{"ok":true,"items":[]}"""))
            })
        }
        val flat = com.example.kora.core.ExecutorProviderSettings.flattenToolCallsForFallback(msgs)
        assertEquals(3, flat.size)
        val aObj = flat[1] as kotlinx.serialization.json.JsonObject
        val tObj = flat[2] as kotlinx.serialization.json.JsonObject
        assertFalse(aObj.containsKey("tool_calls"))
        assertTrue(aObj["content"].toString().contains("mcp__memory__memory_search"))
        assertEquals("user", (tObj["role"] as kotlinx.serialization.json.JsonPrimitive).content)
        assertTrue(tObj["content"].toString().contains("Tool result"))
    }

    @Test
    fun isLoadingScreenDetectsSpinnerOnlyAndPassesRealUi() {
        val spinner = com.example.kora.accessibility.ScreenSnapshot(
            packageName = "com.google.android.apps.antigravity",
            width = 1080,
            height = 2400,
            elements = listOf(
                com.example.kora.accessibility.ScreenElement(
                    index = 1,
                    label = "In progress",
                    role = "progressbar",
                    bounds = android.graphics.Rect(0, 0, 100, 100),
                    clickable = false,
                    editable = false,
                    scrollable = false,
                    checked = null,
                    resourceId = "",
                    positionTag = "mid-center",
                ),
            ),
        )
        assertTrue(ToolRuntime.isLoadingScreen(spinner))
        val realUi = spinner.copy(
            elements = (1..4).map { i ->
                spinner.elements.first().copy(index = i, label = "Button $i", role = "button")
            },
        )
        assertFalse(ToolRuntime.isLoadingScreen(realUi))
    }

    @Test
    fun completionRequiresExactEvidenceFromObservedScreen() {
        val snap = com.example.kora.accessibility.ScreenSnapshot(
            packageName = "com.example.chat",
            width = 1080,
            height = 2400,
            elements = listOf(
                com.example.kora.accessibility.ScreenElement(
                    index = 1,
                    label = "Message sent to Imran",
                    role = "text",
                    bounds = android.graphics.Rect(0, 0, 100, 50),
                    clickable = false,
                    editable = false,
                    scrollable = false,
                    checked = null,
                    resourceId = "",
                    positionTag = "mid-center",
                ),
            ),
        )
        assertTrue(TaskExecutor.hasVisibleEvidence("Send message to Imran", "Message sent to Imran", snap))
        assertTrue(TaskExecutor.hasVisibleEvidence("Send message to Imran", "  Message   sent to Imran ", snap))
        assertFalse(TaskExecutor.hasVisibleEvidence("Send message to Imran", "Message sent", snap.copy(elements = emptyList())))
        assertFalse(TaskExecutor.hasVisibleEvidence("Send message to Imran", "com.example.chat", snap))
        assertFalse(TaskExecutor.hasVisibleEvidence("Send message to Imran", "  ", snap))
        assertFalse(TaskExecutor.hasVisibleEvidence("Send message to Imran", "Send", snap.copy(elements = listOf(snap.elements.single().copy(label = "Send")))))
    }

    @Test
    fun executionStateCannotPromoteFailureOrUnverifiedToVerified() {
        val tracker = ExecutionStateTracker()
        assertTrue(tracker.move(ExecutionState.OBSERVING))
        assertTrue(tracker.move(ExecutionState.PLANNING))
        assertTrue(tracker.move(ExecutionState.UNVERIFIED))
        assertFalse(tracker.move(ExecutionState.VERIFIED))

        val failed = ExecutionStateTracker(ExecutionState.PLANNING)
        assertTrue(failed.move(ExecutionState.FAILED))
        assertFalse(failed.move(ExecutionState.VERIFIED))

        val cancelling = ExecutionStateTracker(ExecutionState.PLANNING)
        assertTrue(cancelling.move(ExecutionState.CANCELLING))
        assertFalse(cancelling.move(ExecutionState.PLANNING))
        assertFalse(cancelling.move(ExecutionState.VERIFIED))
        assertTrue(cancelling.move(ExecutionState.CANCELLED))
    }

    @Test
    fun irreversibleUiActionsRequireAnIndependentApprovalDecision() {
        val send = kotlinx.serialization.json.buildJsonObject {
            put("number", "Send")
            put("confirmed", true)
        }
        val sendButton = com.example.kora.accessibility.ScreenSnapshot(
            "chat",
            listOf(com.example.kora.accessibility.ScreenElement(
                index = 1, label = "Send", role = "button", bounds = android.graphics.Rect(0, 0, 100, 80),
                clickable = true, editable = false, scrollable = false, checked = null, resourceId = "", positionTag = "bottom-right",
            )),
            1080,
            2400,
        )
        assertTrue(ActionRiskPolicy.approvalReason("press", send, sendButton) != null)
        assertEquals(null, ActionRiskPolicy.approvalReason("press", kotlinx.serialization.json.buildJsonObject {
            put("number", "Clear")
        }, sendButton))
        assertEquals("Review message before sending", ActionRiskPolicy.approvalReason("type_text", kotlinx.serialization.json.buildJsonObject {
            put("text", "Hello")
            put("submit", true)
        }, sendButton.copy(elements = sendButton.elements + sendButton.elements.first().copy(index = 2, label = "Message", editable = true))))
        assertEquals(null, ActionRiskPolicy.approvalReason("press", kotlinx.serialization.json.buildJsonObject {
            put("number", "Settings")
            put("confirmed", true)
        }, sendButton))
        assertEquals(null, ActionRiskPolicy.approvalReason("press_type_submit", kotlinx.serialization.json.buildJsonObject {
            put("target", "#20")
            put("text", "battery")
            put("submit", true)
        }, sendButton.copy(packageName = "com.android.settings", elements = sendButton.elements.map { it.copy(label = "Search") })))
        assertTrue(ActionRiskPolicy.approvalReason("type_text", kotlinx.serialization.json.buildJsonObject {
            put("text", "Hello")
        }, sendButton.copy(elements = sendButton.elements.map { it.copy(label = "Message", editable = true, clickable = false) })) == null)
    }

    @Test
    fun explicitlyRequestedOrdinaryDeleteSkipsRedundantApprovalButCriticalDataDoesNot() {
        val alarmScreen = com.example.kora.accessibility.ScreenSnapshot(
            "com.coloros.alarmclock",
            listOf(
                com.example.kora.accessibility.ScreenElement(
                    index = 5, label = "3:22 · AM · Ring once", role = "", bounds = android.graphics.Rect(0, 0, 100, 80),
                    clickable = true, editable = false, scrollable = false, checked = null, resourceId = "", positionTag = "",
                ),
                com.example.kora.accessibility.ScreenElement(
                    index = 9, label = "Delete", role = "button", bounds = android.graphics.Rect(0, 200, 100, 280),
                    clickable = true, editable = false, scrollable = false, checked = null, resourceId = "", positionTag = "bottom-center",
                ),
            ),
            1080,
            2400,
        )
        val deleteArgs = kotlinx.serialization.json.buildJsonObject {
            put("number", "Delete")
            put("expected_label", "Delete")
        }

        assertEquals(
            null,
            ActionRiskPolicy.approvalReason("press", deleteArgs, alarmScreen, userAuthorizedOrdinaryDeletion = true),
        )
        assertTrue(ActionRiskPolicy.approvalReason("press", deleteArgs, alarmScreen) != null)
        assertTrue(
            ActionRiskPolicy.approvalReason("press", deleteArgs, alarmScreen, userAuthorizedOrdinaryDeletion = false) != null,
        )

        val photosScreen = alarmScreen.copy(
            packageName = "com.google.android.apps.photos",
            elements = alarmScreen.elements.map {
                if (it.label == "Delete") it else it.copy(label = "Selected photo")
            },
        )
        assertTrue(
            ActionRiskPolicy.approvalReason("press", deleteArgs, photosScreen, userAuthorizedOrdinaryDeletion = true) != null,
        )

        val allowArgs = kotlinx.serialization.json.buildJsonObject {
            put("number", "While using the app")
            put("expected_label", "While using the app")
        }
        assertEquals(null, ActionRiskPolicy.approvalReason("press", allowArgs, alarmScreen))
    }

    @Test
    fun visualCoordinateObservationIsOneShotAndExpires() {
        val runtime = ToolRuntime()
        runtime.recordVisualObservation("screen-a", nowMs = 100L)
        assertEquals("screen-a", runtime.consumeVisualObservation(nowMs = 101L))
        assertEquals(null, runtime.consumeVisualObservation(nowMs = 102L))
        runtime.recordVisualObservation("screen-b", nowMs = 100L)
        assertEquals(null, runtime.consumeVisualObservation(nowMs = 10_101L))
    }

    @Test
    fun pickBestModelPrefersFreeToolCapableChatModel() {
        val list = listOf(
            com.example.kora.core.ExecutorProviderSettings.ModelInfo(id = "text-embedding-3-large", isFree = true, toolCall = true, reasoning = true, vision = true, contextLength = 128_000),
            com.example.kora.core.ExecutorProviderSettings.ModelInfo(id = "vendor/basic-chat:free", isFree = true, toolCall = false, reasoning = false, vision = false, contextLength = 8_000),
            com.example.kora.core.ExecutorProviderSettings.ModelInfo(id = "vendor/paid-agent", isFree = false, toolCall = true, reasoning = true, vision = true, contextLength = 128_000),
            com.example.kora.core.ExecutorProviderSettings.ModelInfo(id = "vendor/free-agent:free", isFree = true, toolCall = true, reasoning = true, vision = true, contextLength = 128_000),
        )
        val picked = com.example.kora.core.ExecutorProviderSettings.pickBestModel(list)
        assertEquals("vendor/free-agent:free", picked?.id)
    }

    @Test
    fun personalMemoryBlocksSecretsAndParsesOps() {
        assertTrue(com.example.kora.core.PersonalMemory.isSensitive("my password is 123"))
        assertTrue(com.example.kora.core.PersonalMemory.isSensitive("oc_sk_1234567890abcdef"))
        assertFalse(com.example.kora.core.PersonalMemory.isSensitive("My name is Imran"))
        val ops = com.example.kora.core.PersonalMemory.parseOps(
            """```json
            {"ops":[
              {"op":"ADD","key":"user_name","value":"Imran"},
              {"op":"UPDATE","key":"home_city","value":"Dhaka"},
              {"op":"DELETE","key":"old_note"}
            ]}
            ```""",
        )
        assertEquals(3, ops.size)
        assertEquals("ADD", ops[0].op)
        assertEquals("user_name", ops[0].key)
        assertEquals("DELETE", ops[2].op)
    }
}
