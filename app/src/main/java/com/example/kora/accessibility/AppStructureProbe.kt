package com.example.kora.accessibility

import android.content.Context
import android.content.Intent
import com.example.kora.core.ShizukuHelper
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.ConcurrentHashMap

/**
 * Best-effort Shizuku probe that surfaces structural navigation hints invisible to Accessibility:
 *  - Off-screen/hidden drawers, side panels, sheets, and overflow menus from `dumpsys activity top`.
 *  - Exported preference/deep-link entry points from `dumpsys package <pkg>` (cached per package).
 *
 * Strictly additive and read-only: returns empty values when Shizuku is unavailable or on failure.
 */
object AppStructureProbe {
    private val intentCache = ConcurrentHashMap<String, List<String>>()

    private val PANEL_NOISE = setOf(
        "background", "divider", "stub", "label", "shadow", "scrim", "spacer", "badge", "dot",
    )
    private val VIEW_REGEX = Regex(
        """\b([A-Za-z][A-Za-z0-9_$.]*)\{[^}]*\s([VIG])[^}]*\s(-?\d+),(-?\d+)-(-?\d+),(-?\d+)\s+[^}]*app:id/([A-Za-z0-9_]+)""",
    )
    private val SCHEME_REGEX = Regex("""Scheme:\s*"([^"]+)"""")
    private val EXPORTED_ACTION_KEYWORDS = listOf(
        "APPLICATION_PREFERENCES",
        "NOTIFICATION_PREFERENCES",
        "ACTION_SEARCH",
    )

    suspend fun probeHiddenPanels(screenW: Int): List<String> {
        if (!ShizukuHelper.status.value.ready) return emptyList()
        val cmd = "dumpsys activity top | grep -iE 'DrawerLayout|NavigationView|NavigationMenuView|BottomSheet|app:id/.*(drawer|nav_view|sidebar|overflow|three_dots|bottom_sheet)' | head -n 40"
        val out = withTimeoutOrNull(1500L) {
            ShizukuHelper.runCommand(cmd).getOrNull()
        }?.takeIf { it.isNotBlank() } ?: return emptyList()
        return parseHiddenPanels(out, screenW)
    }

    internal fun parseHiddenPanels(raw: String, screenW: Int): List<String> {
        val seen = LinkedHashSet<String>()
        for (line in raw.lineSequence()) {
            val m = VIEW_REGEX.find(line) ?: continue
            val vis = m.groupValues[2]
            val left = m.groupValues[3].toIntOrNull() ?: continue
            val right = m.groupValues[5].toIntOrNull() ?: continue
            val id = m.groupValues[7]
            val idLower = id.lowercase()
            if (idLower.split('_').any { it in PANEL_NOISE }) continue
            val isOffscreenLeft = (right <= 0 && left < 0) || left < -40
            val isOffscreenRight = screenW > 0 && left >= screenW
            val tag = when {
                isOffscreenLeft -> "offscreen-left"
                isOffscreenRight -> "offscreen-right"
                vis == "I" -> "hidden"
                vis == "G" -> "gone"
                else -> continue
            }
            seen.add("$id ($tag)")
            if (seen.size >= 6) break
        }
        return seen.toList()
    }

    fun probeExportedIntentsFast(context: Context, pkg: String): List<String> {
        if (pkg.isBlank()) return emptyList()
        intentCache[pkg]?.let { return it }
        val pm = context.packageManager
        val hints = LinkedHashSet<String>()
        val actions = listOf(
            Intent.ACTION_APPLICATION_PREFERENCES to "application_preferences",
            "android.intent.action.NOTIFICATION_PREFERENCES" to "notification_preferences",
            Intent.ACTION_SEARCH to "action_search",
        )
        for ((action, label) in actions) {
            val found = runCatching {
                pm.queryIntentActivities(Intent(action).setPackage(pkg), 0).isNotEmpty()
            }.getOrDefault(false)
            if (found) hints.add(label)
        }
        val result = hints.toList()
        intentCache[pkg] = result
        return result
    }

    suspend fun probeExportedIntents(pkg: String): List<String> {
        if (pkg.isBlank() || !ShizukuHelper.status.value.ready) return emptyList()
        intentCache[pkg]?.let { return it }
        val cmd = "dumpsys package $pkg | grep -iE 'APPLICATION_PREFERENCES|NOTIFICATION_PREFERENCES|ACTION_SEARCH|Scheme:' | head -n 25"
        val out = withTimeoutOrNull(1500L) {
            ShizukuHelper.runCommand(cmd).getOrNull()
        }.orEmpty()
        val parsed = parseExportedIntents(out)
        intentCache[pkg] = parsed
        return parsed
    }

    internal fun parseExportedIntents(raw: String): List<String> {
        if (raw.isBlank()) return emptyList()
        val hints = LinkedHashSet<String>()
        for (kw in EXPORTED_ACTION_KEYWORDS) {
            if (raw.contains(kw, ignoreCase = true)) hints.add(kw.lowercase())
        }
        for (m in SCHEME_REGEX.findAll(raw)) {
            val scheme = m.groupValues[1].lowercase()
            if (scheme !in setOf("http", "https", "content", "file", "package")) {
                hints.add("$scheme://")
            }
            if (hints.size >= 8) break
        }
        return hints.toList()
    }
}
