package com.example.kora.tools

import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.content.Intent
import android.net.Uri
import com.example.kora.accessibility.KoraAccessibilityService
import com.example.kora.accessibility.ScreenshotCapture
import com.example.kora.core.ShizukuHelper
import com.example.kora.overlay.KoraOverlayFx
import kotlinx.coroutines.delay
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.put

object SystemTools {
    val specs: List<ToolSpec> = listOf(
        ToolSpec(
            name = "system_action",
            description = "Run a global Android system action: back, home, recents, notifications, quick_settings, lock, wake, or unlock. Unlock only uses the user's explicitly configured credential flow; it never bypasses Android authentication. If Android requires user authentication or no credential is configured, stop and ask the user to unlock manually.",
            params = listOf(
                ParamSpec(
                    "action",
                    "STRING",
                    "System action to perform.",
                    required = true,
                    enumValues = listOf("back", "home", "recents", "notifications", "quick_settings", "lock", "wake", "unlock"),
                ),
            ),
        ),
        ToolSpec(
            name = "list_apps",
            description = "List launchable apps installed on this phone.",
            params = listOf(
                ParamSpec("query", "STRING", "Optional substring filter."),
            ),
        ),
        ToolSpec(
            name = "open_app",
            description = "Open an installed app by its visible name (fuzzy match) and return the new screen.",
            params = listOf(
                ParamSpec("name", "STRING", "App name such as Calculator, Settings, YouTube.", required = true),
            ),
        ),
        ToolSpec(
            name = "close_app",
            description = "Open Recents, locate the app card by name, swipe it away to close, and verify it is gone.",
            params = listOf(
                ParamSpec("name", "STRING", "App name to close from Recents.", required = true),
            ),
        ),
        ToolSpec(
            name = "open_deep_link",
            description = "Open a URL, app deep link, dialer, SMS/email compose, or map link via Android ACTION_VIEW (e.g. https://..., tel:..., sms:..., mailto:..., geo:...). Opens the compose/dialer screen only; it never sends or places a call by itself.",
            params = listOf(
                ParamSpec("uri", "STRING", "Full URI including scheme, e.g. https://example.com or tel:+8801712345678.", required = true),
            ),
        ),
    )

    private val allowedDeepLinkSchemes = setOf("http", "https", "tel", "sms", "smsto", "mailto", "geo", "market")

    /** Returns an error message when the URI is unsafe/unsupported, or null when acceptable. */
    internal fun validateDeepLink(uri: String): String? {
        val trimmed = uri.trim()
        if (trimmed.isEmpty()) return "Missing uri"
        if (trimmed.length > 2048) return "URI is too long"
        val scheme = trimmed.substringBefore(':', missingDelimiterValue = "").lowercase()
        if (!Regex("^[a-z][a-z0-9+.-]*$").matches(scheme)) return "URI must include a valid scheme (e.g. https://, tel:, mailto:)"
        if (scheme !in allowedDeepLinkSchemes) return "Scheme '$scheme:' is not allowed"
        return null
    }

    suspend fun openDeepLink(service: KoraAccessibilityService, runtime: ToolRuntime, args: JsonObject): JsonObject {
        val uri = args.strArg("uri").trim()
        validateDeepLink(uri)?.let { err ->
            return runtime.incident("invalid_args", err, "Pass a URI with an allowed scheme such as https, tel, sms, mailto, or geo.")
        }
        val beforeSnap = runtime.lastSnapshot ?: runtime.capture(service)
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(uri)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val launched = runCatching { service.startActivity(intent) }
        if (launched.isFailure) {
            return runtime.incident(
                "deep_link_unhandled",
                "No app can open '$uri' (${launched.exceptionOrNull()?.message ?: "no handler"})",
                "Use list_apps and open_app, or open the browser first.",
            )
        }
        delay(350L)
        val deadline = System.currentTimeMillis() + 3_000L
        var afterSnap = runtime.capture(service)
        while (System.currentTimeMillis() < deadline &&
            afterSnap.packageName == beforeSnap.packageName &&
            afterSnap.signature == beforeSnap.signature
        ) {
            delay(180L)
            afterSnap = runtime.capture(service)
        }
        val changed = afterSnap.signature != beforeSnap.signature || afterSnap.packageName != beforeSnap.packageName
        if (changed) runtime.recordSuccess()
        return buildJsonObject {
            put("ok", true)
            put("dispatched", true)
            put("verified", changed)
            put("uri", uri)
            put("screen_changed", changed)
            put("app", afterSnap.packageName)
            put("screen_map", afterSnap.formatMap())
            put("screen", afterSnap.formatCompact())
            if (!changed) {
                put("postcondition_verified", false)
                put("note", "Android accepted the link but the visible screen did not change yet. Call screen_look() to check.")
            }
        }
    }

