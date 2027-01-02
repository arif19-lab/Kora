package com.example.kora.notifications

import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import android.os.Build
import android.os.Bundle
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import com.example.kora.core.AppAccessStore
import com.example.kora.core.KoraLog
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Real-time NotificationListenerService + 48-hour local rolling inbox (built-in).
 * Captures full message text (EXTRA_TITLE, EXTRA_TEXT, EXTRA_BIG_TEXT, EXTRA_TEXT_LINES, EXTRA_MESSAGES)
 * from every allowed app so Kora can read & summarize messages even after notifications are dismissed.
 * Only notifications with real content (per NoticeFilter) are spoken; progress/loading/promo noise is ignored.
 */
class KoraNoticeListener : NotificationListenerService() {
    override fun onListenerConnected() {
        current = this
        // Capture whatever is already sitting in the notification shade on connect, without re-speaking it.
        val active = runCatching { activeNotifications }.getOrNull()
        KoraLog.warn("notice", "listener connected active=${active?.size ?: 0}")
        active?.forEach { sbn ->
            KoraNoticeInbox.record(applicationContext, sbn, announce = false)
        }
    }

    override fun onListenerDisconnected() {
        KoraLog.warn("notice", "listener disconnected")
        if (current === this) current = null
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        if (sbn != null) {
            val pkg = sbn.packageName.orEmpty()
            // If user explicitly turned this app OFF in Free TTS apps, dismiss its non-ongoing notifications.
            if (!sbn.isOngoing && pkg.isNotEmpty() && KoraProactiveNotifier.isMutedApp(applicationContext, pkg)) {
                runCatching { cancelNotification(sbn.key) }
                KoraLog.warn("notice", "muted/dismissed notification from $pkg")
                return
            }
            KoraNoticeInbox.record(applicationContext, sbn)
        }
    }

    companion object {
        @Volatile
        var current: KoraNoticeListener? = null
            private set

        fun activeOrNull(): Array<StatusBarNotification>? =
            runCatching { current?.activeNotifications }.getOrNull()
    }
}

data class SavedNotice(
    val key: String,
    val pkg: String,
    val title: String,
    val text: String,
    val messages: List<String>,
    val timeMs: Long,
    val ongoing: Boolean,
)

object KoraNoticeInbox {
    private const val FILE_NAME = "kora_notices.json"
    private const val MAX_AGE_MS = 48L * 60L * 60L * 1000L
    private const val MAX_ITEMS = 120
    private val lock = Any()
    private val items = mutableListOf<SavedNotice>()
    @Volatile
    private var loaded = false

    fun init(context: Context) {
        synchronized(lock) {
            if (loaded) return
            loaded = true
            val file = File(context.filesDir, FILE_NAME)
            if (!file.exists()) return
            runCatching {
                val arr = Json.parseToJsonElement(file.readText()).jsonArray
                val cutoff = System.currentTimeMillis() - MAX_AGE_MS
                arr.forEach { elem ->
                    val o = elem.jsonObject
                    val t = o["time_ms"]?.jsonPrimitive?.longOrNull ?: return@forEach
                    if (t < cutoff) return@forEach
                    val pkg = o["pkg"]?.jsonPrimitive?.content.orEmpty()
                    if (pkg == context.packageName || pkg.contains("skydive", ignoreCase = true)) return@forEach
                    val msgs = o["messages"]?.jsonArray?.mapNotNull { runCatching { it.jsonPrimitive.content }.getOrNull() }.orEmpty()
                    items.add(
                        SavedNotice(
                            key = o["key"]?.jsonPrimitive?.content.orEmpty(),
                            pkg = pkg,
                            title = o["title"]?.jsonPrimitive?.content.orEmpty(),
                            text = o["text"]?.jsonPrimitive?.content.orEmpty(),
                            messages = msgs,
                            timeMs = t,
                            ongoing = o["ongoing"]?.jsonPrimitive?.content?.toBooleanStrictOrNull() == true,
                        ),
                    )
                }
            }
        }
    }

    fun record(context: Context, sbn: StatusBarNotification, announce: Boolean = true) {
        val pkg = sbn.packageName.orEmpty()
        if (pkg.isEmpty() || pkg == context.packageName || !AppAccessStore.isAllowed(pkg) || pkg.contains("skydive", ignoreCase = true)) return
        val n = sbn.notification ?: return
        val extras = n.extras ?: Bundle.EMPTY
        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()?.trim().orEmpty()
        val bigText = extras.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString()?.trim().orEmpty()
        val shortText = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString()?.trim().orEmpty()
        val textLines = extras.getCharSequenceArray(Notification.EXTRA_TEXT_LINES)
            ?.mapNotNull { it?.toString()?.trim()?.takeIf { s -> s.isNotEmpty() } }
            .orEmpty()
        val styleMessages = extractMessagingStyle(extras)
        val mergedMessages = (styleMessages.ifEmpty { textLines }).take(10)
        val bestText = when {
            bigText.isNotBlank() -> bigText.take(500)
            mergedMessages.isNotEmpty() -> mergedMessages.joinToString("\n").take(600)
            else -> shortText.take(300)
        }
        if (title.isBlank() && bestText.isBlank()) return
        val entry = SavedNotice(
            key = sbn.key.orEmpty(),
            pkg = pkg,
            title = title.take(120),
            text = bestText,
            messages = mergedMessages.map { it.take(220) },
            timeMs = if (sbn.postTime > 0L) sbn.postTime else System.currentTimeMillis(),
            ongoing = sbn.isOngoing,
        )
        synchronized(lock) {
            init(context)
            // Dedupe identical notification updates so chat groups don't spam duplicates.
            val dup = items.any { it.pkg == entry.pkg && it.title == entry.title && it.text == entry.text && kotlin.math.abs(it.timeMs - entry.timeMs) < 10_000L }
            if (dup) return
            items.removeAll { it.key == entry.key && it.ongoing == entry.ongoing }
            items.add(0, entry)
            val cutoff = System.currentTimeMillis() - MAX_AGE_MS
            items.removeAll { it.timeMs < cutoff }
            if (items.size > MAX_ITEMS) items.subList(MAX_ITEMS, items.size).clear()
            saveLocked(context)
        }
        val worth = NoticeFilter.isWorthReading(
            title = entry.title,
            text = bestText,
            messages = mergedMessages,
            category = n.category,
            flags = n.flags,
            hasProgress = NoticeFilter.isShowingProgress(
                progress = extras.getInt(Notification.EXTRA_PROGRESS, 0),
                progressMax = extras.getInt(Notification.EXTRA_PROGRESS_MAX, 0),
                indeterminate = extras.getBoolean(Notification.EXTRA_PROGRESS_INDETERMINATE, false),
            ),
        )
        if (announce && worth && !isQuietChannel(context, pkg, n)) {
            KoraProactiveNotifier.evaluateAsync(context, entry)
        } else {
            // Already-shown shade items, silent channels and progress/status/promo noise stay searchable, never spoken.
            KoraProactiveNotifier.ignoreNotice(context, entry)
        }
    }

