package com.example.kora.core

import android.app.KeyguardManager
import android.content.Context
import android.graphics.Point
import android.graphics.Rect
import android.os.Build
import android.os.PowerManager
import android.os.SystemClock
import android.view.InputDevice
import android.view.InputEvent
import android.view.KeyCharacterMap
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.WindowManager
import com.example.kora.core.device.CredentialKind
import com.example.kora.core.device.DeviceCredential
import com.example.kora.device.MainScreen

/**
 * Executes wake, lockscreen swipe reveal, tap, and credential key events specifically targeted to SystemUI.
 */
internal class DeviceUnlockInput(
    private val context: Context,
    private val inject: (InputEvent) -> Boolean,
    private val injectTo: (InputEvent, Int) -> Boolean,
    private val command: (List<String>) -> Boolean,
    private val wakeMain: () -> Boolean,
    private val onTrace: (String) -> Unit = {},
) {
    private val keyguard = context.getSystemService(KeyguardManager::class.java)
    private val power = context.getSystemService(PowerManager::class.java)
    private val mainScreen = MainScreen(context)
    private val systemUiUid: Int? by lazy { runCatching { context.packageManager.getPackageUid(SYSTEM_UI, 0) }.getOrNull() }

    @Suppress("DEPRECATION")
    fun wake(): Boolean {
        if (wakeMain()) { onTrace("Wake: KoraLockscreenActivity"); return true }
        val woken = runCatching {
            power.newWakeLock(PowerManager.SCREEN_BRIGHT_WAKE_LOCK or PowerManager.ACQUIRE_CAUSES_WAKEUP, "kora:wake").acquire(1_000)
        }.isSuccess
        if (woken) { onTrace("Wake: PowerManager.WakeLock"); return true }
        if (key(KeyEvent.KEYCODE_WAKEUP, send = inject)) { onTrace("Wake: KEYCODE_WAKEUP inject"); return true }
        if (command(listOf("input", "keyevent", "224"))) { onTrace("Wake: shell input keyevent 224"); return true }
        onTrace("Wake: failed")
        return false
    }

    fun dismiss(): Boolean = command(listOf("wm", "dismiss-keyguard")) || command(listOf("input", "keyevent", "82"))

    private fun screenBounds(): Rect {
        val wm = context.getSystemService(WindowManager::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) return wm.currentWindowMetrics.bounds
        val size = Point()
        @Suppress("DEPRECATION") wm.defaultDisplay.getRealSize(size)
        return Rect(0, 0, size.x, size.y)
    }

    fun reveal(startFraction: Float = 0.85f, endFraction: Float = 0.20f, steps: Int = 6, stepDelayMs: Long = 24L): Boolean {
        val target = systemUiUid ?: return false
        if (!mainScreen.on || !keyguard.isKeyguardLocked || !keyguard.isDeviceLocked) return false
        val bounds = runCatching { screenBounds() }.getOrNull() ?: return false
        val x = bounds.exactCenterX()
        val startY = bounds.top + bounds.height() * startFraction
        val endY = bounds.top + bounds.height() * endFraction
        val downAt = SystemClock.uptimeMillis()
        fun send(action: Int, at: Long, y: Float): Boolean {
            val event = MotionEvent.obtain(downAt, at, action, x, y, 0)
            return try {
                event.source = InputDevice.SOURCE_TOUCHSCREEN
                injectTo(event, target)
            } finally {
                event.recycle()
            }
        }
        if (!send(MotionEvent.ACTION_DOWN, downAt, startY)) return false
        var completed = false
        try {
            repeat(steps) { step ->
                if (!mainScreen.on || !keyguard.isKeyguardLocked || !keyguard.isDeviceLocked) return false
                SystemClock.sleep(stepDelayMs)
                val progress = (step + 1) / steps.toFloat()
                if (!send(MotionEvent.ACTION_MOVE, SystemClock.uptimeMillis(), startY + (endY - startY) * progress)) return false
            }
            if (!mainScreen.on || !keyguard.isKeyguardLocked || !keyguard.isDeviceLocked) return false
            completed = send(MotionEvent.ACTION_UP, SystemClock.uptimeMillis(), endY)
            if (completed) onTrace("Reveal: MotionEvent swipe (${(startFraction * 100).toInt()}%→${(endFraction * 100).toInt()}%)")
            return completed
        } finally {
            if (!completed) send(MotionEvent.ACTION_CANCEL, SystemClock.uptimeMillis(), endY)
        }
    }

    fun tap(x: Int, y: Int): Boolean {
        val target = systemUiUid ?: return false
        if (!mainScreen.on || !keyguard.isKeyguardLocked || !keyguard.isDeviceLocked) return false
        val downAt = SystemClock.uptimeMillis()
        fun send(action: Int, eventTime: Long): Boolean {
            val event = MotionEvent.obtain(downAt, eventTime, action, x.toFloat(), y.toFloat(), 0)
            return try {
                event.source = InputDevice.SOURCE_TOUCHSCREEN
                injectTo(event, target)
            } finally {
                event.recycle()
            }
        }
        if (!send(MotionEvent.ACTION_DOWN, downAt)) return false
        val ok = send(MotionEvent.ACTION_UP, downAt + TAP_MS)
        if (ok) onTrace("Tap: DeviceUnlockInput.tap ($x,$y)")
        return ok
    }

    fun enter(kind: Int, bytes: ByteArray, clear: Int = 0): Boolean {
        var chars = CharArray(0)
        var sent = false
        val target = systemUiUid
        val deadline = SystemClock.uptimeMillis() + 8_000
        fun toKeyguard(event: InputEvent): Boolean { sent = true; return injectTo(event, target!!) }
        try {
            if (target == null || !mainScreen.on || !keyguard.isKeyguardLocked || !keyguard.isDeviceLocked) return false
            val type = CredentialKind.entries.getOrNull(kind) ?: return false
            if (bytes.any { it.toInt() !in 32..126 }) return false
            chars = CharArray(bytes.size) { bytes[it].toInt().toChar() }
            if (!DeviceCredential.valid(type, chars)) return false
            val map = KeyCharacterMap.load(KeyCharacterMap.VIRTUAL_KEYBOARD)
            val events = if (type == CredentialKind.Password) map.getEvents(chars) ?: return false else null

            if (type == CredentialKind.Pin) {
                repeat(clear.coerceIn(0, MAX_CLEAR)) { if (!key(KeyEvent.KEYCODE_DEL, send = ::toKeyguard)) return false }
            } else if (!key(KeyEvent.KEYCODE_A, KeyEvent.META_CTRL_ON or KeyEvent.META_CTRL_LEFT_ON, ::toKeyguard) ||
                !key(KeyEvent.KEYCODE_DEL, send = ::toKeyguard)) return false

            if (type == CredentialKind.Pin) {
                for (c in chars) {
                    if (SystemClock.uptimeMillis() > deadline || !keyguard.isKeyguardLocked || !mainScreen.on) return false
                    if (!key(KeyEvent.KEYCODE_0 + (c - '0'), send = ::toKeyguard)) return false
                }
            } else {
                for (event in events!!) {
                    event.source = InputDevice.SOURCE_KEYBOARD
                    if (SystemClock.uptimeMillis() > deadline || !keyguard.isKeyguardLocked || !mainScreen.on || !toKeyguard(event)) return false
                }
            }
            SystemClock.sleep(250)
            // Some OEMs auto-submit when the final PIN digit is entered; skip ENTER if already unlocked.
            val unlockedWithoutEnter = !keyguard.isKeyguardLocked || !keyguard.isDeviceLocked
            val ok = unlockedWithoutEnter || key(KeyEvent.KEYCODE_ENTER, send = ::toKeyguard)
            val suffix = if (unlockedWithoutEnter && type == CredentialKind.Pin) ", auto-submit" else ""
            onTrace(if (ok) "Entry: DeviceUnlockInput.enter (injectTo SystemUI, ${type.name}$suffix)" else "Entry: DeviceUnlockInput.enter failed (${type.name})")
            return ok
        } finally {
            bytes.fill(0); chars.fill('\u0000')
            if (sent && target != null) for (code in MODIFIERS) {
                val now = SystemClock.uptimeMillis()
                injectTo(KeyEvent(now, now, KeyEvent.ACTION_UP, code, 0, 0, KeyCharacterMap.VIRTUAL_KEYBOARD, 0, 0,
                    InputDevice.SOURCE_KEYBOARD), target)
            }
        }
    }

    fun drawPattern(points: List<Pair<Float, Float>>): Boolean {
        val target = systemUiUid ?: return false
        if (points.size < 4 || !mainScreen.on || !keyguard.isKeyguardLocked || !keyguard.isDeviceLocked) return false
        val downAt = SystemClock.uptimeMillis()
        fun send(action: Int, at: Long, x: Float, y: Float): Boolean {
            val event = MotionEvent.obtain(downAt, at, action, x, y, 0)
            return try {
                event.source = InputDevice.SOURCE_TOUCHSCREEN
                injectTo(event, target)
            } finally {
                event.recycle()
            }
        }
        val (startX, startY) = points.first()
        if (!send(MotionEvent.ACTION_DOWN, downAt, startX, startY)) return false
        var completed = false
        var lastX = startX
        var lastY = startY
        try {
            for (i in 1 until points.size) {
                val (fromX, fromY) = points[i - 1]
                val (toX, toY) = points[i]
                for (step in 1..6) {
                    if (!mainScreen.on || !keyguard.isKeyguardLocked || !keyguard.isDeviceLocked) return false
                    SystemClock.sleep(16)
                    val t = step / 6f
                    lastX = fromX + (toX - fromX) * t
                    lastY = fromY + (toY - fromY) * t
                    if (!send(MotionEvent.ACTION_MOVE, SystemClock.uptimeMillis(), lastX, lastY)) return false
                }
            }
            if (!mainScreen.on || !keyguard.isKeyguardLocked || !keyguard.isDeviceLocked) return false
            completed = send(MotionEvent.ACTION_UP, SystemClock.uptimeMillis(), lastX, lastY)
            if (completed) onTrace("Entry: DeviceUnlockInput.drawPattern (injectTo SystemUI, ${points.size} dots)")
            return completed
        } finally {
            if (!completed) send(MotionEvent.ACTION_CANCEL, SystemClock.uptimeMillis(), lastX, lastY)
        }
    }

    fun shellStreamWake(): Boolean {
        if (command(listOf("input", "keyevent", "224"))) { onTrace("Wake: shellStreamWake (keyevent 224)"); return true }
        if (command(listOf("input", "keyevent", "26"))) { onTrace("Wake: shellStreamWake (keyevent 26)"); return true }
        return false
    }

    fun shellStreamReveal(startFraction: Float = 0.85f, endFraction: Float = 0.20f, durationMs: Int = 150): Boolean {
        val bounds = runCatching { screenBounds() }.getOrNull() ?: Rect(0, 0, 1080, 2340)
        val x = bounds.exactCenterX().toInt()
        val startY = (bounds.top + bounds.height() * startFraction).toInt()
        val endY = (bounds.top + bounds.height() * endFraction).toInt()
        val ok = command(listOf("input", "swipe", "$x", "$startY", "$x", "$endY", "$durationMs"))
        if (ok) onTrace("Reveal: shell swipe ($x,$startY→$endY, ${durationMs}ms)")
        return ok
    }

    fun shellStreamEnter(kind: CredentialKind, value: String): Boolean {
        val ok = if (kind == CredentialKind.Pin) {
            var allOk = true
            for (c in value) {
                if (c !in '0'..'9') { allOk = false; break }
                val keycode = 7 + (c - '0')
                if (!command(listOf("input", "keyevent", "$keycode"))) { allOk = false; break }
            }
            if (!allOk) {
                false
            } else {
                SystemClock.sleep(250)
                if (!keyguard.isKeyguardLocked || !keyguard.isDeviceLocked) {
                    onTrace("Entry: shellStreamEnter (shell Pin, auto-submit)")
                    return true
                }
                command(listOf("input", "keyevent", "66"))
            }
        } else {
            // shortcut: Android `input text` interprets `%s` as space.
            command(listOf("input", "text", value.replace(" ", "%s"))) &&
                command(listOf("input", "keyevent", "66"))
        }
        onTrace(if (ok) "Entry: shellStreamEnter (shell ${kind.name})" else "Entry: shellStreamEnter failed (${kind.name})")
        return ok
    }

    private fun key(code: Int, meta: Int = 0, send: (InputEvent) -> Boolean): Boolean {
        val now = SystemClock.uptimeMillis()
        val down = KeyEvent(now, now, KeyEvent.ACTION_DOWN, code, 0, meta, KeyCharacterMap.VIRTUAL_KEYBOARD, 0, 0,
            InputDevice.SOURCE_KEYBOARD)
        return send(down) && send(KeyEvent.changeAction(down, KeyEvent.ACTION_UP))
    }

    private companion object {
        const val SYSTEM_UI = "com.android.systemui"
        const val MAX_CLEAR = 16
        const val TAP_MS = 30L
        val MODIFIERS = intArrayOf(KeyEvent.KEYCODE_SHIFT_LEFT, KeyEvent.KEYCODE_SHIFT_RIGHT, KeyEvent.KEYCODE_ALT_LEFT, KeyEvent.KEYCODE_ALT_RIGHT)
    }
}
