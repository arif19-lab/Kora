package com.example.kora.tools

import android.content.Context
import com.example.kora.accessibility.KoraAccessibilityService
import com.example.kora.core.ShizukuHelper
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * OS-level device superpowers via Shizuku (shell UID 2000).
 * Runs directly without touching UI screens, animations, or Accessibility rate limits.
 */
object ShizukuSystemTools {
    val specs: List<ToolSpec> = listOf(
        ToolSpec(
            name = "device_control",
            description = "Instant OS-level phone control via Shizuku (no UI scrolling needed): toggle wifi, mobile_data, bluetooth, airplane, dark_mode, auto_rotate, battery_saver, location; set brightness or volume (0-100); control media playback; jump directly to any system Settings page; or close all recent apps.",
            params = listOf(
                ParamSpec(
                    "action",
                    "STRING",
                    "Control action to perform.",
                    required = true,
                    enumValues = listOf(
                        "wifi",
                        "mobile_data",
                        "bluetooth",
                        "airplane",
                        "dark_mode",
                        "auto_rotate",
                        "battery_saver",
                        "location",
                        "dnd",
                        "data_saver",
                        "auto_brightness",
                        "night_light",
                        "haptic",
                        "screen_timeout",
                        "brightness",
                        "volume",
                        "ringer_mode",
                        "flashlight",
                        "media",
                        "expand_notifications",
                        "expand_settings",
                        "collapse_shade",
                        "open_settings",
                        "clear_notifications",
                        "close_all_apps",
                    ),
                ),
                ParamSpec(
                    "value",
                    "STRING",
                    "Toggles: 'on'/'off'. brightness/volume: '0'-'100'. screen_timeout: seconds (e.g. '30', '60', '300'). dnd: 'on'/'off'/'priority'/'alarms'/'none'. ringer_mode: 'normal'/'vibrate'/'silent'. media: 'play'/'pause'/'play-pause'/'next'/'previous'/'stop'. open_settings: 'wifi', 'bluetooth', 'display', 'sound', 'battery', 'apps', 'storage', 'location', 'accessibility', 'developer', 'notifications', 'hotspot', 'network', 'security', 'vpn', 'data_usage', 'nfc', 'cast', 'airplane', 'dnd', 'dark_theme', 'night_light', 'privacy', 'date', 'keyboard', 'language', 'home', 'battery_optimization', 'usage_access', 'overlay', 'all_files'.",
                    required = false,
                ),
                ParamSpec(
                    "stream",
                    "STRING",
                    "Optional audio stream for volume: 'media', 'ring', 'alarm', or 'call'.",
                    required = false,
                ),
                ParamSpec(
                    "except",
                    "STRING",
                    "Optional comma-separated app/package names to keep open when action='close_all_apps'.",
                    required = false,
                ),
            ),
        ),
        ToolSpec(
            name = "read_notifications",
            description = "Read current phone notifications (messages, alerts, OTPs) directly via Shizuku without opening any app.",
            params = listOf(
                ParamSpec("query", "STRING", "Optional app package or text filter.", required = false),
                ParamSpec("include_ongoing", "BOOLEAN", "Include ongoing/service notifications (default false).", required = false),
                ParamSpec("limit", "INTEGER", "Maximum notifications to return (default 15).", required = false),
            ),
        ),
        ToolSpec(
            name = "device_status",
            description = "Complete instant phone snapshot via Shizuku (NO UI needed): battery, charging, Wi-Fi, data, Bluetooth, dark mode, rotate, location, ringer mode, brightness, free/total storage, free/total RAM, Wi-Fi IP, top activity, and ALL running/recent apps.",
            params = emptyList(),
        ),
        ToolSpec(
            name = "app_details",
            description = "Inspect full background details of an allowed app via Shizuku WITHOUT opening it: package name, version, running PID/status, install/update time, foreground state, and all active notifications/messages. Refuses apps disabled in Settings > App Access.",
            params = listOf(
                ParamSpec("app", "STRING", "App name or package name to inspect.", required = true),
            ),
        ),
        ToolSpec(
            name = "shizuku_shell",
            description = "Run any Android shell command via Shizuku. Safe/read-only commands (dumpsys, settings, svc, cmd, pm list, am, input, getprop, content, wm, uptime, df, date, ip, ifconfig, free, cat /proc|/sys, plus safe read-only pipes like | grep/head/tail/awk) run immediately. Any risky or non-standard command returns needs_confirmation=true — ask the user by voice for permission, then re-call with confirmed=true if they approve.",
            params = listOf(
                ParamSpec("command", "STRING", "Android shell command to execute.", required = true),
                ParamSpec("confirmed", "BOOLEAN", "Set true ONLY after the user explicitly approves a risky command by voice.", required = false),
            ),
        ),
    )

