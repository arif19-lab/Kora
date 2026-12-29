package com.example.kora.core

import android.Manifest
import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.provider.Settings
import com.example.kora.accessibility.KoraAccessibilityService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

enum class ShellTransport(val label: String) {
    Auto("Auto"),
    Wireless("Wireless"),
    Shizuku("Shizuku"),
}

data class RecoveryState(
    val hideFromRecents: Boolean = false,
    val autoRepairAccessibility: Boolean = true,
    val batteryWhitelist: Boolean = true,
    val restoreAfterReboot: Boolean = true,
    val autoWirelessDebugging: Boolean = true,
    val shellTransport: ShellTransport = ShellTransport.Auto,
    val canWriteSecure: Boolean = false,
    val lastRepairedAt: String? = null,
    val lastError: String? = null,
)

/**
 * Direct port of Mika's BuiltinShellRecovery.restartDirectly() + RecoverySettings.
 * When WRITE_SECURE_SETTINGS is granted, Kora can automatically re-enable/rebind
 * KoraAccessibilityService whenever Android/ColorOS unbinds it after updates or force-stop.
 */
object RecoveryManager {
    private const val PREFS = "kora_recovery"
    private const val KEY_HIDE_RECENTS = "hide_from_recents"
    private const val KEY_AUTO_A11Y = "auto_a11y"
    private const val KEY_BATTERY = "battery_whitelist"
    private const val KEY_BOOT = "restore_after_reboot"
    private const val KEY_AUTO_WIRELESS = "auto_wireless_debug"
    private const val KEY_TRANSPORT = "shell_transport"
    private const val KEY_LAST_AT = "last_repaired_at"
    private const val KEY_LAST_ERR = "last_error"

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _state = MutableStateFlow(RecoveryState())
    val state: StateFlow<RecoveryState> = _state.asStateFlow()

    private val clockFmt = SimpleDateFormat("h:mm a", Locale.getDefault())

    @Volatile
    private var repairing = false

    @Volatile
    private var lastAttemptMs = 0L

    fun init(context: Context) {
        val app = context.applicationContext
        val prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val savedTransport = prefs.getString(KEY_TRANSPORT, ShellTransport.Auto.name)
            ?.let { n -> ShellTransport.entries.firstOrNull { it.name == n } }
            ?: ShellTransport.Auto
        val current = RecoveryState(
            hideFromRecents = prefs.getBoolean(KEY_HIDE_RECENTS, false),
            autoRepairAccessibility = prefs.getBoolean(KEY_AUTO_A11Y, true),
            batteryWhitelist = prefs.getBoolean(KEY_BATTERY, true),
            restoreAfterReboot = prefs.getBoolean(KEY_BOOT, true),
            autoWirelessDebugging = prefs.getBoolean(KEY_AUTO_WIRELESS, true),
            shellTransport = savedTransport,
            canWriteSecure = hasWriteSecure(app),
            lastRepairedAt = prefs.getString(KEY_LAST_AT, null),
            lastError = prefs.getString(KEY_LAST_ERR, null),
        )
        _state.value = current
        if (current.autoRepairAccessibility && current.canWriteSecure && KoraAccessibilityService.instance == null) {
            scope.launch {
                delay(250L)
                if (KoraAccessibilityService.instance == null) {
                    repairAccessibility(app)
                }
            }
        }
    }

    fun refresh(context: Context) {
        _state.value = _state.value.copy(canWriteSecure = hasWriteSecure(context.applicationContext))
    }

    fun hasWriteSecure(context: Context): Boolean =
        context.checkSelfPermission(Manifest.permission.WRITE_SECURE_SETTINGS) == PackageManager.PERMISSION_GRANTED

    fun setAutoRepairAccessibility(context: Context, enabled: Boolean) {
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putBoolean(KEY_AUTO_A11Y, enabled).apply()
        _state.value = _state.value.copy(autoRepairAccessibility = enabled)
    }

    fun setBatteryWhitelist(context: Context, enabled: Boolean) {
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putBoolean(KEY_BATTERY, enabled).apply()
        _state.value = _state.value.copy(batteryWhitelist = enabled)
    }

