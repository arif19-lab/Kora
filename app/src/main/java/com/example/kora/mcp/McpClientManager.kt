package com.example.kora.mcp

import android.content.Context
import android.util.Base64
import com.example.kora.core.KeystoreKeyCipher
import com.example.kora.core.KoraLog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL
import java.util.UUID

/**
 * MCP Client manager (inspired by Mika's mcp/ui + core/cap/mcp):
 * Connects Kora to external HTTP / Streamable-HTTP MCP servers, discovers tools via
 * JSON-RPC 2.0 (`initialize` -> `tools/list`), and routes `mcp__*` tool calls from HomeChatSession.
 */
object McpClientManager {
    data class RemoteTool(
        val name: String,
        val description: String,
        val inputSchemaJson: String = """{"type":"object","properties":{}}""",
    )

    data class ServerConfig(
        val id: String = UUID.randomUUID().toString(),
        val name: String,
        val url: String,
        val apiKey: String = "",
        val enabled: Boolean = true,
        val tools: List<RemoteTool> = emptyList(),
        val lastError: String = "",
        val lastCheckedMs: Long = 0L,
    )

    data class CatalogPreset(
        val id: String = "",
        val name: String,
        val url: String,
        val description: String,
        val category: String = "prod",
        val auth: String = "fields",
        val officialSource: String = "",
        val needsKey: Boolean = true,
    ) {
        val coarseCategory: String
            get() = fineToCoarse[category] ?: "prod"
    }

    val categoryOrder = listOf("all", "ai", "data", "dev", "comm", "prod", "design", "cloud", "web", "maps")
    val categoryLabels = mapOf(
        "all" to "All",
        "ai" to "AI",
        "data" to "Data",
        "dev" to "Dev",
        "comm" to "Comm",
        "prod" to "Productivity",
        "design" to "Design",
        "cloud" to "Cloud",
        "web" to "Web",
        "maps" to "Maps",
    )
    private val fineToCoarse = mapOf(
        "llm" to "ai", "vector" to "ai", "memory" to "ai",
        "database" to "data", "analytics" to "data", "files" to "data",
        "code" to "dev", "git" to "dev", "ci" to "dev", "security" to "dev",
        "chat" to "comm", "email" to "comm", "crm" to "comm",
        "tasks" to "prod", "docs" to "prod", "calendar" to "prod", "time" to "prod", "payments" to "prod",
        "design" to "design", "media" to "design",
        "cloud" to "cloud",
        "search" to "web", "browser" to "web", "web" to "web",
        "maps" to "maps",
    )

    private val fallbackCatalog = listOf(
        CatalogPreset("context7", "Context7", "https://mcp.context7.com/mcp", "Up-to-date library docs & code examples", "docs", "none", "https://context7.com", needsKey = false),
        CatalogPreset("github", "GitHub", "https://api.githubcopilot.com/mcp/", "Repos, issues, PRs & code search", "code", "fields", "https://github.com", needsKey = true),
        CatalogPreset("notion", "Notion", "https://mcp.notion.com/mcp", "Search & update Notion pages and databases", "docs", "oauth", "https://notion.so", needsKey = true),
        CatalogPreset("linear", "Linear", "https://mcp.linear.app/mcp", "Issues, projects & team workflows", "tasks", "oauth", "https://linear.app", needsKey = true),
        CatalogPreset("cloudflare", "Cloudflare", "https://docs.mcp.cloudflare.com/mcp", "Cloudflare documentation & tools", "cloud", "none", "https://cloudflare.com", needsKey = false),
    )

    private val _catalog = MutableStateFlow(fallbackCatalog)
    val catalog: StateFlow<List<CatalogPreset>> = _catalog.asStateFlow()

