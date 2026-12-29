package com.example.kora.tools

import android.os.SystemClock
import com.example.kora.accessibility.KoraAccessibilityService
import com.example.kora.accessibility.ScreenElement
import com.example.kora.accessibility.ScreenSnapshot
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

class ToolRuntime {
    @Volatile
    var lastSnapshot: ScreenSnapshot? = null
        private set

    private var consecutiveFailures = 0
    private var lastSignature = ""
    private var unchangedStreak = 0
    @Volatile
    private var lastSubmitAtMs = 0L
    @Volatile
    private var lastSubmitPkg = ""

    fun recordSubmitted(pkg: String, nowMs: Long = SystemClock.uptimeMillis()) {
        lastSubmitPkg = pkg
        lastSubmitAtMs = nowMs
    }

    /** Prevents LLM double-submitting by tapping a Search/Enter tab right after type_text(submit=true). */
    fun isDuplicateSubmitPress(pkg: String, label: String, nowMs: Long = SystemClock.uptimeMillis()): Boolean {
        if (pkg.isBlank() || pkg != lastSubmitPkg) return false
        if (nowMs - lastSubmitAtMs > 3_500L) return false
        val l = label.trim().lowercase()
        return l in setOf("search", "enter", "go", "done", "submit", "send")
    }

    fun capture(service: KoraAccessibilityService): ScreenSnapshot {
        val snap = service.snapshot()
        // Never overwrite a valid cached snapshot with a transient empty/unknown frame.
        if (snap.elements.isNotEmpty() && snap.packageName != "unknown") {
            lastSnapshot = snap
        }
        return snap
    }

    /** Stores an event-driven snapshot only when it contains real UI elements. */
    fun storeLiveSnapshot(snap: ScreenSnapshot) {
        if (snap.elements.isNotEmpty() && snap.packageName != "unknown") {
            lastSnapshot = snap
        }
    }

    /**
     * Reactive event-driven settle (ported from iCode PhoneSettler): wakes immediately from
     * KoraAccessibilityService.eventTicks instead of fixed polling, strictly bounded.
     */
    suspend fun awaitScreenSettled(
        service: KoraAccessibilityService,
        beforeSig: String,
        timeoutMs: Long = 1_400L,
    ): Pair<ScreenSnapshot, Boolean> {
        val start = SystemClock.uptimeMillis()
        val since = service.lastEvent
        val startWindow = 320L
        val quietWindow = 160L
        while (true) {
            val now = SystemClock.uptimeMillis()
            val last = service.lastEvent
            val evChanged = last > since
            val elapsed = now - start
            val quiet = now - maxOf(last, start)
            if (elapsed >= timeoutMs || (!evChanged && elapsed >= startWindow) || (evChanged && quiet >= quietWindow)) {
                break
            }
            val rem = (timeoutMs - elapsed).coerceAtLeast(1L)
            val waitMs = if (!evChanged) minOf(startWindow - elapsed, rem) else minOf(quietWindow - quiet, rem)
            withTimeoutOrNull(waitMs.coerceAtLeast(1L)) {
                service.eventTicks.first { it > last }
            }
        }
        var latest = service.snapshot()
        var changed = latest.signature != beforeSig
        // Wait past splash/spinner screens (e.g. cold-start apps showing only a ProgressBar) so the model acts on real UI.
        if (isLoadingScreen(latest)) {
            val loadingDeadline = SystemClock.uptimeMillis() + LOADING_WAIT_MS
            while (SystemClock.uptimeMillis() < loadingDeadline && isLoadingScreen(latest)) {
                val last = service.lastEvent
                withTimeoutOrNull(250L) {
                    service.eventTicks.first { it > last }
                }
                val retry = service.snapshot()
                if (retry.elements.isNotEmpty() && retry.packageName != "unknown") {
                    latest = retry
                    changed = latest.signature != beforeSig
                }
            }
        }
        if (changed && latest.elements.isNotEmpty()) {
            unchangedStreak = 0
        } else if (!changed && latest.elements.isNotEmpty()) {
            // Only count unchangedStreak when we actually have readable UI elements.
            unchangedStreak++
        } else {
            unchangedStreak = 0
        }
        lastSignature = latest.signature
        if (latest.elements.isNotEmpty() && latest.packageName != "unknown") {
            lastSnapshot = latest
        }
        return latest to changed
    }

