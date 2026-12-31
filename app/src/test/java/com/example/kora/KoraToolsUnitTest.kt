package com.example.kora

import android.graphics.Rect
import com.example.kora.accessibility.ScreenElement
import com.example.kora.accessibility.ScreenSnapshot
import com.example.kora.core.KoraConfig
import com.example.kora.live.GeminiLiveProtocol
import com.example.kora.tools.KoraToolRegistry
import com.example.kora.tools.ScreenTools
import com.example.kora.tools.ToolRuntime
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class KoraToolsUnitTest {

    private val json = Json { ignoreUnknownKeys = true }

    private fun element(
        index: Int,
        label: String,
        role: String = "button",
        left: Int = 100,
        top: Int = 200,
        checked: Boolean? = null,
        editable: Boolean = false,
        scrollable: Boolean = false,
        positionTag: String = "mid-center",
    ) = ScreenElement(
        index = index,
        label = label,
        role = role,
        bounds = Rect(left, top, left + 120, top + 80),
        clickable = true,
        editable = editable,
        scrollable = scrollable,
        checked = checked,
        resourceId = "",
        positionTag = positionTag,
    )

    @Test
    fun allExpectedToolsRegisteredIncludingTapAt() {
        val expected = listOf(
            "screen_look", "screen_visual", "press", "tap_at", "press_sequence",
            "type_text", "scroll", "swipe", "system_action", "list_apps",
            "open_app", "close_app", "plan_task", "update_step",
        )
        expected.forEach { name ->
            assertTrue("Tool missing from registry: $name", KoraToolRegistry.isTool(name))
        }
        assertFalse(KoraToolRegistry.isTool("nonexistent_tool"))
    }

    @Test
    fun scrollSchemaIncludesTopAndBottom() {
        val scrollSpec = ScreenTools.specs.firstOrNull { it.name == "scroll" }
        assertNotNull(scrollSpec)
        val dirParam = scrollSpec!!.params.first { it.name == "direction" }
        assertTrue(dirParam.enumValues.containsAll(listOf("up", "down", "left", "right", "top", "bottom")))
    }

    @Test
    fun tapAtSchemaRequiresNormalizedXY() {
        val spec = ScreenTools.specs.firstOrNull { it.name == "tap_at" }
        assertNotNull(spec)
        val required = spec!!.params.filter { it.required }.map { it.name }.toSet()
        assertEquals(setOf("x", "y"), required)
    }

    @Test
    fun findByLabelPrefersExactThenPrefixThenSubstring() {
        val runtime = ToolRuntime()
        val elements = listOf(
            element(1, "Dark mode settings"),
            element(2, "Dark mode"),
            element(3, "Enable dark mode now"),
        )
        assertEquals(2, runtime.findByLabel(elements, "dark mode")?.index)
        assertEquals(1, runtime.findByLabel(elements, "Dark mode set")?.index)
        assertEquals(3, runtime.findByLabel(elements, "enable dark")?.index)
        assertNull(runtime.findByLabel(elements, "   "))
        assertNull(runtime.findByLabel(elements, "nonexistent"))
    }

    @Test
    fun snapshotFormatCompactAndSignatureTrackChanges() {
        val s1 = ScreenSnapshot(
            packageName = "com.android.settings",
            elements = listOf(
                element(1, "Wi-Fi", role = "switch", checked = false, positionTag = "top-right"),
                element(2, "Search", role = "input", editable = true, positionTag = "top-center"),
            ),
            width = 1080,
            height = 2400,
        )
        val compact = s1.formatCompact()
        assertTrue(compact.contains("app: com.android.settings (1080x2400, 2 items)"))
        assertTrue(compact.contains("#1 switch: \"Wi-Fi\" [OFF]"))
        assertTrue(compact.contains("#2 input: \"Search\" [input]"))
        assertTrue(compact.contains("bounds=["))

        val s2 = s1.copy(
            elements = listOf(
                element(1, "Wi-Fi", role = "switch", checked = true, positionTag = "top-right"),
                element(2, "Search", role = "input", editable = true, positionTag = "top-center"),
            ),
        )
        assertNotEquals(s1.signature, s2.signature)
    }

    @Test
    fun setupMessageWrapsMandatoryUserInstructionsAndDeclaresTapAt() {
        val config = KoraConfig(
            apiKey = "test-key",
            model = "gemini-4-live",
            voice = "Kore",
            customPrompt = "Always reply in 1 short Bengali sentence.",
        )
        val payload = json.parseToJsonElement(GeminiLiveProtocol.setupMessage(config)).jsonObject
        val setup = payload["setup"]!!.jsonObject
        val sysText = setup["systemInstruction"]!!.jsonObject["parts"]!!.jsonArray[0]
            .jsonObject["text"]!!.jsonPrimitive.content

        assertTrue(sysText.contains("MANDATORY USER INSTRUCTIONS (HIGHEST PRIORITY)"))
        assertTrue(sysText.contains("Always reply in 1 short Bengali sentence."))
        assertTrue(sysText.contains("tap_at"))
        assertTrue(sysText.contains("close_app"))

        val declNames = setup["tools"]!!.jsonArray[0].jsonObject["functionDeclarations"]!!.jsonArray
            .map { it.jsonObject["name"]!!.jsonPrimitive.content }
            .toSet()
        assertTrue(declNames.contains("tap_at"))
        assertTrue(declNames.contains("screen_visual"))
        assertTrue(declNames.contains("scroll"))
    }
}
