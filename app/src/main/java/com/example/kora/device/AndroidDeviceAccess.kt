package com.example.kora.device

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.app.KeyguardManager
import android.content.Context
import android.content.Intent
import android.graphics.Path
import android.graphics.Rect
import android.os.Build
import android.os.SystemClock
import android.os.UserManager
import android.text.InputType
import android.util.Log
import android.view.Display
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import com.example.kora.accessibility.KoraAccessibilityService
import com.example.kora.core.DeviceAccessSettings
import com.example.kora.core.DeviceUnlockInput
import com.example.kora.core.KeepAwakeLease
import com.example.kora.core.KeystoreKeyCipher
import com.example.kora.core.ShizukuHelper
import com.example.kora.core.device.CredentialKind
import com.example.kora.core.device.CredentialProbe
import com.example.kora.core.device.DeviceAccess
import com.example.kora.core.device.DeviceAccessPort
import com.example.kora.core.device.DeviceCredential
import com.example.kora.core.device.DeviceState
import com.example.kora.shell.IKoraShell
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import kotlin.coroutines.resume

/** App-level singleton instance for Device Access and unlocking. */
class AndroidDeviceAccess(context: Context, helper: () -> IKoraShell?) {
    val settings = DeviceAccessSettings(File(context.filesDir, "settings"), KeystoreKeyCipher("kora-device-access"))
    val access = DeviceAccess(AndroidDeviceAccessPort(context, helper), settings)
}

