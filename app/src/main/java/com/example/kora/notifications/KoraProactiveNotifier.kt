package com.example.kora.notifications

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.media.AudioAttributes
import android.media.AudioManager
import android.os.Build
import android.speech.tts.TextToSpeech
import androidx.core.app.NotificationCompat
import com.example.kora.accessibility.Decision2Client
import com.example.kora.core.AppAccessStore
import com.example.kora.core.KoraLog
import com.example.kora.live.CallState
import com.example.kora.live.VoiceCallSession
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentHashMap

/**
 * Mika-style Proactive urgent notification watcher powered strictly by gemini-decision-2.
 * When enabled in Settings > Notifications (48h), judges incoming non-ongoing notifications
 * and posts a high-priority Kora Proactive Alert for OTPs, bank/security alerts, missed calls,
 * or urgent personal messages — with per-app cooldown so it never spams.
 */
object KoraProactiveNotifier {
    private const val PREFS = "kora_proactive"
    private const val KEY_ENABLED = "proactive_enabled"
    private const val KEY_SPEAK = "proactive_speak_enabled"
    private const val KEY_SPEAK_APPS = "speak_all_apps"
    private const val KEY_MUTED_APPS = "muted_notice_apps"
    private const val KEY_AI_SUMMARY = "ai_summary_enabled"
    private const val KEY_SEEN_LINES = "seen_notice_lines"
    private const val CHANNEL = "kora_proactive_alerts"
    private const val COOLDOWN_MS = 12_000L
    private const val ALERT_BASE_ID = 94_000
    private const val SPOKEN_DEDUPE_MS = 8_000L
    private const val SEEN_LINE_TTL_MS = 20_000L
    private const val MAX_SPOKEN_KEYS = 200
    private const val BURST_WINDOW_MS = 600L
    private const val MAX_SEEN_LINES = 1600
    private const val MAX_TOPIC_CHARS = 28
    private const val MAX_MSG_CHARS = 110
    private val URL_RE = Regex("https?://\\S+", RegexOption.IGNORE_CASE)
    private val GROUP_COUNT_RE = Regex("\\s*\\(\\d+\\s+(new\\s+)?messages?\\)\\s*$", RegexOption.IGNORE_CASE)
    private val PURE_DIGITS_RE = Regex("^[\\d\\s+\\-()]+$")
    private val TOPIC_SEP_RE = Regex("\\s*[|•—–]\\s*|\\s+-\\s+")

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val lastCheckedAt = ConcurrentHashMap<String, Long>()
    private val recentlySpoken = ConcurrentHashMap<String, Long>()
    private val seenLineTimes = ConcurrentHashMap<String, Long>()
    private val appLabels = ConcurrentHashMap<String, String>()
    private val pendingLock = Any()
    private val pendingByApp = HashMap<String, LinkedHashMap<String, SavedNotice>>()
    private val pendingSeq = HashMap<String, Long>()
    private val WHITESPACE = Regex("\\s+")
    private val _speakApps = MutableStateFlow<Set<String>>(emptySet())
    val speakApps: StateFlow<Set<String>> = _speakApps.asStateFlow()
    private var speakAppsLoaded = false
    @Volatile
    private var mutedApps: Set<String> = emptySet()
    @Volatile
    private var mutedAppsLoaded = false
    private var alertSeq = 0
    @Volatile
    private var tts: TextToSpeech? = null
    @Volatile
    private var ttsReady = false

    fun loadSpeakApps(context: Context): Set<String> {
        if (!speakAppsLoaded) {
            speakAppsLoaded = true
            _speakApps.value = context.applicationContext
                .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .getStringSet(KEY_SPEAK_APPS, emptySet())
                .orEmpty()
                .toSet()
        }
        return _speakApps.value
    }

    fun isMutedApp(context: Context, pkg: String): Boolean {
        if (pkg.isBlank() || pkg == context.packageName || pkg == "android" || pkg == "com.android.systemui") return false
        if (!mutedAppsLoaded) {
            mutedAppsLoaded = true
            mutedApps = context.applicationContext
                .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .getStringSet(KEY_MUTED_APPS, emptySet())
                .orEmpty()
                .toSet()
        }
        return pkg in mutedApps
    }

    private fun updateMutedApp(context: Context, pkg: String, muted: Boolean) {
        if (pkg.isBlank() || pkg == context.packageName || pkg == "android" || pkg == "com.android.systemui") return
        isMutedApp(context, pkg) // ensure loaded
        val next = if (muted) mutedApps + pkg else mutedApps - pkg
        mutedApps = next
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putStringSet(KEY_MUTED_APPS, next).apply()
    }

