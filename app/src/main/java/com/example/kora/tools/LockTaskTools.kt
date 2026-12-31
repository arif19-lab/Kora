package com.example.kora.tools

import android.accessibilityservice.AccessibilityService
import android.os.Build
import android.os.SystemClock
import com.example.kora.KoraApp
import com.example.kora.accessibility.KoraAccessibilityService
import com.example.kora.core.ShizukuHelper
import kotlinx.coroutines.delay
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.put

/**
 * Dynamic Lock -> Task -> Re-lock tool suite backed by Kora's verified DeviceAccess engine.
 */
object LockTaskTools {
    @Volatile
    private var relockPending: Boolean = false

    val specs: List<ToolSpec> = listOf(
        ToolSpec(
            name = "device_lock_state",
            description = "Inspect live device lock/screen state (interactive, keyguardShowing, deviceLocked, secure, helperAvailable, ready) before deciding whether to unlock or lock.",
        ),
        ToolSpec(
            name = "unlock_device",
            description = "Unlock the phone using the user's configured PIN, Password, or Pattern. Set auto_relock=true if the device was locked and should be re-locked automatically when finish_task() is called.",
            params = listOf(
                ParamSpec("auto_relock", "BOOLEAN", "If true, mark the task so finish_task() re-locks the device afterward.", required = false),
            ),
        ),
        ToolSpec(
            name = "lock_device",
            description = "Lock the phone screen immediately using Accessibility GLOBAL_ACTION_LOCK_SCREEN with shell power-key fallback.",
        ),
        ToolSpec(
            name = "finish_task",
            description = "Mark the current autonomous task complete. If auto_relock was armed (or relock=true is passed), re-locks the phone screen cleanly.",
            params = listOf(
                ParamSpec("relock", "BOOLEAN", "Force re-lock even if unlock_device(auto_relock=true) was not called earlier.", required = false),
                ParamSpec("summary", "STRING", "Short human-readable summary of what was completed.", required = false),
            ),
        ),
    )

    suspend fun deviceLockState(): JsonObject {
        val res = KoraApp.instance.deviceAccess.access.state()
        val s = res.state
        return buildJsonObject {
            put("ok", s != null)
            put("status", res.status)
            put("enabled", res.enabled)
            put("credential_configured", res.credentialConfigured)
            put("attempt_blocked", res.attemptBlocked)
            put("relock_pending", relockPending)
            if (s != null) {
                put("interactive", s.interactive)
                put("keyguard_showing", s.keyguardShowing)
                put("device_locked", s.deviceLocked)
                put("secure", s.secure)
                put("helper_available", s.helperAvailable)
                put("user_unlocked", s.userUnlocked)
                put("ready", s.ready)
            }
        }
    }

    suspend fun unlockDevice(args: JsonObject): JsonObject {
        val autoRelock = args.boolArg("auto_relock", default = false)
        val res = KoraApp.instance.deviceAccess.access.unlockLocal()
        val unlocked = res.status == "unlocked"
        if (unlocked && res.performedUnlock && autoRelock) {
            relockPending = true
        }
        return buildJsonObject {
            put("ok", unlocked)
            put("status", res.status)
            put("performed_unlock", res.performedUnlock)
            put("relock_pending", relockPending)
            if (res.activeMethods.isNotEmpty()) {
                put("execution_log", buildJsonArray { res.activeMethods.forEach { add(JsonPrimitive(it)) } })
            }
            if (!unlocked) {
                val message = when (res.status) {
                    "credential_kind_mismatch" ->
                        "Saved credential type (${res.storedKind?.name ?: "unknown"}) does not match this phone's lock (${res.detectedKind?.name ?: "unknown"}). Re-save the correct credential in Kora Settings > Device Access."
                    "credential_required" -> "No saved credential. Configure it in Kora Settings > Device Access."
                    "unsupported_keyguard" -> "Could not reveal a credential field on the lockscreen. Wake the phone and retry, or check Kora's device access helper."
                    else -> null
                }
                if (message != null) put("message", message)
            }
            if (!unlocked && res.keyguardDiagnostics.isNotEmpty()) {
                put("diagnostics", buildJsonArray { res.keyguardDiagnostics.forEach { add(JsonPrimitive(it)) } })
            }
        }
    }

    suspend fun lockDevice(): JsonObject {
        val service = KoraAccessibilityService.instance
        var locked = false
        var method = "none"
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P && service != null) {
            locked = service.performGlobalAction(AccessibilityService.GLOBAL_ACTION_LOCK_SCREEN)
            if (locked) method = "global_action_lock_screen"
        }
        if (!locked) {
            val state = KoraApp.instance.deviceAccess.access.state().state
            if (state?.interactive == true) {
                locked = ShizukuHelper.runCommand("input keyevent 26").isSuccess
                if (locked) method = "shell_keyevent_26"
            } else if (state != null) {
                locked = true
                method = "already_locked"
            }
        }
        var verified = false
        if (locked) {
            relockPending = false
            // Keyguard takes a moment to engage after GLOBAL_ACTION_LOCK_SCREEN; wait so an
            // immediate unlock_device/device_lock_state never reads the stale unlocked state.
            val access = KoraApp.instance.deviceAccess.access
            val deadline = SystemClock.uptimeMillis() + 2_500L
            while (true) {
                val st = access.state().state
                if (st != null && (st.keyguardShowing || !st.interactive)) {
                    verified = true
                    break
                }
                if (SystemClock.uptimeMillis() >= deadline) break
                delay(120L)
            }
        }
        return buildJsonObject {
            put("ok", locked)
            put("verified", verified)
            put("method", method)
            put("relock_pending", relockPending)
        }
    }

    suspend fun finishTask(args: JsonObject): JsonObject {
        val forceRelock = args.boolArg("relock", default = false)
        val summary = args.strArg("summary")
        val shouldRelock = forceRelock || relockPending
        relockPending = false
        val relocked = if (shouldRelock) {
            delay(250L)
            lockDevice()
        } else null
        return buildJsonObject {
            put("ok", true)
            if (summary.isNotEmpty()) put("summary", summary)
            put("relocked", relocked?.get("ok")?.toString() == "true")
            if (relocked != null) put("lock_result", relocked)
        }
    }

    fun clearRelockPending() {
        relockPending = false
    }
}
