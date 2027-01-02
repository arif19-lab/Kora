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

data class ScreenSettleResult(
    val snapshot: ScreenSnapshot,
    val changed: Boolean,
    val settled: Boolean,
    val timedOut: Boolean,
    val loading: Boolean,
)

data class ElementTargetResolution(
    val element: ScreenElement? = null,
    val ambiguous: List<ScreenElement> = emptyList(),
    val mismatch: String = "",
)

class ToolRuntime {
    @Volatile
    var lastSnapshot: ScreenSnapshot? = null
        private set

    private var consecutiveFailures = 0
    private var lastSignature = ""
    private var unchangedStreak = 0
    @Volatile
    private var visualObservation: Pair<String, Long>? = null
    @Volatile
    private var lastVisualMapSnapshot: Pair<ScreenSnapshot, Long>? = null

    fun recordVisualMapSnapshot(snap: ScreenSnapshot, nowMs: Long = SystemClock.uptimeMillis()) {
        lastVisualMapSnapshot = snap to nowMs
    }

    fun recentVisualMapSnapshot(packageName: String, nowMs: Long = SystemClock.uptimeMillis(), maxAgeMs: Long = 30_000L): ScreenSnapshot? {
        val entry = lastVisualMapSnapshot ?: return null
        if (nowMs < entry.second || nowMs - entry.second > maxAgeMs) return null
        return entry.first.takeIf { packageName == "unknown" || it.packageName == packageName }
    }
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

    fun recordVisualObservation(signature: String, nowMs: Long = SystemClock.uptimeMillis()) {
        visualObservation = signature to nowMs
    }

    fun consumeVisualObservation(nowMs: Long = SystemClock.uptimeMillis(), maxAgeMs: Long = 30_000L): String? {
        val observed = visualObservation
        visualObservation = null
        return observed?.first?.takeIf { nowMs >= observed.second && nowMs - observed.second <= maxAgeMs }
    }

    /**
     * Reactive event-driven settle (ported from iCode PhoneSettler): wakes immediately from
     * KoraAccessibilityService.eventTicks instead of fixed polling, strictly bounded.
     */
    suspend fun awaitScreenSettled(
        service: KoraAccessibilityService,
        beforeSig: String,
        timeoutMs: Long = 1_400L,
    ): ScreenSettleResult {
        val start = SystemClock.uptimeMillis()
        val since = service.lastEvent
        val startWindow = 320L
        val quietWindow = 160L
        var stableWindowReached = false
        while (true) {
            val now = SystemClock.uptimeMillis()
            val last = service.lastEvent
            val evChanged = last > since
            val elapsed = now - start
            val quiet = now - maxOf(last, start)
            if (elapsed >= timeoutMs || (!evChanged && elapsed >= startWindow) || (evChanged && quiet >= quietWindow)) {
                stableWindowReached = (!evChanged && elapsed >= startWindow) || (evChanged && quiet >= quietWindow)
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
        var loadingTimedOut = false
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
            loadingTimedOut = isLoadingScreen(latest)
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
        val loading = isLoadingScreen(latest)
        val timedOut = loadingTimedOut || !stableWindowReached
        return ScreenSettleResult(
            snapshot = latest,
            changed = changed,
            settled = !loading && !timedOut,
            timedOut = timedOut,
            loading = loading,
        )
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
            .replace(Regex("(?i)(you are now using a picker\\..*|swipe up or down to choose a value\\.?$)"), "")
            .replace(Regex("(?i)(\\d{1,2})(hour|minute|second)\\b"), "$1")
            .replace(Regex("^[a-zA-Z]+:\\s*"), "")
            .replace(Regex("\\s*\\[[^\\]]*\\]$"), "")
            .trim()
            .trim('"')
            .trim()

    fun resolveElement(service: KoraAccessibilityService, target: String, expectedLabel: String): Pair<ScreenElement?, ScreenSnapshot> {
        // Resolve every action against the current UI; cached indices and bounds can go stale after transitions.
        val snap = capture(service)
        return resolveTarget(snap, target, expectedLabel).element to snap
    }

    /** Resolve a target without silently choosing the first of several identical visible labels. */
    fun resolveTarget(snap: ScreenSnapshot, target: String, expectedLabel: String): ElementTargetResolution {
        val cleanTarget = cleanExpectedLabel(target)
        val cleanExpected = cleanExpectedLabel(expectedLabel)
        val isExplicitIndex = target.trim().startsWith("#")
        val num = if (isExplicitIndex) target.trim().removePrefix("#").toIntOrNull() else null
        if (num != null) {
            val byIdx = snap.elements.firstOrNull { it.index == num }
            if (byIdx != null && (cleanExpected.isEmpty() || normalizeLabel(cleanExpectedLabel(byIdx.label)).contains(normalizeLabel(cleanExpected)))) {
                return ElementTargetResolution(element = byIdx)
            }
            // A stale explicit index can recover only through one unique expected label.
            if (cleanExpected.isEmpty()) return ElementTargetResolution(mismatch = "No current element has index #$num")
            val expectedResolution = resolveUniqueLabel(snap.elements, cleanExpected)
            if (expectedResolution.element != null || expectedResolution.ambiguous.isNotEmpty()) return expectedResolution
            return ElementTargetResolution(mismatch = "Index #$num is stale; no unique current '${cleanExpected}' control was found")
        }

        // MCP callers commonly pass a bare index with expected_label. Honor that index only when
        // the live node at that index actually matches; otherwise continue with unique label lookup.
        val bareIndex = cleanTarget.toIntOrNull()
        if (bareIndex != null && cleanExpected.isNotEmpty()) {
            val indexed = snap.elements.firstOrNull { it.index == bareIndex }
            if (indexed != null && normalizeLabel(cleanExpectedLabel(indexed.label)).contains(normalizeLabel(cleanExpected))) {
                return ElementTargetResolution(element = indexed)
            }
        }

        val query = cleanExpected.ifEmpty { cleanTarget }
        if (query.isBlank()) return ElementTargetResolution()
        return resolveUniqueLabel(snap.elements, query)
    }

    private fun resolveUniqueLabel(elements: List<ScreenElement>, query: String): ElementTargetResolution {
        val normalizedQuery = normalizeLabel(query)
        if (normalizedQuery.isBlank()) return ElementTargetResolution()
        val variants = labelVariants(normalizedQuery)
        val tiers = listOf<(String) -> Boolean>(
            { normalizedLabel -> normalizedLabel in variants },
            { normalizedLabel -> variants.any { normalizedLabel.startsWith(it) } },
            { normalizedLabel -> variants.any { normalizedLabel.contains(it) } },
        )
        for (matches in tiers) {
            val candidates = elements.filter { matches(normalizeLabel(cleanExpectedLabel(it.label))) }
            when (candidates.size) {
                0 -> Unit
                1 -> return ElementTargetResolution(element = candidates.single())
                else -> return ElementTargetResolution(ambiguous = candidates)
            }
        }
        return ElementTargetResolution()
    }

    /**
     * Resolves a label with exact -> prefix -> substring tiers, symbol synonyms (+/Add, =/Equals),
     * and a preference for real clickable controls over editable field text.
     */
    fun findByLabel(
        elements: List<ScreenElement>,
        query: String,
        excludeEditable: Boolean = false,
        allowSubstring: Boolean = true,
    ): ScreenElement? {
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
        if (!allowSubstring) return null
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