    suspend fun systemAction(service: KoraAccessibilityService, runtime: ToolRuntime, args: JsonObject): JsonObject {
        val action = args.strArg("action").lowercase()
        if (action == "wake") {
            val wakeOk = ShizukuHelper.runCommand("input keyevent 224").isSuccess
            return buildJsonObject {
                put("ok", wakeOk)
                put("action", action)
                put("method", "shizuku_keyevent_wakeup")
                if (!wakeOk) put("error", "Could not wake screen (Shizuku unavailable).")
            }
        }
        if (action == "unlock") {
            val res = com.example.kora.KoraApp.instance.deviceAccess.access.unlockLocal()
            return buildJsonObject {
                put("ok", res.status == "unlocked")
                put("action", action)
                put("status", res.status)
                put("performed_unlock", res.performedUnlock)
                put("credential_configured", res.credentialConfigured)
                if (res.status == "credential_required" || res.status == "auth_required") {
                    put("message", "Device has a secure lock. Configure PIN/Password in Kora Settings > Lockscreen Access.")
                }
            }
        }
        val globalId = when (action) {
            "back" -> AccessibilityService.GLOBAL_ACTION_BACK
            "home" -> AccessibilityService.GLOBAL_ACTION_HOME
            "recents" -> AccessibilityService.GLOBAL_ACTION_RECENTS
            "notifications" -> AccessibilityService.GLOBAL_ACTION_NOTIFICATIONS
            "quick_settings" -> AccessibilityService.GLOBAL_ACTION_QUICK_SETTINGS
            "lock" -> AccessibilityService.GLOBAL_ACTION_LOCK_SCREEN
            else -> return runtime.incident("invalid_args", "Unknown action '$action'", "Use back, home, recents, notifications, quick_settings, lock, wake, or unlock.")
        }
        val beforeSnap = runtime.lastSnapshot ?: runtime.capture(service)
        val ok = service.performGlobalAction(globalId)
        if (!ok) {
            if (action == "lock" && ShizukuHelper.runCommand("input keyevent 223").isSuccess) {
                val settle = runtime.awaitScreenSettled(service, beforeSnap.signature)
                val afterSnap = settle.snapshot
                val changed = settle.changed
                return buildJsonObject {
                    put("ok", settle.settled && changed)
                    put("verified", false)
                    put("screen_settled", settle.settled)
                    put("postcondition_verified", false)
                    put("action", action)
                    put("method", "shizuku_keyevent")
                    put("screen_changed", changed)
                    put("app", afterSnap.packageName)
                    put("screen", afterSnap.formatCompact())
                }
            }
            return runtime.incident("action_failed", "System action '$action' was rejected by Android", "Try another method.")
        }
        val settle = runtime.awaitScreenSettled(service, beforeSnap.signature)
        val afterSnap = settle.snapshot
        val changed = settle.changed
        if (settle.settled && changed) runtime.recordSuccess()
        return buildJsonObject {
            put("ok", settle.settled && changed)
            put("verified", false)
            put("screen_settled", settle.settled)
            put("postcondition_verified", false)
            put("action", action)
            put("screen_changed", changed)
            put("app", afterSnap.packageName)
            put("screen_map", afterSnap.formatMap())
            put("screen", afterSnap.formatCompact())
        }
    }