    private val settingsActions = mapOf(
        "wifi" to "android.settings.WIFI_SETTINGS",
        "bluetooth" to "android.settings.BLUETOOTH_SETTINGS",
        "display" to "android.settings.DISPLAY_SETTINGS",
        "sound" to "android.settings.SOUND_SETTINGS",
        "battery" to "android.intent.action.POWER_USAGE_SUMMARY",
        "apps" to "android.settings.APPLICATION_SETTINGS",
        "storage" to "android.settings.INTERNAL_STORAGE_SETTINGS",
        "location" to "android.settings.LOCATION_SOURCE_SETTINGS",
        "accessibility" to "android.settings.ACCESSIBILITY_SETTINGS",
        "developer" to "android.settings.APPLICATION_DEVELOPMENT_SETTINGS",
        "notifications" to "android.settings.ALL_APPS_NOTIFICATION_SETTINGS",
        "hotspot" to "android.settings.TETHER_SETTINGS",
        "network" to "android.settings.WIRELESS_SETTINGS",
        "security" to "android.settings.SECURITY_SETTINGS",
        "vpn" to "android.settings.VPN_SETTINGS",
        "data_usage" to "android.settings.DATA_USAGE_SETTINGS",
        "nfc" to "android.settings.NFC_SETTINGS",
        "cast" to "android.settings.CAST_SETTINGS",
        "airplane" to "android.settings.AIRPLANE_MODE_SETTINGS",
        "dnd" to "android.settings.ZEN_MODE_SETTINGS",
        "dark_theme" to "android.settings.DARK_THEME_SETTINGS",
        "night_light" to "android.settings.NIGHT_DISPLAY_SETTINGS",
        "privacy" to "android.settings.PRIVACY_SETTINGS",
        "date" to "android.settings.DATE_SETTINGS",
        "keyboard" to "android.settings.INPUT_METHOD_SETTINGS",
        "language" to "android.settings.LOCALE_SETTINGS",
        "home" to "android.settings.HOME_SETTINGS",
        "battery_optimization" to "android.settings.IGNORE_BATTERY_OPTIMIZATION_SETTINGS",
        "usage_access" to "android.settings.USAGE_ACCESS_SETTINGS",
        "overlay" to "android.settings.action.MANAGE_OVERLAY_PERMISSION",
        "all_files" to "android.settings.MANAGE_ALL_FILES_ACCESS_PERMISSION",
    )

    private fun shizukuError(err: Throwable?): JsonObject = buildJsonObject {
        put("ok", false)
        put("error", err?.message ?: "Shizuku shell is not active.")
        put("recovery_hint", "Ask the user to start Shizuku in Kora Settings > Recovery or the Shizuku app.")
    }

