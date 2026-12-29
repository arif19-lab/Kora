package com.example.kora.assistant

import android.app.role.RoleManager
import android.content.Context
import android.content.Intent
import android.os.Build
import android.provider.Settings
import com.example.kora.core.KoraLog
import com.example.kora.core.ShizukuHelper

/**
 * Helper for checking, opening settings, and one-tap Shizuku boosting of Kora's
 * Default Digital Assistant role & uninterrupted background wake-word execution.
 */
object AssistantRole {
    fun held(context: Context): Boolean = runCatching {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            context.getSystemService(RoleManager::class.java)?.isRoleHeld(RoleManager.ROLE_ASSISTANT) == true
        } else {
            val setting = Settings.Secure.getString(context.contentResolver, "assistant").orEmpty()
            setting.startsWith(context.packageName)
        }
    }.getOrDefault(false)

    fun settingsIntent(context: Context): Intent = listOf(
        Settings.ACTION_VOICE_INPUT_SETTINGS,
        Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS,
        Settings.ACTION_SETTINGS,
    ).map { Intent(it).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) }
        .first { it.resolveActivity(context.packageManager) != null || it.action == Settings.ACTION_SETTINGS }

    fun shellReady(): Boolean = ShizukuHelper.status.value.ready

    /**
     * One-tap Shizuku boost: grants Default Digital Assistant role, bypasses Doze/ColorOS background kill,
     * marks standby bucket active, and allows continuous foreground microphone execution.
     */
    suspend fun boostByShell(context: Context): Boolean {
        val pkg = context.packageName
        val commands = listOf(
            "cmd role add-role-holder ${RoleManager.ROLE_ASSISTANT} $pkg",
            "cmd deviceidle whitelist +$pkg",
            "cmd appops set $pkg RUN_ANY_IN_BACKGROUND allow",
            "cmd appops set $pkg START_FOREGROUND allow",
            "cmd appops set $pkg RECORD_AUDIO allow",
            "am set-standby-bucket $pkg active",
        )
        var okCount = 0
        for (cmd in commands) {
            val res = ShizukuHelper.runCommand(cmd)
            if (res.isSuccess) okCount++ else KoraLog.warn("assistant", "Boost cmd failed: $cmd -> ${res.exceptionOrNull()?.message}")
        }
        val isHeld = held(context)
        KoraLog.warn("assistant", "Shizuku boost done: $okCount/${commands.size} ok, roleHeld=$isHeld")
        return isHeld || okCount >= 4
    }
}