    fun listApps(context: Context, args: JsonObject): JsonObject {
        val q = args.strArg("query").lowercase()
        val apps = loadLaunchableApps(context)
            .filter { q.isEmpty() || it.first.lowercase().contains(q) || it.second.lowercase().contains(q) }
            .take(120)
        return buildJsonObject {
            put("ok", true)
            put("count", apps.size)
            put(
                "apps",
                buildJsonArray {
                    apps.forEach { (label, pkg) ->
                        add(
                            buildJsonObject {
                                put("name", label)
                                put("package", pkg)
                                put("allowed", com.example.kora.core.AppAccessStore.isAllowed(pkg))
                            },
                        )
                    }
                },
            )
        }
    }

    suspend fun openApp(service: KoraAccessibilityService, runtime: ToolRuntime, args: JsonObject): JsonObject {
        val query = args.strArg("name").trim()
        if (query.isEmpty()) return runtime.incident("invalid_args", "Missing app name", "Pass the app name.")
        val norm = normalize(query)
        fun findBest(list: List<Pair<String, String>>): Pair<String, String>? {
            val ranked = list.sortedByDescending { com.example.kora.core.AppAccessStore.isAllowed(it.second) }
            return ranked.firstOrNull { it.second.equals(query, ignoreCase = true) }
                ?: ranked.firstOrNull { normalize(it.first) == norm }
                ?: ranked.firstOrNull { normalize(it.first).contains(norm) }
                ?: ranked.firstOrNull { normalize(it.second).contains(norm) }
                ?: matchByTokens(ranked, query)
        }
        var match = findBest(loadLaunchableApps(service))
        // Avoid expensive 10s+ PackageManager rescans on simple typos when cache is still fresh.
        if (match == null && System.currentTimeMillis() - cachedAppsAtMs > 60_000L) {
            match = findBest(loadLaunchableApps(service, forceRefresh = true))
        }
        match ?: return runtime.incident("app_not_found", "App '$query' not installed", "Call list_apps to check exact names.")

        if (!com.example.kora.core.AppAccessStore.isAllowed(match.second)) {
            return buildJsonObject {
                put("ok", false)
                put("error", "app_blocked")
                put("app", match.first)
                put("package", match.second)
                put("note", "${match.first} is disabled in Settings > App Access. Tell the user they can enable it there if they want you to access it.")
            }
        }

        val intent = service.packageManager.getLaunchIntentForPackage(match.second)?.apply {
            // Reset the target app's task to its launcher entry so a previously opened sub-screen
            // (e.g. Settings parked on Wi-Fi settings) can't make open_app land on a different page/package.
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        } ?: return runtime.incident("launch_failed", "No launch intent for ${match.first}", "Try list_apps.")

        val beforeSnap = runtime.lastSnapshot ?: runtime.capture(service)
        service.startActivity(intent)
        delay(350L)

        // Wait until the target app finishes painting real UI (not just a splash/spinner), capped at 5s.
        val targetPkg = match.second
        val deadline = System.currentTimeMillis() + 5_000L
        var afterSnap = runtime.capture(service)
        while (System.currentTimeMillis() < deadline &&
            (afterSnap.packageName != targetPkg || ToolRuntime.isLoadingScreen(afterSnap))
        ) {
            delay(180L)
            afterSnap = runtime.capture(service)
        }
        // Cold-launched apps often paint a partial shell (e.g. bottom nav with 3 items) before
        // inflating the top bar and content list. Wait briefly for the tree to finish populating.
        var stabilizeChecks = 0
        while (afterSnap.packageName == targetPkg && afterSnap.elements.size <= 6 && stabilizeChecks < 3 && System.currentTimeMillis() < deadline) {
            delay(300L)
            val next = runtime.capture(service)
            if (next.packageName == targetPkg && (next.elements.size > afterSnap.elements.size || next.signature != afterSnap.signature)) {
                afterSnap = next
                stabilizeChecks = 0
            } else {
                stabilizeChecks++
            }
        }
        val stillLoading = afterSnap.packageName == targetPkg && ToolRuntime.isLoadingScreen(afterSnap)
        // Trigger visual scan only after the new app's UI is actually on screen.
        if (afterSnap.packageName == targetPkg && afterSnap.elements.isNotEmpty() && !stillLoading) {
            KoraOverlayFx.showScan()
        }
        val opened = afterSnap.packageName == targetPkg && !stillLoading && afterSnap.elements.isNotEmpty()
        val changed = afterSnap.signature != beforeSnap.signature || opened
        val appIntents = if (opened) {
            com.example.kora.accessibility.AppStructureProbe.probeExportedIntentsFast(service, targetPkg)
        } else emptyList()
        val apkMap = if (opened) {
            com.example.kora.accessibility.ApkCapabilityScanner.scanCached(service, targetPkg, timeoutMs = 2500L)
        } else null
        if (opened) runtime.recordSuccess()
        return buildJsonObject {
            put("ok", opened)
            put("verified", opened)
            put("screen_settled", !stillLoading && afterSnap.elements.isNotEmpty())
            put("opened", match.first)
            put("package", match.second)
            put("screen_changed", changed)
            if (stillLoading) {
                put("loading", true)
                put("note", "App is still loading. Wait briefly and call screen_look() before tapping.")
            }
            if (appIntents.isNotEmpty()) {
                put("app_intents", appIntents.joinToString(", "))
            }
            if (apkMap != null && !apkMap.isEmpty()) {
                put("apk_map", apkMap.compactSummary(maxItems = 24))
            }
            put("app", afterSnap.packageName)
            put("screen_map", afterSnap.formatMap())
            put("screen", afterSnap.formatCompact())
        }
    }

