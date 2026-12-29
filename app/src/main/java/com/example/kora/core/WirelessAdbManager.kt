package com.example.kora.core

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import android.view.accessibility.AccessibilityNodeInfo
import androidx.core.app.NotificationCompat
import androidx.core.app.RemoteInput
import com.example.kora.MainActivity
import com.example.kora.accessibility.KoraAccessibilityService
import com.example.kora.adb.AdbConnection
import com.example.kora.adb.AdbPairing
import com.example.kora.adb.AndroidAdb
import com.example.kora.adb.NsdAdbServiceFinder
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

sealed interface WirelessAdbState {
    data object NotPaired : WirelessAdbState
    data object WaitingForCode : WirelessAdbState
    data object Connecting : WirelessAdbState
    data object Ready : WirelessAdbState
    data class Failed(val reason: String) : WirelessAdbState

    val label: String
        get() = when (this) {
            NotPaired -> "Not paired"
            WaitingForCode -> "Enter code"
            Connecting -> "Connecting..."
            Ready -> "Ready"
            is Failed -> "Failed"
        }
}

/**
 * Full Wireless Debugging TLS/mDNS/SPAKE2 pairing manager ported from Mika's adb/ stack.
 * Shows an inline pairing-code notification, pairs via NsdManager + AdbPairing,
 * connects via AdbConnection, and auto-provisions WRITE_SECURE_SETTINGS + battery whitelist.
 */
object WirelessAdbManager {
    const val ACTION_PAIR_CODE = "com.example.kora.ACTION_PAIR_CODE"
    const val KEY_PAIR_CODE = "pair_code"
    private const val CHANNEL_ID = "kora_pairing"
    private const val NOTIF_ID = 2001
    private const val PREFS = "kora_wireless_adb"
    private const val KEY_PAIRED = "paired"

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var readerJob: Job? = null
    @Volatile
    private var activeConn: AdbConnection? = null
    private val _state = MutableStateFlow<WirelessAdbState>(WirelessAdbState.NotPaired)
    val state: StateFlow<WirelessAdbState> = _state.asStateFlow()

    private val CODE_REGEX = Regex("""\d{6}""")
    private val IPV4_PORT_REGEX = Regex("""(?<![\w.:])(\d{1,3})\.(\d{1,3})\.(\d{1,3})\.(\d{1,3}):(\d{1,5})(?![\w.:])""")
    private val IPV6_PORT_REGEX = Regex("""\[[0-9A-Fa-f]*:[0-9A-Fa-f:.]*(?:%[\w.]+)?]:(\d{1,5})(?![\w.:])""")

    fun isPaired(context: Context): Boolean =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getBoolean(KEY_PAIRED, false) && AndroidAdb.hasKey(context)

    fun init(context: Context) {
        _state.value = if (isPaired(context)) WirelessAdbState.NotPaired else WirelessAdbState.NotPaired
        // Do not open the ADB socket on cold start so reopening Kora never spams Android's notification.
    }

    /** Shows inline pairing-code notification, auto-navigates to Pairing Code dialog, and auto-reads the 6-digit code. */
    fun startPairing(context: Context) {
        val app = context.applicationContext
        _state.value = WirelessAdbState.WaitingForCode
        showPairingNotification(app)
        startAutoCodeReader(app)
        WirelessDebuggingHelper.openDeveloperOptions(app)
        startAutoNavigator(app)
    }

    /** Automatically navigates Developer options -> Wireless debugging -> Pair device with pairing code via Accessibility. */
    private fun startAutoNavigator(app: Context) {
        scope.launch {
            delay(700L)
            val deadline = System.currentTimeMillis() + 35_000L
            var tappedWireless = false
            var tappedPair = false
            var scrolls = 0
            while (isActive && System.currentTimeMillis() < deadline && _state.value == WirelessAdbState.WaitingForCode) {
                val svc = KoraAccessibilityService.instance ?: run { delay(400L); continue }
                val root = runCatching { svc.rootInActiveWindow }.getOrNull() ?: run { delay(400L); continue }
                val pkg = root.packageName?.toString().orEmpty()
                if (!pkg.contains("settings", ignoreCase = true)) {
                    delay(400L)
                    continue
                }

                // Step 2: If already on Wireless debugging screen, tap "Pair device with pairing code"
                if (!tappedPair) {
                    val pairNode = findClickableByText(root, listOf("Pair device with pairing code", "pairing code"))
                    if (pairNode != null) {
                        val clicked = performClickOrTap(svc, pairNode)
                        if (clicked) {
                            tappedPair = true
                            KoraLog.warn("adb", "Auto-tapped 'Pair device with pairing code'")
                            return@launch
                        }
                    }
                }

                // Step 1: On Developer options screen, find and open "Wireless debugging"
                if (!tappedWireless) {
                    val wifiNode = findClickableByText(root, listOf("Wireless debugging"))
                    if (wifiNode != null) {
                        val clicked = performClickOrTap(svc, wifiNode)
                        if (clicked) {
                            tappedWireless = true
                            KoraLog.warn("adb", "Auto-tapped 'Wireless debugging'")
                            delay(900L)
                            continue
                        }
                    } else if (scrolls < 8) {
                        val (sw, sh) = KoraAccessibilityService.screenSize(svc)
                        svc.swipe(sw * 0.5f, sh * 0.78f, sw * 0.5f, sh * 0.25f, 300L)
                        scrolls++
                        delay(600L)
                        continue
                    }
                }
                delay(450L)
            }
        }
    }

