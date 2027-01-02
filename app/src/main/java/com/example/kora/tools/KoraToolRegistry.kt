package com.example.kora.tools

import com.example.kora.accessibility.KoraAccessibilityService
import com.example.kora.core.KoraLog
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

data class ToolOutcome(
    val response: JsonObject,
    val imageBase64Jpeg: String? = null,
)

/** Single source of truth for Kora's Android and task-control tools. */
object KoraToolRegistry {
    private val runtime = ToolRuntime()
    private val actionApprovalMutex = Mutex()

    suspend fun requestRiskApproval(action: String): Boolean = actionApprovalMutex.withLock {
        if (com.example.kora.live.VoiceCallSession.isCallActive()) {
            com.example.kora.overlay.AgentHudOverlay.requestVoiceApproval(action)
        } else {
            com.example.kora.overlay.AgentHudOverlay.requestApproval(com.example.kora.KoraApp.instance, action)
        }
    }

    private val endCallSpec = ToolSpec(
        name = "end_call",
        description = "End the current live voice call gracefully when the user says goodbye, wants to hang up, or asks to close/end the call in any language. Call this tool first, then speak ONE brief friendly goodbye; the call hangs up automatically after your reply finishes.",
    )

    private val openCallModeSpec = ToolSpec(
        name = "open_call_mode",
        description = "Expand the compact floating orb into the full-screen voice call UI when the user says 'call mode', 'full screen', 'open call screen', or wants to see the full conversation screen.",
    )

    private val visualScanSpec = ToolSpec(
        name = "visual_scan",
        description = "ONLY for starting the continuous visual scan animation mode ('scan mode', 'start scan mode', or 'scan for N seconds'). Defaults to 45 seconds if no duration is given. Do NOT call this when the user simply says 'scan' / 'scan this' / 'what is on screen' — use screen_look or screen_visual for reading the screen.",
        params = listOf(
            ParamSpec("seconds", "INTEGER", "Duration in seconds (1 to 120). Omit for default 45 seconds.", required = false),
        ),
    )

    private val stopScanSpec = ToolSpec(
        name = "stop_scan",
        description = "Stop/exit the running visual scan animation immediately when the user says 'out scan mode', 'exit scan', 'stop scan', or asks to stop scanning.",
    )

    private val hudControlSpec = ToolSpec(
        name = "agent_hud",
        description = "Control the floating live Agent HUD pill overlay (show a status message, hide it, or reset/check its Stop button flag).",
        params = listOf(
            ParamSpec("action", "STRING", "HUD action.", required = true, enumValues = listOf("show", "hide", "status", "reset")),
            ParamSpec("message", "STRING", "Status label to show on the HUD when action='show'.", required = false),
        ),
    )

    private val allSpecs: List<ToolSpec> =
        ScreenTools.specs + SystemTools.specs + ShizukuSystemTools.specs + InteractionTools.specs +
            PlanTools.specs + LockTaskTools.specs + TaskExecutor.specs + AgentTaskBridge.specs +
            listOf(endCallSpec, openCallModeSpec, visualScanSpec, stopScanSpec, hudControlSpec)

    init {
        require(allSpecs.map { it.name }.toSet().size == allSpecs.size) { "Duplicate Kora MCP tool name" }
    }

    val toolNames: Set<String> = allSpecs.map { it.name }.toSet()

    private val specsByName: Map<String, ToolSpec> by lazy { allSpecs.associateBy { it.name } }

    fun spec(name: String): ToolSpec? = specsByName[name]

    fun specs(): List<ToolSpec> = allSpecs

    fun isTool(name: String): Boolean = name in toolNames || name.startsWith("mcp__")

    fun onLiveSnapshot(snap: com.example.kora.accessibility.ScreenSnapshot) {
        runtime.storeLiveSnapshot(snap)
    }

    fun geminiDeclarations(): JsonArray =
        JsonArray(allSpecs.map { it.toGeminiDeclaration() } + com.example.kora.mcp.McpClientManager.geminiDeclarations())