    suspend fun closeApp(
        service: KoraAccessibilityService,
        runtime: ToolRuntime,
        args: JsonObject,
    ): Pair<JsonObject, String?> {
        val target = args.strArg("name")
        if (target.isEmpty()) {
            return runtime.incident("invalid_args", "Missing app name", "Pass app name to close.") to null
        }
        val norm = normalize(target)
        val (sw, sh) = KoraAccessibilityService.screenSize(service)

        val beforePkg = (runtime.lastSnapshot ?: runtime.capture(service)).packageName

        // 1. Primary path: Shizuku `am force-stop <pkg>` — 100% accurate, instant, immune to OEM Recents quirks.
        val apps = loadLaunchableApps(service).sortedByDescending { com.example.kora.core.AppAccessStore.isAllowed(it.second) }
        val matchedApp = apps.firstOrNull { it.second.equals(target, ignoreCase = true) }
            ?: apps.firstOrNull { normalize(it.first) == norm }
            ?: apps.firstOrNull { normalize(it.first).startsWith(norm) }
            ?: apps.firstOrNull { normalize(it.first).contains(norm) || it.second.lowercase().contains(norm) }
        if (matchedApp != null) {
            val (label, pkg) = matchedApp
            if (!com.example.kora.core.AppAccessStore.isAllowed(pkg)) {
                return buildJsonObject {
                    put("ok", false)
                    put("error", "app_blocked")
                    put("app", label)
                    put("package", pkg)
                    put("note", "$label is disabled in Settings > App Access. Tell the user they can enable it there if they want you to control it.")
                } to null
            }
            val protected = pkg == service.packageName ||
                pkg.contains("launcher") || pkg.contains("systemui")
            if (!protected) {
                // Remove task card(s) from Recents first (`am force-stop` alone leaves the card behind on Android/ColorOS).
                val recentsOut = ShizukuHelper.runCommand("dumpsys activity recents").getOrNull().orEmpty()
                val taskRegex = Regex("""Task\{[^#]+#(\d+)\s+[^}]*(?::|\bI=)${Regex.escape(pkg)}(?:[}/])""")
                val taskIds = taskRegex.findAll(recentsOut).map { it.groupValues[1] }.distinct().toList()
                taskIds.forEach { tid -> ShizukuHelper.runCommand("am stack remove $tid") }

                val forceStop = ShizukuHelper.runCommand("am force-stop $pkg")
                if (forceStop.isSuccess) {
                    val wasForeground = beforePkg == pkg
                    if (wasForeground) {
                        service.performGlobalAction(AccessibilityService.GLOBAL_ACTION_HOME)
                        delay(200L)
                    }
                    val finalSnap = runtime.capture(service)
                    return buildJsonObject {
                        put("ok", true)
                        put("verified", true)
                        put("method", "shizuku")
                        put("target", label)
                        put("package", pkg)
                        put("removed_tasks", taskIds.size)
                        put("returned_home", wasForeground)
                        put("note", "Closed $label ($pkg) and removed ${taskIds.size} card(s) from Recents.")
                        put("screen", finalSnap.formatCompact())
                    } to null
                }
            }
        }

        // 2. Fallback: Accessibility Recents swipe when Shizuku isn't active.
        service.performGlobalAction(AccessibilityService.GLOBAL_ACTION_RECENTS)
        delay(350L)

        // Wait until Recents actually opens — NEVER swipe sideways inside the app itself.
        val recentsDeadline = System.currentTimeMillis() + 1_800L
        var recentsSnap = runtime.capture(service)
        fun isRecentsScreen(s: com.example.kora.accessibility.ScreenSnapshot): Boolean {
            val pkg = s.packageName.lowercase()
            if (pkg.contains("launcher") || pkg.contains("recents") || pkg.contains("quickstep") || pkg.contains("miui.home")) return true
            return s.elements.any {
                val l = it.label.lowercase()
                l.contains("no recent") || l.contains("clean up") || l.contains("clear all")
            }
        }
        while (System.currentTimeMillis() < recentsDeadline && !isRecentsScreen(recentsSnap) && recentsSnap.packageName == beforePkg) {
            delay(150L)
            recentsSnap = runtime.capture(service)
        }
        if (!isRecentsScreen(recentsSnap)) {
            return buildJsonObject {
                put("ok", false)
                put("verified", false)
                put("target", target)
                put("note", "Recents screen did not open in time; did not swipe inside the app.")
                put("screen", recentsSnap.formatCompact())
            } to null
        }

        val ignoreLabels = setOf("more", "close", "clean up", "clear all", "no recent tasks", "lock")
        fun findCard(snap: com.example.kora.accessibility.ScreenSnapshot) =
            snap.elements.firstOrNull { e ->
                val l = e.label.trim().lowercase()
                l.length in 1..90 && !l.startsWith("com.") && !l.startsWith("org.") &&
                    l !in ignoreLabels && e.centerY in (sh * 0.12f).toInt()..(sh * 0.80f).toInt() &&
                    normalize(l).contains(norm)
            }

        var closed = false
        var lastSnap = recentsSnap
        var prevSig = recentsSnap.signature
        var scrollDir = 1 // 1 = left->right, -1 = right->left
        for (attempt in 0..3) {
            val snap = if (attempt == 0) recentsSnap else runtime.capture(service)
            lastSnap = snap
            val card = findCard(snap)
            if (card != null) {
                val startX = card.centerX.toFloat().coerceIn(sw * 0.15f, sw * 0.88f)
                // Use the card's real Y first; retry higher (ColorOS header zone) if still present.
                val startY = if (attempt == 0) {
                    card.centerY.toFloat().coerceIn(sh * 0.30f, sh * 0.65f)
                } else {
                    sh * 0.35f
                }
                service.swipe(startX, startY, startX, sh * 0.04f, 240L)
                delay(520L)
                var check = runtime.capture(service)
                var waitTries = 0
                while (check.elements.isEmpty() && waitTries < 2) {
                    delay(260L)
                    check = runtime.capture(service)
                    waitTries++
                }
                lastSnap = check
                // Do NOT trust "No recent tasks" on ColorOS/Realme — it stays in the tree even when cards exist.
                // Only declare closed after swiping a matched card and confirming it disappeared on a non-empty Recents frame.
                closed = isRecentsScreen(check) && check.elements.isNotEmpty() && findCard(check) == null
                if (closed) break
                continue
            }
            if (attempt < 3) {
                // Step gently ONE card at a time in Recents; flip direction if we hit an edge.
                if (scrollDir > 0) {
                    service.swipe(sw * 0.30f, sh * 0.50f, sw * 0.72f, sh * 0.50f, 240L)
                } else {
                    service.swipe(sw * 0.72f, sh * 0.50f, sw * 0.30f, sh * 0.50f, 240L)
                }
                delay(320L)
                val after = runtime.capture(service)
                if (after.signature == prevSig) {
                    if (scrollDir > 0) {
                        scrollDir = -1
                    } else {
                        lastSnap = after
                        break
                    }
                }
                prevSig = after.signature
            }
        }

        if (closed) {
            service.performGlobalAction(AccessibilityService.GLOBAL_ACTION_HOME)
            delay(220L)
            val finalSnap = runtime.capture(service)
            return buildJsonObject {
                put("ok", true)
                put("verified", true)
                put("target", target)
                put("returned_home", true)
                put("note", "Closed $target and returned to Home.")
                put("screen", finalSnap.formatCompact())
            } to null
        }

        // Visual handoff: stay on Recents and send a real screenshot so Gemini sees & closes the right card.
        val b64 = ScreenshotCapture.captureAnnotatedJpeg(service, lastSnap.elements)
        return buildJsonObject {
            put("ok", false)
            put("verified", false)
            put("target", target)
            put("returned_home", false)
            put("staying_on_recents", true)
            put("has_screenshot", b64 != null)
            put(
                "note",
                "Could not confirm '$target' by label. Staying on Recents with screenshot attached. " +
                    "If you see '$target' on the visible card, swipe up (x1=0.5, y1=0.56, x2=0.5, y2=0.08) to close it, then call system_action('home'). " +
                    "Otherwise swipe right gently one card (x1=0.30, y1=0.50, x2=0.72, y2=0.50) and call screen_visual().",
            )
            put("screen", lastSnap.formatCompact())
        } to b64
    }

