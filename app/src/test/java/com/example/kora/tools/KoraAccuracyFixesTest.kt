package com.example.kora.tools

import android.graphics.Rect
import com.example.kora.accessibility.ScreenElement
import com.example.kora.core.ExecutorProviderSettings
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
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
        val tapAtProps = ((functions["tap_at"]!!["parameters"] as JsonObject)["properties"] as JsonObject)
        assertTrue(((tapAtProps["x"] as JsonObject)["description"] as JsonPrimitive).content.contains("0..1000"))
        val appDetailsRequired = ((functions["app_details"]!!["parameters"] as JsonObject)["required"] as JsonArray)
            .map { (it as JsonPrimitive).content }
        assertEquals(listOf("app"), appDetailsRequired)
        val unlockProps = ((functions["unlock_device"]!!["parameters"] as JsonObject)["properties"] as JsonObject)
        assertEquals("boolean", ((unlockProps["auto_relock"] as JsonObject)["type"] as JsonPrimitive).content)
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