    private val skillGuide: String by lazy {
        runCatching {
            com.example.kora.KoraApp.instance.assets.open("SKILL.md").bufferedReader().use { it.readText() }.trim()
        }.getOrDefault(
            "You are Kora, a fast Android voice agent. Control the phone via your tools, verify every result, use shizuku_shell() for actions not covered by device_control(), act first and reply concisely in plain spoken text.",
        )
    }

    fun systemInstructions(): String {
        val localNow = java.text.SimpleDateFormat(
            "EEEE, MMMM d, yyyy, hh:mm a z (XXX)",
            java.util.Locale.ENGLISH,
        ).format(java.util.Date())
        val service = KoraAccessibilityService.instance
        if (service != null) {
            runCatching { runtime.capture(service) }
        }
        val currentSnap = runtime.lastSnapshot
        val screenCompact = currentSnap?.formatCompact()?.ifBlank { null } ?: "Screen: no active items"
        val state = livePhoneState()
        val memory = com.example.kora.core.AppMemory.summaryForPrompt()
        val memoryBlock = if (memory.isNotEmpty()) "\n\n$memory" else ""
        val mcpSummary = com.example.kora.mcp.McpClientManager.promptSummary()
        val mcpBlock = if (mcpSummary.isNotEmpty()) "\n\n$mcpSummary" else ""
        val executorOn = com.example.kora.core.ExecutorProviderSettings.isExecutorAllowed(com.example.kora.KoraApp.instance)
        val autonomousRule = if (executorOn) {
            "\n\nExecutor routing rule (Allow Executor model is ON): For simple 1-step actions (open/close one app, toggle a setting, one tap), call the direct tool immediately. " +
                "For short bounded workflows of 2-5 UI actions, call execute_goal(goal=...) automatically. For longer or open-ended workflows, use dispatch_task(goal=..., title=...), then poll task_status and read_task_result until a terminal state; do not start a duplicate task while one is active. This keeps the conversation responsive and allows cancellation. " +
                "Only take over directly if the Executor reports a terminal failure/unverified result or says executor_disabled; do not restart the whole workflow after a partial result. " +
                "Use the screen already open when it contains the requested control; inspect before navigating. A tool result ok=true confirms only that tool action, not the whole goal. Re-observe and verify the expected result before reporting success. If approval is denied or times out, do not retry."
        } else {
            "\n\nExecutor model is currently OFF: handle all phone actions directly using your own tools, " +
                "Use the screen already open when it contains the requested control; inspect before navigating. Treat ok=true as action acknowledgement only; re-observe and verify the expected result before reporting success. If approval is denied or times out, do not retry."
        }
        return "Current local device date & time: $localNow. ALWAYS use this local time and date (never UTC).\n" +
            "Live phone state at call start: $state\n" +
            "SILENT PRE-FLIGHT BACKGROUND SCREEN SNAPSHOT:\n$screenCompact$memoryBlock$mcpBlock$autonomousRule\n\n$skillGuide"
    }