    private fun findClickableByText(root: AccessibilityNodeInfo, keywords: List<String>): AccessibilityNodeInfo? {
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue.add(root)
        var visited = 0
        while (queue.isNotEmpty() && visited < 350) {
            val n = queue.removeFirst()
            visited++
            val t = n.text?.toString().orEmpty().trim()
            val d = n.contentDescription?.toString().orEmpty().trim()
            val combined = "$t $d".lowercase()
            if (keywords.any { kw -> combined.contains(kw.lowercase()) }) {
                return n
            }
            for (i in 0 until n.childCount) {
                n.getChild(i)?.let { queue.add(it) }
            }
        }
        return null
    }

    private suspend fun performClickOrTap(svc: KoraAccessibilityService, node: AccessibilityNodeInfo): Boolean {
        var cur: AccessibilityNodeInfo? = node
        var depth = 0
        while (cur != null && depth < 4) {
            if (cur.isClickable && cur.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return true
            cur = cur.parent
            depth++
        }
        val r = android.graphics.Rect()
        node.getBoundsInScreen(r)
        if (r.width() > 0 && r.height() > 0) {
            return svc.tap(r.centerX().toFloat(), r.centerY().toFloat())
        }
        return false
    }

    /** Direct port of Mika's PairingCodeReader + PairingScreen: reads the 6-digit code & port straight from the Settings pairing dialog. */
    private fun startAutoCodeReader(app: Context) {
        readerJob?.cancel()
        readerJob = scope.launch {
            val tried = mutableSetOf<String>()
            val deadline = System.currentTimeMillis() + 120_000L
            while (isActive && System.currentTimeMillis() < deadline && _state.value == WirelessAdbState.WaitingForCode) {
                val svc = KoraAccessibilityService.instance
                if (svc != null) {
                    val reading = readPairingWindow(svc)
                    val code = reading.first
                    if (code != null && code !in tried) {
                        tried += code
                        KoraLog.warn("adb", "Auto-read pairing code from Settings popup (port=${reading.second ?: "mDNS"})")
                        submitPairingCodeInternal(app, code, reading.second)
                        return@launch
                    }
                }
                delay(350L)
            }
        }
    }

    private fun readPairingWindow(svc: KoraAccessibilityService): Pair<String?, Int?> {
        val windows = runCatching { svc.windows }.getOrNull().orEmpty()
        for (w in windows) {
            val root = runCatching { w.root }.getOrNull() ?: continue
            val pkg = root.packageName?.toString().orEmpty()
            if (!pkg.contains("settings", ignoreCase = true)) continue
            val texts = mutableListOf<String>()
            collectTexts(root, texts, 0)
            val codes = texts.mapNotNull { t -> t.filterNot { it.isWhitespace() }.takeIf { CODE_REGEX.matches(it) } }.toSet()
            val ports = texts.flatMap { extractPorts(it) }.toSet()
            val code = codes.singleOrNull()
            if (code != null) {
                return code to ports.singleOrNull()
            }
        }
        return null to null
    }

    private fun collectTexts(node: AccessibilityNodeInfo?, out: MutableList<String>, depth: Int) {
        if (node == null || depth > 14 || out.size >= 300) return
        node.text?.toString()?.takeIf { it.isNotBlank() }?.let { out.add(it) }
        for (i in 0 until node.childCount) {
            collectTexts(node.getChild(i), out, depth + 1)
        }
    }

    private fun extractPorts(text: String): List<Int> {
        val v4 = IPV4_PORT_REGEX.findAll(text)
            .filter { m -> (1..4).all { m.groupValues[it].toIntOrNull()?.let { n -> n <= 255 } == true } }
            .map { it.groupValues[5] }
        val v6 = IPV6_PORT_REGEX.findAll(text).map { it.groupValues[1] }
        return (v4 + v6).mapNotNull { p -> p.toIntOrNull()?.takeIf { it in 1..65535 } }.toList()
    }

    fun submitPairingCode(context: Context, rawCode: String) {
        val code = rawCode.filter { it.isDigit() }
        if (code.length < 6) {
            _state.value = WirelessAdbState.Failed("Enter the 6-digit pairing code")
            return
        }
        readerJob?.cancel()
        val app = context.applicationContext
        scope.launch {
            submitPairingCodeInternal(app, code, null)
        }
    }

    private suspend fun submitPairingCodeInternal(app: Context, code: String, screenPort: Int?) {
        _state.value = WirelessAdbState.Connecting
        dismissNotification(app)
        runCatching {
            val finder = NsdAdbServiceFinder(app)
            val pairPort = screenPort
                ?: finder.findPorts("_adb-tls-pairing._tcp", timeoutMs = 10_000L).firstOrNull()
                ?: error("Pairing port not found. Keep the pairing dialog open.")
            val identity = AndroidAdb.pairingIdentity(app)
            val tls = AndroidAdb.tls(identity)
            AdbPairing(tls).pair("127.0.0.1", pairPort, code)

            app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit().putBoolean(KEY_PAIRED, true).apply()
            KoraLog.warn("adb", "Wireless pairing succeeded on port $pairPort")

            connectAndProvision(app, finder)
            showReadyNotification(app)
            returnToKora(app)
        }.onFailure { e ->
            val msg = e.message ?: e.javaClass.simpleName
            KoraLog.warn("adb", "Wireless pairing failed: $msg")
            _state.value = WirelessAdbState.Failed(msg)
        }
    }

    fun connectIfPaired(context: Context) {
        val app = context.applicationContext
        if (!isPaired(app)) {
            _state.value = WirelessAdbState.NotPaired
            return
        }
        if (_state.value == WirelessAdbState.Connecting) return
        _state.value = WirelessAdbState.Connecting
        scope.launch {
            runCatching {
                connectAndProvision(app, NsdAdbServiceFinder(app))
            }.onFailure { e ->
                val msg = e.message ?: e.javaClass.simpleName
                KoraLog.warn("adb", "Wireless connect failed: $msg")
                _state.value = WirelessAdbState.Failed(msg)
            }
        }
    }

    fun unpair(context: Context) {
        val app = context.applicationContext
        dismissNotification(app)
        runCatching { activeConn?.close() }
        activeConn = null
        app.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY_PAIRED, false).apply()
        runCatching { AndroidAdb.forget(app) }
        _state.value = WirelessAdbState.NotPaired
        KoraLog.warn("adb", "Wireless debugging unpaired")
    }