    fun recordSuccess() {
        consecutiveFailures = 0
    }

    fun incident(category: String, error: String, hint: String): JsonObject {
        consecutiveFailures++
        return buildJsonObject {
            put("ok", false)
            put("error", error)
            put("incident_category", category)
            put("consecutive_failures", consecutiveFailures)
            put("recovery_hint", hint)
        }
    }

    fun loopWarning(): String? =
        if (unchangedStreak >= 2) "Screen did not change. Do NOT repeat the same action — try scroll, back, or tap_visual()."
        else null

    companion object {
        const val LOADING_WAIT_MS = 3_600L

        private val LOADING_WORDS = listOf("loading", "in progress", "please wait", "initializing", "opening", "connecting")

        /** True when a screen is blank or only shows a spinner/loading placeholder rather than interactive UI. */
        fun isLoadingScreen(snap: ScreenSnapshot): Boolean {
            if (snap.packageName == "unknown" || snap.elements.isEmpty()) return true
            if (snap.elements.size > 3) return false
            return snap.elements.any { el ->
                val role = el.role.lowercase()
                val label = el.label.lowercase()
                role.contains("progress") || LOADING_WORDS.any { label.contains(it) }
            }
        }
    }

    private fun cleanExpectedLabel(raw: String): String =
        raw.trim()
            .replace(Regex("^[a-zA-Z]+:\\s*"), "")
            .replace(Regex("\\s*\\[[^\\]]*\\]$"), "")
            .trim()
            .trim('"')
            .trim()

    fun resolveElement(service: KoraAccessibilityService, target: String, expectedLabel: String): Pair<ScreenElement?, ScreenSnapshot> {
        val cached = lastSnapshot
        val snap = if (cached == null || cached.elements.isEmpty()) capture(service) else cached
        val cleanTarget = cleanExpectedLabel(target)
        val cleanExpected = cleanExpectedLabel(expectedLabel)
        val num = target.trim().removePrefix("#").toIntOrNull()
        if (num != null) {
            val byIdx = snap.elements.firstOrNull { it.index == num }
            if (byIdx != null && (cleanExpected.isEmpty() || byIdx.label.contains(cleanExpected, ignoreCase = true))) {
                return byIdx to snap
            }
        }
        if (cleanExpected.isNotEmpty()) {
            findByLabel(snap.elements, cleanExpected)?.let { return it to snap }
        }
        if (num == null) {
            findByLabel(snap.elements, cleanTarget)?.let { return it to snap }
        }
        val fresh = capture(service)
        if (cleanExpected.isNotEmpty()) {
            findByLabel(fresh.elements, cleanExpected)?.let { return it to fresh }
        }
        if (num == null) {
            findByLabel(fresh.elements, cleanTarget)?.let { return it to fresh }
        }
        // Only fall back to numeric index when NO expected_label was given — never tap a wrong shifted button.
        if (num != null && cleanExpected.isEmpty()) {
            fresh.elements.firstOrNull { it.index == num }?.let { return it to fresh }
        }
        return null to fresh
    }

    fun findByLabel(elements: List<ScreenElement>, query: String): ScreenElement? {
        val q = query.trim().lowercase()
        if (q.isEmpty()) return null
        return elements.firstOrNull { it.label.lowercase() == q }
            ?: elements.firstOrNull { it.label.lowercase().startsWith(q) }
            ?: elements.firstOrNull { it.label.lowercase().contains(q) }
    }
}