    /** Instant (<10ms) native Android snapshot so the agent knows almost everything about the phone before the first word. */
    private fun livePhoneState(): String = runCatching {
        val ctx = com.example.kora.KoraApp.instance
        val cr = ctx.contentResolver
        val bm = ctx.getSystemService(android.os.BatteryManager::class.java)
        val pct = bm?.getIntProperty(android.os.BatteryManager.BATTERY_PROPERTY_CAPACITY) ?: -1
        val charging = bm?.isCharging == true
        val battIntent = runCatching {
            ctx.registerReceiver(null, android.content.IntentFilter(android.content.Intent.ACTION_BATTERY_CHANGED))
        }.getOrNull()
        val battTemp = battIntent?.getIntExtra(android.os.BatteryManager.EXTRA_TEMPERATURE, -1)?.takeIf { it > 0 }?.let { it / 10.0 }
        val plug = when (battIntent?.getIntExtra(android.os.BatteryManager.EXTRA_PLUGGED, 0) ?: 0) {
            android.os.BatteryManager.BATTERY_PLUGGED_AC -> "ac"
            android.os.BatteryManager.BATTERY_PLUGGED_USB -> "usb"
            android.os.BatteryManager.BATTERY_PLUGGED_WIRELESS -> "wireless"
            else -> "none"
        }
        val pm = ctx.getSystemService(android.os.PowerManager::class.java)
        val powerSave = pm?.isPowerSaveMode == true
        val screenOn = pm?.isInteractive == true
        val doze = when {
            pm?.isDeviceIdleMode == true -> "deep"
            android.os.Build.VERSION.SDK_INT >= 33 && pm?.isDeviceLightIdleMode == true -> "light"
            else -> "off"
        }
        val thermal = if (android.os.Build.VERSION.SDK_INT >= 29) {
            when (pm?.currentThermalStatus) {
                android.os.PowerManager.THERMAL_STATUS_LIGHT -> "light"
                android.os.PowerManager.THERMAL_STATUS_MODERATE -> "moderate"
                android.os.PowerManager.THERMAL_STATUS_SEVERE,
                android.os.PowerManager.THERMAL_STATUS_CRITICAL,
                android.os.PowerManager.THERMAL_STATUS_EMERGENCY,
                android.os.PowerManager.THERMAL_STATUS_SHUTDOWN -> "severe"
                else -> "none"
            }
        } else null
        val km = ctx.getSystemService(android.app.KeyguardManager::class.java)
        val locked = km?.isKeyguardLocked == true
        val wm = ctx.applicationContext.getSystemService(android.net.wifi.WifiManager::class.java)
        val wifi = runCatching { wm?.isWifiEnabled }.getOrNull()
        val hotspot = runCatching {
            wm?.javaClass?.getMethod("isWifiApEnabled")?.invoke(wm) as? Boolean
        }.getOrNull()
        val cm = ctx.getSystemService(android.net.ConnectivityManager::class.java)
        val caps = runCatching { cm?.getNetworkCapabilities(cm.activeNetwork) }.getOrNull()
        val net = when {
            caps?.hasTransport(android.net.NetworkCapabilities.TRANSPORT_WIFI) == true -> "wifi"
            caps?.hasTransport(android.net.NetworkCapabilities.TRANSPORT_CELLULAR) == true -> "mobile"
            caps?.hasTransport(android.net.NetworkCapabilities.TRANSPORT_ETHERNET) == true -> "ethernet"
            else -> "none"
        }
        val vpn = caps?.hasTransport(android.net.NetworkCapabilities.TRANSPORT_VPN) == true
        val metered = runCatching { cm?.isActiveNetworkMetered }.getOrNull()
        val dataSaver = when (runCatching { cm?.restrictBackgroundStatus }.getOrNull()) {
            android.net.ConnectivityManager.RESTRICT_BACKGROUND_STATUS_ENABLED -> "on"
            android.net.ConnectivityManager.RESTRICT_BACKGROUND_STATUS_WHITELISTED -> "whitelisted"
            else -> "off"
        }
        val wifiRssi = runCatching {
            if (net == "wifi") {
                val info = if (android.os.Build.VERSION.SDK_INT >= 31) caps?.transportInfo as? android.net.wifi.WifiInfo else null
                @Suppress("DEPRECATION")
                (info ?: wm?.connectionInfo)?.rssi?.takeIf { it in -120..-1 }
            } else null
        }.getOrNull()
        val bt = runCatching {
            ctx.getSystemService(android.bluetooth.BluetoothManager::class.java)?.adapter?.isEnabled
        }.getOrNull()
        val nfc = runCatching {
            ctx.getSystemService(android.nfc.NfcManager::class.java)?.defaultAdapter?.isEnabled
        }.getOrNull()
        val airplane = android.provider.Settings.Global.getInt(cr, android.provider.Settings.Global.AIRPLANE_MODE_ON, 0) == 1
        val dark = (ctx.resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK) ==
            android.content.res.Configuration.UI_MODE_NIGHT_YES
        val rotate = android.provider.Settings.System.getInt(cr, android.provider.Settings.System.ACCELEROMETER_ROTATION, 0) == 1
        val autoBright = android.provider.Settings.System.getInt(cr, android.provider.Settings.System.SCREEN_BRIGHTNESS_MODE, 0) ==
            android.provider.Settings.System.SCREEN_BRIGHTNESS_MODE_AUTOMATIC
        val timeoutSec = android.provider.Settings.System.getInt(cr, android.provider.Settings.System.SCREEN_OFF_TIMEOUT, -1) / 1000
        val loc = runCatching {
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.P) {
                ctx.getSystemService(android.location.LocationManager::class.java)?.isLocationEnabled
            } else true
        }.getOrNull()
        val am = ctx.getSystemService(android.media.AudioManager::class.java)
        val ringer = when (am?.ringerMode) {
            android.media.AudioManager.RINGER_MODE_SILENT -> "silent"
            android.media.AudioManager.RINGER_MODE_VIBRATE -> "vibrate"
            else -> "normal"
        }
        val audioMode = when (am?.mode) {
            android.media.AudioManager.MODE_RINGTONE -> "ringtone"
            android.media.AudioManager.MODE_IN_CALL -> "in_call"
            android.media.AudioManager.MODE_IN_COMMUNICATION -> "in_comm"
            else -> "normal"
        }
        val mediaPlaying = am?.isMusicActive == true
        val micMuted = am?.isMicrophoneMute == true
        val audioOut = runCatching {
            val outs = am?.getDevices(android.media.AudioManager.GET_DEVICES_OUTPUTS).orEmpty()
            val btDev = outs.firstOrNull {
                it.type == android.media.AudioDeviceInfo.TYPE_BLUETOOTH_A2DP ||
                    it.type == android.media.AudioDeviceInfo.TYPE_BLE_HEADSET
            }
            val wired = outs.any {
                it.type == android.media.AudioDeviceInfo.TYPE_WIRED_HEADSET ||
                    it.type == android.media.AudioDeviceInfo.TYPE_WIRED_HEADPHONES ||
                    it.type == android.media.AudioDeviceInfo.TYPE_USB_HEADSET
            }
            when {
                btDev != null -> "bt(${btDev.productName?.toString()?.take(20).orEmpty().ifBlank { "headset" }})"
                wired -> "wired"
                else -> "speaker"
            }
        }.getOrNull()
        fun volPct(stream: Int): Int? = am?.let {
            val max = it.getStreamMaxVolume(stream).coerceAtLeast(1)
            (it.getStreamVolume(stream) * 100) / max
        }
        val nm = ctx.getSystemService(android.app.NotificationManager::class.java)
        val dnd = nm != null && nm.currentInterruptionFilter != android.app.NotificationManager.INTERRUPTION_FILTER_ALL &&
            nm.currentInterruptionFilter != android.app.NotificationManager.INTERRUPTION_FILTER_UNKNOWN
        val nextAlarm = runCatching {
            val alarm = ctx.getSystemService(android.app.AlarmManager::class.java)?.nextAlarmClock ?: return@runCatching "none"
            val fmt = java.text.SimpleDateFormat("EEE HH:mm", java.util.Locale.ENGLISH)
            fmt.format(java.util.Date(alarm.triggerTime))
        }.getOrNull()
        val displayStr = runCatching {
            val d = ctx.getSystemService(android.hardware.display.DisplayManager::class.java)
                ?.getDisplay(android.view.Display.DEFAULT_DISPLAY) ?: return@runCatching null
            val st = when (d.state) {
                android.view.Display.STATE_ON -> "on"
                android.view.Display.STATE_DOZE, android.view.Display.STATE_DOZE_SUSPEND -> "doze"
                else -> "off"
            }
            "$st(${d.mode.physicalWidth}x${d.mode.physicalHeight}@${d.refreshRate.toInt()}Hz)"
        }.getOrNull()
        val mem = android.app.ActivityManager.MemoryInfo().also { info ->
            ctx.getSystemService(android.app.ActivityManager::class.java)?.getMemoryInfo(info)
        }
        val ramFreeMb = mem.availMem / (1024L * 1024L)
        val ramTotalMb = mem.totalMem / (1024L * 1024L)
        val stat = runCatching { android.os.StatFs(android.os.Environment.getDataDirectory().path) }.getOrNull()
        val storFreeGb = stat?.let { (it.availableBytes / (1024.0 * 1024.0 * 1024.0)).toInt() }
        val storTotalGb = stat?.let { (it.totalBytes / (1024.0 * 1024.0 * 1024.0)).toInt() }
        val carrier = runCatching {
            ctx.getSystemService(android.telephony.TelephonyManager::class.java)?.networkOperatorName?.trim()?.takeIf { it.isNotEmpty() }
        }.getOrNull()
        val activeNotices = runCatching {
            val list = com.example.kora.notifications.KoraNoticeListener.activeOrNull() ?: return@runCatching null
            val nonOngoing = list.count { !it.isOngoing }
            "${list.size}($nonOngoing)"
        }.getOrNull()
        val uptimeMin = android.os.SystemClock.elapsedRealtime() / 60_000L
        val uptime = if (uptimeMin >= 60) "${uptimeMin / 60}h${uptimeMin % 60}m" else "${uptimeMin}m"
        val defaultAssist = com.example.kora.assistant.AssistantRole.held(ctx)
        val shizuku = if (com.example.kora.core.ShizukuHelper.status.value.shellBound) "ready" else "offline"
        val a11y = if (KoraAccessibilityService.instance != null) "on" else "off"
        val notice = if (com.example.kora.notifications.KoraNoticeListener.current != null) "on" else "off"
        val topApp = runCatching {
            KoraAccessibilityService.instance?.rootInActiveWindow?.packageName?.toString()
        }.getOrNull()?.takeIf { it.isNotBlank() } ?: "unknown"
        fun flag(v: Boolean?) = when (v) { true -> "on"; false -> "off"; null -> "unknown" }
        buildString {
            append("device=").append(android.os.Build.MODEL).append(" (Android ").append(android.os.Build.VERSION.RELEASE).append("), ")
            append("uptime=").append(uptime).append(", ")
            if (pct >= 0) append("battery=").append(pct).append('%').append(if (charging) "($plug)" else "").append(", ")
            if (battTemp != null) append("batt_temp=").append(battTemp).append("C, ")
            append("power_save=").append(flag(powerSave)).append(", ")
            if (thermal != null && thermal != "none") append("thermal=").append(thermal).append(", ")
            if (doze != "off") append("doze=").append(doze).append(", ")
            append("net=").append(net)
            if (wifiRssi != null) append("(").append(wifiRssi).append("dBm)")
            append(", ")
            if (vpn) append("vpn=on, ")
            if (metered != null) append("metered=").append(flag(metered)).append(", ")
            if (dataSaver != "off") append("data_saver=").append(dataSaver).append(", ")
            if (carrier != null) append("carrier=").append(carrier).append(", ")
            append("wifi=").append(flag(wifi)).append(", ")
            if (hotspot != null) append("hotspot=").append(flag(hotspot)).append(", ")
            append("bt=").append(flag(bt)).append(", ")
            if (nfc != null) append("nfc=").append(flag(nfc)).append(", ")
            append("airplane=").append(flag(airplane)).append(", ")
            append("location=").append(flag(loc)).append(", ")
            append("dark=").append(flag(dark)).append(", ")
            append("rotate=").append(flag(rotate)).append(", ")
            append("auto_bright=").append(flag(autoBright)).append(", ")
            if (timeoutSec > 0) append("screen_timeout=").append(timeoutSec).append("s, ")
            if (displayStr != null) append("display=").append(displayStr).append(", ")
            append("screen=").append(if (screenOn) "on" else "off").append(if (locked) "(locked)" else "(unlocked)").append(", ")
            append("ringer=").append(ringer).append(", ")
            append("dnd=").append(flag(dnd)).append(", ")
            if (audioMode != "normal") append("audio_mode=").append(audioMode).append(", ")
            if (audioOut != null) append("audio_out=").append(audioOut).append(", ")
            append("media_playing=").append(flag(mediaPlaying)).append(", ")
            if (micMuted) append("mic_muted=on, ")
            volPct(android.media.AudioManager.STREAM_MUSIC)?.let { append("media_vol=").append(it).append("%, ") }
            volPct(android.media.AudioManager.STREAM_RING)?.let { append("ring_vol=").append(it).append("%, ") }
            volPct(android.media.AudioManager.STREAM_ALARM)?.let { append("alarm_vol=").append(it).append("%, ") }
            if (nextAlarm != null) append("next_alarm=").append(nextAlarm).append(", ")
            if (activeNotices != null) append("active_notices=").append(activeNotices).append(", ")
            if (ramTotalMb > 0) append("ram=").append(ramFreeMb).append('/').append(ramTotalMb).append("MB, ")
            if (storFreeGb != null && storTotalGb != null) append("storage=").append(storFreeGb).append('/').append(storTotalGb).append("GB, ")
            append("default_assist=").append(defaultAssist).append(", ")
            append("shizuku=").append(shizuku).append(", ")
            append("a11y=").append(a11y).append(", ")
            append("notice_listener=").append(notice).append(", ")
            append("top_app=").append(topApp)
        }
    }.getOrDefault("unavailable")

    suspend fun execute(
        name: String,
        args: JsonObject,
        userAuthorizedOrdinaryDeletion: Boolean = false,
    ): ToolOutcome {
        val started = System.currentTimeMillis()
        val service = KoraAccessibilityService.instance
        val prevSnap = runtime.lastSnapshot
        val liveScreen = service?.let { runCatching { runtime.capture(it) }.getOrNull() }
        // Preserve a richer visual_geometry+ocr snapshot on the same app so press() can tap visual_btn nodes.
        if (prevSnap != null && liveScreen != null &&
            prevSnap.packageName == liveScreen.packageName &&
            prevSnap.elements.size > liveScreen.elements.size &&
            prevSnap.elements.any { it.role == "visual_btn" || it.role == "visual_icon" || it.role == "ocr_text" }
        ) {
            runtime.storeLiveSnapshot(prevSnap)
        }
        val risk = ActionRiskPolicy.approvalReason(name, args, liveScreen, userAuthorizedOrdinaryDeletion)
        val approved = risk == null || requestRiskApproval(risk)

        // Once user approves via KoraToolRegistry approval prompt, auto-set confirmed=true so shizuku_shell & tools execute immediately!
        val execArgs = if (approved && !args.boolArg("confirmed")) {
            buildJsonObject {
                args.forEach { (k, v) -> put(k, v) }
                put("confirmed", true)
            }
        } else {
            args
        }

        val unsafeConfirmedShell = name == "shizuku_shell" && execArgs.boolArg("confirmed") &&
            Regex("\\b(uninstall|clear|disable-user|reset|erase|wipe|reboot|shutdown|locksettings|recovery|rm|mv|su)\\b", RegexOption.IGNORE_CASE)
                .containsMatchIn(execArgs.strArg("command"))
        val outcome = if (!approved) {
            ToolOutcome(
                buildJsonObject {
                    put("ok", false)
                    put("error", "approval_denied_or_timed_out")
                    put("requires_confirmation", true)
                    put("action", risk.orEmpty())
                    put("note", "The user did not approve this action. Do not retry it or treat it as completed.")
                },
            )
        } else if (unsafeConfirmedShell) {
            ToolOutcome(
                buildJsonObject {
                    put("ok", false)
                    put("error", "This shell command is blocked by Kora's device-safety policy.")
                    put("command", execArgs.strArg("command"))
                },
            )
        } else if (name.startsWith("mcp__")) {
            ToolOutcome(com.example.kora.mcp.McpClientManager.callMcpTool(name, execArgs))
        } else when (name) {
            "end_call" -> ToolOutcome(
                buildJsonObject {
                    put("ok", true)
                    put("ending_after_reply", true)
                    put("instruction", "Say one brief friendly goodbye now. The call will automatically end right after your reply finishes.")
                },
            )
            "open_call_mode" -> {
                com.example.kora.overlay.KoraOrbOverlay.openCallMode(com.example.kora.KoraApp.instance)
                ToolOutcome(
                    buildJsonObject {
                        put("ok", true)
                        put("opened", "call_mode")
                    },
                )
            }
            "visual_scan" -> {
                val sec = ((execArgs["seconds"] as? kotlinx.serialization.json.JsonPrimitive)?.content?.toIntOrNull() ?: 45).coerceIn(1, 120)
                com.example.kora.overlay.KoraOverlayFx.showScan(sec * 1_000L)
                ToolOutcome(
                    buildJsonObject {
                        put("ok", true)
                        put("scanning_seconds", sec)
                    },
                )
            }
            "stop_scan" -> {
                com.example.kora.overlay.KoraOverlayFx.stopScan()
                ToolOutcome(
                    buildJsonObject {
                        put("ok", true)
                        put("stopped", "visual_scan")
                    },
                )
            }
            "plan_task" -> ToolOutcome(PlanTools.planTask(execArgs))
            "update_step" -> ToolOutcome(PlanTools.updateStep(execArgs))
            "device_lock_state" -> ToolOutcome(LockTaskTools.deviceLockState())
            "unlock_device" -> {
                com.example.kora.overlay.AgentHudOverlay.resetCancel()
                com.example.kora.overlay.AgentHudOverlay.show(com.example.kora.KoraApp.instance, "Unlocking device...")
                val res = LockTaskTools.unlockDevice(execArgs)
                com.example.kora.overlay.AgentHudOverlay.complete(
                    com.example.kora.KoraApp.instance,
                    if (res["ok"]?.toString() == "true") "Device unlocked" else "Unlock failed",
                )
                ToolOutcome(res)
            }
            "lock_device" -> ToolOutcome(LockTaskTools.lockDevice())
            "finish_task" -> {
                val res = LockTaskTools.finishTask(execArgs)
                com.example.kora.overlay.AgentHudOverlay.complete(com.example.kora.KoraApp.instance, "Task done")
                ToolOutcome(res)
            }
            "agent_hud" -> {
                val action = execArgs.strArg("action").lowercase()
                val msg = execArgs.strArg("message").ifEmpty { "Working..." }
                val ctx = com.example.kora.KoraApp.instance
                when (action) {
                    "show" -> com.example.kora.overlay.AgentHudOverlay.show(ctx, msg)
                    "hide" -> com.example.kora.overlay.AgentHudOverlay.hide()
                    "reset" -> com.example.kora.overlay.AgentHudOverlay.resetCancel()
                }
                ToolOutcome(
                    buildJsonObject {
                        put("ok", true)
                        put("action", action)
                        put("cancelled", com.example.kora.overlay.AgentHudOverlay.isCancelled())
                    },
                )
            }
            "device_control" -> ToolOutcome(ShizukuSystemTools.deviceControl(com.example.kora.KoraApp.instance, execArgs))
            "read_notifications" -> ToolOutcome(ShizukuSystemTools.readNotifications(execArgs))
            "device_status" -> ToolOutcome(ShizukuSystemTools.deviceStatus())
            "app_details" -> ToolOutcome(ShizukuSystemTools.appDetails(com.example.kora.KoraApp.instance, execArgs))
            "shizuku_shell" -> ToolOutcome(ShizukuSystemTools.runSafeShell(execArgs))
            "clipboard" -> ToolOutcome(InteractionTools.clipboard(com.example.kora.KoraApp.instance, execArgs))
            "press_key" -> ToolOutcome(InteractionTools.pressKey(service, execArgs))
            "notification_action" -> ToolOutcome(InteractionTools.notificationAction(com.example.kora.KoraApp.instance, execArgs))
            "task_status" -> ToolOutcome(AgentTaskBridge.status(execArgs))
            "cancel_task" -> ToolOutcome(AgentTaskBridge.cancel(execArgs))
            "read_task_result" -> ToolOutcome(AgentTaskBridge.readResult(execArgs))
            "get_execution_history" -> ToolOutcome(AgentTaskBridge.history(execArgs))
            else -> {
                if (service == null) {
                    ToolOutcome(
                        buildJsonObject {
                            put("ok", false)
                            put("error", "Accessibility Service is not running.")
                            put("recovery_hint", "Ask the user to enable Kora Screen Control in Settings > Accessibility.")
                        },
                    )
                } else {
                    when (name) {
                        "screen_look", "screen_visual", "press", "tap_visual", "tap_at",
                        "press_sequence", "type_text", "press_type_submit", "scroll", "swipe", "pinch", "open_app", "open_deep_link" ->
                            com.example.kora.overlay.KoraOrbOverlay.setIslandMode(true)
                    }
                    // Auto-show the live Agent HUD pill on every active UI/app action.
                    run {
                        val hudLabel = when (name) {
                            "open_app" -> "Opening ${args.strArg("name").ifEmpty { "app" }}..."
                            "open_deep_link" -> "Opening link..."
                            "close_app" -> "Closing ${args.strArg("name").ifEmpty { "app" }}..."
                            "press" -> "Tapping ${args.strArg("expected_label").ifEmpty { args.strArg("number") }}..."
                            "tap_visual", "tap_at" -> "Tapping screen..."
                            "press_sequence" -> "Running taps..."
                            "type_text", "press_type_submit" -> "Typing text..."
                            "scroll" -> "Scrolling ${args.strArg("direction")}..."
                            "swipe" -> "Swiping..."
                            else -> null
                        }
                        if (hudLabel != null) {
                            com.example.kora.overlay.AgentHudOverlay.show(
                                com.example.kora.KoraApp.instance,
                                hudLabel,
                                autoHideMs = 2_500L,
                            )
                        }
                    }
                    when (name) {
                        "screen_look" -> ToolOutcome(ScreenTools.look(service, runtime))
                        "screen_visual" -> {
                            val (res, b64) = ScreenTools.captureVisual(service, runtime)
                            ToolOutcome(res, b64)
                        }
                        "press" -> ToolOutcome(ScreenTools.press(service, runtime, execArgs))
                        "tap_visual" -> ToolOutcome(ScreenTools.tapVisual(service, runtime, execArgs))
                        "tap_at" -> ToolOutcome(ScreenTools.tapAt(service, runtime, execArgs))
                        "press_sequence" -> ToolOutcome(ScreenTools.pressSequence(service, runtime, execArgs))
                        "type_text" -> ToolOutcome(ScreenTools.typeText(service, runtime, execArgs))
                        "press_type_submit" -> ToolOutcome(ScreenTools.pressTypeSubmit(service, runtime, execArgs))
                        "find" -> ToolOutcome(ScreenTools.find(service, runtime, execArgs))
                        "scroll" -> ToolOutcome(ScreenTools.scroll(service, runtime, execArgs))
                        "swipe" -> ToolOutcome(ScreenTools.swipe(service, runtime, execArgs))
                        "pinch" -> ToolOutcome(ScreenTools.pinch(service, runtime, execArgs))
                        "wait_for_element" -> ToolOutcome(ScreenTools.waitForElement(service, runtime, execArgs))
                        "execute_goal" -> ToolOutcome(TaskExecutor.runGoal(service, runtime, execArgs))
                        "dispatch_task" -> ToolOutcome(AgentTaskBridge.dispatch(service, runtime, execArgs))
                        "resume_task" -> ToolOutcome(AgentTaskBridge.resume(service, runtime, execArgs))
                        "system_action" -> {
                            val res = SystemTools.systemAction(service, runtime, execArgs)
                            val act = (execArgs["action"] as? kotlinx.serialization.json.JsonPrimitive)?.content
                            if (act.equals("home", ignoreCase = true)) {
                                com.example.kora.overlay.KoraOrbOverlay.setIslandMode(false)
                            }
                            ToolOutcome(res)
                        }
                        "list_apps" -> ToolOutcome(SystemTools.listApps(service, args))
                        "open_app" -> {
                            val res = SystemTools.openApp(service, runtime, args)
                            val pkg = (res["package"] as? kotlinx.serialization.json.JsonPrimitive)?.content.orEmpty()
                            val hint = if (pkg.isNotEmpty()) com.example.kora.core.AppMemory.hintForPackage(pkg) else null
                            val enriched = if (hint != null) {
                                buildJsonObject {
                                    res.forEach { (k, v) -> put(k, v) }
                                    put("memory_hint", hint)
                                }
                            } else res
                            ToolOutcome(enriched)
                        }
                        "close_app" -> {
                            val (res, b64) = SystemTools.closeApp(service, runtime, args)
                            com.example.kora.overlay.KoraOrbOverlay.setIslandMode(false)
                            ToolOutcome(res, b64)
                        }
                        "open_deep_link" -> ToolOutcome(SystemTools.openDeepLink(service, runtime, args))
                        else -> ToolOutcome(buildJsonObject { put("ok", false); put("error", "Unknown tool: $name") })
                    }
                }
            }
        }
        val elapsed = System.currentTimeMillis() - started
        com.example.kora.core.AppMemory.recordFromTool(name, args, outcome.response)
        KoraLog.tool(name, args, outcome.response, elapsed)
        return outcome
    }
}
