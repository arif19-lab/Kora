package com.example.kora.core

import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.os.Build
import android.provider.MediaStore
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * Mem0-inspired native Android personal memory backed by the existing `kora_mcp_memory` store.
 * - Auto-injects known facts into every agent system prompt (Live, Chat, Executor) so no tool call is needed.
 * - Auto-extracts durable facts in the background after conversations using ADD / UPDATE / DELETE ops.
 * - Blocks sensitive secrets (passwords, PINs, OTPs, API keys, card numbers) from ever being stored.
 */
object PersonalMemory {
    const val PREFS = "kora_mcp_memory"
    const val KEY_ENTRIES = "entries"
    private const val KEY_USER_CLEARED = "user_cleared"
    private const val BACKUP_REL_PATH = "Documents/Kora/"
    private const val BACKUP_NAME = "kora_personal_memory.json"
    private const val BACKUP_ABS_PATH = "/sdcard/Documents/Kora/kora_personal_memory.json"
    private const val MAX_ENTRIES = 120
    private const val MAX_PROMPT_ENTRIES = 35
    private const val MAX_PROMPT_CHARS = 1_600

    private val json = Json { ignoreUnknownKeys = true }
    private val bgScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _entries = MutableStateFlow<Map<String, String>>(emptyMap())
    val entries: StateFlow<Map<String, String>> = _entries.asStateFlow()

    @Volatile
    private var loaded = false

    data class MemoryOp(val op: String, val key: String, val value: String = "")

