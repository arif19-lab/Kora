package com.example.kora.tools

import com.example.kora.accessibility.ScreenSnapshot
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** Conservative local gate for actions whose effects cannot be undone by Kora. */
object ActionRiskPolicy {
    private val riskyWords = listOf(
        "send", "post", "share", "publish", "delete", "remove", "uninstall", "purchase", "buy", "pay", "payment",
        "order", "book", "transfer", "submit", "call", "dial", "পাঠাও", "পাঠিয়ে", "পাঠিয়ে", "মুছ", "ডিলিট",
        "পেমেন্ট", "কিনে", "অর্ডার", "বুক কর", "pathao", "muche", "kine", "order dao", "book koro",
    )

    fun approvalReason(tool: String, args: JsonObject, screen: ScreenSnapshot?): String? {
        if (tool in setOf("execute_goal", "dispatch_task")) return null
        val targetParts = buildList {
            listOf("target", "number", "label", "expected_label", "action", "name").forEach { key ->
                (args[key] as? JsonPrimitive)?.content?.let(::add)
            }
            args.strListArg("targets").forEach { target ->
                add(target)
                val index = target.removePrefix("#").toIntOrNull()
                if (index != null) screen?.elements?.firstOrNull { it.index == index }?.label?.let(::add)
            }
            val numbered = args.strArg("number").removePrefix("#").toIntOrNull()
            if (numbered != null) screen?.elements?.firstOrNull { it.index == numbered }?.label?.let(::add)
            if (tool == "tap_at") {
                val x = args.strArg("x").toFloatOrNull()?.let { it / 1000f * (screen?.width ?: 0) }
                val y = args.strArg("y").toFloatOrNull()?.let { it / 1000f * (screen?.height ?: 0) }
                if (x != null && y != null) screen?.elements?.firstOrNull { it.bounds.contains(x.toInt(), y.toInt()) }?.label?.let(::add)
            }
        }
        val targetText = targetParts.joinToString(" ")
        val loweredTarget = "$tool $targetText".lowercase()
        if (riskyWords.any { it in loweredTarget }) return "${tool.replace('_', ' ')}: ${targetText.ifBlank { tool }.take(34)}"

        val page = screen?.formatCompact()?.lowercase().orEmpty()
        val submitsText = args.boolArg("submit") || (tool == "press_type_submit" && args.boolArg("submit", true))
        if (submitsText && listOf("chat", "message", "recipient", "send").any { it in page } &&
            listOf("send", "post", "share", "submit").any { it in page }
        ) return "Send the entered text"

        if (tool.startsWith("mcp__") && riskyWords.any { it in tool.lowercase() }) {
            return "Run ${tool.substringAfterLast("__").take(28)}"
        }
        return null
    }
}
