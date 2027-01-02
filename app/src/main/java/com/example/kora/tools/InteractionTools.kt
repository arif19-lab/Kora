package com.example.kora.tools

import android.app.Notification
import android.app.RemoteInput
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.service.notification.StatusBarNotification
import android.view.accessibility.AccessibilityNodeInfo
import com.example.kora.accessibility.KoraAccessibilityService
import com.example.kora.core.AppAccessStore
import com.example.kora.core.ShizukuHelper
import com.example.kora.notifications.KoraNoticeListener
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * Human-equivalent clipboard, keyboard editing keys, and live notification actions.
 * Kept modular so both Kora's voice agent and external MCP clients share the exact same tools.
 */
object InteractionTools {
    val specs: List<ToolSpec> = listOf(
        ToolSpec(
            name = "clipboard",
            description = "Read, set, or clear the Android clipboard (get, set, clear). On Android 10+, background reads may be empty when Kora is not focused.",
            params = listOf(
                ParamSpec("action", "STRING", "Clipboard operation.", required = true, enumValues = listOf("get", "set", "clear")),
                ParamSpec("text", "STRING", "Text to copy into the clipboard when action='set'.", required = false),
            ),
        ),
        ToolSpec(
            name = "press_key",
            description = "Send a keyboard navigation/editing action to the active screen: enter, backspace, delete, tab, escape, select_all, copy, cut, paste, or hide_keyboard. Blocks copy/cut/paste on password fields.",
            params = listOf(
                ParamSpec(
                    "key",
                    "STRING",
                    "Key or editing action.",
                    required = true,
                    enumValues = listOf("enter", "backspace", "delete", "tab", "escape", "select_all", "copy", "cut", "paste", "hide_keyboard"),
                ),
            ),
        ),
        ToolSpec(
            name = "notification_action",
            description = "Interact with an active notification matched by app/title/text: list_actions, open, dismiss, tap_action, or reply (RemoteInput quick reply). Reply sends a message and requires user approval.",
            params = listOf(
                ParamSpec(
                    "action",
                    "STRING",
                    "Action to perform on the matched notification.",
                    required = true,
                    enumValues = listOf("list_actions", "open", "dismiss", "tap_action", "reply"),
                ),
                ParamSpec("query", "STRING", "Substring to match package name, title, or message text.", required = true),
                ParamSpec("label", "STRING", "Action button label for tap_action (or optional hint for reply).", required = false),
                ParamSpec("text", "STRING", "Reply message text when action='reply'.", required = false),
            ),
        ),
    )