internal class AndroidDeviceAccessPort(private val context: Context, private val helper: () -> IKoraShell?) : DeviceAccessPort {
    private val mainScreen = MainScreen(context)
    private val keyguard = context.getSystemService(KeyguardManager::class.java)
    private val user = context.getSystemService(UserManager::class.java)
    private val strategyPrefs = context.getSharedPreferences("kora_unlock_strategy", Context.MODE_PRIVATE)
    private val trace = java.util.concurrent.CopyOnWriteArrayList<String>()
    @Volatile
    private var lastRevealTag: String? = null
    private val unlockInput = DeviceUnlockInput(
        context = context,
        inject = { event ->
            val h = helper() ?: return@DeviceUnlockInput false
            runCatching { h.injectInputEvent(event, -1) }.getOrDefault(false)
        },
        injectTo = { event, targetUid ->
            val h = helper() ?: return@DeviceUnlockInput false
            runCatching { h.injectInputEvent(event, targetUid) }.getOrDefault(false)
        },
        command = { args ->
            val h = helper() ?: return@DeviceUnlockInput false
            execOk(h, args.joinToString(" ") { shellQuote(it) })
        },
        wakeMain = {
            runCatching {
                val intent = Intent(context, KoraLockscreenActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                context.startActivity(intent)
                true
            }.getOrDefault(false)
        },
        onTrace = { trace += it },
    )

    override fun consumeTrace(): List<String> = trace.toList().also {
        trace.clear()
        lastRevealTag = null
    }

    private fun strategyKey(kind: CredentialKind): String =
        "${Build.MANUFACTURER}|${Build.MODEL}|${Build.VERSION.SDK_INT}|${kind.name}"

    override fun preferredReveal(kind: CredentialKind): String? =
        strategyPrefs.getString(strategyKey(kind), null)

    override fun recordSuccess(kind: CredentialKind) {
        val winningReveal = lastRevealTag ?: return
        strategyPrefs.edit().putString(strategyKey(kind), winningReveal).apply()
    }

    override suspend fun state() = withContext(Dispatchers.IO) {
        // Wait for an in-flight Shizuku UserService bind instead of failing immediately with helper_unavailable.
        val shell = helper() ?: ShizukuHelper.awaitShell()
        DeviceState(mainScreen.on, keyguard.isKeyguardLocked, keyguard.isDeviceLocked,
            keyguard.isDeviceSecure, shell != null, user.isUserUnlocked)
    }

    override suspend fun wake(): Boolean = withContext(Dispatchers.IO) {
        KeepAwakeLease(context, "kora:wake").use { lease ->
            lease.acquire(3_000)
            unlockInput.wake() || unlockInput.shellStreamWake()
        }
    }

    override suspend fun dismiss(): Boolean = withContext(Dispatchers.IO) {
        val ok = unlockInput.dismiss()
        trace += "Dismiss: wm dismiss-keyguard (${if (ok) "ok" else "failed"})"
        ok
    }

    override suspend fun revealCredentialFromLockscreen(afterWake: Boolean, authorized: () -> Boolean): Boolean =
        withContext(Dispatchers.IO) {
            if (!CredentialUnlock.supported()) return@withContext false
            val service = KoraAccessibilityService.instance ?: return@withContext false
            val deadline = SystemClock.elapsedRealtime() + if (afterWake) PANEL_WAIT_MS else 0
            fun active() = mainScreen.on && keyguard.isKeyguardLocked && keyguard.isDeviceLocked && keyguard.isDeviceSecure
            val action = AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_UP.id
            do {
                if (!authorized() || !active()) return@withContext false
                val panel = runCatching {
                    val window = service.windowsOn(Display.DEFAULT_DISPLAY).singleOrNull { it.isFocused }
                        ?: return@runCatching null
                    val root = window.root ?: return@runCatching null
                    if (root.packageName?.toString() != SYSTEM_UI) return@runCatching null
                    root.findAccessibilityNodeInfosByViewId(NOTIFICATION_PANEL)?.singleOrNull { node ->
                        node.packageName?.toString() == SYSTEM_UI && node.viewIdResourceName == NOTIFICATION_PANEL &&
                            node.windowId == window.id && node.isVisibleToUser && node.isEnabled &&
                            node.actionList.any { it.id == action }
                    }
                }.getOrNull()
                if (panel != null) {
                    val ok = authorized() && active() &&
                        runCatching { panel.performAction(action) }.getOrDefault(false)
                    if (ok) trace += "Reveal: Notification panel ACTION_SCROLL_UP"
                    return@withContext ok
                }
                val remaining = deadline - SystemClock.elapsedRealtime()
                if (remaining <= 0) return@withContext false
                delay(minOf(PANEL_POLL_MS, remaining))
            } while (SystemClock.elapsedRealtime() < deadline)
            false
        }

    override suspend fun revealCredential(): Boolean = withContext(Dispatchers.IO) {
        // Android's `input swipe` constructs full MotionEvent PointerProperties/Coords, so prefer it on OEM ROMs.
        val ok = unlockInput.shellStreamReveal(0.85f, 0.20f, 150) || unlockInput.reveal(0.85f, 0.20f, 6, 24L)
        if (ok) lastRevealTag = "swipe_fast"
        ok
    }

    override suspend fun revealCredentialSlow(): Boolean = withContext(Dispatchers.IO) {
        val ok = unlockInput.shellStreamReveal(0.82f, 0.12f, 350) || unlockInput.reveal(0.82f, 0.12f, 10, 32L)
        if (ok) lastRevealTag = "swipe_slow"
        ok
    }

    override suspend fun revealCredentialFallback(): Boolean = withContext(Dispatchers.IO) {
        if (!CredentialUnlock.supported()) return@withContext false
        if (!mainScreen.on || !keyguard.isKeyguardLocked || !keyguard.isDeviceLocked) return@withContext false
        val service = KoraAccessibilityService.instance ?: return@withContext false
        for (keyguardRoot in keyguardRoots(service).roots) {
            val root = keyguardRoot.root
            val windowBounds = keyguardRoot.bounds
            val candidates = mutableListOf<KeyguardReveal.Candidate>()
            fun visit(n: AccessibilityNodeInfo, depth: Int) {
                if (depth > 40) return
                val sim = "sim" in n.viewIdResourceName.orEmpty().lowercase()
                if (n.isVisibleToUser && !sim && n.isEnabled && n.isClickable) {
                    val digit = KeyguardFields.digitKey(n.text?.toString(), n.contentDescription?.toString()) != null
                    val b = Rect().also(n::getBoundsInScreen)
                    candidates += KeyguardReveal.Candidate(
                        KeyguardReveal.Bounds(b.left, b.top, b.right, b.bottom), clickable = true, digit = digit)
                }
                for (i in 0 until n.childCount) n.getChild(i)?.let { visit(it, depth + 1) }
            }
            visit(root, 0)
            val target = KeyguardReveal.fallbackTarget(candidates,
                KeyguardReveal.Bounds(windowBounds.left, windowBounds.top, windowBounds.right, windowBounds.bottom),
                MIN_FALLBACK_AREA_FRACTION)
            if (target != null) {
                val (cx, cy) = KeyguardReveal.center(target)
                val shellTapOk = runCatching {
                    val h = helper() ?: return@runCatching false
                    execOk(h, "input tap $cx $cy")
                }.getOrDefault(false)
                if (shellTapOk) {
                    trace += "RevealFallback: shell input tap ($cx,$cy)"
                    return@withContext true
                }
                if (unlockInput.tap(cx, cy)) return@withContext true
            }

            // Layer 2 Fallback: Visual Text Prompt Matching on Custom OEM ROMs
            val ocrTarget = KeyguardOcrFallback.findUnlockPromptTarget(keyguardRoot.root, keyguardRoot.bounds)
            if (ocrTarget != null) {
                val (ox, oy) = ocrTarget
                val shellTapOk = runCatching {
                    val h = helper() ?: return@runCatching false
                    execOk(h, "input tap $ox $oy")
                }.getOrDefault(false)
                if (shellTapOk) {
                    trace += "RevealFallback: text prompt tap ($ox,$oy)"
                    return@withContext true
                }
                if (unlockInput.tap(ox, oy)) return@withContext true
            }
        }
        false
    }

    override suspend fun probeCredential(kind: CredentialKind): CredentialProbe? = withContext(Dispatchers.IO) {
        val scan = scanCredentialFields() ?: return@withContext null
        val matching = scan.targets.filter { it.kind == kind }
        val ready = matching.singleOrNull()?.let { (field, window) ->
            if (field == null) window.focused else field.isFocused ||
                field.performAction(AccessibilityNodeInfo.ACTION_FOCUS) ||
                field.performAction(AccessibilityNodeInfo.ACTION_CLICK) || window.focused
        } ?: false
        val detected = scan.targets.singleOrNull()?.kind
        if (ready) trace += "Probe: ${detected?.name ?: kind.name} ready (matches=${matching.size})"
        CredentialProbe(ready, detected, scan.diagnostics + KeyguardDiagnostics.probe(matching.size, detected, ready),
            lockoutDetected = scan.lockoutDetected)
    }

    private data class CredentialTarget(val node: AccessibilityNodeInfo?, val window: KeyguardRoot, val kind: CredentialKind)

    private class KeyguardRoot(val window: AccessibilityWindowInfo?, val root: AccessibilityNodeInfo) {
        val bounds: Rect = Rect().also { if (window != null) window.getBoundsInScreen(it) else root.getBoundsInScreen(it) }
        val focused: Boolean get() = window?.isFocused ?: false
    }

    private class KeyguardRootScan(val roots: List<KeyguardRoot>, val displayWindows: List<AccessibilityWindowInfo>,
        val diagnostic: String)

    private fun keyguardRoots(service: KoraAccessibilityService): KeyguardRootScan {
        val displayWindows = service.windowsOn(Display.DEFAULT_DISPLAY)
        val displayIds = listOf(Display.DEFAULT_DISPLAY)
        var legacyCount = 0
        var activePackage: CharSequence? = null
        fun rootsOf(windows: List<AccessibilityWindowInfo>) = windows.mapNotNull { w -> w.root?.let { KeyguardRoot(w, it) } }
        val pick = KeyguardRoots.pick(
            display = rootsOf(displayWindows),
            legacy = {
                @Suppress("DEPRECATION")
                val legacy = runCatching { service.windows.orEmpty() }.getOrDefault(emptyList())
                legacyCount = legacy.size
                rootsOf(legacy)
            },
            activeRoot = {
                runCatching { service.rootInActiveWindow }.getOrNull()?.let { root ->
                    activePackage = root.packageName
                    KeyguardRoot(runCatching { root.window }.getOrNull(), root)
                }
            },
            systemUi = { KeyguardFields.isKeyguardPackage(it.root.packageName) },
        )
        val diagnostic = KeyguardDiagnostics.source(pick.source.tag, displayIds, legacyCount, activePackage)
        if (pick.source != KeyguardRoots.Source.Display) Log.i(TAG, "keyguard: $diagnostic")
        return KeyguardRootScan(pick.roots, displayWindows, diagnostic)
    }

    private data class CredentialScan(
        val targets: List<CredentialTarget>,
        val diagnostics: List<String>,
        val lockoutDetected: Boolean = false,
    )

    private fun scanCredentialFields(): CredentialScan? {
        if (!mainScreen.on || !keyguard.isKeyguardLocked || !keyguard.isDeviceLocked) return null
        if (!CredentialUnlock.supported()) {
            return CredentialScan(emptyList(), listOf("api_below_33"))
        }
        val service = KoraAccessibilityService.instance
            ?: return CredentialScan(emptyList(), listOf("accessibility_unavailable")).also {
                Log.i(TAG, "keyguard: accessibility off")
            }
        val fields = mutableListOf<CredentialTarget>()
        val pinPads = mutableListOf<CredentialTarget>()
        val patternViews = mutableListOf<CredentialTarget>()
        val diagnostics = mutableListOf<String>()
        var passwordNodes = 0
        var lockoutDetected = false
        val scan = keyguardRoots(service)
        val windows = scan.displayWindows
        diagnostics += "display_windows=${windows.size}"
        windows.take(MAX_WINDOW_DIAGNOSTICS).forEachIndexed { index, window ->
            diagnostics += KeyguardDiagnostics.windowInfo(index, window.type, window.root?.packageName,
                window.isFocused, window.isActive)
        }
        val systemUi = scan.roots
        diagnostics += "systemui_windows=${systemUi.size}"
        diagnostics += scan.diagnostic
        for ((windowIndex, window) in systemUi.withIndex()) {
            val root = window.root
            val digits = mutableSetOf<Char>()
            val candidates = mutableListOf<AccessibilityNodeInfo>()
            val padKeys = mutableListOf<KeyguardPinPad.DigitKey>()
            fun visit(n: AccessibilityNodeInfo, depth: Int, sim: Boolean = false) {
                if (depth > 40) return
                val id = n.viewIdResourceName.orEmpty()
                val simChallenge = sim || "sim" in id.lowercase()
                if (n.isVisibleToUser && !simChallenge) {
                    if (!lockoutDetected && (KeyguardFields.isLockoutText(n.text) || KeyguardFields.isLockoutText(n.contentDescription))) {
                        lockoutDetected = true
                    }
                    val lowerId = id.lowercase()
                    val className = n.className?.toString().orEmpty()
                    if (id == "$SYSTEM_UI:id/lockPatternView" ||
                        "lockpattern" in lowerId ||
                        ("pattern" in lowerId && "lock" in lowerId) ||
                        "LockPatternView" in className
                    ) {
                        val pb = Rect().also(n::getBoundsInScreen)
                        if (pb.width() >= 150 && pb.height() >= 150) {
                            patternViews += CredentialTarget(n, window, CredentialKind.Pattern)
                        }
                    }
                    if (n.isPassword) candidates += n
                    else KeyguardFields.digitKey(n.text?.toString(), n.contentDescription?.toString())?.let { digit ->
                        digits += digit
                        if (n.isEnabled && (n.isClickable || n.isFocusable)) {
                            val bounds = Rect().also(n::getBoundsInScreen)
                            padKeys += KeyguardPinPad.DigitKey(digit,
                                KeyguardPinPad.Bounds(bounds.left, bounds.top, bounds.right, bounds.bottom))
                        }
                    }
                }
                for (i in 0 until n.childCount) n.getChild(i)?.let { visit(it, depth + 1) }
            }
            visit(root, 0)
            passwordNodes += candidates.size
            val pad = KeyguardFields.isDigitPad(digits)
            val bounds = window.bounds
            val pinLayout = KeyguardPinPad.matches(padKeys,
                KeyguardPinPad.Bounds(bounds.left, bounds.top, bounds.right, bounds.bottom))
            diagnostics += KeyguardDiagnostics.window(windowIndex, window.focused, candidates.size,
                digits.size, padKeys.size, pinLayout)
            for (n in candidates) {
                val cls = n.inputType and InputType.TYPE_MASK_CLASS
                val numeric = cls == InputType.TYPE_CLASS_NUMBER
                val untyped = n.inputType == InputType.TYPE_NULL
                val kind = CredentialKind.entries.singleOrNull { kind ->
                    KeyguardFields.matches(kind, n.viewIdResourceName.orEmpty(), n.className?.toString().orEmpty(), n.isPassword,
                        n.isEditable, numeric = numeric, untyped = untyped, digitPad = pad)
                }
                if (diagnostics.count { it.startsWith("field[") } < MAX_FIELD_DIAGNOSTICS) {
                    diagnostics += KeyguardDiagnostics.field(n.viewIdResourceName, n.className, n.isEditable,
                        numeric, untyped, pad, n.isFocused, kind)
                }
                if (kind != null) fields += CredentialTarget(n, window, kind)
            }
            if (pinLayout) pinPads += CredentialTarget(null, window, CredentialKind.Pin)
        }
        val bestPattern = patternViews.maxByOrNull { target ->
            val r = Rect().also { target.node?.getBoundsInScreen(it) }
            r.width().toLong() * r.height().toLong()
        }
        val targets = when {
            passwordNodes > 0 -> fields
            bestPattern != null -> listOf(bestPattern)
            else -> pinPads
        }
        return CredentialScan(targets, diagnostics.take(MAX_DIAGNOSTICS), lockoutDetected)
    }

    override suspend fun enter(credential: DeviceCredential): Boolean {
        if (helper() == null) return false
        return withContext(Dispatchers.IO) {
            KeepAwakeLease(context, "kora:unlock_enter").use { lease ->
                lease.acquire(6_000)
                if (credential.kind == CredentialKind.Pattern) {
                    return@withContext enterPattern(credential)
                }
                val clear = residualClear(credential.kind)
                val bytes = ByteArray(credential.value.size) { credential.value[it].code.toByte() }
                try {
                    if (unlockInput.enter(credential.kind.ordinal, bytes, clear)) {
                        return@withContext true
                    }
                    unlockInput.shellStreamEnter(credential.kind, String(credential.value))
                } finally {
                    bytes.fill(0)
                }
            }
        }
    }

    private fun patternPoints(bounds: Rect, digits: CharArray, insetFraction: Float = 0f): List<Pair<Float, Float>> {
        val rawSide = minOf(bounds.width(), bounds.height()).toFloat()
        val inset = rawSide * insetFraction
        val side = (rawSide - inset * 2f).coerceAtLeast(1f)
        val cell = side / 3f
        val left = bounds.left + (bounds.width() - side) / 2f
        val top = bounds.top + (bounds.height() - side) / 2f
        return digits.map { ch ->
            val idx = ch - '0'
            val col = idx % 3
            val row = idx / 3
            (left + (col + 0.5f) * cell) to (top + (row + 0.5f) * cell)
        }
    }

    private suspend fun enterPattern(credential: DeviceCredential): Boolean {
        val target = scanCredentialFields()?.targets?.firstOrNull { it.kind == CredentialKind.Pattern }
            ?: run {
                trace += "Entry: Pattern view not found"
                return false
            }
        val bounds = Rect().also { target.node?.getBoundsInScreen(it) }
        if (bounds.width() < 150 || bounds.height() < 150) {
            trace += "Entry: Pattern view bounds invalid"
            return false
        }
        // Standard AOSP LockPatternView centers a square 3x3 grid inside its bounds.
        val points = patternPoints(bounds, credential.value, insetFraction = 0f)
        if (points.size < 4) return false

        // Primary: AccessibilityService.dispatchGesture draws one continuous multi-turn stroke.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            val service = KoraAccessibilityService.instance
            if (service != null) {
                val path = Path().apply {
                    moveTo(points.first().first, points.first().second)
                    for (i in 1 until points.size) {
                        lineTo(points[i].first, points[i].second)
                    }
                }
                val durationMs = (180L * (points.size - 1)).coerceIn(350L, 1_200L)
                val gesture = GestureDescription.Builder()
                    .addStroke(GestureDescription.StrokeDescription(path, 0L, durationMs))
                    .build()
                val completed = withTimeoutOrNull(3_000L) {
                    suspendCancellableCoroutine<Boolean> { cont ->
                        val dispatched = runCatching {
                            service.dispatchGesture(
                                gesture,
                                object : AccessibilityService.GestureResultCallback() {
                                    override fun onCompleted(gestureDescription: GestureDescription?) {
                                        if (cont.isActive) cont.resume(true)
                                    }

                                    override fun onCancelled(gestureDescription: GestureDescription?) {
                                        if (cont.isActive) cont.resume(false)
                                    }
                                },
                                null,
                            )
                        }.getOrDefault(false)
                        if (!dispatched && cont.isActive) cont.resume(false)
                    }
                } ?: false
                if (completed) {
                    trace += "Entry: dispatchGesture (Pattern, ${points.size} dots)"
                    return true
                }
            }
        }
        return unlockInput.drawPattern(points)
    }

    private fun execOk(h: IKoraShell, cmd: String): Boolean {
        val res = runCatching { h.exec(cmd) }.getOrNull() ?: return false
        return !res.startsWith("ERR")
    }

    private fun shellQuote(value: String): String = "'${value.replace("'", "'\\''")}'"

    private fun residualClear(kind: CredentialKind): Int {
        val target = scanCredentialFields()?.targets?.singleOrNull { it.kind == kind } ?: return 0
        val node = target.node ?: return 0
        val length = runCatching { node.text?.length ?: 0 }.getOrDefault(0)
        return length.coerceIn(0, MAX_CLEAR)
    }

    private companion object {
        const val TAG = "KoraDeviceAccess"
        const val SYSTEM_UI = "com.android.systemui"
        const val NOTIFICATION_PANEL = "$SYSTEM_UI:id/notification_panel"
        const val PANEL_WAIT_MS = 750L
        const val PANEL_POLL_MS = 100L
        const val MAX_WINDOW_DIAGNOSTICS = 6
        const val MAX_FIELD_DIAGNOSTICS = 8
        const val MAX_DIAGNOSTICS = 20
        const val MAX_CLEAR = 16
        const val MIN_FALLBACK_AREA_FRACTION = 0.08f
    }
}