    fun setSpeakApp(context: Context, pkg: String, enabled: Boolean) {
        if (enabled && !AppAccessStore.isAllowed(pkg)) return
        val current = loadSpeakApps(context)
        val next = if (enabled) current + pkg else current - pkg
        _speakApps.value = next
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putStringSet(KEY_SPEAK_APPS, next).apply()
        // Explicitly turning an app OFF disables its notifications at the OS level via Shizuku
        // (no popup, banner, sound, or vibration) with KoraNoticeListener cancel as fallback.
        updateMutedApp(context, pkg, muted = !enabled)
        scope.launch {
            val action = if (enabled) "grant" else "revoke"
            val res = com.example.kora.core.ShizukuHelper.runCommand(
                "pm $action --user 0 $pkg android.permission.POST_NOTIFICATIONS",
            )
            if (res.isSuccess) {
                KoraLog.warn("notice", "OS POST_NOTIFICATIONS ${action}ed for $pkg")
            }
        }
    }

    fun clearSpeakApps(context: Context) {
        speakAppsLoaded = true
        _speakApps.value = emptySet()
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putStringSet(KEY_SPEAK_APPS, emptySet()).apply()
    }

    fun allowAllSpeakApps(context: Context, packages: Collection<String>) {
        val next = packages.filter { it.isNotBlank() && AppAccessStore.isAllowed(it) }.toSet()
        speakAppsLoaded = true
        _speakApps.value = next
        mutedAppsLoaded = true
        mutedApps = emptySet()
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putStringSet(KEY_SPEAK_APPS, next)
            .putStringSet(KEY_MUTED_APPS, emptySet())
            .apply()
    }

    fun isEnabled(context: Context): Boolean =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getBoolean(KEY_ENABLED, true)

    fun setEnabled(context: Context, enabled: Boolean) {
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putBoolean(KEY_ENABLED, enabled).apply()
    }

    fun isSpeakEnabled(context: Context): Boolean =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getBoolean(KEY_SPEAK, true)

    fun setSpeakEnabled(context: Context, enabled: Boolean) {
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putBoolean(KEY_SPEAK, enabled).apply()
    }

    fun isAiSummaryEnabled(context: Context): Boolean =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getBoolean(KEY_AI_SUMMARY, true)

    fun setAiSummaryEnabled(context: Context, enabled: Boolean) {
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putBoolean(KEY_AI_SUMMARY, enabled).apply()
    }

    fun evaluateAsync(context: Context, entry: SavedNotice) {
        val ctx = context.applicationContext
        if (entry.ongoing) return
        if (entry.pkg == ctx.packageName || entry.pkg == "android" || entry.pkg == "com.android.systemui") return

        // Selected apps: collect bursts, then speak once (with AI summary for piled-up messages).
        if (entry.pkg in loadSpeakApps(ctx)) {
            enqueueSpeak(ctx, entry)
            return
        }

        if (!isEnabled(ctx)) return
        val now = System.currentTimeMillis()
        val prev = lastCheckedAt[entry.pkg] ?: 0L
        if (now - prev < COOLDOWN_MS) return
        lastCheckedAt[entry.pkg] = now

        scope.launch {
            val urgent = runCatching {
                Decision2Client.isUrgentNotification(ctx, entry.pkg, entry.title, entry.text)
            }.getOrDefault(false)
            if (urgent) {
                postAlert(ctx, entry)
                speakAlert(ctx, entry)
            }
        }
    }

    private fun enqueueSpeak(context: Context, entry: SavedNotice) {
        val ctx = context.applicationContext
        val bucketKey = entry.key.ifBlank { "${entry.title}|${entry.text.hashCode()}" }
        val mySeq: Long
        synchronized(pendingLock) {
            val bucket = pendingByApp.getOrPut(entry.pkg) { LinkedHashMap() }
            bucket.remove(bucketKey)
            bucket[bucketKey] = entry
            while (bucket.size > 8) bucket.remove(bucket.keys.first())
            mySeq = (pendingSeq[entry.pkg] ?: 0L) + 1L
            pendingSeq[entry.pkg] = mySeq
        }
        scope.launch {
            delay(BURST_WINDOW_MS)
            val entries = synchronized(pendingLock) {
                if (pendingSeq[entry.pkg] != mySeq) return@launch
                pendingByApp.remove(entry.pkg)?.values?.toList().orEmpty()
            }
            if (entries.isEmpty()) return@launch
            runCatching { flushAppSpeech(ctx, entry.pkg, entries) }
                .onFailure { KoraLog.warn("proactive", "speak flush failed: ${it.message}") }
        }
    }

