package com.example.kora.tools

import com.example.kora.accessibility.ScreenSnapshot
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** Conservative local gate for actions whose effects cannot be undone by Kora. */
object ActionRiskPolicy {
    private object UriRisk {
        fun isSensitive(uri: String): Boolean {
            val lower = uri.lowercase()
            val scheme = lower.substringBefore(':')
            return scheme in setOf("tel", "sms", "smsto", "mailto") ||
                Regex("(^|[^a-z])(checkout|payment|pay|purchase|buy|order|transfer|send)([^a-z]|$)").containsMatchIn(lower)
        }
    }

    private val riskyWords = listOf(
        "send", "post", "share", "publish", "delete", "remove", "uninstall", "purchase", "buy", "pay", "payment",
        "order", "book", "transfer", "submit", "call", "dial",
    )
    private val deletionWords = setOf("delete", "remove", "uninstall")
    private val riskyShellCommands = Regex(
        "\\b(uninstall|clear|disable-user|reset|erase|wipe|reboot|shutdown|locksettings|recovery|rm|mv|su)\\b",
        RegexOption.IGNORE_CASE,
    )
    // Personal/financial/device-level effects still need an independent confirmation even when requested.
    private val highRiskContext = Regex(
        "(payment|purchase|checkout|bank|card|wallet|" +
            "message|chat|email|sms|mms|recipient|conversation|post|share|send|" +
            "contact|photo|image|video|file|document|download|account|password|credential|" +
            "uninstall|install|factory|reset|format|wipe|erase|root|accessibility|device admin)",
        RegexOption.IGNORE_CASE,
    )

    fun approvalReason(
        tool: String,
        args: JsonObject,
        screen: ScreenSnapshot?,
        userAuthorizedOrdinaryDeletion: Boolean = false,
    ): String? {
        val reason = baseApprovalReason(tool, args, screen) ?: return null
        val targetText = targetText(tool, args, screen)
        val actionText = "$tool $targetText"
        val ordinaryDeletion = deletionWords.any { it in actionText.lowercase() }
        val highRisk = highRiskContext.containsMatchIn(actionText) ||
            highRiskContext.containsMatchIn(screenContext(screen))

        return if (userAuthorizedOrdinaryDeletion && ordinaryDeletion && !highRisk) null else reason
    }

    private fun baseApprovalReason(tool: String, args: JsonObject, screen: ScreenSnapshot?): String? {
        if (tool in setOf("execute_goal", "dispatch_task", "resume_task")) return null
        if (tool == "notification_action") {
            val act = args.strArg("action").lowercase()
            return when (act) {
                "reply" -> "Send notification reply: ${args.strArg("text").take(34)}"
                "tap_action" -> {
                    val lbl = args.strArg("label")
                    if (riskyWords.any { it in lbl.lowercase() }) "Notification action: ${lbl.take(34)}" else null
                }
                else -> null
            }
        }
        val targetText = targetText(tool, args, screen)
        if (tool == "shizuku_shell" && args.boolArg("confirmed")) {
            val command = args.strArg("command")
            return if (riskyShellCommands.containsMatchIn(command)) {
                "Run confirmed shell command: ${command.take(34)}"
            } else null
        }
        // press_type_submit is just tap+type+Enter; don't treat the tool's own name as a "submit" action.
        val riskTool = if (tool == "press_type_submit") "press_type" else tool
        val actionTarget = when (tool) {
            "press", "press_sequence", "tap_at", "tap_visual" -> targetText
            "type_text", "press_type_submit" -> listOf(args.strArg("target"), args.strArg("expected_label")).joinToString(" ")
            else -> targetText
        }
        val loweredTarget = "$riskTool $actionTarget".lowercase()
        if (riskyWords.any { it in loweredTarget }) return "${tool.replace('_', ' ')}: ${targetText.ifBlank { tool }.take(34)}"
        if (tool == "open_deep_link" && UriRisk.isSensitive(targetText)) return "Review deep link: ${targetText.take(34)}"

        val page = screen?.formatCompact()?.lowercase().orEmpty()
        val submitsText = args.boolArg("submit") || (tool == "press_type_submit" && args.boolArg("submit", true))
        val messagingPage = listOf("chat", "message", "recipient", "conversation", "sms").any { it in page }
        if (messagingPage && submitsText) return "Review message before sending"

        if (tool.startsWith("mcp__") && riskyWords.any { it in tool.lowercase() }) {
            return "Run ${tool.substringAfterLast("__").take(28)}"
        }
        return null
    }

    private fun targetText(tool: String, args: JsonObject, screen: ScreenSnapshot?): String {
        val targetParts = buildList {
            listOf("target", "number", "label", "expected_label", "action", "name", "uri", "url").forEach { key ->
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
        return targetParts.joinToString(" ")
    }

    private fun screenContext(screen: ScreenSnapshot?): String = buildString {
        append(screen?.packageName.orEmpty())
        append(' ')
        screen?.elements?.joinToString(" ") { it.label }?.let(::append)
    }
}