    suspend fun deviceControl(context: Context, args: JsonObject): JsonObject {
        val action = args.strArg("action").lowercase()
        val rawVal = args.strArg("value").trim().lowercase()
        val on = rawVal in setOf("on", "true", "1", "enable", "enabled", "yes")
        val off = rawVal in setOf("off", "false", "0", "disable", "disabled", "no")

        return when (action) {
            "wifi" -> runToggle(action, rawVal, on, off, if (on) "svc wifi enable" else "svc wifi disable")
            "mobile_data" -> runToggle(action, rawVal, on, off, if (on) "svc data enable" else "svc data disable")
            "bluetooth" -> runToggle(action, rawVal, on, off, if (on) "cmd bluetooth_manager enable" else "cmd bluetooth_manager disable")
            "airplane" -> {
                if (!on && !off) return invalid("Pass value='on' or 'off'.")
                val flag = if (on) "1" else "0"
                val cmd = "settings put global airplane_mode_on $flag; cmd connectivity airplane-mode ${if (on) "enable" else "disable"}"
                runCmd(action, rawVal, cmd)
            }
            "dark_mode" -> runToggle(action, rawVal, on, off, if (on) "cmd uimode night yes" else "cmd uimode night no")
            "auto_rotate" -> runToggle(action, rawVal, on, off, "settings put system accelerometer_rotation ${if (on) "1" else "0"}")
            "battery_saver" -> runToggle(action, rawVal, on, off, "cmd power set-mode ${if (on) "1" else "0"}")
            "location" -> runToggle(action, rawVal, on, off, "cmd location set-location-enabled ${if (on) "true" else "false"}")
            "data_saver" -> runToggle(action, rawVal, on, off, "cmd netpolicy set restrict-background ${if (on) "true" else "false"}")
            "auto_brightness" -> runToggle(action, rawVal, on, off, "settings put system screen_brightness_mode ${if (on) "1" else "0"}")
            "night_light" -> runToggle(action, rawVal, on, off, "settings put secure night_display_activated ${if (on) "1" else "0"}")
            "haptic" -> runToggle(action, rawVal, on, off, "settings put system haptic_feedback_enabled ${if (on) "1" else "0"}")
            "screen_timeout" -> {
                val sec = rawVal.toIntOrNull()?.takeIf { it in 15..1800 }
                    ?: return invalid("Pass value in seconds (15..1800) for screen_timeout.")
                runCmd(action, "${sec}s", "settings put system screen_off_timeout ${sec * 1000}")
            }
            "dnd" -> {
                val mode = when (rawVal) {
                    "on", "true", "1", "priority" -> "priority"
                    "alarms", "alarm" -> "alarms"
                    "none", "total", "silence" -> "none"
                    "off", "false", "0", "all" -> "off"
                    else -> return invalid("Pass value='on', 'off', 'priority', 'alarms', or 'none' for dnd.")
                }
                runCmd(action, mode, "cmd notification set_dnd $mode")
            }
            "expand_notifications" -> runCmd(action, "open", "cmd statusbar expand-notifications")
            "expand_settings", "quick_settings" -> runCmd(action, "open", "cmd statusbar expand-settings")
            "collapse_shade" -> runCmd(action, "close", "cmd statusbar collapse")
            "lock" -> {
                val service = KoraAccessibilityService.instance
                if (service != null && android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.P) {
                    service.performGlobalAction(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_LOCK_SCREEN)
                } else {
                    ShizukuHelper.runCommand("input keyevent 26")
                }
                buildJsonObject {
                    put("ok", true)
                    put("action", action)
                }
            }
            "wake" -> {
                val res = com.example.kora.KoraApp.instance.deviceAccess.access.wake()
                buildJsonObject {
                    put("ok", res.status == "awake")
                    put("action", action)
                    put("status", res.status)
                }
            }
            "unlock" -> {
                val res = com.example.kora.KoraApp.instance.deviceAccess.access.unlockLocal()
                buildJsonObject {
                    put("ok", res.status == "unlocked")
                    put("action", action)
                    put("status", res.status)
                    put("performed_unlock", res.performedUnlock)
                    put("credential_configured", res.credentialConfigured)
                }
            }
            "brightness" -> {
                val pct = rawVal.toIntOrNull()?.takeIf { it in 0..100 }
                    ?: return invalid("Pass value='0'..'100' for brightness.")
                val displayDump = ShizukuHelper.runCommand("dumpsys display").getOrElse { return shizukuError(it) }
                // ColorOS/OEM panels use ranges like 0..3262 or 0..4095 rather than 0..255.
                val maxBrightness = Regex("""mCachedBrightnessInfo\.brightnessMax=([\d.]+)""")
                    .find(displayDump)?.groupValues?.get(1)?.toDoubleOrNull()
                    ?.takeIf { it >= 255.0 } ?: 255.0
                val raw = ((pct / 100.0) * maxBrightness).toInt().coerceAtLeast(0)
                val res = ShizukuHelper.runCommand("settings put system screen_brightness_mode 0; settings put system screen_brightness $raw")
                if (res.isFailure) return shizukuError(res.exceptionOrNull())
                buildJsonObject {
                    put("ok", true)
                    put("action", action)
                    put("percent", pct)
                    put("raw_value", raw)
                    put("max_brightness", maxBrightness.toInt())
                }
            }
            "volume" -> {
                val pct = rawVal.toIntOrNull()?.takeIf { it in 0..100 }
                    ?: return invalid("Pass value='0'..'100' for volume.")
                val streamName = args.strArg("stream").lowercase().ifBlank { "media" }
                val streamId = when (streamName) {
                    "call", "voice" -> android.media.AudioManager.STREAM_VOICE_CALL
                    "ring", "system" -> android.media.AudioManager.STREAM_RING
                    "alarm" -> android.media.AudioManager.STREAM_ALARM
                    else -> android.media.AudioManager.STREAM_MUSIC
                }
                val am = context.getSystemService(android.media.AudioManager::class.java)
                    ?: return invalid("AudioManager unavailable.")
                val maxVol = am.getStreamMaxVolume(streamId)
                val targetVol = ((pct / 100.0) * maxVol).toInt().coerceIn(0, maxVol)
                val setOk = runCatching {
                    am.setStreamVolume(streamId, targetVol, android.media.AudioManager.FLAG_SHOW_UI)
                }.isSuccess
                val actual = am.getStreamVolume(streamId)
                val verified = setOk && actual == targetVol
                buildJsonObject {
                    put("ok", verified)
                    put("verified", verified)
                    put("action", action)
                    put("stream", streamName)
                    put("percent", if (maxVol > 0) (actual * 100 / maxVol) else 0)
                    put("level", actual)
                    put("requested_level", targetVol)
                    put("max", maxVol)
                    if (!verified) put("note", "Android blocked volume change (e.g. DND or locked volume). Actual level is $actual/$maxVol.")
                }
            }
            "ringer_mode" -> {
                val targetMode = when (rawVal) {
                    "silent", "mute", "0" -> android.media.AudioManager.RINGER_MODE_SILENT
                    "vibrate", "vibration", "1" -> android.media.AudioManager.RINGER_MODE_VIBRATE
                    "normal", "ring", "sound", "2" -> android.media.AudioManager.RINGER_MODE_NORMAL
                    else -> return invalid("Pass value='normal', 'vibrate', or 'silent'.")
                }
                val am = context.getSystemService(android.media.AudioManager::class.java)
                    ?: return invalid("AudioManager unavailable.")
                val setOk = runCatching { am.ringerMode = targetMode }.isSuccess
                val actual = am.ringerMode
                val verified = setOk && actual == targetMode
                buildJsonObject {
                    put("ok", verified)
                    put("verified", verified)
                    put("action", action)
                    put("value", rawVal)
                    if (!verified) put("note", "Android rejected ringer mode change (check DND permission).")
                }
            }
            "flashlight" -> {
                if (!on && !off) return invalid("Pass value='on' or 'off' for flashlight.")
                val cm = context.getSystemService(android.hardware.camera2.CameraManager::class.java)
                    ?: return invalid("CameraManager unavailable.")
                val camId = runCatching {
                    cm.cameraIdList.firstOrNull { id ->
                        val chars = cm.getCameraCharacteristics(id)
                        val hasFlash = chars.get(android.hardware.camera2.CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
                        val backFacing = chars.get(android.hardware.camera2.CameraCharacteristics.LENS_FACING) ==
                            android.hardware.camera2.CameraCharacteristics.LENS_FACING_BACK
                        hasFlash && backFacing
                    } ?: cm.cameraIdList.firstOrNull { id ->
                        cm.getCameraCharacteristics(id)
                            .get(android.hardware.camera2.CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
                    }
                }.getOrNull() ?: return invalid("No flashlight available on this device.")
                val res = runCatching { cm.setTorchMode(camId, on) }
                if (res.isFailure) return invalid("Failed to toggle flashlight: ${res.exceptionOrNull()?.message}")
                buildJsonObject {
                    put("ok", true)
                    put("verified", true)
                    put("action", action)
                    put("value", if (on) "on" else "off")
                }
            }
            "clear_notifications" -> {
                val listener = com.example.kora.notifications.KoraNoticeListener.current
                    ?: return buildJsonObject {
                        put("ok", false)
                        put("error", "listener_not_connected")
                        put("note", "Notification listener is not connected yet. Open notifications shade with system_action('notifications') and press Clear all.")
                    }
                val cleared = runCatching { listener.cancelAllNotifications() }.isSuccess
                buildJsonObject {
                    put("ok", cleared)
                    put("verified", cleared)
                    put("action", action)
                    put("note", if (cleared) "Cleared all dismissible notifications." else "Failed to clear notifications.")
                }
            }
            "media" -> {
                val key = when (rawVal) {
                    "play", "pause", "play-pause", "stop", "next", "previous", "mute", "rewind", "fast-forward" -> rawVal
                    "play_pause", "toggle" -> "play-pause"
                    "prev" -> "previous"
                    else -> return invalid("Pass value='play', 'pause', 'play-pause', 'next', 'previous', or 'stop'.")
                }
                val shizukuRes = runCmd(action, key, "cmd media_session dispatch $key")
                if (shizukuRes["ok"] == kotlinx.serialization.json.JsonPrimitive(true)) return shizukuRes
                // Native fallback when Shizuku is offline.
                val keyCode = when (key) {
                    "play" -> android.view.KeyEvent.KEYCODE_MEDIA_PLAY
                    "pause" -> android.view.KeyEvent.KEYCODE_MEDIA_PAUSE
                    "play-pause" -> android.view.KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE
                    "stop" -> android.view.KeyEvent.KEYCODE_MEDIA_STOP
                    "next" -> android.view.KeyEvent.KEYCODE_MEDIA_NEXT
                    "previous" -> android.view.KeyEvent.KEYCODE_MEDIA_PREVIOUS
                    "rewind" -> android.view.KeyEvent.KEYCODE_MEDIA_REWIND
                    "fast-forward" -> android.view.KeyEvent.KEYCODE_MEDIA_FAST_FORWARD
                    else -> android.view.KeyEvent.KEYCODE_VOLUME_MUTE
                }
                val am = context.getSystemService(android.media.AudioManager::class.java)
                    ?: return shizukuRes
                val now = android.os.SystemClock.uptimeMillis()
                val ok = runCatching {
                    am.dispatchMediaKeyEvent(android.view.KeyEvent(now, now, android.view.KeyEvent.ACTION_DOWN, keyCode, 0))
                    am.dispatchMediaKeyEvent(android.view.KeyEvent(now, now, android.view.KeyEvent.ACTION_UP, keyCode, 0))
                }.isSuccess
                buildJsonObject {
                    put("ok", ok)
                    put("action", action)
                    put("value", key)
                    put("method", "native_audio_manager")
                }
            }
            "open_settings" -> {
                val intentAction = settingsActions[rawVal]
                    ?: return invalid("Unknown settings page '$rawVal'. Valid: ${settingsActions.keys.joinToString()}.")
                val nativeOk = runCatching {
                    context.startActivity(
                        android.content.Intent(intentAction).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK),
                    )
                }.isSuccess
                if (nativeOk) {
                    buildJsonObject {
                        put("ok", true)
                        put("action", action)
                        put("value", rawVal)
                        put("method", "native_intent")
                    }
                } else {
                    runCmd(action, rawVal, "am start -a $intentAction")
                }
            }
            "close_all_apps" -> closeAllApps(context.packageName, args.strArg("except"))
            else -> invalid("Unknown action '$action'.")
        }
    }

    private suspend fun runToggle(
        action: String,
        rawVal: String,
        on: Boolean,
        off: Boolean,
        cmd: String,
    ): JsonObject {
        if (!on && !off) return invalid("Pass value='on' or 'off' for $action.")
        return runCmd(action, rawVal, cmd)
    }

    private suspend fun runCmd(action: String, value: String, cmd: String): JsonObject {
        val res = ShizukuHelper.runCommand(cmd)
        if (res.isFailure) return shizukuError(res.exceptionOrNull())
        return buildJsonObject {
            put("ok", true)
            put("action", action)
            put("value", value)
            val out = res.getOrNull().orEmpty().trim()
            if (out.isNotEmpty() && out.length <= 160) put("output", out)
        }
    }

    private suspend fun closeAllApps(selfPkg: String, exceptRaw: String): JsonObject {
        val recentsOut = ShizukuHelper.runCommand("dumpsys activity recents").getOrElse { return shizukuError(it) }
        val keepTokens = exceptRaw.split(",")
            .map { it.trim().lowercase().replace(Regex("[^a-z0-9.]"), "") }
            .filter { it.isNotEmpty() }
        val taskRegex = Regex("""Task\{[^#]+#(\d+)\s+type=standard\s+(?:A=\d+:([^}\s]+)|I=([^/\s}]+)/)""")
        val removed = mutableListOf<String>()
        val skipped = mutableListOf<String>()
        val seenPkgs = mutableSetOf<String>()

        taskRegex.findAll(recentsOut).forEach { m ->
            val tid = m.groupValues[1]
            val pkg = m.groupValues[2].ifBlank { m.groupValues[3] }
            if (pkg.isBlank()) return@forEach
            val lowPkg = pkg.lowercase()
            val isProtected = pkg == selfPkg ||
                lowPkg.contains("launcher") ||
                lowPkg.contains("systemui") ||
                lowPkg.contains("shizuku")
            val isExcepted = keepTokens.any { lowPkg.contains(it) }
            if (isProtected || isExcepted) {
                skipped.add(pkg)
                return@forEach
            }
            ShizukuHelper.runCommand("am stack remove $tid")
            if (seenPkgs.add(pkg)) {
                ShizukuHelper.runCommand("am force-stop $pkg")
                removed.add(pkg)
            }
        }
        return buildJsonObject {
            put("ok", true)
            put("verified", true)
            put("method", "shizuku")
            put("closed_count", removed.size)
            put("closed_apps", buildJsonArray { removed.forEach { add(kotlinx.serialization.json.JsonPrimitive(it)) } })
            if (skipped.isNotEmpty()) {
                put("kept_open", buildJsonArray { skipped.distinct().forEach { add(kotlinx.serialization.json.JsonPrimitive(it)) } })
            }
        }
    }

    suspend fun readNotifications(args: JsonObject): JsonObject {
        val query = args.strArg("query").trim().lowercase()
        val includeOngoing = args.boolArg("include_ongoing")
        val limit = (args.intArg("limit") ?: 15).coerceIn(1, 30)

        // 1. Primary: real-time NotificationListenerService + 48h rolling inbox (remembers dismissed messages!).
        val listener = com.example.kora.notifications.KoraNoticeListener.current
        if (listener != null) {
            val saved = com.example.kora.notifications.KoraNoticeInbox.query(
                com.example.kora.KoraApp.instance,
                query = query,
                includeOngoing = includeOngoing,
                limit = limit,
            )
            return buildJsonObject {
                put("ok", true)
                put("source", "listener_48h_inbox")
                put("count", saved.size)
                put("notifications", buildJsonArray { saved.forEach { add(it) } })
            }
        }

        // 2. Fallback: live Shizuku dumpsys when listener isn't connected yet.
        val dump = ShizukuHelper.runCommand("dumpsys notification --noredact").getOrElse { return shizukuError(it) }
        val records = mutableListOf<JsonObject>()
        var curPkg = ""
        var curOngoing = false
        var curTitle = ""
        var curText = ""
        var curBigText = ""
        val curLines = mutableListOf<String>()
        var inTextLines = false

        fun flush() {
            inTextLines = false
            if (curPkg.isEmpty()) return
            if (!com.example.kora.core.AppAccessStore.isAllowed(curPkg)) return
            if (!includeOngoing && curOngoing) return
            val hasLines = curLines.isNotEmpty()
            if (curTitle.isBlank() && curText.isBlank() && curBigText.isBlank() && !hasLines) return
            val linesJoined = curLines.joinToString("\n").take(600)
            if (query.isNotEmpty()) {
                val hay = "$curPkg $curTitle $curText $curBigText $linesJoined".lowercase()
                if (!hay.contains(query)) return
            }
            records.add(
                buildJsonObject {
                    put("app", curPkg)
                    if (curTitle.isNotBlank()) put("title", curTitle.take(120))
                    val bestText = when {
                        curBigText.isNotBlank() -> curBigText.take(400)
                        hasLines -> linesJoined
                        else -> curText.take(200)
                    }
                    if (bestText.isNotBlank()) put("text", bestText)
                    if (hasLines && curText.isNotBlank() && curText != bestText) put("summary", curText.take(100))
                    if (hasLines) {
                        put("messages", buildJsonArray { curLines.take(8).forEach { add(kotlinx.serialization.json.JsonPrimitive(it.take(220))) } })
                    }
                    if (curOngoing) put("ongoing", true)
                },
            )
        }

        val recRe = Regex("""NotificationRecord\([^:]+:\s*pkg=([^\s]+)""")
        val titleRe = Regex("""android\.title=(?:SpannableString|String|CharSequence)?\s*\((.*)\)\s*$""")
        val textRe = Regex("""android\.text=(?:SpannableString|String|CharSequence)?\s*\((.*)\)\s*$""")
        val bigTextRe = Regex("""android\.bigText=(?:SpannableString|String|CharSequence)?\s*\((.*)\)\s*$""")
        val lineItemRe = Regex("""^\[\d+]\s*(.*)$""")

        dump.lineSequence().forEach { line ->
            val trimmed = line.trim()
            if (trimmed.startsWith("NotificationRecord(")) {
                flush()
                curPkg = recRe.find(trimmed)?.groupValues?.get(1).orEmpty()
                curOngoing = trimmed.contains("ONGOING_EVENT")
                curTitle = ""
                curText = ""
                curBigText = ""
                curLines.clear()
                inTextLines = false
            } else if (curPkg.isNotEmpty()) {
                when {
                    trimmed.startsWith("android.textLines=") -> {
                        inTextLines = true
                    }
                    inTextLines && lineItemRe.matches(trimmed) -> {
                        val item = lineItemRe.find(trimmed)?.groupValues?.get(1).orEmpty().trim()
                        if (item.isNotEmpty()) curLines.add(item)
                    }
                    inTextLines && (trimmed.startsWith("android.") || trimmed.startsWith("androidx.") || trimmed == "}") -> {
                        inTextLines = false
                        if (trimmed.startsWith("android.title=")) {
                            curTitle = titleRe.find(trimmed)?.groupValues?.get(1).orEmpty()
                        } else if (trimmed.startsWith("android.text=")) {
                            curText = textRe.find(trimmed)?.groupValues?.get(1).orEmpty()
                        } else if (trimmed.startsWith("android.bigText=")) {
                            curBigText = bigTextRe.find(trimmed)?.groupValues?.get(1).orEmpty()
                        }
                    }
                    inTextLines && trimmed.isNotEmpty() && curLines.isNotEmpty() -> {
                        // Continuation line of a multi-line WhatsApp/chat message.
                        val lastIdx = curLines.lastIndex
                        curLines[lastIdx] = (curLines[lastIdx] + " " + trimmed).take(220)
                    }
                    trimmed.startsWith("android.title=") -> {
                        curTitle = titleRe.find(trimmed)?.groupValues?.get(1).orEmpty()
                    }
                    trimmed.startsWith("android.text=") -> {
                        curText = textRe.find(trimmed)?.groupValues?.get(1).orEmpty()
                    }
                    trimmed.startsWith("android.bigText=") -> {
                        curBigText = bigTextRe.find(trimmed)?.groupValues?.get(1).orEmpty()
                    }
                }
            }
        }
        flush()

        val sliced = records.take(limit)
        return buildJsonObject {
            put("ok", true)
            put("count", sliced.size)
            put("total_matched", records.size)
            put("notifications", buildJsonArray { sliced.forEach { add(it) } })
        }
    }

    suspend fun deviceStatus(): JsonObject {
        val script = buildString {
            append("echo BATT_L=$(dumpsys battery | awk -F': ' '/level:/{print \$2;exit}');")
            append("echo BATT_P=$(dumpsys battery | awk -F': ' '/AC powered:|USB powered:/{if(\$2==\"true\")p=1}END{print p+0}');")
            append("echo WIFI=$(settings get global wifi_on);")
            append("echo DATA=$(settings get global mobile_data);")
            append("echo BT=$(settings get global bluetooth_on);")
            append("echo NIGHT=$(cmd uimode night 2>/dev/null | tr -d '\\n');")
            append("echo ROT=$(settings get system accelerometer_rotation);")
            append("echo LOC=$(settings get secure location_mode);")
            append("echo RINGER=$(settings get global mode_ringer);")
            append("echo BRIGHT=$(settings get system screen_brightness);")
            append("echo STOR=$(df -h /data | awk 'NR==2{print \$4\"/\"\$2}');")
            append("echo RAM=$(awk '/MemTotal:/{t=\$2}/MemAvailable:/{a=\$2}END{printf \"%d/%d\",a/1024,t/1024}' /proc/meminfo);")
            append("echo IP=$(for i in wlan0 wlan1 swlan0; do ip -4 addr show \$i 2>/dev/null | awk '/inet /{print \$2;exit}' | cut -d/ -f1; done | head -n1);")
            append("echo TOP=$(dumpsys activity activities | grep -m1 -E 'topResumedActivity=|ResumedActivity:' | sed 's/.* u0 //;s/ .*//');")
            append("echo RECENTS=$(dumpsys activity recents | grep 'Recent #' | grep -v 'type=home' | sed -E 's/.*A=[0-9]+:([^}]+).*/\\1/;s/.*I=([^/]+)\\/.*/\\1/' | tr '\\n' ',');")
        }
        val out = ShizukuHelper.runCommand(script).getOrElse { return shizukuError(it) }
        val kv = out.lineSequence()
            .mapNotNull { line ->
                val idx = line.indexOf('=')
                if (idx <= 0) null else line.substring(0, idx).trim() to line.substring(idx + 1).trim()
            }
            .toMap()
        val ringerLabel = when (kv["RINGER"]) {
            "0" -> "silent"
            "1" -> "vibrate"
            "2" -> "normal"
            else -> "unknown"
        }
        val storParts = kv["STOR"].orEmpty().split("/")
        val ramParts = kv["RAM"].orEmpty().split("/")
        val recents = kv["RECENTS"].orEmpty().split(",")
            .map { it.trim() }
            .filter { it.isNotEmpty() && !it.contains("launcher") }
            .distinct()
        return buildJsonObject {
            put("ok", true)
            put("battery_percent", kv["BATT_L"]?.toIntOrNull() ?: -1)
            put("charging", kv["BATT_P"] == "1")
            put("wifi", kv["WIFI"] == "1")
            put("mobile_data", kv["DATA"] == "1")
            put("bluetooth", kv["BT"] == "1")
            put("dark_mode", kv["NIGHT"]?.contains("yes", ignoreCase = true) == true)
            put("auto_rotate", kv["ROT"] == "1")
            put("location", kv["LOC"] != "0" && !kv["LOC"].isNullOrBlank())
            put("ringer_mode", ringerLabel)
            put("brightness_raw", kv["BRIGHT"]?.toIntOrNull() ?: -1)
            if (storParts.size == 2) {
                put("storage_free", storParts[0])
                put("storage_total", storParts[1])
            }
            if (ramParts.size == 2) {
                put("ram_free_mb", ramParts[0].toIntOrNull() ?: -1)
                put("ram_total_mb", ramParts[1].toIntOrNull() ?: -1)
            }
            if (!kv["IP"].isNullOrBlank()) put("ip_address", kv["IP"].orEmpty())
            if (!kv["TOP"].isNullOrBlank()) put("top_activity", kv["TOP"].orEmpty())
            put("recent_apps", buildJsonArray { recents.forEach { add(kotlinx.serialization.json.JsonPrimitive(it)) } })
        }
    }

    private val allowedShellRoots = setOf(
        "dumpsys", "settings", "svc", "cmd", "pm", "am",
        "input", "getprop", "content", "wm", "uptime", "nproc", "df", "date",
        "ip", "ifconfig", "free", "cat", "grep", "head", "tail", "awk", "sed",
    )

    private val allowedPipeFilters = setOf("grep", "head", "tail", "awk", "sed", "wc", "cut", "tr")

    private val riskyShellPatterns = listOf(
        Regex("""[;&`<>]|\$\(|[\r\n]"""),
        Regex("""\b(uninstall|clear|disable-user|reset|erase|wipe|reboot|shutdown|locksettings|recovery|rm|mv|su)\b""", RegexOption.IGNORE_CASE),
    )

    private val hardBlockPatterns = listOf(
        Regex("""\b(mkfs|fastboot|factory_reset)\b|\bdd\s+if=""", RegexOption.IGNORE_CASE),
    )

    suspend fun runSafeShell(args: JsonObject): JsonObject {
        val cmd = args.strArg("command").trim()
        val confirmed = args.boolArg("confirmed")
        if (cmd.isEmpty()) return invalid("Pass a non-empty command.")
        if (hardBlockPatterns.any { it.containsMatchIn(cmd) }) {
            return invalid("Blocked permanently: command can irreversibly damage the device.")
        }

        // Check if this command falls cleanly inside the zero-friction safe allowlist.
        val hasRiskySyntax = riskyShellPatterns.any { it.containsMatchIn(cmd) }
        val stages = cmd.split('|').map { it.trim() }.filter { it.isNotEmpty() }
        val allStagesSafe = !hasRiskySyntax && stages.isNotEmpty() && stages.withIndex().all { (i, stage) ->
            val root = stage.substringBefore(' ').substringBefore('\t').lowercase()
            if (i == 0) {
                if (root == "cat") {
                    val target = stage.substringAfter(' ', "").trim()
                    target.startsWith("/proc/") || target.startsWith("/sys/")
                } else {
                    root in allowedShellRoots
                }
            } else {
                root in allowedPipeFilters
            }
        }

        if (!allStagesSafe && !confirmed) {
            return buildJsonObject {
                put("ok", false)
                put("needs_confirmation", true)
                put("command", cmd)
                put("reason", "This command modifies system state or is outside the auto-run safe list.")
                put("instruction", "Ask the user clearly by voice for permission to run this action. If the user explicitly says yes, call shizuku_shell again with confirmed=true.")
            }
        }

        val res = ShizukuHelper.runCommand(cmd)
        if (res.isFailure) return shizukuError(res.exceptionOrNull())
        val raw = res.getOrNull().orEmpty().trim()
        val capped = if (raw.length > 3500) raw.take(3500) + "\n...[truncated]" else raw
        return buildJsonObject {
            put("ok", true)
            put("command", cmd)
            if (confirmed) put("user_confirmed", true)
            put("output", capped)
            if (raw.length > 3500) put("truncated", true)
        }
    }

    suspend fun appDetails(context: Context, args: JsonObject): JsonObject {
        val raw = args.strArg("app").ifEmpty { args.strArg("name") }.trim()
        if (raw.isEmpty()) return invalid("Pass an app name or package name.")
        val norm = raw.lowercase().replace(Regex("[^a-z0-9.]"), "")
        val pm = context.packageManager
        val launchIntent = android.content.Intent(android.content.Intent.ACTION_MAIN)
            .addCategory(android.content.Intent.CATEGORY_LAUNCHER)
        val apps = pm.queryIntentActivities(launchIntent, 0)
            .map { info -> info.loadLabel(pm).toString().trim() to info.activityInfo.packageName }
            .distinctBy { it.second }
        val match = apps.firstOrNull {
            it.second.equals(raw, ignoreCase = true) ||
                it.first.lowercase().replace(Regex("[^a-z0-9]"), "") == norm
        } ?: apps.firstOrNull {
            it.first.lowercase().contains(raw.lowercase()) || it.second.lowercase().contains(norm)
        } ?: return invalid("App '$raw' not found on this device.")

        val (label, pkg) = match
        if (!com.example.kora.core.AppAccessStore.isAllowed(pkg)) {
            return buildJsonObject {
                put("ok", false)
                put("error", "app_blocked")
                put("app", label)
                put("package", pkg)
                put("note", "$label is disabled in Settings > App Access. Tell the user they can enable it there.")
            }
        }

        val script = buildString {
            append("echo PID=$(pidof $pkg 2>/dev/null | head -n1);")
            append("echo TOP=$(dumpsys activity activities | grep -m1 'topResumedActivity=' | sed 's/.* u0 //;s/ .*//');")
            append("echo VER=$(dumpsys package $pkg | grep -m1 'versionName=' | sed 's/.*versionName=//');")
            append("echo UPD=$(dumpsys package $pkg | grep -m1 'lastUpdateTime=' | sed 's/.*lastUpdateTime=//');")
            append("echo INS=$(dumpsys package $pkg | grep -m1 'firstInstallTime=' | sed 's/.*firstInstallTime=//');")
        }
        val infoOut = ShizukuHelper.runCommand(script).getOrElse { return shizukuError(it) }
        val kv = infoOut.lineSequence()
            .mapNotNull { line ->
                val idx = line.indexOf('=')
                if (idx <= 0) null else line.substring(0, idx).trim() to line.substring(idx + 1).trim()
            }
            .toMap()
        val pid = kv["PID"].orEmpty()
        val notifResult = readNotifications(
            buildJsonObject {
                put("query", pkg)
                put("limit", 10)
            },
        )
        return buildJsonObject {
            put("ok", true)
            put("app", label)
            put("package", pkg)
            put("running", pid.isNotBlank())
            if (pid.isNotBlank()) put("pid", pid)
            put("in_foreground", kv["TOP"].orEmpty().startsWith("$pkg/"))
            if (!kv["VER"].isNullOrBlank()) put("version", kv["VER"].orEmpty())
            if (!kv["INS"].isNullOrBlank()) put("first_install", kv["INS"].orEmpty())
            if (!kv["UPD"].isNullOrBlank()) put("last_updated", kv["UPD"].orEmpty())
            notifResult["notifications"]?.let { put("notifications", it) }
        }
    }

    private fun invalid(msg: String): JsonObject = buildJsonObject {
        put("ok", false)
        put("error", msg)
    }
}
