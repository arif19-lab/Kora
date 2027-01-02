package com.example.kora.tools

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AuditCapabilityAdditionsTest {
    @Test
    fun newCapabilitiesAreRegisteredWithValidSchemas() {
        val deepLink = KoraToolRegistry.spec("open_deep_link")
        assertNotNull(deepLink)
        assertEquals(listOf("uri"), deepLink!!.params.filter { it.required }.map { it.name })
        assertTrue(KoraToolRegistry.isTool("get_execution_history"))
        assertTrue(KoraToolRegistry.isTool("resume_task"))
        assertTrue(KoraToolRegistry.isTool("pinch"))
        val historySpec = KoraToolRegistry.spec("get_execution_history")!!
        assertEquals(listOf("limit"), historySpec.params.map { it.name })
    }

    @Test
    fun deepLinkValidationBlocksUnsafeSchemesAndAllowsNormalLinks() {
        assertNull(SystemTools.validateDeepLink("https://example.com/path?q=1"))
        assertNull(SystemTools.validateDeepLink("tel:+8801712345678"))
        assertNull(SystemTools.validateDeepLink("sms:+8801712345678?body=hi"))
        assertNull(SystemTools.validateDeepLink("mailto:user@example.com"))
        assertNull(SystemTools.validateDeepLink("geo:23.8103,90.4125"))
        assertNull(SystemTools.validateDeepLink("market://details?id=com.example"))
        assertNotNull(SystemTools.validateDeepLink(""))
        assertNotNull(SystemTools.validateDeepLink("example.com"))
        assertNotNull(SystemTools.validateDeepLink("whatsapp://send?phone=8801712345678"))
        assertNotNull(SystemTools.validateDeepLink("file:///sdcard/secret.txt"))
        assertNotNull(SystemTools.validateDeepLink("content://com.example/secret"))
        assertNotNull(SystemTools.validateDeepLink("javascript:alert(1)"))
        assertNotNull(SystemTools.validateDeepLink("intent:#Intent;action=android.settings.SETTINGS;end"))
    }

    @Test
    fun deepLinkFinancialUrisRequireApproval() {
        val screen = com.example.kora.accessibility.ScreenSnapshot("com.example.kora", emptyList(), 1080, 2400)
        val args = buildJsonObject { put("uri", "https://shop.example/checkout?item=book") }
        assertNotNull(ActionRiskPolicy.approvalReason("open_deep_link", args, screen))
        val safe = buildJsonObject { put("uri", "https://example.com/docs") }
        assertNull(ActionRiskPolicy.approvalReason("open_deep_link", safe, screen))
        val checkout = buildJsonObject { put("uri", "https://shop.example/checkout") }
        assertNotNull(ActionRiskPolicy.approvalReason("open_deep_link", checkout, screen))
    }

    @Test
    fun sensitiveDeepLinkTextAndSchemesAreGated() {
        val screen = com.example.kora.accessibility.ScreenSnapshot("com.example.kora", emptyList(), 1080, 2400)
        val phone = buildJsonObject { put("uri", "tel:+8801712345678") }
        assertNotNull(ActionRiskPolicy.approvalReason("open_deep_link", phone, screen))
        assertNotNull(SystemTools.validateDeepLink("upi://pay?pa=merchant@example"))
    }

    @Test
    fun confirmedShellCommandsRequireKorasIndependentApproval() {
        val command = buildJsonObject {
            put("command", "pm uninstall com.example.app")
            put("confirmed", true)
        }
        assertNotNull(ActionRiskPolicy.approvalReason("shizuku_shell", command, null))
        val safe = buildJsonObject { put("command", "getprop ro.build.version.release") }
        assertNull(ActionRiskPolicy.approvalReason("shizuku_shell", safe, null))
    }

    @Test
    fun planTaskRejectsEmptyGoalStepsAndUnknownStatuses() {
        assertEquals("false", PlanTools.planTask(buildJsonObject { put("goal", " "); put("steps", buildJsonArray {}) })["ok"]?.jsonPrimitive?.content)
        assertEquals("false", PlanTools.planTask(buildJsonObject { put("goal", "organize"); put("steps", buildJsonArray { add(JsonPrimitive(" ")) }) })["ok"]?.jsonPrimitive?.content)
        PlanTools.planTask(buildJsonObject { put("goal", "organize"); put("steps", buildJsonArray { add(JsonPrimitive("Review files")) }) })
        assertEquals("false", PlanTools.updateStep(buildJsonObject { put("index", 1); put("status", "done-ish") })["ok"]?.jsonPrimitive?.content)
    }

    @Test
    fun executionHistoryReturnsStructuredList() {
        val res = AgentTaskBridge.history(buildJsonObject { put("limit", 5) })
        assertEquals("true", res["ok"]?.let { (it as JsonPrimitive).content })
        val tasks = res["tasks"] as JsonArray
        assertTrue(tasks.size <= 5)
        assertEquals(tasks.size.toString(), (res["count"] as JsonPrimitive).content)
        tasks.forEach { task ->
            val fields = (task as kotlinx.serialization.json.JsonObject).keys
            assertTrue(fields.containsAll(setOf("task_id", "status", "started_at_ms", "finished_at_ms")))
        }
    }
}