    suspend fun clipboard(context: Context, args: JsonObject): JsonObject {
        val action = args.strArg("action").lowercase()
        val cm = context.getSystemService(ClipboardManager::class.java)
            ?: return buildJsonObject {
                put("ok", false)
                put("error", "clipboard_service_unavailable")
            }
        return withContext(Dispatchers.Main.immediate) {
            when (action) {
                "get" -> {
                    val text = runCatching {
                        cm.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(context)?.toString()
                    }.getOrNull()
                    buildJsonObject {
                        put("ok", true)
                        put("action", "get")
                        put("has_text", !text.isNullOrEmpty())
                        put("text", text.orEmpty())
                        if (text.isNullOrEmpty() && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                            put("note", "Clipboard is empty or restricted by Android background clipboard policy.")
                        }
                    }
                }
                "set" -> {
                    val text = args.strArg("text")
                    if (text.isEmpty()) {
                        buildJsonObject {
                            put("ok", false)
                            put("error", "Missing text for action='set'")
                        }
                    } else {
                        cm.setPrimaryClip(ClipData.newPlainText("kora", text))
                        buildJsonObject {
                            put("ok", true)
                            put("action", "set")
                            put("length", text.length)
                        }
                    }
                }
                "clear" -> {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                        cm.clearPrimaryClip()
                    } else {
                        cm.setPrimaryClip(ClipData.newPlainText("", ""))
                    }
                    buildJsonObject {
                        put("ok", true)
                        put("action", "clear")
                    }
                }
                else -> buildJsonObject {
                    put("ok", false)
                    put("error", "Unsupported clipboard action: $action")
                }
            }
        }
    }

    suspend fun pressKey(service: KoraAccessibilityService?, args: JsonObject): JsonObject {
        val key = args.strArg("key").lowercase()
        val isPassword = service?.isFocusedFieldPassword() == true
        if (isPassword && key in setOf("copy", "cut", "paste")) {
            return buildJsonObject {
                put("ok", false)
                put("error", "secure_field_blocked")
                put("note", "Refusing $key on a password/secure field.")
            }
        }

        val (handled, method) = when (key) {
            "select_all" -> {
                val ok = service?.performFocusedEditAction(key) == true
                if (ok) true to "accessibility" else ShizukuHelper.runCommand("input keycombination 113 29").isSuccess to "shizuku"
            }
            "copy" -> {
                val ok = service?.performFocusedEditAction(key) == true
                if (ok) true to "accessibility" else ShizukuHelper.runCommand("input keyevent 278").isSuccess to "shizuku"
            }
            "cut" -> {
                val ok = service?.performFocusedEditAction(key) == true
                if (ok) true to "accessibility" else ShizukuHelper.runCommand("input keyevent 277").isSuccess to "shizuku"
            }
            "paste" -> {
                val ok = service?.performFocusedEditAction(key) == true
                if (ok) true to "accessibility" else ShizukuHelper.runCommand("input keyevent 279").isSuccess to "shizuku"
            }
            "enter" -> {
                val ok = service?.submitFocused() == true
                ok to if (ok) "accessibility_or_shizuku" else "none"
            }
            "hide_keyboard" -> {
                val ok = service?.hideSoftKeyboard() == true
                if (ok) true to "accessibility" else ShizukuHelper.runCommand("input keyevent 111").isSuccess to "shizuku"
            }
            "backspace" -> ShizukuHelper.runCommand("input keyevent 67").isSuccess to "shizuku"
            "delete" -> ShizukuHelper.runCommand("input keyevent 112").isSuccess to "shizuku"
            "tab" -> ShizukuHelper.runCommand("input keyevent 61").isSuccess to "shizuku"
            "escape" -> ShizukuHelper.runCommand("input keyevent 111").isSuccess to "shizuku"
            else -> return buildJsonObject {
                put("ok", false)
                put("error", "Unsupported key: $key")
            }
        }
        return buildJsonObject {
            put("ok", handled)
            put("key", key)
            put("method", method)
            if (!handled) {
                put("error", "key_dispatch_failed")
                put("recovery_hint", "Focus an editable field or ensure Shizuku/Accessibility is active.")
            }
        }
    }

    fun notificationAction(context: Context, args: JsonObject): JsonObject {
        val action = args.strArg("action").lowercase()
        val query = args.strArg("query").trim()
        val label = args.strArg("label").trim()
        val replyText = args.strArg("text")
        if (query.isEmpty()) {
            return buildJsonObject {
                put("ok", false)
                put("error", "Missing query to match a notification.")
            }
        }
        val listener = KoraNoticeListener.current
            ?: return buildJsonObject {
                put("ok", false)
                put("error", "notification_listener_offline")
                put("recovery_hint", "Enable Notification Access for Kora in Android Settings.")
            }
        val active = KoraNoticeListener.activeOrNull().orEmpty()
        val match = findNotification(context, active, query)
            ?: return buildJsonObject {
                put("ok", false)
                put("error", "notification_not_found")
                put("query", query)
            }
        val n = match.notification
        val actions = n.actions.orEmpty()
        val pkg = match.packageName.orEmpty()
        val title = n.extras?.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty()

        return when (action) {
            "list_actions" -> buildJsonObject {
                put("ok", true)
                put("app", pkg)
                put("title", title)
                put("has_content_intent", n.contentIntent != null)
                put("actions", buildJsonArray {
                    actions.forEach { a ->
                        add(buildJsonObject {
                            put("label", a.title?.toString().orEmpty())
                            put("has_reply_input", !a.remoteInputs.isNullOrEmpty())
                        })
                    }
                })
            }
            "dismiss" -> {
                val ok = runCatching { listener.cancelNotification(match.key); true }.getOrDefault(false)
                buildJsonObject {
                    put("ok", ok)
                    put("action", "dismiss")
                    put("app", pkg)
                    put("title", title)
                }
            }
            "open" -> {
                val pi = n.contentIntent ?: return buildJsonObject {
                    put("ok", false)
                    put("error", "no_content_intent")
                }
                val sent = runCatching { pi.send(); true }.getOrDefault(false)
                buildJsonObject {
                    put("ok", sent)
                    put("action", "open")
                    put("app", pkg)
                    put("title", title)
                }
            }
            "tap_action" -> {
                if (label.isEmpty()) {
                    return buildJsonObject {
                        put("ok", false)
                        put("error", "Missing label for tap_action.")
                    }
                }
                val target = actions.firstOrNull {
                    it.title?.toString()?.contains(label, ignoreCase = true) == true
                } ?: return buildJsonObject {
                    put("ok", false)
                    put("error", "action_button_not_found")
                    put("label", label)
                }
                val sent = runCatching { target.actionIntent?.send(); target.actionIntent != null }.getOrDefault(false)
                buildJsonObject {
                    put("ok", sent)
                    put("action", "tap_action")
                    put("app", pkg)
                    put("label", target.title?.toString().orEmpty())
                }
            }
            "reply" -> {
                if (replyText.isBlank()) {
                    return buildJsonObject {
                        put("ok", false)
                        put("error", "Missing reply text.")
                    }
                }
                val replyAction = actions.firstOrNull { a ->
                    !a.remoteInputs.isNullOrEmpty() &&
                        (label.isEmpty() || a.title?.toString()?.contains(label, ignoreCase = true) == true)
                } ?: return buildJsonObject {
                    put("ok", false)
                    put("error", "reply_action_not_available")
                    put("app", pkg)
                }
                val remoteInputs = replyAction.remoteInputs.orEmpty()
                val intent = Intent()
                val bundle = Bundle()
                remoteInputs.forEach { ri -> bundle.putCharSequence(ri.resultKey, replyText) }
                RemoteInput.addResultsToIntent(remoteInputs, intent, bundle)
                val sent = runCatching {
                    replyAction.actionIntent.send(context, 0, intent)
                    true
                }.getOrDefault(false)
                buildJsonObject {
                    put("ok", sent)
                    put("action", "reply")
                    put("app", pkg)
                    put("title", title)
                    put("replied", sent)
                    put("postcondition_verified", false)
                }
            }
            else -> buildJsonObject {
                put("ok", false)
                put("error", "Unsupported notification action: $action")
            }
        }
    }

    private fun findNotification(
        context: Context,
        active: Array<out StatusBarNotification>,
        query: String,
    ): StatusBarNotification? {
        val q = query.lowercase()
        return active.firstOrNull { sbn ->
            val pkg = sbn.packageName.orEmpty()
            if (pkg == context.packageName || !AppAccessStore.isAllowed(pkg)) return@firstOrNull false
            val extras = sbn.notification.extras
            val title = extras?.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty()
            val text = extras?.getCharSequence(Notification.EXTRA_TEXT)?.toString().orEmpty()
            pkg.lowercase().contains(q) || title.lowercase().contains(q) || text.lowercase().contains(q)
        }
    }
}
