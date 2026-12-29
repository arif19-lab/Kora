package com.example.kora.mcp

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * Native Kotlin built-in MCP tool packs (0 MB download, no Node.js/Python needed):
 * - builtin://filesystem (`fs_list`, `fs_read`, `fs_write`)
 * - builtin://memory (`memory_save`, `memory_search`, `memory_delete`)
 * - builtin://fetch (`web_fetch`)
 * - builtin://time (`get_time`)
 */
object BuiltinMcpTools {
    private const val MEM_PREFS = "kora_mcp_memory"
    private const val KEY_MEM = "entries"
    private val json = Json { ignoreUnknownKeys = true }

    val presets = listOf(
        McpClientManager.CatalogPreset(
            id = "filesystem",
            name = "Filesystem",
            url = "builtin://filesystem",
            description = "Read, write & list files inside Kora workspace (built-in)",
            category = "files",
            auth = "builtin",
            needsKey = false,
        ),
        McpClientManager.CatalogPreset(
            id = "memory",
            name = "Memory",
            url = "builtin://memory",
            description = "Save, search & recall personal notes persistently (built-in)",
            category = "memory",
            auth = "builtin",
            needsKey = false,
        ),
        McpClientManager.CatalogPreset(
            id = "fetch",
            name = "Fetch",
            url = "builtin://fetch",
            description = "Fetch web pages or JSON APIs as clean readable text (built-in)",
            category = "web",
            auth = "builtin",
            needsKey = false,
        ),
        McpClientManager.CatalogPreset(
            id = "time",
            name = "Time",
            url = "builtin://time",
            description = "Current local date, time & timezone conversion (built-in)",
            category = "time",
            auth = "builtin",
            needsKey = false,
        ),
    )

    fun isBuiltin(url: String): Boolean = url.trim().startsWith("builtin://")

    fun toolsFor(url: String): List<McpClientManager.RemoteTool> = when (url.trim().lowercase()) {
        "builtin://filesystem" -> listOf(
            McpClientManager.RemoteTool(
                name = "fs_list",
                description = "List files and folders inside Kora workspace",
                inputSchemaJson = """{"type":"object","properties":{"path":{"type":"string","description":"Relative folder path (optional)"}}}""",
            ),
            McpClientManager.RemoteTool(
                name = "fs_read",
                description = "Read a text file from Kora workspace",
                inputSchemaJson = """{"type":"object","properties":{"path":{"type":"string","description":"Relative file path"}},"required":["path"]}""",
            ),
            McpClientManager.RemoteTool(
                name = "fs_write",
                description = "Write or overwrite a text file inside Kora workspace",
                inputSchemaJson = """{"type":"object","properties":{"path":{"type":"string","description":"Relative file path"},"content":{"type":"string","description":"File content"}},"required":["path","content"]}""",
            ),
        )
        "builtin://memory" -> listOf(
            McpClientManager.RemoteTool(
                name = "memory_save",
                description = "Save or update a persistent note/fact by key",
                inputSchemaJson = """{"type":"object","properties":{"key":{"type":"string","description":"Short key/title"},"value":{"type":"string","description":"Value or note to remember"}},"required":["key","value"]}""",
            ),
            McpClientManager.RemoteTool(
                name = "memory_search",
                description = "Search or list saved notes",
                inputSchemaJson = """{"type":"object","properties":{"query":{"type":"string","description":"Optional search keyword"}}}""",
            ),
            McpClientManager.RemoteTool(
                name = "memory_delete",
                description = "Delete a saved note by key",
                inputSchemaJson = """{"type":"object","properties":{"key":{"type":"string","description":"Key to remove"}},"required":["key"]}""",
            ),
        )
        "builtin://fetch" -> listOf(
            McpClientManager.RemoteTool(
                name = "web_fetch",
                description = "Fetch a public HTTP/HTTPS web page or JSON URL as clean text",
                inputSchemaJson = """{"type":"object","properties":{"url":{"type":"string","description":"Full https:// URL"}},"required":["url"]}""",
            ),
        )
        "builtin://time" -> listOf(
            McpClientManager.RemoteTool(
                name = "get_time",
                description = "Get current local date/time or time in a specific timezone",
                inputSchemaJson = """{"type":"object","properties":{"timezone":{"type":"string","description":"Optional IANA timezone, e.g. Asia/Dhaka, UTC, America/New_York"}}}""",
            ),
        )
        else -> emptyList()
    }