    @Volatile
    private var cachedApps: List<Pair<String, String>> = emptyList()

    @Volatile
    private var cachedAppsAtMs: Long = 0L

    fun warmAppCache(context: Context) {
        if (cachedApps.isNotEmpty()) return
        loadLaunchableApps(context.applicationContext)
    }

    private fun loadLaunchableApps(context: Context, forceRefresh: Boolean = false): List<Pair<String, String>> {
        val now = System.currentTimeMillis()
        if (!forceRefresh && cachedApps.isNotEmpty() && now - cachedAppsAtMs < 300_000L) {
            return cachedApps
        }
        val pm = context.packageManager
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val fresh = pm.queryIntentActivities(intent, 0)
            .map { info ->
                val label = info.loadLabel(pm).toString().trim()
                val pkg = info.activityInfo.packageName
                label to pkg
            }
            .distinctBy { it.second }
            .sortedBy { it.first.lowercase() }
        cachedApps = fresh
        cachedAppsAtMs = now
        return fresh
    }

    /** Token-overlap fallback so queries like "Google Play Store" resolve to "Play Store". */
    internal fun matchByTokens(list: List<Pair<String, String>>, query: String): Pair<String, String>? {
        val noise = setOf("app", "apps", "the", "my", "open")
        val qTokens = query.lowercase().split(Regex("[^a-z0-9]+")).filter { it.length >= 2 && it !in noise }.toSet()
        if (qTokens.isEmpty()) return null
        return list.mapNotNull { entry ->
            val aTokens = entry.first.lowercase().split(Regex("[^a-z0-9]+")).filter { it.length >= 2 && it !in noise }.toSet()
            if (aTokens.isEmpty()) return@mapNotNull null
            val overlap = qTokens.intersect(aTokens).size
            // Require all app-name tokens to appear in the query (e.g. "play" & "store" in "google play store").
            if (overlap >= 1 && overlap == aTokens.size) {
                entry to (overlap * 100 - entry.first.length)
            } else {
                null
            }
        }.maxByOrNull { it.second }?.first
    }

    private fun normalize(s: String): String = s.lowercase().replace(Regex("[^a-z0-9]"), "")
}