    private suspend fun connectAndProvision(app: Context, finder: NsdAdbServiceFinder) {
        var lastError: Throwable? = null
        var conn: AdbConnection? = null
        var connectedPort = -1

        // Try up to 2 discovery passes:
        // 1) mDNS (_adb-tls-connect._tcp)
        // 2) Direct IP:PORT read from Wireless debugging screen
        // 3) LocalPortScan (NIO sweep on 127.0.0.1 probing CNXN -> STLS) when ColorOS hides both mDNS and Settings.
        val tried = mutableSetOf<Int>()
        for (attempt in 0..1) {
            val mdnsPorts = finder.findPorts("_adb-tls-connect._tcp", timeoutMs = 4_500L).distinct().reversed()
            val screenPorts = if (mdnsPorts.isEmpty()) readConnectPortsFromScreen() else emptyList()
            var ports = (mdnsPorts + screenPorts).filter { it !in tried }.distinct()
            if (ports.isEmpty()) {
                val scan = com.example.kora.adb.LocalPortScan(
                    scanner = com.example.kora.adb.NioPortScanner(),
                    hosts = { listOf("127.0.0.1") },
                    budgetMs = 6_000L,
                ).scan(tried)
                ports = scan.endpoints.map { it.port }.distinct()
            }
            if (ports.isEmpty()) {
                lastError = IllegalStateException("Wireless debugging connect port not found")
            } else {
                val tls = AndroidAdb.tls(AndroidAdb.identity(app))
                for (port in ports) {
                    tried.add(port)
                    runCatching { AdbConnection.open("127.0.0.1", port, tls) }
                        .onSuccess {
                            conn = it
                            connectedPort = port
                        }
                        .onFailure { e -> lastError = e }
                    if (conn != null) break
                }
            }
            if (conn != null) break
            if (attempt == 0) delay(500L)
        }

        val adb = conn ?: throw (lastError ?: IllegalStateException("Could not connect to Wireless debugging"))
        runCatching { activeConn?.close() }
        activeConn = adb
        val pkg = app.packageName
        val cmd = "shell:pm grant $pkg android.permission.WRITE_SECURE_SETTINGS; " +
            "appops set $pkg ACCESS_RESTRICTED_SETTINGS allow; " +
            "dumpsys deviceidle whitelist +$pkg"
        runCatching { adb.open(cmd).use { } }
        if (!ShizukuHelper.status.value.running) {
            val shizukuCmd = "shell:LIB=$(ls /data/app/*/moe.shizuku.privileged.api-*/lib/arm64/libshizuku.so 2>/dev/null | head -n 1); " +
                "if [ -n \"\$LIB\" ]; then \"\$LIB\" >/dev/null 2>&1 & echo started; else echo missing; fi"
            runCatching { adb.open(shizukuCmd).use { } }
                .onSuccess {
                    KoraLog.warn("shizuku", "Requested Shizuku server start via Wireless ADB")
                    delay(1_500L)
                    ShizukuHelper.autoBindIfReady()
                }
        }
        RecoveryManager.refresh(app)
        _state.value = WirelessAdbState.Ready
        KoraLog.warn("adb", "Wireless ADB persistent connection ready on port $connectedPort")
    }