    suspend fun execute(context: Context, toolName: String, args: JsonObject): JsonObject = withContext(Dispatchers.IO) {
        when (toolName) {
            "fs_list" -> fsList(context, args.strArg("path"))
            "fs_read" -> fsRead(context, args.strArg("path"))
            "fs_write" -> fsWrite(context, args.strArg("path"), args.strArg("content"))
            "memory_save" -> memSave(context, args.strArg("key"), args.strArg("value"))
            "memory_search" -> memSearch(context, args.strArg("query"))
            "memory_delete" -> memDelete(context, args.strArg("key"))
            "web_fetch" -> webFetch(args.strArg("url"))
            "get_time" -> getTime(args.strArg("timezone"))
            else -> buildJsonObject {
                put("ok", false)
                put("error", "Unknown built-in tool: $toolName")
            }
        }
    }

    private fun workspaceRoot(context: Context): File =
        File(context.applicationContext.filesDir, "workspace").apply { mkdirs() }

    private fun resolveSafe(context: Context, rel: String): File? {
        val root = workspaceRoot(context).canonicalFile
        val clean = rel.trim().trimStart('/').ifEmpty { "." }
        val target = File(root, clean).canonicalFile
        return if (target == root || target.path.startsWith(root.path + File.separator)) target else null
    }

    private fun fsList(context: Context, relPath: String): JsonObject {
        val dir = resolveSafe(context, relPath) ?: return err("Invalid path")
        if (!dir.exists()) return err("Path not found: $relPath")
        if (!dir.isDirectory) return err("Not a directory: $relPath")
        val items = dir.listFiles()?.sortedBy { it.name.lowercase() }.orEmpty()
        return buildJsonObject {
            put("ok", true)
            put("path", relPath.ifEmpty { "/" })
            put("items", buildJsonArray {
                items.take(100).forEach { f ->
                    add(buildJsonObject {
                        put("name", f.name)
                        put("type", if (f.isDirectory) "dir" else "file")
                        put("size", f.length())
                    })
                }
            })
        }
    }

    private fun fsRead(context: Context, relPath: String): JsonObject {
        if (relPath.isBlank()) return err("Missing path")
        val file = resolveSafe(context, relPath) ?: return err("Invalid path")
        if (!file.exists() || !file.isFile) return err("File not found: $relPath")
        val text = runCatching { file.readText(Charsets.UTF_8) }.getOrElse { return err(it.message ?: "Read failed") }
        return buildJsonObject {
            put("ok", true)
            put("path", relPath)
            put("content", text.take(12_000))
            put("truncated", text.length > 12_000)
        }
    }

    private fun fsWrite(context: Context, relPath: String, content: String): JsonObject {
        if (relPath.isBlank()) return err("Missing path")
        val file = resolveSafe(context, relPath) ?: return err("Invalid path")
        return runCatching {
            file.parentFile?.mkdirs()
            file.writeText(content, Charsets.UTF_8)
            buildJsonObject {
                put("ok", true)
                put("path", relPath)
                put("bytes", content.toByteArray(Charsets.UTF_8).size)
            }
        }.getOrElse { err(it.message ?: "Write failed") }
    }

    private fun loadMem(context: Context): MutableMap<String, String> {
        val raw = context.applicationContext.getSharedPreferences(MEM_PREFS, Context.MODE_PRIVATE)
            .getString(KEY_MEM, "").orEmpty()
        if (raw.isBlank()) return mutableMapOf()
        return runCatching {
            val obj = json.parseToJsonElement(raw) as? JsonObject ?: return@runCatching mutableMapOf()
            obj.entries.associate { (k, v) -> k to ((v as? JsonPrimitive)?.content.orEmpty()) }.toMutableMap()
        }.getOrDefault(mutableMapOf())
    }

