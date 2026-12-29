package com.example.kora.core

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Per-app permission policy modeled after Mika's App Access.
 * Default is empty blocklist (all apps allowed); toggling an app off blocks
 * open_app, close_app, read_notifications, and app_details for that package.
 */
object AppAccessStore {
    private const val PREFS = "kora_app_access"
    private const val KEY_BLOCKED = "blocked_packages"

    private val _blocked = MutableStateFlow<Set<String>>(emptySet())
    val blocked: StateFlow<Set<String>> = _blocked.asStateFlow()

    @Volatile
    private var appContext: Context? = null

    fun init(context: Context) {
        val ctx = context.applicationContext
        appContext = ctx
        val saved = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getStringSet(KEY_BLOCKED, emptySet())
            .orEmpty()
        _blocked.value = saved.toSet()
    }

    fun isAllowed(pkg: String): Boolean = pkg.isNotBlank() && pkg !in _blocked.value

    fun blockedCount(): Int = _blocked.value.size

    fun setAllowed(pkg: String, allowed: Boolean) {
        if (pkg.isBlank()) return
        val next = if (allowed) _blocked.value - pkg else _blocked.value + pkg
        persist(next)
    }

    fun allowAll() {
        persist(emptySet())
    }

    fun blockAll(packages: Collection<String>) {
        persist(packages.filter { it.isNotBlank() }.toSet())
    }

    private fun persist(next: Set<String>) {
        _blocked.value = next
        appContext?.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            ?.edit()
            ?.putStringSet(KEY_BLOCKED, next)
            ?.apply()
    }
}
