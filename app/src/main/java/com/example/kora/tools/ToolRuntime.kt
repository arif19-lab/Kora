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

        private val SYMBOL_ALIASES = mapOf('×' to '*', '÷' to '/', '−' to '-', '–' to '-', '➕' to '+', '✖' to '*')
        private val SYNONYM_GROUPS = listOf(
            setOf("+", "add", "plus"),
            setOf("-", "subtract", "minus"),
            setOf("*", "multiply", "times"),
            setOf("/", "divide", "division"),
            setOf("=", "equals", "equal"),
            setOf("%", "percent", "percentage"),
        )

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
        val isExplicitIndex = target.trim().startsWith("#")
        val num = if (isExplicitIndex) target.trim().removePrefix("#").toIntOrNull() else null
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
        // Only fall back to numeric index when explicitly requested with #
        if (num != null && cleanExpected.isEmpty()) {
            fresh.elements.firstOrNull { it.index == num }?.let { return it to fresh }
        }
        return null to fresh
    }

    /**
     * Resolves a label with exact -> prefix -> substring tiers, symbol synonyms (+/Add, =/Equals),
     * and a preference for real clickable controls over editable field text.
     */
    fun findByLabel(elements: List<ScreenElement>, query: String, excludeEditable: Boolean = false): ScreenElement? {
        val q = normalizeLabel(query)
        if (q.isEmpty()) return null
        val pool = if (excludeEditable) elements.filter { !it.editable } else elements
        val variants = labelVariants(q)

        // Filter out nodes vetoed by MistakeRuleEngine (-600 score)
        val validPool = pool.filter { el ->
            val adj = MistakeRuleEngine.computeAdjustment("", query, el, 1080, 2400)
            adj > -500
        }

        fun pick(match: (String) -> Boolean): ScreenElement? {
            val hits = validPool.filter { match(normalizeLabel(it.label)) }
            return hits.firstOrNull { it.clickable && !it.editable }
                ?: hits.firstOrNull { !it.editable }
                ?: hits.firstOrNull()
        }
        // Exact match tier
        pick { it in variants }?.let { return it }
        // Starts with tier
        pick { n -> variants.any { n.startsWith(it) } }?.let { return it }
        // Substring before " · "
        val beforeDot = query.substringBefore(" · ").trim()
        if (beforeDot.isNotEmpty() && beforeDot != query) {
            val dotVariants = labelVariants(normalizeLabel(beforeDot))
            pick { it in dotVariants }?.let { return it }
        }
        // Contains match tier (excluding editable fields so short words like "Alarm" do not accidentally match "Alarm name" input)
        val nonEditablePool = validPool.filter { !it.editable }
        fun pickNonEditable(match: (String) -> Boolean): ScreenElement? {
            val hits = nonEditablePool.filter { match(normalizeLabel(it.label)) }
            return hits.firstOrNull { it.clickable } ?: hits.firstOrNull()
        }
        return pickNonEditable { n -> variants.any { n.contains(it) } }
    }

    fun normalizeDigits(raw: String): String = buildString {
        raw.forEach { ch ->
            when (ch) {
                '০', '०' -> append('0')
                '১', '१' -> append('1')
                '২', '२' -> append('2')
                '৩', '३' -> append('3')
                '৪', '४' -> append('4')
                '৫', '५' -> append('5')
                '৬', '६' -> append('6')
                '৭', '७' -> append('7')
                '৮', '८' -> append('8')
                '৯', '९' -> append('9')
                else -> append(ch)
            }
        }
    }

    private fun normalizeLabel(raw: String): String =
        normalizeDigits(raw.trim().lowercase())
            .map { ch -> SYMBOL_ALIASES[ch] ?: ch }
            .joinToString("")
            .replace(Regex("\\s+"), " ")

    private fun labelVariants(q: String): Set<String> =
        SYNONYM_GROUPS.firstOrNull { q in it } ?: setOf(q)
}