    private fun readConnectPortsFromScreen(): List<Int> {
        val svc = com.example.kora.accessibility.KoraAccessibilityService.instance ?: return emptyList()
        val snap = runCatching { svc.snapshot() }.getOrNull() ?: return emptyList()
        val regex = Regex("""\b\d{1,3}(?:\.\d{1,3}){3}:(\d{4,5})\b""")
        return snap.elements.flatMap { e ->
            regex.findAll(e.label).mapNotNull { it.groupValues[1].toIntOrNull() }
        }.filter { it in 1024..65535 }.distinct()
    }

    private fun showPairingNotification(context: Context) {
        val nm = context.getSystemService(NotificationManager::class.java) ?: return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val ch = NotificationChannel(CHANNEL_ID, "Wireless Pairing", NotificationManager.IMPORTANCE_HIGH)
            nm.createNotificationChannel(ch)
        }
        val remoteInput = RemoteInput.Builder(KEY_PAIR_CODE)
            .setLabel("6-digit pairing code")
            .build()
        val intent = Intent(context, PairingCodeReceiver::class.java).apply { action = ACTION_PAIR_CODE }
        val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE
        } else PendingIntent.FLAG_UPDATE_CURRENT
        val pi = PendingIntent.getBroadcast(context, 1, intent, flags)
        val action = NotificationCompat.Action.Builder(
            android.R.drawable.ic_menu_send,
            "Enter code",
            pi,
        ).addRemoteInput(remoteInput).build()

        val notif = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(com.example.kora.R.mipmap.ic_launcher_round)
            .setLargeIcon(com.example.kora.KoraApp.notificationLogo(context))
            .setContentTitle("Kora Wireless Pairing")
            .setContentText("Tap Wireless debugging → Pair device with pairing code, then enter it here.")
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setOngoing(true)
            .addAction(action)
            .build()
        nm.notify(NOTIF_ID, notif)
    }

    private fun showReadyNotification(context: Context) {
        val nm = context.getSystemService(NotificationManager::class.java) ?: return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val ch = NotificationChannel(CHANNEL_ID, "Wireless Pairing", NotificationManager.IMPORTANCE_HIGH)
            nm.createNotificationChannel(ch)
        }
        val pi = PendingIntent.getActivity(
            context,
            2,
            Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_NEW_TASK),
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            else PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val notif = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(com.example.kora.R.mipmap.ic_launcher_round)
            .setLargeIcon(com.example.kora.KoraApp.notificationLogo(context))
            .setContentTitle("Kora Phone control is ready")
            .setContentText("Wireless debugging paired and auto-recovery enabled.")
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .setContentIntent(pi)
            .build()
        nm.notify(NOTIF_ID, notif)
    }

    private fun returnToKora(app: Context) {
        val svc = KoraAccessibilityService.instance
        val intent = Intent(app, MainActivity::class.java).addFlags(
            Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP,
        )
        runCatching { (svc ?: app).startActivity(intent) }
    }

    private fun dismissNotification(context: Context) {
        context.getSystemService(NotificationManager::class.java)?.cancel(NOTIF_ID)
    }
}