    fun ensureLoaded(context: Context) {
        if (loaded) return
        val appCtx = context.applicationContext
        synchronized(this) {
            if (loaded) return
            loaded = true
            val local = readPrefs(appCtx)
            val userCleared = appCtx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_USER_CLEARED, false)
            _entries.value = local
            if (local.isEmpty() && !userCleared) {
                bgScope.launch {
                    val restored = readBackup(appCtx)
                    if (restored.isNotEmpty() && _entries.value.isEmpty()) {
                        _entries.value = restored
                        val raw = encodeMap(restored)
                        appCtx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                            .edit().putString(KEY_ENTRIES, raw).apply()
                        KoraLog.warn("memory", "Restored ${restored.size} memory fact(s) from device backup")
                    }
                }
            } else {
                // Mirror existing memories to device backup once on startup.
                bgScope.launch { writeBackup(appCtx, encodeMap(local)) }
            }
        }
    }

    fun getAll(context: Context): Map<String, String> {
        ensureLoaded(context)
        return _entries.value
    }

    /** Retries restoring from Documents/Kora/ after Shizuku becomes ready on a fresh reinstall. */
    fun retryRestoreIfEmpty(context: Context) {
        val appCtx = context.applicationContext
        ensureLoaded(appCtx)
        if (_entries.value.isNotEmpty()) return
        val cleared = appCtx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_USER_CLEARED, false)
        if (cleared) return
        bgScope.launch {
            val restored = readBackup(appCtx)
            if (restored.isNotEmpty() && _entries.value.isEmpty()) {
                _entries.value = restored
                val raw = encodeMap(restored)
                appCtx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                    .edit().putString(KEY_ENTRIES, raw).apply()
                KoraLog.warn("memory", "Restored ${restored.size} memory fact(s) from device backup")
            }
        }
    }

    fun save(context: Context, rawKey: String, rawValue: String): Boolean {
        ensureLoaded(context)
        val key = rawKey.trim().take(80)
        val value = rawValue.trim().take(2_000)
        if (key.isEmpty() || value.isEmpty() || isSensitive(value) || isSensitive(key)) return false
        val next = _entries.value.toMutableMap()
        next[key] = value
        // Cap oldest keys softly if exceeding MAX_ENTRIES.
        while (next.size > MAX_ENTRIES) {
            val firstKey = next.keys.firstOrNull() ?: break
            next.remove(firstKey)
        }
        persist(context, next, userCleared = false)
        return true
    }

    fun delete(context: Context, rawKey: String): Boolean {
        ensureLoaded(context)
        val key = rawKey.trim()
        val next = _entries.value.toMutableMap()
        val removed = next.remove(key) != null
        if (removed) persist(context, next, userCleared = next.isEmpty())
        return removed
    }

    fun clear(context: Context) {
        ensureLoaded(context)
        persist(context, emptyMap(), userCleared = true)
    }

    /** Compact prompt block auto-injected into Gemini Live, HomeChat & Executor. */
    fun promptBlock(): String {
        val map = _entries.value
        if (map.isEmpty()) return ""
        return buildString {
            appendLine("USER & PERSONAL MEMORY (known facts — use directly, never pretend you forgot):")
            var used = length
            map.entries.take(MAX_PROMPT_ENTRIES).forEach { (k, v) ->
                val line = "- $k: $v"
                if (used + line.length + 1 <= MAX_PROMPT_CHARS) {
                    appendLine(line)
                    used += line.length + 1
                }
            }
        }.trimEnd()
    }

    /** Fire-and-forget Mem0-style fact extraction + reconciliation after a conversation turn. */
    fun extractFromTurnAsync(context: Context, userText: String, agentText: String) {
        val appCtx = context.applicationContext
        val u = userText.trim()
        val a = agentText.trim()
        if (u.length < 4 || isTrivialGreeting(u) || isSensitive(u)) return
        ensureLoaded(appCtx)

        bgScope.launch {
            runCatching {
                val geminiKey = KoraSettings(appCtx).config.value.apiKey.trim()
                ExecutorProviderSettings.ensureLoaded(appCtx)
                if (!ExecutorProviderSettings.isExecutorAllowed(appCtx)) return@launch
                val custom = ExecutorProviderSettings.config.value.takeIf { it.active }
                val cand = when {
                    custom != null -> custom to true
                    geminiKey.isNotEmpty() -> ExecutorProviderSettings.geminiOpenAiConfig(geminiKey, "gemini-flash-lite-latest") to true
                    else -> return@launch
                }

                val existing = _entries.value.entries.take(40).joinToString("\n") { (k, v) -> "- $k: $v" }
                    .ifBlank { "(empty)" }

                val prompt = buildJsonArray {
                    add(buildJsonObject {
                        put("role", "system")
                        put(
                            "content",
                            """
You are a personal memory organizer (Mem0-style).
Compare the latest conversation turn against EXISTING MEMORIES and extract ONLY durable personal facts worth remembering long-term:
- Name, nickname, language preference
- Likes, dislikes, hobbies, favorite foods/media/apps
- Important people (family, friends, colleagues)
- Ongoing projects, goals, work/study details, routines, schedules
- City/timezone or explicit instructions ("always call me ...", "remember ...")

STRICT RULES:
1. Return ONLY valid JSON: {"ops":[{"op":"ADD","key":"short_snake_key","value":"concise fact"}]}
2. Allowed ops: ADD (new fact), UPDATE (existing key changed or refined), DELETE (user explicitly retracted/corrected old fact).
3. If there is NO new durable fact (e.g. weather/time lookup, app launch, chitchat, temporary question), return {"ops":[]}.
4. Only ADD or UPDATE identity/personal fields when the user makes a clear declarative statement about themselves; never extract or overwrite them from questions, ambiguous text, or speech-to-text noise.
5. NEVER store passwords, PINs, OTPs, API keys, card numbers, or secrets.
6. Keep keys short (2-3 words, snake_case like user_name, preferred_language, home_city). Keep values under 120 chars.
                            """.trimIndent(),
                        )
                    })
                    add(buildJsonObject {
                        put("role", "user")
                        put(
                            "content",
                            "EXISTING MEMORIES:\n$existing\n\nNEW TURN:\nUser: ${u.take(600)}\nAssistant: ${a.take(400)}",
                        )
                    })
                }

                val res = ExecutorProviderSettings.nextChatTurn(
                    config = cand.first,
                    messages = prompt,
                    tools = buildJsonArray {},
                    maxTokens = 240,
                    temperature = 0.0,
                    respectCooldown = cand.second,
                ) as? ExecutorProviderSettings.ChatTurnResult.Text ?: return@launch

                val ops = parseOps(res.text)
                if (ops.isEmpty()) return@launch

                var changed = 0
                ops.forEach { op ->
                    when (op.op) {
                        "ADD", "UPDATE" -> if (save(appCtx, op.key, op.value)) changed++
                        "DELETE" -> if (delete(appCtx, op.key)) changed++
                    }
                }
                if (changed > 0) {
                    KoraLog.warn("memory", "Auto-synced $changed memory op(s): ${ops.joinToString { "${it.op}:${it.key}" }}")
                }
            }.onFailure { err ->
                KoraLog.warn("memory", "Auto-extract skipped: ${err.message}")
            }
        }
    }

    internal fun parseOps(rawText: String): List<MemoryOp> {
        val cleaned = rawText
            .replace(Regex("(?s)^```(?:json)?\\s*"), "")
            .replace(Regex("(?s)\\s*```$"), "")
            .trim()
        val start = cleaned.indexOf('{')
        val end = cleaned.lastIndexOf('}')
        if (start < 0 || end <= start) return emptyList()
        val obj = runCatching {
            json.parseToJsonElement(cleaned.substring(start, end + 1)) as? JsonObject
        }.getOrNull() ?: return emptyList()
        val arr = obj["ops"] as? JsonArray ?: return emptyList()
        return arr.mapNotNull { el ->
            val o = el as? JsonObject ?: return@mapNotNull null
            val op = (o["op"] as? JsonPrimitive)?.takeIf { it.isString }?.content?.trim()?.uppercase().orEmpty()
            val key = (o["key"] as? JsonPrimitive)?.takeIf { it.isString }?.content?.trim().orEmpty()
            val value = (o["value"] as? JsonPrimitive)?.takeIf { it.isString }?.content?.trim().orEmpty()
            if (key.isEmpty() || op !in setOf("ADD", "UPDATE", "DELETE")) return@mapNotNull null
            if (op != "DELETE" && value.isEmpty()) return@mapNotNull null
            MemoryOp(op, key, value)
        }.take(6)
    }

    internal fun isSensitive(text: String): Boolean {
        val low = text.lowercase()
        val secretWords = listOf("password", "passcode", "otp", "api key", "apikey", "secret key", "cvv", "pin code", "credit card", "পাসওয়ার্ড", "ওটিপি")
        if (secretWords.any { low.contains(it) }) return true
        if (Regex("\\b(sk-[a-zA-Z0-9_-]{12,}|oc_sk_[a-zA-Z0-9_-]{8,}|AIza[a-zA-Z0-9_-]{12,}|AQ\\.[a-zA-Z0-9_-]{12,}|ghp_[a-zA-Z0-9]{12,})\\b").containsMatchIn(text)) {
            return true
        }
        return false
    }

    private fun isTrivialGreeting(text: String): Boolean {
        val low = text.lowercase().trim().trimEnd('.', '!', '?', '।')
        return low in setOf(
            "hi", "hello", "hey", "ok", "okay", "thanks", "thank you", "bye", "goodbye",
            "yes", "no", "hmm", "হাই", "হ্যালো", "ওকে", "ঠিক আছে", "ধন্যবাদ", "হ্যাঁ", "না",
            "can you hear me", "আমাকে শুনতে পাচ্ছো", "আমাকে শুনতে পাচ্ছ", "কেমন আছো",
        )
    }

    private fun encodeMap(map: Map<String, String>): String =
        buildJsonObject { map.forEach { (k, v) -> put(k, v) } }.toString()

    private fun decodeMap(raw: String): Map<String, String> {
        if (raw.isBlank()) return emptyMap()
        return runCatching {
            val obj = json.parseToJsonElement(raw) as? JsonObject ?: return@runCatching emptyMap()
            obj.entries.associate { (k, v) -> k to ((v as? JsonPrimitive)?.content.orEmpty()) }
                .filter { (k, v) -> k.isNotBlank() && v.isNotBlank() }
        }.getOrDefault(emptyMap())
    }

    private fun readPrefs(context: Context): Map<String, String> =
        decodeMap(
            context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .getString(KEY_ENTRIES, "").orEmpty(),
        )

    private fun persist(context: Context, map: Map<String, String>, userCleared: Boolean = false) {
        val appCtx = context.applicationContext
        _entries.value = map
        val raw = encodeMap(map)
        appCtx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_ENTRIES, raw)
            .putBoolean(KEY_USER_CLEARED, userCleared)
            .apply()
        bgScope.launch { writeBackup(appCtx, raw, clearFile = map.isEmpty()) }
    }

    /** Writes (or clears) the plain JSON backup under Documents/Kora/ using MediaStore, direct File, and Shizuku fallback so edits/deletes always persist across reinstalls. */
    private suspend fun writeBackup(context: Context, rawJson: String, clearFile: Boolean = false) {
        var wroteMediaStore = false
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val resolver = context.contentResolver
                val collection = MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
                val existingId = resolver.query(
                    collection,
                    arrayOf(MediaStore.MediaColumns._ID),
                    "${MediaStore.MediaColumns.DISPLAY_NAME}=? AND ${MediaStore.MediaColumns.RELATIVE_PATH}=?",
                    arrayOf(BACKUP_NAME, BACKUP_REL_PATH),
                    null,
                )?.use { cur -> if (cur.moveToFirst()) cur.getLong(0) else null }

                if (clearFile) {
                    if (existingId != null) {
                        resolver.delete(ContentUris.withAppendedId(collection, existingId), null, null)
                        wroteMediaStore = true
                    }
                } else {
                    val uri = if (existingId != null) {
                        ContentUris.withAppendedId(collection, existingId)
                    } else {
                        val cv = ContentValues().apply {
                            put(MediaStore.MediaColumns.DISPLAY_NAME, BACKUP_NAME)
                            put(MediaStore.MediaColumns.MIME_TYPE, "application/json")
                            put(MediaStore.MediaColumns.RELATIVE_PATH, BACKUP_REL_PATH)
                        }
                        resolver.insert(collection, cv)
                    }
                    if (uri != null) {
                        resolver.openOutputStream(uri, "wt")?.use { it.write(rawJson.toByteArray(Charsets.UTF_8)) }
                        wroteMediaStore = existingId != null
                    }
                }
            } else {
                val f = File(BACKUP_ABS_PATH)
                if (clearFile) {
                    f.delete()
                } else {
                    f.parentFile?.mkdirs()
                    f.writeText(rawJson, Charsets.UTF_8)
                }
                wroteMediaStore = true
            }
        }
        // Always mirror edits/deletes/clears via Shizuku when available so an older-UID file
        // from before a reinstall is never left stale and resurrected on next launch.
        if (ShizukuHelper.status.value.ready) {
            if (clearFile) {
                ShizukuHelper.runCommand("rm -f $BACKUP_ABS_PATH")
            } else {
                val b64 = android.util.Base64.encodeToString(rawJson.toByteArray(Charsets.UTF_8), android.util.Base64.NO_WRAP)
                ShizukuHelper.runCommand("mkdir -p /sdcard/Documents/Kora && printf '%s' '$b64' | base64 -d > $BACKUP_ABS_PATH")
            }
        } else if (!wroteMediaStore) {
            runCatching {
                val f = File(BACKUP_ABS_PATH)
                if (clearFile) {
                    if (f.exists()) f.delete()
                } else if (f.canWrite() || f.parentFile?.canWrite() == true) {
                    f.parentFile?.mkdirs()
                    f.writeText(rawJson, Charsets.UTF_8)
                }
            }
        }
    }

    /** Restores backup via MediaStore, direct file, or Shizuku shell (survives Android 11-15 reinstall). */
    private suspend fun readBackup(context: Context): Map<String, String> {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            runCatching {
                val resolver = context.contentResolver
                val collection = MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
                val id = resolver.query(
                    collection,
                    arrayOf(MediaStore.MediaColumns._ID),
                    "${MediaStore.MediaColumns.DISPLAY_NAME}=? AND ${MediaStore.MediaColumns.RELATIVE_PATH}=?",
                    arrayOf(BACKUP_NAME, BACKUP_REL_PATH),
                    null,
                )?.use { cur -> if (cur.moveToFirst()) cur.getLong(0) else null }
                if (id != null) {
                    val uri = ContentUris.withAppendedId(collection, id)
                    val txt = resolver.openInputStream(uri)?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
                    val decoded = decodeMap(txt)
                    if (decoded.isNotEmpty()) return decoded
                }
            }
        }
        runCatching {
            val f = File(BACKUP_ABS_PATH)
            if (f.canRead()) {
                val decoded = decodeMap(f.readText(Charsets.UTF_8))
                if (decoded.isNotEmpty()) return decoded
            }
        }
        if (ShizukuHelper.status.value.ready) {
            val txt = ShizukuHelper.runCommand("cat $BACKUP_ABS_PATH").getOrNull().orEmpty()
            val decoded = decodeMap(txt)
            if (decoded.isNotEmpty()) return decoded
        }
        return emptyMap()
    }
}
