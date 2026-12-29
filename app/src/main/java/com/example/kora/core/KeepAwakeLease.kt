package com.example.kora.core

import android.content.Context
import android.os.PowerManager
import android.util.Log

/**
 * CPU Partial WakeLock Lease: Ensures CPU stays active in Deep Doze / Sleep
 * so lock, wake, and unlock commands execute with 0ms latency.
 */
class KeepAwakeLease(context: Context, private val tag: String = "kora:keep_awake") : AutoCloseable {
    private val power = context.getSystemService(PowerManager::class.java)
    @Volatile
    private var wakeLock: PowerManager.WakeLock? = null

    fun acquire(timeoutMs: Long = 10_000L): Boolean {
        return runCatching {
            if (wakeLock == null) {
                wakeLock = power?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, tag)?.apply {
                    setReferenceCounted(false)
                }
            }
            wakeLock?.acquire(timeoutMs)
            true
        }.getOrElse {
            Log.w("KeepAwakeLease", "Failed to acquire wake lock: ${it.message}")
            false
        }
    }

    override fun close() {
        runCatching {
            wakeLock?.let {
                if (it.isHeld) it.release()
            }
        }
        wakeLock = null
    }
}