    private const val PREFS = "kora_mcp_clients"
    private const val KEY_SERVERS_ENC = "servers_enc"
    private const val KEY_DEFAULTS_SEEDED = "defaults_seeded_v1"
    private const val KEY_PARALLEL_MIGRATED = "parallel_migrated_v2"
    private const val STALE_REFRESH_MS = 6L * 60L * 60L * 1_000L // auto-sync remote tools every 6h on load
    private const val PARALLEL_URL = "https://mcp.parallel.ai/mcp"
    private const val EXA_URL = "https://mcp.exa.ai/mcp"
    private val PARALLEL_PRESET = CatalogPreset(
        id = "parallel",
        name = "Parallel Search",
        url = PARALLEL_URL,
        description = "Fast zero-key web search, fetch & image search (6 tools)",
        category = "search",
        auth = "none",
        officialSource = "https://parallel.ai",
        needsKey = false,
    )
    private val bgScope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + Dispatchers.IO)
    private val json = Json { ignoreUnknownKeys = true }
    private val cipher = KeystoreKeyCipher("kora-mcp-clients")

    private val _servers = MutableStateFlow<List<ServerConfig>>(emptyList())
    val servers: StateFlow<List<ServerConfig>> = _servers.asStateFlow()

    @Volatile
    private var appCtx: Context? = null

    @Volatile
    private var loaded = false

    fun ensureLoaded(context: Context) {
        if (appCtx == null) appCtx = context.applicationContext
        com.example.kora.core.PersonalMemory.ensureLoaded(context.applicationContext)
        if (loaded) return
        synchronized(this) {
            if (loaded) return
            loaded = true
            val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            val enc = prefs.getString(KEY_SERVERS_ENC, "").orEmpty()
            var list = if (enc.isNotEmpty()) {
                runCatching {
                    val raw = String(cipher.decrypt(Base64.decode(enc, Base64.NO_WRAP)), Charsets.UTF_8)
                    decodeServers(raw)
                }.getOrDefault(emptyList())
            } else emptyList()
            _catalog.value = loadCatalogFromAssets(context.applicationContext)

            // Seed the 5 zero-key always-on tools once (user can disable or delete any anytime).
            if (!prefs.getBoolean(KEY_DEFAULTS_SEEDED, false)) {
                val existingUrls = list.map { it.url.trim().trimEnd('/').lowercase() }.toMutableSet()
                val added = mutableListOf<ServerConfig>()
                BuiltinMcpTools.presets.forEach { preset ->
                    val norm = preset.url.lowercase()
                    if (norm !in existingUrls) {
                        added += ServerConfig(
                            name = preset.name,
                            url = preset.url,
                            enabled = true,
                            tools = BuiltinMcpTools.toolsFor(preset.url),
                            lastCheckedMs = System.currentTimeMillis(),
                        )
                        existingUrls += norm
                    }
                }
                val parallelNorm = PARALLEL_URL.lowercase()
                var parallelToRefresh: String? = null
                if (parallelNorm !in existingUrls) {
                    val parallel = ServerConfig(name = "Parallel Search", url = PARALLEL_URL, enabled = true)
                    added += parallel
                    parallelToRefresh = parallel.id
                }
                if (added.isNotEmpty()) {
                    list = added + list
                    persist(list)
                }
                prefs.edit()
                    .putBoolean(KEY_DEFAULTS_SEEDED, true)
                    .putBoolean(KEY_PARALLEL_MIGRATED, true)
                    .apply()
                _servers.value = list
                parallelToRefresh?.let { id ->
                    bgScope.launch { runCatching { refreshServer(context.applicationContext, id) } }
                }
            } else if (!prefs.getBoolean(KEY_PARALLEL_MIGRATED, false)) {
                // One-time upgrade: replace keyless Exa default with Parallel Search (Exa stays in catalog).
                val filtered = list.filterNot {
                    it.url.trim().trimEnd('/').equals(EXA_URL, ignoreCase = true) && it.apiKey.isBlank()
                }
                val hasParallel = filtered.any {
                    it.url.trim().trimEnd('/').equals(PARALLEL_URL, ignoreCase = true)
                }
                val parallelToRefresh: String?
                list = if (!hasParallel) {
                    val parallel = ServerConfig(name = "Parallel Search", url = PARALLEL_URL, enabled = true)
                    parallelToRefresh = parallel.id
                    listOf(parallel) + filtered
                } else {
                    parallelToRefresh = filtered.firstOrNull {
                        it.url.trim().trimEnd('/').equals(PARALLEL_URL, ignoreCase = true) && it.tools.isEmpty()
                    }?.id
                    filtered
                }
                persist(list)
                prefs.edit().putBoolean(KEY_PARALLEL_MIGRATED, true).apply()
                _servers.value = list
                parallelToRefresh?.let { id ->
                    bgScope.launch { runCatching { refreshServer(context.applicationContext, id) } }
                }
            } else {
                _servers.value = list
                autoRefreshStale(context.applicationContext, list)
            }
        }
    }

    private fun autoRefreshStale(context: Context, list: List<ServerConfig>) {
        val now = System.currentTimeMillis()
        val staleIds = list.filter { srv ->
            srv.enabled &&
                !BuiltinMcpTools.isBuiltin(srv.url) &&
                srv.url.isNotBlank() &&
                (srv.tools.isEmpty() || now - srv.lastCheckedMs >= STALE_REFRESH_MS)
        }.map { it.id }
        if (staleIds.isEmpty()) return
        bgScope.launch {
            staleIds.forEach { id -> runCatching { refreshServer(context, id) } }
        }
    }

    private fun loadCatalogFromAssets(context: Context): List<CatalogPreset> = runCatching {
        val raw = context.assets.open("mcp/catalog.json").bufferedReader().use { it.readText() }
        val root = json.parseToJsonElement(raw)
        val arr = when (root) {
            is JsonArray -> root
            is JsonObject -> (root["servers"] as? JsonArray) ?: (root["presets"] as? JsonArray)
            else -> null
        } ?: return@runCatching fallbackCatalog
        val parsed = arr.mapNotNull { el ->
            val obj = el as? JsonObject ?: return@mapNotNull null
            val transport = obj["transport"].strVal().orEmpty()
            if (transport != "streamable-http") return@mapNotNull null
            val url = obj["endpoint"].strVal().orEmpty()
            if (url.isBlank()) return@mapNotNull null
            val id = obj["id"].strVal().orEmpty()
            val name = obj["name"].strVal().orEmpty().ifBlank { return@mapNotNull null }
            val desc = ((obj["summary"] as? JsonObject)?.get("en")).strVal().orEmpty()
            val cat = obj["category"].strVal().orEmpty().ifBlank { "prod" }
            val auth = obj["auth"].strVal().orEmpty().ifBlank { "none" }
            val official = obj["officialSource"].strVal().orEmpty()
            CatalogPreset(
                id = id,
                name = name,
                url = url,
                description = desc,
                category = cat,
                auth = auth,
                officialSource = official,
                needsKey = auth != "none",
            )
        }
        val base = if (parsed.isNotEmpty()) parsed else fallbackCatalog
        val hasParallel = base.any { it.url.trim().trimEnd('/').equals(PARALLEL_URL, ignoreCase = true) }
        BuiltinMcpTools.presets + (if (hasParallel) base else listOf(PARALLEL_PRESET) + base)
    }.getOrDefault(BuiltinMcpTools.presets + listOf(PARALLEL_PRESET) + fallbackCatalog)

    fun addOrUpdate(context: Context, server: ServerConfig): ServerConfig {
        ensureLoaded(context)
        val normUrl = server.url.trim().trimEnd('/').lowercase()
        val existingByUrl = _servers.value.firstOrNull {
            it.id == server.id || (normUrl.isNotEmpty() && it.url.trim().trimEnd('/').lowercase() == normUrl)
        }
        val clean = server.copy(
            id = existingByUrl?.id ?: server.id,
            name = server.name.trim().ifBlank { "MCP Server" },
            url = server.url.trim(),
            apiKey = server.apiKey.trim().ifEmpty { existingByUrl?.apiKey.orEmpty() },
        )
        val list = _servers.value
        val updated = if (list.any { it.id == clean.id }) {
            list.map { if (it.id == clean.id) clean else it }
        } else {
            list + clean
        }
        _servers.value = updated
        persist(updated)
        return clean
    }

    /** Short prompt summary so Gemini Live, Executor & HomeChat always know connected MCP tools exist. */
    fun promptSummary(): String {
        val memBlock = com.example.kora.core.PersonalMemory.promptBlock()
        val active = _servers.value.filter { it.enabled && it.tools.isNotEmpty() }
        if (active.isEmpty() && memBlock.isEmpty()) return ""
        return buildString {
            if (memBlock.isNotEmpty()) {
                appendLine(memBlock)
                appendLine()
            }
            if (active.isEmpty()) return@buildString
            appendLine("CONNECTED EXTERNAL MCP TOOLS:")
            active.forEach { s ->
                val safeSrv = sanitizeToken(s.name).take(16)
                val list = s.tools.take(12).joinToString(", ") { "mcp__${safeSrv}__${sanitizeToken(it.name).take(32)}" }
                appendLine("- ${s.name}: $list")
            }
            appendLine()
            appendLine("AGENT TOOL-FIRST RULES (MANDATORY — never guess or deny before checking tools):")
            appendLine("1. Personal or saved facts (name, preferences, past notes): ALWAYS call memory_search before answering, and ALWAYS call memory_save immediately when asked to remember something.")
            appendLine("2. Live web info, news, prices, or current facts: ALWAYS call web_search / web_fetch before answering. Never say you cannot search the web.")
            appendLine("3. Exact date/time: call get_time. Saved workspace files: call fs_list / fs_read / fs_write.")
            appendLine("4. Verify the actual tool result before answering; never claim you saved, found, or completed something without a matching ok=true tool result.")
        }
    }

    fun setEnabled(context: Context, id: String, enabled: Boolean) {
        ensureLoaded(context)
        val updated = _servers.value.map { if (it.id == id) it.copy(enabled = enabled) else it }
        _servers.value = updated
        persist(updated)
    }

    fun remove(context: Context, id: String) {
        ensureLoaded(context)
        val updated = _servers.value.filterNot { it.id == id }
        _servers.value = updated
        persist(updated)
    }

    /** Connect to an MCP server, run `initialize` + `tools/list`, and persist discovered tools. */
    suspend fun refreshServer(context: Context, id: String): Result<List<RemoteTool>> = withContext(Dispatchers.IO) {
        ensureLoaded(context)
        val server = _servers.value.firstOrNull { it.id == id }
            ?: return@withContext Result.failure(IllegalArgumentException("Server not found"))
        if (server.url.isBlank()) {
            return@withContext Result.failure(IllegalArgumentException("Server URL is empty"))
        }
        if (BuiltinMcpTools.isBuiltin(server.url)) {
            val builtinTools = BuiltinMcpTools.toolsFor(server.url)
            val updated = _servers.value.map {
                if (it.id == id) it.copy(tools = builtinTools, lastError = "", lastCheckedMs = System.currentTimeMillis()) else it
            }
            _servers.value = updated
            persist(updated)
            KoraLog.warn("mcp", "Enabled built-in ${server.name}: ${builtinTools.size} tools")
            return@withContext Result.success(builtinTools)
        }

        val result = runCatching {
            val initPayload = buildJsonObject {
                put("jsonrpc", "2.0")
                put("id", 1)
                put("method", "initialize")
                put("params", buildJsonObject {
                    put("protocolVersion", "2025-03-26")
                    put("capabilities", buildJsonObject {})
                    put("clientInfo", buildJsonObject {
                        put("name", "Kora")
                        put("version", "1.0")
                    })
                })
            }.toString()
            val (_, sessionId) = postRpc(server.url, server.apiKey, initPayload, null)

            // Best-effort initialized notification
            runCatching {
                val notif = buildJsonObject {
                    put("jsonrpc", "2.0")
                    put("method", "notifications/initialized")
                }.toString()
                postRpc(server.url, server.apiKey, notif, sessionId)
            }

            val listPayload = buildJsonObject {
                put("jsonrpc", "2.0")
                put("id", 2)
                put("method", "tools/list")
                put("params", buildJsonObject {})
            }.toString()
            val (listResp, _) = postRpc(server.url, server.apiKey, listPayload, sessionId)
            val toolsArr = (listResp["result"] as? JsonObject)?.get("tools") as? JsonArray
                ?: return@runCatching emptyList<RemoteTool>()
            toolsArr.mapNotNull { el ->
                val obj = el as? JsonObject ?: return@mapNotNull null
                val name = obj["name"].strVal().orEmpty()
                if (name.isEmpty()) return@mapNotNull null
                val desc = obj["description"].strVal().orEmpty()
                val schema = (obj["inputSchema"] as? JsonObject)?.toString()
                    ?: """{"type":"object","properties":{}}"""
                RemoteTool(name, desc.take(220), schema)
            }
        }

        val now = System.currentTimeMillis()
        result.onSuccess { tools ->
            val updated = _servers.value.map {
                if (it.id == id) it.copy(tools = tools, lastError = "", lastCheckedMs = now) else it
            }
            _servers.value = updated
            persist(updated)
            KoraLog.warn("mcp", "Connected ${server.name}: ${tools.size} tools")
        }.onFailure { err ->
            val msg = err.message ?: "Connection failed"
            val updated = _servers.value.map {
                if (it.id == id) it.copy(lastError = msg.take(180), lastCheckedMs = now) else it
            }
            _servers.value = updated
            persist(updated)
            KoraLog.warn("mcp", "Failed ${server.name}: $msg")
        }
        result
    }

    /** Export enabled remote MCP tools as OpenAI function schemas (prefixed `mcp__<server>__<tool>`). */
    fun openAiToolSchemas(): List<JsonObject> {
        val out = mutableListOf<JsonObject>()
        _servers.value.filter { it.enabled }.forEach { server ->
            val safeServer = sanitizeToken(server.name).take(16)
            server.tools.take(25).forEach { tool ->
                val safeTool = sanitizeToken(tool.name).take(32)
                val fullName = "mcp__${safeServer}__$safeTool"
                val schemaObj = runCatching {
                    json.parseToJsonElement(tool.inputSchemaJson) as? JsonObject
                }.getOrNull() ?: buildJsonObject {
                    put("type", "object")
                    put("properties", buildJsonObject {})
                }
                out += buildJsonObject {
                    put("type", "function")
                    put("function", buildJsonObject {
                        put("name", fullName)
                        put("description", "[${server.name}] ${tool.description}".take(240))
                        put("parameters", schemaObj)
                    })
                }
            }
        }
        return out
    }

    /** Export enabled remote MCP tools directly as Gemini Live `functionDeclarations`. */
    fun geminiDeclarations(): List<JsonObject> {
        val out = mutableListOf<JsonObject>()
        _servers.value.filter { it.enabled }.forEach { server ->
            val safeServer = sanitizeToken(server.name).take(16)
            server.tools.take(25).forEach { tool ->
                val safeTool = sanitizeToken(tool.name).take(32)
                val fullName = "mcp__${safeServer}__$safeTool"
                val rawSchema = runCatching {
                    json.parseToJsonElement(tool.inputSchemaJson) as? JsonObject
                }.getOrNull()
                val props = (rawSchema?.get("properties") as? JsonObject) ?: buildJsonObject {}
                val cleanProps = buildJsonObject {
                    props.forEach { (k, v) ->
                        val pObj = v as? JsonObject
                        put(k, sanitizeGeminiProperty(pObj))
                    }
                }
                val required = (rawSchema?.get("required") as? JsonArray)
                    ?.mapNotNull { it.strVal() }
                    ?.filter { it in cleanProps.keys }
                    .orEmpty()
                out += buildJsonObject {
                    put("name", fullName)
                    put("description", "[${server.name}] ${tool.description}".take(220))
                    put("parameters", buildJsonObject {
                        put("type", "OBJECT")
                        put("properties", cleanProps)
                        if (required.isNotEmpty()) {
                            put("required", buildJsonArray { required.forEach { add(JsonPrimitive(it)) } })
                        }
                    })
                }
            }
        }
        return out
    }

    /** Convert an arbitrary JSON Schema property into a strict Gemini Live-compatible schema. */
    private fun sanitizeGeminiProperty(pObj: JsonObject?, depth: Int = 0): JsonObject {
        val rawType = pObj?.get("type").strVal()?.uppercase()
        val desc = pObj?.get("description").strVal()?.take(160)
        if (depth >= 2) {
            return buildJsonObject {
                put("type", "STRING")
                if (desc != null) put("description", desc)
            }
        }
        return when (rawType) {
            "ARRAY" -> {
                val itemsObj = pObj?.get("items") as? JsonObject
                buildJsonObject {
                    put("type", "ARRAY")
                    if (desc != null) put("description", desc)
                    put("items", sanitizeGeminiProperty(itemsObj, depth + 1))
                }
            }
            "OBJECT" -> {
                val nested = pObj?.get("properties") as? JsonObject
                if (nested == null || nested.isEmpty()) {
                    // Gemini rejects bare OBJECT parameters without properties; pass as JSON string safely.
                    buildJsonObject {
                        put("type", "STRING")
                        if (desc != null) put("description", desc)
                    }
                } else {
                    val cleanNested = buildJsonObject {
                        nested.forEach { (k, v) -> put(k, sanitizeGeminiProperty(v as? JsonObject, depth + 1)) }
                    }
                    buildJsonObject {
                        put("type", "OBJECT")
                        if (desc != null) put("description", desc)
                        put("properties", cleanNested)
                    }
                }
            }
            "NUMBER", "INTEGER", "BOOLEAN", "STRING" -> buildJsonObject {
                put("type", rawType)
                if (desc != null) put("description", desc)
            }
            else -> buildJsonObject {
                put("type", "STRING")
                if (desc != null) put("description", desc)
            }
        }
    }

    /** Execute a prefixed MCP tool (`mcp__<server>__<tool>`) on its remote server. */
    suspend fun callMcpTool(qualifiedName: String, argsJson: JsonObject): JsonObject = withContext(Dispatchers.IO) {
        val parts = qualifiedName.split("__", limit = 3)
        if (parts.size < 3 || parts[0] != "mcp") {
            return@withContext buildJsonObject {
                put("ok", false)
                put("error", "Invalid MCP tool name: $qualifiedName")
            }
        }
        val targetServerToken = parts[1]
        val targetToolToken = parts[2]
        val server = _servers.value.firstOrNull {
            it.enabled && sanitizeToken(it.name).take(16) == targetServerToken
        } ?: return@withContext buildJsonObject {
            put("ok", false)
            put("error", "MCP server not found or disabled: $targetServerToken")
        }
        val remoteTool = server.tools.firstOrNull {
            sanitizeToken(it.name).take(32) == targetToolToken
        } ?: return@withContext buildJsonObject {
            put("ok", false)
            put("error", "MCP tool not found: $targetToolToken")
        }

        val cleanArgs = buildJsonObject {
            argsJson.forEach { (k, v) -> if (k != "tool") put(k, v) }
        }
        if (BuiltinMcpTools.isBuiltin(server.url)) {
            val ctx = appCtx ?: return@withContext buildJsonObject {
                put("ok", false)
                put("error", "App context unavailable")
            }
            val result = BuiltinMcpTools.execute(ctx, remoteTool.name, cleanArgs)
            return@withContext buildJsonObject {
                result.forEach { (k, v) -> put(k, v) }
                put("server", server.name)
                put("tool", remoteTool.name)
            }
        }
        runCatching {
            val payload = buildJsonObject {
                put("jsonrpc", "2.0")
                put("id", System.currentTimeMillis() % 100_000)
                put("method", "tools/call")
                put("params", buildJsonObject {
                    put("name", remoteTool.name)
                    put("arguments", cleanArgs)
                })
            }.toString()
            val (resp, _) = postRpc(server.url, server.apiKey, payload, null)
            val errObj = resp["error"] as? JsonObject
            if (errObj != null) {
                val msg = errObj["message"].strVal() ?: "MCP tool error"
                // Self-heal if the remote server renamed/upgraded a tool or its schema.
                appCtx?.let { ctx -> bgScope.launch { runCatching { refreshServer(ctx, server.id) } } }
                return@runCatching buildJsonObject {
                    put("ok", false)
                    put("error", msg)
                }
            }
            val resObj = resp["result"] as? JsonObject
            val contentArr = resObj?.get("content") as? JsonArray
            val text = contentArr?.mapNotNull { el ->
                ((el as? JsonObject)?.get("text")).strVal()
            }?.joinToString("\n").orEmpty().ifBlank { resObj?.toString().orEmpty() }
            val isErr = (resObj?.get("isError") as? JsonPrimitive)?.content?.toBooleanStrictOrNull() == true
            buildJsonObject {
                put("ok", !isErr)
                put("server", server.name)
                put("tool", remoteTool.name)
                put("result", text.take(4_000))
            }
        }.getOrElse { e ->
            buildJsonObject {
                put("ok", false)
                put("error", e.message ?: "MCP call failed")
            }
        }
    }

    private fun postRpc(
        url: String,
        apiKey: String,
        payload: String,
        sessionId: String?,
    ): Pair<JsonObject, String?> {
        val conn = (URL(url.trim()).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            doOutput = true
            connectTimeout = 6_000
            readTimeout = 15_000
            setRequestProperty("Content-Type", "application/json")
            setRequestProperty("Accept", "application/json, text/event-stream")
            if (apiKey.isNotBlank()) setRequestProperty("Authorization", "Bearer $apiKey")
            if (!sessionId.isNullOrBlank()) setRequestProperty("Mcp-Session-Id", sessionId)
        }
        try {
            OutputStreamWriter(conn.outputStream, Charsets.UTF_8).use { it.write(payload) }
            val code = conn.responseCode
            val nextSession = conn.getHeaderField("Mcp-Session-Id") ?: sessionId
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val raw = stream?.let { BufferedReader(InputStreamReader(it)).use(BufferedReader::readText) }.orEmpty()
            if (code !in 200..299) error("HTTP $code: ${raw.take(160)}")
            if (raw.isBlank()) return buildJsonObject {} to nextSession
            // Support both plain JSON and SSE (`data: {...}`) responses.
            val jsonText = if (raw.trimStart().startsWith("{")) {
                raw
            } else {
                raw.lineSequence()
                    .map { it.trim() }
                    .firstOrNull { it.startsWith("data:") && it.length > 5 }
                    ?.removePrefix("data:")
                    ?.trim()
                    ?: raw
            }
            val obj = runCatching { json.parseToJsonElement(jsonText) as? JsonObject }.getOrNull()
                ?: buildJsonObject {}
            return obj to nextSession
        } finally {
            conn.disconnect()
        }
    }

    private fun sanitizeToken(raw: String): String =
        raw.lowercase().replace(Regex("[^a-z0-9_]"), "_").trim('_').ifBlank { "srv" }

    private fun kotlinx.serialization.json.JsonElement?.strVal(): String? {
        val prim = this as? JsonPrimitive ?: return null
        return if (prim.isString) prim.content else null
    }

    private fun persist(list: List<ServerConfig>) {
        val raw = encodeServers(list)
        val enc = runCatching {
            Base64.encodeToString(cipher.encrypt(raw.toByteArray(Charsets.UTF_8)), Base64.NO_WRAP)
        }.getOrDefault("")
        appCtx?.getSharedPreferences(PREFS, Context.MODE_PRIVATE)?.edit()
            ?.putString(KEY_SERVERS_ENC, enc)
            ?.apply()
    }

    private fun encodeServers(list: List<ServerConfig>): String = buildJsonArray {
        list.forEach { s ->
            add(buildJsonObject {
                put("id", s.id)
                put("name", s.name)
                put("url", s.url)
                put("apiKey", s.apiKey)
                put("enabled", s.enabled)
                put("lastError", s.lastError)
                put("lastCheckedMs", s.lastCheckedMs)
                put("tools", buildJsonArray {
                    s.tools.forEach { t ->
                        add(buildJsonObject {
                            put("name", t.name)
                            put("description", t.description)
                            put("inputSchemaJson", t.inputSchemaJson)
                        })
                    }
                })
            })
        }
    }.toString()

    private fun decodeServers(raw: String): List<ServerConfig> {
        val arr = runCatching { json.parseToJsonElement(raw) as? JsonArray }.getOrNull() ?: return emptyList()
        return arr.mapNotNull { el ->
            val obj = el as? JsonObject ?: return@mapNotNull null
            val id = obj["id"].strVal() ?: return@mapNotNull null
            val name = obj["name"].strVal().orEmpty()
            val url = obj["url"].strVal().orEmpty()
            val apiKey = obj["apiKey"].strVal().orEmpty()
            val enabled = (obj["enabled"] as? JsonPrimitive)?.content?.toBooleanStrictOrNull() ?: true
            val lastError = obj["lastError"].strVal().orEmpty()
            val lastCheckedMs = (obj["lastCheckedMs"] as? JsonPrimitive)?.content?.toLongOrNull() ?: 0L
            val tools = (obj["tools"] as? JsonArray)?.mapNotNull { tEl ->
                val tObj = tEl as? JsonObject ?: return@mapNotNull null
                val tName = tObj["name"].strVal() ?: return@mapNotNull null
                RemoteTool(
                    name = tName,
                    description = tObj["description"].strVal().orEmpty(),
                    inputSchemaJson = tObj["inputSchemaJson"].strVal() ?: """{"type":"object","properties":{}}""",
                )
            }.orEmpty()
            ServerConfig(id, name, url, apiKey, enabled, tools, lastError, lastCheckedMs)
        }
    }
}
