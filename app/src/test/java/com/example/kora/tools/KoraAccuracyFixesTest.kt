package com.example.kora.tools

import android.graphics.Rect
import com.example.kora.accessibility.ScreenElement
import com.example.kora.accessibility.ScreenSnapshot
import com.example.kora.accessibility.ScreenOcrFallback
import com.example.kora.accessibility.targetBoundsMatch
import com.example.kora.core.ExecutorProviderSettings
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class KoraAccuracyFixesTest {

    private fun el(index: Int, label: String, editable: Boolean = false, clickable: Boolean = true) = ScreenElement(
        index = index,
        label = label,
        role = if (editable) "input" else "button",
        bounds = Rect(100, 200, 220, 280),
        clickable = clickable,
        editable = editable,
        scrollable = false,
        checked = null,
        resourceId = "",
        positionTag = "mid-center",
    )

    @Test
    fun executorSchemaDerivesExactParamsAndTypesFromRegistrySpecs() {
        val functions = ExecutorProviderSettings.executorToolsSchema()
            .map { (it as JsonObject)["function"] as JsonObject }
            .associateBy { (it["name"] as JsonPrimitive).content }
        assertTrue(functions.containsKey("tap_visual"))
        assertTrue(functions.containsKey("screen_visual"))
        for ((name, fn) in functions) {
            if (name == "done") continue
            val spec = KoraToolRegistry.spec(name)
            assertNotNull("Schema tool '$name' missing from registry specs", spec)
            val params = fn["parameters"] as JsonObject
            val props = (params["properties"] as JsonObject).keys
            assertEquals("Param mismatch for $name", spec!!.params.map { it.name }.toSet(), props)
            val required = (params["required"] as? JsonArray)
                ?.map { (it as JsonPrimitive).content }?.toSet() ?: emptySet()
            assertEquals(
                "Required mismatch for $name",
                spec.params.filter { it.required }.map { it.name }.toSet(),
                required,
            )
            spec.params.forEach { p ->
                val pSchema = (params["properties"] as JsonObject)[p.name] as JsonObject
                assertEquals("Type mismatch for $name.${p.name}", p.type.lowercase(), (pSchema["type"] as JsonPrimitive).content)
            }
        }
        val doneParams = functions["done"]!!["parameters"] as JsonObject
        assertTrue(((doneParams["properties"] as JsonObject).keys).contains("evidence"))
        assertEquals(
            setOf("evidence"),
            (doneParams["required"] as JsonArray).map { (it as JsonPrimitive).content }.toSet(),
        )
        val tapAtProps = ((functions["tap_at"]!!["parameters"] as JsonObject)["properties"] as JsonObject)
        assertTrue(((tapAtProps["x"] as JsonObject)["description"] as JsonPrimitive).content.contains("0..1000"))
        val appDetailsRequired = ((functions["app_details"]!!["parameters"] as JsonObject)["required"] as JsonArray)
            .map { (it as JsonPrimitive).content }
        assertEquals(listOf("app"), appDetailsRequired)
        val unlockProps = ((functions["unlock_device"]!!["parameters"] as JsonObject)["properties"] as JsonObject)
        assertEquals("boolean", ((unlockProps["auto_relock"] as JsonObject)["type"] as JsonPrimitive).content)
    }

    @Test
    fun clickTargetMustStillExistAtItsObservedBounds() {
        assertTrue(targetBoundsMatch("Send", 100, 200, 220, 280, "Send", 100, 200, 220, 280))
        assertFalse(targetBoundsMatch("Delete", 100, 200, 220, 280, "Send", 100, 200, 220, 280))
        assertFalse(targetBoundsMatch("Send", 101, 200, 221, 280, "Send", 100, 200, 220, 280))
    }

    @Test
    fun ocrFallbackCreatesReadableNonClickableElementsAndSkipsInvalidBounds() {
        val elements = ScreenOcrFallback.toElements(
            listOf(
                ScreenOcrFallback.OcrLine("  Order placed  ", 10, 20, 110, 60),
                ScreenOcrFallback.OcrLine(" ", 10, 20, 110, 60),
                ScreenOcrFallback.OcrLine("bad bounds", 10, 20, 10, 22),
            ),
            startIndex = 3,
        )
        assertEquals(1, elements.size)
        assertEquals(4, elements.single().index)
        assertEquals("Order placed", elements.single().label)
        assertFalse(elements.single().clickable)
        assertEquals("ocr_text", elements.single().role)
    }

    @Test
    fun goalEvidenceMatchesLocaleGroupedNumbersWithoutWeakeningTextChecks() {
        val screen = ScreenSnapshot("com.coloros.calculator", listOf(el(1, "8,892")), 1080, 2400)
        assertTrue(TaskExecutor.hasVisibleEvidence("calculate 247 multiplied by 36 and show 8892", "8892", screen))
        assertFalse(TaskExecutor.hasVisibleEvidence("calculate 247 multiplied by 36 and show 8892", "8893", screen))
        assertFalse(TaskExecutor.hasVisibleEvidence("calculate 247 multiplied by 36 and show 8892", "success", screen))
    }

    @Test
    fun stateEvidenceMustIncludeAStateNearTheNamedControl() {
        val control = el(1, "Auto brightness").copy(bounds = Rect(90, 1600, 440, 1660))
        val unrelatedOff = el(2, "Off").copy(bounds = Rect(890, 950, 980, 1000))
        val screen = ScreenSnapshot("com.android.settings", listOf(control, unrelatedOff), 1080, 2400)
        val goal = "report whether Auto brightness is on or off"
        assertFalse("A visible label alone does not prove its state", TaskExecutor.hasVisibleEvidence(goal, "Auto brightness", screen))
        assertFalse("A distant Off label must not be attributed to Auto brightness", TaskExecutor.hasVisibleEvidence(goal, "Auto brightness Off", screen))

        val accessibleToggle = control.copy(checked = false)
        assertTrue(TaskExecutor.hasVisibleEvidence(goal, "Auto brightness Off", screen.copy(elements = listOf(accessibleToggle))))
    }

    @Test
    fun contradictoryConnectedEvidenceRejectsOffWifiTileState() {
        val screen = ScreenSnapshot(
            "com.android.systemui",
            listOf(el(1, "Off · Wi-Fi", clickable = false).copy(checked = false), el(2, "Connected", clickable = false)),
            1080,
            2400,
        )
        assertFalse(TaskExecutor.hasVisibleEvidence("report whether Wi-Fi is on or off", "Wi-Fi Off", screen))
    }

    @Test
    fun repeatedLabelsAreAmbiguousInsteadOfChoosingTheFirstControl() {
        val repeatedPickerValues = ScreenSnapshot(
            "com.coloros.alarmclock",
            listOf(
                el(7, "01").copy(bounds = Rect(90, 762, 330, 990)),
                el(9, "01").copy(bounds = Rect(420, 306, 660, 534)),
                el(15, "01").copy(bounds = Rect(750, 762, 990, 990)),
            ),
            1080,
            2400,
        )
        val resolution = ToolRuntime().resolveTarget(repeatedPickerValues, "01", "01")

        assertNull(resolution.element)
        assertEquals(listOf(7, 9, 15), resolution.ambiguous.map { it.index })
    }

    @Test
    fun expectedLabelDisambiguatesAnExplicitOrBareIndexAndRejectsStaleIndex() {
        val repeatedPickerValues = ScreenSnapshot(
            "com.coloros.alarmclock",
            listOf(
                el(7, "01").copy(bounds = Rect(90, 762, 330, 990)),
                el(9, "01").copy(bounds = Rect(420, 306, 660, 534)),
                el(15, "01").copy(bounds = Rect(750, 762, 990, 990)),
            ),
            1080,
            2400,
        )
        val bareIndex = ToolRuntime().resolveTarget(repeatedPickerValues, "9", "01")
        val explicitIndex = ToolRuntime().resolveTarget(repeatedPickerValues, "#9", "01")
        val staleIndex = ToolRuntime().resolveTarget(repeatedPickerValues, "#9", "02")

        assertEquals(9, bareIndex.element?.index)
        assertEquals(9, explicitIndex.element?.index)
        assertNotNull(staleIndex.mismatch.takeIf { it.isNotBlank() })
        assertNull(staleIndex.element)
    }

    @Test
    fun ocrSupplementsVisibleLabelsWithoutDuplicatingNativeAccessibilityText() {
        val native = listOf(el(1, "Brightness"), el(2, "Display & brightness"))
        val ocr = ScreenOcrFallback.toElements(
            listOf(
                ScreenOcrFallback.OcrLine("Auto brightness", 80, 500, 320, 550),
                ScreenOcrFallback.OcrLine("Brightness", 80, 300, 250, 340),
            ),
            startIndex = 2,
        )
        val supplemental = ScreenOcrFallback.supplement(native, ocr)
        assertEquals(listOf("Auto brightness"), supplemental.map { it.label })
        assertFalse(supplemental.single().clickable)
    }

    @Test
    fun findByLabelResolvesCalculatorSymbolsToSpokenLabels() {
        val runtime = ToolRuntime()
        val calc = listOf(
            el(1, "Clear"),
            el(2, "Add"),
            el(3, "Subtract"),
            el(4, "Multiply"),
            el(5, "Divide"),
            el(6, "Equals"),
        )
        assertEquals(2, runtime.findByLabel(calc, "+")?.index)
        assertEquals(3, runtime.findByLabel(calc, "−")?.index)
        assertEquals(4, runtime.findByLabel(calc, "×")?.index)
        assertEquals(5, runtime.findByLabel(calc, "÷")?.index)
        assertEquals(6, runtime.findByLabel(calc, "=")?.index)
        val symbolButtons = listOf(el(1, "+"), el(2, "="))
        assertEquals(1, runtime.findByLabel(symbolButtons, "Add")?.index)
        assertEquals(2, runtime.findByLabel(symbolButtons, "Equals")?.index)
    }

    @Test
    fun findByLabelPrefersClickableControlAndWaitIgnoresTypedInput() {
        val runtime = ToolRuntime()
        val screen = listOf(
            el(1, "Search", editable = true, clickable = false),
            el(2, "Search", editable = false, clickable = true),
        )
        assertEquals(2, runtime.findByLabel(screen, "Search")?.index)

        val searchResults = listOf(
            el(1, "battery", editable = true, clickable = false),
            el(2, "Battery", editable = false, clickable = true),
        )
        assertEquals(2, runtime.findByLabel(searchResults, "Battery", excludeEditable = true)?.index)
        assertNull(runtime.findByLabel(listOf(el(1, "battery", editable = true, clickable = false)), "Battery", excludeEditable = true))
    }

    @Test
    fun unknownTaskIdIsReportedInsteadOfLatestTask() {
        val status = AgentTaskBridge.status(buildJsonObject { put("task_id", "no_such_task") })
        assertEquals("false", (status["ok"] as JsonPrimitive).content)
        assertEquals("task_not_found", (status["error"] as JsonPrimitive).content)
        assertEquals("no_such_task", (status["task_id"] as JsonPrimitive).content)

        val result = AgentTaskBridge.readResult(buildJsonObject { put("task_id", "no_such_task") })
        assertEquals("false", (result["ok"] as JsonPrimitive).content)
        assertEquals("task_not_found", (result["error"] as JsonPrimitive).content)
    }
}