    private suspend fun flushAppSpeech(ctx: Context, pkg: String, entries: List<SavedNotice>) {
        if (pkg !in loadSpeakApps(ctx) || !AppAccessStore.isAllowed(pkg)) {
            KoraLog.warn("speak", "bail not-selected/blocked $pkg")
            return
        }
        if (!canSpeakNow(ctx)) {
            KoraLog.warn("speak", "bail cannot-speak-now $pkg call=${VoiceCallSession.state.value}")
            return
        }
        val app = appLabel(ctx, pkg)
        val seen = loadSeenLines()
        val latestEntry = entries.maxByOrNull { it.timeMs } ?: return
        val latestPair = linePairs(latestEntry).lastOrNull()
        if (latestPair == null) {
            KoraLog.warn("speak", "bail empty $pkg")
            return
        }
        val (latestId, latestLine) = latestPair
        if (latestId in seen) {
            KoraLog.warn("speak", "bail nothing-new $pkg")
            return
        }
        val allIds = entries.flatMap { linePairs(it).map { p -> p.first } }
        if (!Decision2Client.isWorthReading(ctx, app, listOf(latestLine))) {
            markSeenLines(allIds)
            return
        }
        val spoken = buildSpeakText(app, latestEntry)
        if (spoken.isBlank()) return
        markSeenLines(allIds)
        if (!claimSpoken(pkg, spoken)) {
            KoraLog.warn("speak", "bail dedupe $pkg")
            return
        }
        KoraLog.warn("speak", "say $pkg latest-only | $spoken")
        speakText(ctx, spoken, "kora_tts_${latestEntry.timeMs}")
    }

    private fun canSpeakNow(context: Context): Boolean {
        val callState = VoiceCallSession.state.value
        if (callState == CallState.Live || callState == CallState.Connecting) return false
        val am = context.getSystemService(AudioManager::class.java)
        if (am != null && am.ringerMode != AudioManager.RINGER_MODE_NORMAL) return false
        val nm = context.getSystemService(NotificationManager::class.java)
        val filter = nm?.currentInterruptionFilter ?: NotificationManager.INTERRUPTION_FILTER_ALL
        return filter == NotificationManager.INTERRUPTION_FILTER_ALL ||
            filter == NotificationManager.INTERRUPTION_FILTER_UNKNOWN
    }

