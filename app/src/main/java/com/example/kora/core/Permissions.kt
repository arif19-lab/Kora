package com.example.kora.core

import android.Manifest
import android.app.AppOpsManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.os.Process
import android.provider.Settings
import androidx.core.content.ContextCompat
import com.example.kora.accessibility.KoraAccessibilityService

data class KoraPermissionStatus(
    val accessibilityEnabled: Boolean,
    val accessibilityRunning: Boolean,
    val overlayAllowed: Boolean,
    val micAllowed: Boolean,
    val notificationsAllowed: Boolean,
    val batteryUnrestricted: Boolean,
    val restrictedSettingsBlocked: Boolean,
) {
    val canControlScreen: Boolean get() = accessibilityRunning
    val canStartVoice: Boolean get() = micAllowed
}

object Permissions {
    private const val OP_RESTRICTED_SETTINGS = "android:access_restricted_settings"

    fun check(context: Context): KoraPermissionStatus {
        val expected = ComponentName(context, KoraAccessibilityService::class.java).flattenToString()
        val enabledList = Settings.Secure.getString(
            context.contentResolver,
            Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES,
        ).orEmpty()
        val a11yEnabled = enabledList.split(':').any { it.equals(expected, ignoreCase = true) }
        val micAllowed = ContextCompat.checkSelfPermission(
            context, Manifest.permission.RECORD_AUDIO,
        ) == PackageManager.PERMISSION_GRANTED
        val notifAllowed = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(
                context, Manifest.permission.POST_NOTIFICATIONS,
            ) == PackageManager.PERMISSION_GRANTED
        } else true
        val pm = context.getSystemService(PowerManager::class.java)
        val batteryUnrestricted = pm?.isIgnoringBatteryOptimizations(context.packageName) == true
        val restrictedBlocked = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val mode = runCatching {
                context.getSystemService(AppOpsManager::class.java)
                    ?.unsafeCheckOpNoThrow(OP_RESTRICTED_SETTINGS, Process.myUid(), context.packageName)
            }.getOrNull()
            when (mode) {
                AppOpsManager.MODE_IGNORED, AppOpsManager.MODE_ERRORED -> true
                AppOpsManager.MODE_ALLOWED -> false
                else -> !a11yEnabled && runCatching {
                    val info = context.packageManager.getInstallSourceInfo(context.packageName)
                    info.packageSource == android.content.pm.PackageInstaller.PACKAGE_SOURCE_LOCAL_FILE ||
                        info.installingPackageName == "com.google.android.packageinstaller"
                }.getOrDefault(false)
            }
        } else false
        return KoraPermissionStatus(
            accessibilityEnabled = a11yEnabled,
            accessibilityRunning = KoraAccessibilityService.instance != null,
            overlayAllowed = Settings.canDrawOverlays(context),
            micAllowed = micAllowed,
            notificationsAllowed = notifAllowed,
            batteryUnrestricted = batteryUnrestricted,
            restrictedSettingsBlocked = restrictedBlocked,
        )
    }

    fun openAccessibilitySettings(context: Context) {
        val component = ComponentName(context.packageName, KoraAccessibilityService::class.java.name).flattenToString()
        val args = android.os.Bundle().apply { putString(":settings:fragment_args_key", component) }
        val intent = Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            putExtra(":settings:fragment_args_key", component)
            putExtra(":settings:show_fragment_args", args)
        }
        context.startActivity(intent)
    }

    fun openOverlaySettings(context: Context) {
        val intent = Intent(
            Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
            Uri.parse("package:${context.packageName}"),
        ).apply { addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) }
        context.startActivity(intent)
    }

    fun openBatteryOptimizationSettings(context: Context) {
        val intent = Intent(
            Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
            Uri.parse("package:${context.packageName}"),
        ).apply { addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) }
        runCatching { context.startActivity(intent) }.onFailure {
            openAppInfo(context)
        }
    }

    fun openAppInfo(context: Context) {
        val intent = Intent(
            Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
            Uri.parse("package:${context.packageName}"),
        ).apply { addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) }
        context.startActivity(intent)
    }
}