    fun setRestoreAfterReboot(context: Context, enabled: Boolean) {
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putBoolean(KEY_BOOT, enabled).apply()
        _state.value = _state.value.copy(restoreAfterReboot = enabled)
    }

    fun setHideFromRecents(context: Context, enabled: Boolean) {
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putBoolean(KEY_HIDE_RECENTS, enabled).apply()
        _state.value = _state.value.copy(hideFromRecents = enabled)
    }

    fun setAutoWirelessDebugging(context: Context, enabled: Boolean) {
        val app = context.applicationContext
        app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putBoolean(KEY_AUTO_WIRELESS, enabled).apply()
        _state.value = _state.value.copy(autoWirelessDebugging = enabled)
        if (enabled && hasWriteSecure(app) && _state.value.shellTransport != ShellTransport.Shizuku) {
            runCatching { Settings.Global.putInt(app.contentResolver, "adb_wifi_enabled", 1) }
        }
    }

    fun setShellTransport(context: Context, transport: ShellTransport) {
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putString(KEY_TRANSPORT, transport.name).apply()
        _state.value = _state.value.copy(shellTransport = transport)
    }

    /** Exact port of Mika's restartDirectly(): add if missing, or toggle off->on if EnabledNotRunning. */
    suspend fun repairAccessibility(context: Context, gapMs: Long = 280L): Result<Unit> = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        if (repairing || now - lastAttemptMs < 3_000L) {
            return@withContext Result.success(Unit)
        }
        repairing = true
        lastAttemptMs = now
        try {
        val app = context.applicationContext
        val prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (!hasWriteSecure(app)) {
            if (ShizukuHelper.status.value.ready) {
                ShizukuHelper.provisionRecovery(app)
            }
        }
        if (!hasWriteSecure(app)) {
            val msg = "WRITE_SECURE_SETTINGS not granted (grant via Shizuku or ADB)"
            prefs.edit().putString(KEY_LAST_ERR, msg).apply()
            _state.value = _state.value.copy(canWriteSecure = false, lastError = msg)
            return@withContext Result.failure(SecurityException(msg))
        }
        val cr = app.contentResolver
        val me = ComponentName(app, KoraAccessibilityService::class.java).flattenToString()
        fun read(): String = Settings.Secure.getString(cr, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES).orEmpty()
        fun write(list: List<String>) {
            val joined = list.joinToString(":")
            Settings.Secure.putString(cr, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES, joined.ifEmpty { null })
            Settings.Secure.putInt(cr, Settings.Secure.ACCESSIBILITY_ENABLED, if (joined.isEmpty()) 0 else 1)
        }
        return@withContext try {
            val raw = read()
            val items = raw.split(':').map { it.trim() }.filter { it.isNotEmpty() }
            val matchesMe: (String) -> Boolean = {
                it.equals(me, ignoreCase = true) ||
                    ComponentName.unflattenFromString(it)?.let { c ->
                        c.packageName == app.packageName && c.className == KoraAccessibilityService::class.java.name
                    } == true
            }
            if (items.any(matchesMe)) {
                val without = items.filterNot(matchesMe)
                write(without)
                withContext(NonCancellable) {
                    delay(gapMs)
                    val refreshed = read().split(':').map { it.trim() }.filter { it.isNotEmpty() }
                    try {
                        write((refreshed.filterNot(matchesMe) + me).distinct())
                    } catch (e: Exception) {
                        runCatching { write(items) }
                        throw e
                    }
                }
            } else {
                write((items + me).distinct())
            }
            val at = clockFmt.format(Date())
            prefs.edit().putString(KEY_LAST_AT, at).remove(KEY_LAST_ERR).apply()
            _state.value = _state.value.copy(canWriteSecure = true, lastRepairedAt = at, lastError = null)
            KoraLog.warn("recovery", "Auto-repaired KoraAccessibilityService at $at")
            Result.success(Unit)
        } catch (e: Exception) {
            val msg = e.message ?: e.javaClass.simpleName
            prefs.edit().putString(KEY_LAST_ERR, msg).apply()
            _state.value = _state.value.copy(lastError = msg)
            KoraLog.warn("recovery", "Auto-repair failed: $msg")
            Result.failure(e)
        }
        } finally {
            repairing = false
        }
    }
}