    private fun speakText(context: Context, spoken: String, utteranceId: String) {
        val existing = tts
        if (existing != null && ttsReady) {
            applyBestVoice(existing, spoken)
            val r = runCatching { existing.speak(spoken, TextToSpeech.QUEUE_ADD, null, utteranceId) }
            if (r.getOrNull() != TextToSpeech.SUCCESS) KoraLog.warn("tts", "reuse speak=$r")
            return
        }
        android.os.Handler(android.os.Looper.getMainLooper()).post {
            tts = TextToSpeech(context.applicationContext) { status ->
                if (status == TextToSpeech.SUCCESS) {
                    ttsReady = true
                    tts?.setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_ASSISTANT)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                            .build(),
                    )
                    tts?.let { applyBestVoice(it, spoken) }
                    val r = runCatching { tts?.speak(spoken, TextToSpeech.QUEUE_ADD, null, utteranceId) }
                    if (r.getOrNull() != TextToSpeech.SUCCESS) KoraLog.warn("tts", "init speak=$r")
                } else {
                    KoraLog.warn("tts", "init failed status=$status")
                }
            }
        }
    }

    /** Picks the highest-quality Google neural voice matching Bengali or English with natural pacing. */
    private fun applyBestVoice(engine: TextToSpeech, text: String) {
        runCatching {
            val isBengali = text.any { it in '\u0980'..'\u09FF' }
            val targetLang = if (isBengali) java.util.Locale("bn", "BD") else java.util.Locale.US
            val candidates = engine.voices.orEmpty()
                .filter { v ->
                    v.locale.language.equals(targetLang.language, ignoreCase = true) &&
                        !v.isNetworkConnectionRequired
                }
                .sortedByDescending { it.quality }
            val best = candidates.firstOrNull { it.locale.country.equals(targetLang.country, ignoreCase = true) }
                ?: candidates.firstOrNull()
            if (best != null) {
                engine.voice = best
            } else {
                engine.language = targetLang
            }
            engine.setPitch(1.02f)
            engine.setSpeechRate(0.98f)
        }
    }

    /** Lines that represent this notification: each message for chats, otherwise "Title: text". */
    internal fun extractLines(entry: SavedNotice): List<String> {
        if (entry.messages.isNotEmpty()) {
            return entry.messages.map { it.trim() }.filter { it.isNotEmpty() }
        }
        val title = entry.title.trim()
        val text = entry.text.trim().replace(WHITESPACE, " ")
        return when {
            title.isNotEmpty() && text.isNotEmpty() && !title.equals(text, ignoreCase = true) -> listOf("$title: $text")
            title.isNotEmpty() -> listOf(title)
            text.isNotEmpty() -> listOf(text)
            else -> emptyList()
        }
    }

    private fun linePairs(entry: SavedNotice): List<Pair<String, String>> =
        extractLines(entry).map { line -> lineId(entry.pkg, entry.key, line) to line }

    private fun lineId(pkg: String, key: String, line: String): String =
        "$pkg|${key.hashCode()}|${line.lowercase().hashCode()}"

    internal fun buildSingleSpeech(app: String, entries: List<SavedNotice>, line: String): String {
        val entry = entries.lastOrNull { extractLines(it).lastOrNull()?.trim() == line.trim() }
        return if (entry != null) buildSpeakText(app, entry) else "From $app. ${line.trim().take(220)}"
    }

    /** Rule-based fallback when AI summary is off/unavailable: senders + newest message. */
    internal fun buildFallbackSummary(app: String, lines: List<String>): String {
        val senders = lines.mapNotNull { line ->
            val idx = line.indexOf(':')
            if (idx in 1..24) line.substring(0, idx).trim().takeIf { it.isNotEmpty() } else null
        }.distinct().take(3)
        val latest = lines.lastOrNull()?.trim().orEmpty().take(140)
        val who = if (senders.isNotEmpty()) " from ${senders.joinToString(", ")}" else ""
        return "From $app. ${lines.size} messages$who. Latest: $latest".take(240)
    }

    /** Lines were not spoken (quiet channel, noise, or listener reconnect): suppress briefly without banning repeated words forever. */
    fun ignoreNotice(@Suppress("UNUSED_PARAMETER") context: Context, entry: SavedNotice) {
        markSeenLines(linePairs(entry).map { it.first })
    }

    private fun loadSeenLines(): Set<String> {
        val now = System.currentTimeMillis()
        seenLineTimes.entries.removeIf { now - it.value >= SEEN_LINE_TTL_MS }
        return seenLineTimes.keys.toSet()
    }

    private fun markSeenLines(ids: Collection<String>) {
        if (ids.isEmpty()) return
        val now = System.currentTimeMillis()
        ids.forEach { seenLineTimes[it] = now }
        if (seenLineTimes.size > MAX_SEEN_LINES) {
            seenLineTimes.entries.removeIf { now - it.value >= SEEN_LINE_TTL_MS }
        }
    }

    /** "From <App>. <short topic>. <last message>" — concise, no history, no long group names/IDs. */
    internal fun buildSpeakText(appName: String, entry: SavedNotice): String {
        val app = appName.trim().ifEmpty { entry.pkg.substringAfterLast('.') }
        val latest = entry.messages.lastOrNull()?.trim().orEmpty()
        var rawTopic = entry.title.trim()
        var rawMsg = latest.ifEmpty { entry.text.trim() }

        // If a MessagingStyle line is "Sender: message", prefer the sender as short topic.
        val colonIdx = rawMsg.indexOf(':')
        if (latest.isNotEmpty() && colonIdx in 1..30) {
            val maybeSender = rawMsg.substring(0, colonIdx).trim()
            val afterColon = rawMsg.substring(colonIdx + 1).trim()
            if (maybeSender.isNotEmpty() && afterColon.isNotEmpty() && !maybeSender.contains(' ')) {
                rawTopic = maybeSender
                rawMsg = afterColon
            } else if (maybeSender.split(' ').size <= 3 && afterColon.isNotEmpty()) {
                rawTopic = maybeSender
                rawMsg = afterColon
            }
        }

        val topic = shortenTopic(rawTopic, app)
        val msg = shortenMessage(rawMsg, topic)
        return when {
            topic.isNotEmpty() && msg.isNotEmpty() -> "From $app. $topic. $msg"
            msg.isNotEmpty() -> "From $app. $msg"
            topic.isNotEmpty() -> "From $app. $topic"
            else -> "From $app"
        }
    }

    private fun shortenTopic(raw: String, app: String): String {
        val cleaned = raw
            .replace(GROUP_COUNT_RE, "")
            .replace(WHITESPACE, " ")
            .trim()
            .substringBefore('\n')
            .split(TOPIC_SEP_RE)
            .firstOrNull()
            .orEmpty()
            .trim()
            .trimEnd(':', '-', '—', '–')
        if (cleaned.isEmpty() || cleaned.equals(app, ignoreCase = true) || PURE_DIGITS_RE.matches(cleaned)) {
            return ""
        }
        val words = cleaned.split(' ').filter { it.isNotEmpty() }
        val capped = if (words.size > 3) words.take(3).joinToString(" ") else cleaned
        return if (capped.length > MAX_TOPIC_CHARS) capped.take(MAX_TOPIC_CHARS).substringBeforeLast(' ', capped.take(MAX_TOPIC_CHARS)).trim() else capped
    }

    private fun shortenMessage(raw: String, topic: String): String {
        var msg = raw
            .replace(URL_RE, "link")
            .replace(WHITESPACE, " ")
            .trim()
        if (topic.isNotEmpty() && msg.startsWith("$topic:", ignoreCase = true)) {
            msg = msg.substring(topic.length + 1).trim()
        }
        if (msg.isEmpty() || msg.equals(topic, ignoreCase = true)) return ""
        return if (msg.length > MAX_MSG_CHARS) {
            msg.take(MAX_MSG_CHARS).substringBeforeLast(' ', msg.take(MAX_MSG_CHARS)).trim()
        } else {
            msg
        }
    }

    private fun claimSpoken(pkg: String, spoken: String): Boolean {
        val now = System.currentTimeMillis()
        val key = "$pkg|${spoken.lowercase()}"
        val last = recentlySpoken[key]
        if (last != null && now - last < SPOKEN_DEDUPE_MS) return false
        if (recentlySpoken.size > MAX_SPOKEN_KEYS) {
            recentlySpoken.entries.removeIf { now - it.value >= SPOKEN_DEDUPE_MS }
            if (recentlySpoken.size > MAX_SPOKEN_KEYS) recentlySpoken.clear()
        }
        recentlySpoken[key] = now
        return true
    }

    private fun appLabel(context: Context, pkg: String): String {
        appLabels[pkg]?.let { return it }
        val label = runCatching {
            val pm = context.packageManager
            pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString().trim()
        }.getOrNull()?.takeIf { it.isNotEmpty() }
            ?: pkg.substringAfterLast('.').replaceFirstChar { it.uppercase() }
        appLabels[pkg] = label
        return label
    }

    private fun speakAlert(context: Context, entry: SavedNotice) {
        if (!isSpeakEnabled(context)) return
        val spoken = buildString {
            val head = entry.title.ifBlank { entry.pkg.substringAfterLast('.') }
            append("Urgent alert from ").append(head)
            if (entry.text.isNotBlank()) append(". ").append(entry.text.take(160))
        }
        // If a live call is already active, let Gemini Live announce it in her own voice.
        if (VoiceCallSession.state.value == CallState.Live) {
            VoiceCallSession.sendText("[Proactive alert — briefly announce this to the user now]: $spoken")
            return
        }
        // Otherwise respect Silent/Vibrate/DND and speak via Edge Neural TTS (Android TTS fallback).
        if (!canSpeakNow(context)) return
        speakText(context, spoken, "kora_alert_${entry.timeMs}")
    }

    private fun postAlert(context: Context, entry: SavedNotice) {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && manager.getNotificationChannel(CHANNEL) == null) {
            manager.createNotificationChannel(
                NotificationChannel(CHANNEL, "Kora Proactive Alerts", NotificationManager.IMPORTANCE_HIGH),
            )
        }
        val title = "Kora Alert · ${entry.title.ifBlank { entry.pkg.substringAfterLast('.') }}"
        val body = entry.text.take(220)
        val notif = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(com.example.kora.R.mipmap.ic_launcher_round)
            .setLargeIcon(com.example.kora.KoraApp.notificationLogo(context))
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .build()
        val id = ALERT_BASE_ID + (alertSeq++ % 20)
        runCatching { manager.notify(id, notif) }
    }
}
