package com.example.kora.core

import android.content.Context
import android.content.Intent
import android.provider.Settings
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class WirelessDebugStatus(
    val developerOptions: Boolean = false,
    val wirelessDebugging: Boolean = false,
    val usbDebugging: Boolean = false,
) {
    val summary: String
        get() = when {
            !developerOptions -> "Developer options off"
            wirelessDebugging -> "Wireless debugging on"
            usbDebugging -> "USB debugging on · Wireless off"
            else -> "Wireless debugging off"
        }
}

/** Reads live Android Developer Options / Wireless Debugging / USB Debugging state and opens setup. */
object WirelessDebuggingHelper {
    private val _status = MutableStateFlow(WirelessDebugStatus())
    val status: StateFlow<WirelessDebugStatus> = _status.asStateFlow()

    fun refresh(context: Context) {
        val cr = context.contentResolver
        val dev = runCatching {
            Settings.Global.getInt(cr, Settings.Global.DEVELOPMENT_SETTINGS_ENABLED, 0) == 1
        }.getOrDefault(false)
        val wifi = runCatching {
            Settings.Global.getInt(cr, "adb_wifi_enabled", 0) == 1
        }.getOrDefault(false)
        val usb = runCatching {
            Settings.Global.getInt(cr, Settings.Global.ADB_ENABLED, 0) == 1
        }.getOrDefault(false)
        _status.value = WirelessDebugStatus(
            developerOptions = dev,
            wirelessDebugging = wifi,
            usbDebugging = usb,
        )
    }

    fun openDeveloperOptions(context: Context) {
        val intent = Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        runCatching { context.startActivity(intent) }.onFailure {
            runCatching {
                context.startActivity(Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
        }
    }
}
