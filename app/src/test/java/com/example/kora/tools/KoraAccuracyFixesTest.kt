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
        val sentence = ScreenSnapshot("com.coloros.calculator", listOf(el(5, "7+8"), el(6, "15")), 1080, 2400)
        assertTrue(TaskExecutor.hasVisibleEvidence("compute 7 + 8 and verify 15", "The visible result is 15", sentence))
        assertTrue(
            TaskExecutor.hasVisibleEvidence(
                "On the current Calculator screen, compute 7 + 8 and verify the visible result 15.",
                "15",
                sentence,
            ),
        )
        val multiRow = ScreenSnapshot(
            "com.example.clock",
            listOf(
                el(5, "2:34 · AM · Ring once").copy(bounds = Rect(48, 513, 1032, 793)),
                el(8, "3:22 · AM · Ring once").copy(bounds = Rect(48, 829, 1032, 1109)),
            ),
            1080,
            2400,
        )
        assertTrue(
            TaskExecutor.hasVisibleEvidence(
                "create two alarms: 3:22 AM and 2:34 AM",
                "2:34 AM and 3:22 AM",
                multiRow,
            ),
        )
        assertFalse(
            TaskExecutor.hasVisibleEvidence(
                "create two alarms: 3:22 AM and 2:34 AM",
                "2:34 AM and 9:99 AM",
                multiRow,
            ),
        )
    }

    @Test
    fun deletionIsVerifiedByEmptyStateOrMissingTargetWithoutLanguageWordLists() {
        val emptyAlarms = ScreenSnapshot(
            "com.coloros.alarmclock",
            listOf(el(2, "No alarms").copy(bounds = Rect(430, 1594, 650, 1659))),
            1080,
            2400,
        )
        val otherAlarm = ScreenSnapshot(
            "com.coloros.alarmclock",
            listOf(
                el(2, "Alarm").copy(bounds = Rect(0, 110, 1080, 395)),
                el(5, "7:12 · PM · Ring once").copy(bounds = Rect(48, 513, 1032, 793)),
            ),
            1080,
            2400,
        )
        val deletedAlarmStillVisible = ScreenSnapshot(
            "com.coloros.alarmclock",
            listOf(
                el(2, "Alarm").copy(bounds = Rect(0, 110, 1080, 395)),
                el(5, "4:44 · AM · Ring once").copy(bounds = Rect(48, 513, 1032, 793)),
            ),
            1080,
            2400,
        )
        val mixedLanguageGoal = "Clock এ 4:44 AM alarmটা delete করে দাও"

        assertTrue(TaskExecutor.hasDeletionEvidence(mixedLanguageGoal, emptyAlarms, true))
        assertTrue(TaskExecutor.hasVisibleEvidence(mixedLanguageGoal, "No alarms", emptyAlarms))
        assertTrue(TaskExecutor.hasDeletionEvidence("delete the 4:44 alarm", otherAlarm, true))
        assertFalse(TaskExecutor.hasDeletionEvidence("delete the 4:44 alarm", deletedAlarmStillVisible, true))
        assertFalse(TaskExecutor.hasDeletionEvidence("create a 4:44 alarm", emptyAlarms, false))
    }

    @Test
    fun appPackageCanProveRequestedAppIsOpen() {
        val screen = ScreenSnapshot("com.coloros.calculator", listOf(el(1, "Equals")), 1080, 2400)
        assertTrue(TaskExecutor.hasVisibleEvidence("Open Calculator app", "Calculator", screen))
        assertFalse(TaskExecutor.hasVisibleEvidence("Open Calculator app", "Settings", screen))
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
    fun ocrTextAlreadyCoveredByNativeTextIsNotDuplicated() {
        val native = listOf(el(5, "144+12").copy(role = "button", bounds = Rect(10, 10, 110, 30)))
        val ocr = ScreenOcrFallback.toElements(
            listOf(ScreenOcrFallback.OcrLine("144+12", 10, 10, 110, 30)),
            startIndex = 5,
        )
        assertTrue(ScreenOcrFallback.supplement(native, ocr).isEmpty())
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
    fun waitMatchingDoesNotAcceptSubstringOfUnrelatedRow() {
        val runtime = ToolRuntime()
        val rows = listOf(
            el(1, "System & update · Storage · Developer Options", clickable = true),
            el(2, "Storage · About device > Storage", clickable = true),
        )
        assertNull(runtime.findByLabel(rows.take(1), "Storage", excludeEditable = true, allowSubstring = false))
        assertEquals(2, runtime.findByLabel(rows, "Storage", excludeEditable = true, allowSubstring = false)?.index)
    }

    @Test
    fun noEffectPressDoesNotCountAsExecutorProgress() {
        val noChange = kotlinx.serialization.json.buildJsonObject {
            put("ok", true)
            put("screen_changed", false)
        }
        assertFalse(TaskExecutor.actionMadeProgress("press", noChange, false))
        val changed = kotlinx.serialization.json.buildJsonObject {
            put("ok", true)
            put("screen_changed", true)
        }
        assertTrue(TaskExecutor.actionMadeProgress("press", changed, false))
        assertTrue(TaskExecutor.actionMadeProgress("device_status", noChange, false))
    }

    @Test
    fun indexTargetsInSequenceRequireExpectedLabels() {
        assertEquals(listOf("#9"), ScreenTools.missingExpectedLabels(listOf("Clear", "#9"), listOf("Clear")))
        assertTrue(ScreenTools.missingExpectedLabels(listOf("Clear", "9"), listOf("Clear")).isEmpty())
        assertTrue(ScreenTools.missingExpectedLabels(listOf("Clear", "#9"), listOf("Clear", "2")).isEmpty())
        assertTrue(ScreenTools.missingExpectedLabels(listOf("Clear", "2"), emptyList()).isEmpty())
    }

    @Test
    fun pickerExpectedLabelsIgnoreAccessibilityUsageHintAndUnitSuffix() {
        val picker = ScreenSnapshot(
            "com.example.clock",
            listOf(el(7, "11hourYou are now using a picker. Swipe up or down to choose a value.").copy(role = "picker", scrollable = true)),
            1080,
            2400,
        )
        val resolved = ToolRuntime().resolveTarget(
            picker,
            "#7",
            "11hourYou are now using a picker. Swipe up or down to choose a value.",
        )
        assertEquals("11hourYou are now using a picker. Swipe up or down to choose a value.", resolved.element?.label)
        val stale = ToolRuntime().resolveTarget(
            picker.copy(elements = picker.elements.map { it.copy(index = 8) }),
            "#7",
            "11hourYou are now using a picker. Swipe up or down to choose a value.",
        )
        assertEquals(8, stale.element?.index)
        val changedValue = ToolRuntime().resolveTarget(
            picker.copy(elements = listOf(el(8, "12hourYou are now using a picker. Swipe up or down to choose a value.").copy(role = "picker", scrollable = true))),
            "#7",
            "11hourYou are now using a picker. Swipe up or down to choose a value.",
        )
        assertNull(changedValue.element)
    }

    @Test
    fun completedPressSequenceRequiresExplicitCompletionSignal() {
        val response = buildJsonObject {
            put("ok", true)
            put("screen_changed", true)
            put("sequence_complete", false)
        }
        assertFalse(TaskExecutor.actionMadeProgress("press_sequence", response, true))
        val complete = buildJsonObject {
            put("ok", true)
            put("screen_changed", true)
            put("sequence_complete", true)
        }
        assertTrue(TaskExecutor.actionMadeProgress("press_sequence", complete, true))
    }

    @Test
    fun matchesScrollUntilChecksNumericAndTextWheelLabels() {
        assertTrue(ScreenTools.matchesScrollUntil("03minuteYou are now using a picker. Swipe up or down to choose a value.", "3"))
        assertTrue(ScreenTools.matchesScrollUntil("22minuteYou are now using a picker.", "22"))
        assertFalse(ScreenTools.matchesScrollUntil("13minuteYou are now using a picker.", "3"))
        assertFalse(ScreenTools.matchesScrollUntil("30minuteYou are now using a picker.", "3"))
        assertTrue(ScreenTools.matchesScrollUntil("PMYou are now using a picker.", "PM"))
        assertFalse(ScreenTools.matchesScrollUntil("AMYou are now using a picker.", "PM"))
        assertTrue(ScreenTools.matchesScrollUntil("March", "march"))
    }

    @Test
    fun plannerPromptIncludesExecutedActionsAndGenericBatchRule() {
        val source = java.io.File("src/main/java/com/example/kora/accessibility/Decision2Client.kt").readText()
        assertTrue(source.contains("Completed actions: ${'$'}{completedSteps.takeLast(20).joinToString"))
        assertTrue(source.contains("do not split dependent taps into separate press calls"))
        assertTrue(source.contains("calculate the distance and direction from the visible current value"))
        assertTrue(source.contains("\"steps\":8"))
        assertTrue(source.contains("\"hold\":true"))
        assertTrue(source.contains("\\\"user_authorized\\\":true"))
        assertTrue(ScreenTools.specs.first { it.name == "scroll" }.params.any { it.name == "steps" })
        assertFalse(source.contains("com.coloros.calculator"))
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