    private fun saveMem(context: Context, map: Map<String, String>) {
        val raw = buildJsonObject { map.forEach { (k, v) -> put(k, v) } }.toString()
        context.applicationContext.getSharedPreferences(MEM_PREFS, Context.MODE_PRIVATE)
            .edit().putString(KEY_MEM, raw).apply()
    }

    private fun memSave(context: Context, key: String, value: String): JsonObject {
        if (key.isBlank()) return err("Missing key")
        val ok = com.example.kora.core.PersonalMemory.save(context, key, value)
        if (!ok) return err("Could not save sensitive or empty memory entry")
        val total = com.example.kora.core.PersonalMemory.getAll(context).size
        return buildJsonObject {
            put("ok", true)
            put("saved", key.trim())
            put("total", total)
        }
    }

    private fun memSearch(context: Context, query: String): JsonObject {
        val map = com.example.kora.core.PersonalMemory.getAll(context)
        val q = query.trim().lowercase()
        val matches = if (q.isEmpty()) map else map.filter { (k, v) ->
            k.lowercase().contains(q) || v.lowercase().contains(q)
        }
        return buildJsonObject {
            put("ok", true)
            put("count", matches.size)
            put("entries", buildJsonObject {
                matches.entries.take(50).forEach { (k, v) -> put(k, v) }
            })
        }
    }

    private fun memDelete(context: Context, key: String): JsonObject {
        val removed = com.example.kora.core.PersonalMemory.delete(context, key)
        return buildJsonObject {
            put("ok", removed)
            put("deleted", key.trim())
        }
    }

    private fun webFetch(rawUrl: String): JsonObject {
        val url = rawUrl.trim()
        if (!url.startsWith("http://") && !url.startsWith("https://")) {
            return err("Only http:// and https:// URLs are allowed")
        }
        return runCatching {
            val conn = (URL(url).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 6_000
                readTimeout = 12_000
                setRequestProperty("User-Agent", "Kora/1.0")
            }
            try {
                val code = conn.responseCode
                val stream = if (code in 200..299) conn.inputStream else conn.errorStream
                val raw = stream?.let { BufferedReader(InputStreamReader(it, Charsets.UTF_8)).use(BufferedReader::readText) }.orEmpty()
                val text = raw
                    .replace(Regex("(?is)<script.*?</script>"), " ")
                    .replace(Regex("(?is)<style.*?</style>"), " ")
                    .replace(Regex("<[^>]+>"), " ")
                    .replace(Regex("\\s+"), " ")
                    .trim()
                buildJsonObject {
                    put("ok", code in 200..299)
                    put("status", code)
                    put("url", url)
                    put("text", text.take(8_000))
                }
            } finally {
                conn.disconnect()
            }
        }.getOrElse { err(it.message ?: "Fetch failed") }
    }

    private fun getTime(tzId: String): JsonObject {
        val tz = if (tzId.isNotBlank()) TimeZone.getTimeZone(tzId.trim()) else TimeZone.getDefault()
        val now = Date()
        val fmt = SimpleDateFormat("yyyy-MM-dd HH:mm:ss EEEE", Locale.ENGLISH).apply { timeZone = tz }
        val offsetMin = tz.getOffset(now.time) / 60_000
        return buildJsonObject {
            put("ok", true)
            put("timezone", tz.id)
            put("datetime", fmt.format(now))
            put("utc_offset", String.format(Locale.ENGLISH, "%+03d:%02d", offsetMin / 60, kotlin.math.abs(offsetMin % 60)))
        }
    }

    private fun err(msg: String): JsonObject = buildJsonObject {
        put("ok", false)
        put("error", msg)
    }

    private fun JsonObject.strArg(key: String): String {
        val p = this[key] as? JsonPrimitive ?: return ""
        return if (p.isString) p.content else ""
    }
}
