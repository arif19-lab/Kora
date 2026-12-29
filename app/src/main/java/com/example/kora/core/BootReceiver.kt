package com.example.kora.core

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.provider.Settings
import com.example.kora.accessibility.KoraAccessibilityService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Restores Accessibility, Wireless Debugging (`adb_wifi_enabled`), and Shizuku binding
 * automatically after device reboot or app update — matching Mika's BootRestoreHandler pattern.
 * Runs strictly on ACTION_BOOT_COMPLETED (post-unlock) so SharedPreferences never crash on Direct Boot.
 */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action ?: return
        if (action != Intent.ACTION_BOOT_COMPLETED &&
            action != Intent.ACTION_MY_PACKAGE_REPLACED
        ) {
            return
        }
        val app = context.applicationContext
        val prefs = app.getSharedPreferences("kora_recovery", Context.MODE_PRIVATE)
        val restoreEnabled = prefs.getBoolean("restore_after_reboot", true)
        if (!restoreEnabled || !RecoveryManager.hasWriteSecure(app)) return

        val pending = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                // 1. Cycle Wireless Debugging OFF -> ON on boot so Android 14/15 restarts adbd TLS
                // and opens a live connect port instead of keeping a stale ON toggle state.
                runCatching {
                    if (action == Intent.ACTION_BOOT_COMPLETED) {
                        Settings.Global.putInt(app.contentResolver, "adb_wifi_enabled", 0)
                        delay(1_500L)
                    }
                    Settings.Global.putInt(app.contentResolver, "adb_wifi_enabled", 1)
                    KoraLog.warn("adb", "Auto-enabled Wireless Debugging after boot")
                }
                // 2. Restore Accessibility Service if disconnected.
                if (KoraAccessibilityService.instance == null) {
                    RecoveryManager.repairAccessibility(app)
                }
                // 3. Re-bind Shizuku immediately if already running; otherwise auto-connect Wireless ADB
                // (which starts libshizuku.so once connected).
                ShizukuHelper.autoBindIfReady()
                if (action == Intent.ACTION_BOOT_COMPLETED && !ShizukuHelper.status.value.running) {
                    delay(2_500L)
                    WirelessAdbManager.connectIfPaired(app)
                }
            } finally {
                pending.finish()
            }
        }
    }
}