    private fun isQuietChannel(context: Context, pkg: String, n: Notification): Boolean {
        val channelId = n.channelId ?: return false
        val nm = context.getSystemService(NotificationManager::class.java) ?: return false
        val importance = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                nm.getNotificationChannel(pkg, channelId)?.importance
            } else {
                nm.getNotificationChannel(channelId)?.importance
            }
        }.getOrNull() ?: return false
        return importance <= NotificationManager.IMPORTANCE_LOW
    }

    fun listAll(context: Context): List<SavedNotice> {
        synchronized(lock) {
            init(context)
            val cutoff = System.currentTimeMillis() - MAX_AGE_MS
            items.removeAll { it.timeMs < cutoff || it.pkg == context.packageName || it.pkg.contains("skydive", ignoreCase = true) }
            return items.sortedByDescending { it.timeMs }
        }
    }

    fun clearAll(context: Context) {
        synchronized(lock) {
            init(context)
            items.clear()
            runCatching { File(context.filesDir, FILE_NAME).delete() }
        }
    }

    fun query(
        context: Context,
        query: String,
        includeOngoing: Boolean,
        limit: Int,
    ): List<JsonObject> {
        val activeKeys = KoraNoticeListener.activeOrNull()?.map { it.key }?.toSet().orEmpty()
        val q = query.trim().lowercase()
        val fmt = SimpleDateFormat("HH:mm", Locale.US)
        synchronized(lock) {
            init(context)
            val cutoff = System.currentTimeMillis() - MAX_AGE_MS
            items.removeAll { it.timeMs < cutoff }
            return items.asSequence()
                .filter { AppAccessStore.isAllowed(it.pkg) }
                .filter { includeOngoing || !it.ongoing }
                .filter {
                    q.isEmpty() ||
                        it.pkg.lowercase().contains(q) ||
                        it.title.lowercase().contains(q) ||
                        it.text.lowercase().contains(q) ||
                        it.messages.any { m -> m.lowercase().contains(q) }
                }
                .sortedByDescending { it.timeMs }
                .take(limit)
                .map { n ->
                    buildJsonObject {
                        put("app", n.pkg)
                        put("time", fmt.format(Date(n.timeMs)))
                        put("active_now", n.key in activeKeys)
                        if (n.title.isNotBlank()) put("title", n.title)
                        if (n.text.isNotBlank()) put("text", n.text)
                        if (n.messages.isNotEmpty()) {
                            put("messages", buildJsonArray { n.messages.forEach { add(kotlinx.serialization.json.JsonPrimitive(it)) } })
                        }
                        if (n.ongoing) put("ongoing", true)
                    }
                }
                .toList()
        }
    }

    @Suppress("DEPRECATION")
    private fun extractMessagingStyle(extras: Bundle): List<String> {
        val raw = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            extras.getParcelableArray(Notification.EXTRA_MESSAGES, Bundle::class.java)
        } else {
            extras.getParcelableArray(Notification.EXTRA_MESSAGES)?.mapNotNull { it as? Bundle }?.toTypedArray()
        } ?: return emptyList()
        return raw.mapNotNull { b ->
            val text = b.getCharSequence("text")?.toString()?.trim().orEmpty()
            if (text.isEmpty()) return@mapNotNull null
            val sender = b.getCharSequence("sender")?.toString()?.trim().orEmpty()
            if (sender.isNotEmpty()) "$sender: $text" else text
        }
    }

    private fun saveLocked(context: Context) {
        runCatching {
            val arr = JsonArray(
                items.map { n ->
                    buildJsonObject {
                        put("key", n.key)
                        put("pkg", n.pkg)
                        put("title", n.title)
                        put("text", n.text)
                        put("messages", buildJsonArray { n.messages.forEach { add(kotlinx.serialization.json.JsonPrimitive(it)) } })
                        put("time_ms", n.timeMs)
                        put("ongoing", n.ongoing)
                    }
                },
            )
            File(context.filesDir, FILE_NAME).writeText(arr.toString())
        }
    }
}
