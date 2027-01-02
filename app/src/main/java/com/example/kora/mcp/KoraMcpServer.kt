package com.example.kora.mcp

import android.content.Context
import android.util.Base64
import com.example.kora.core.KeystoreKeyCipher
import com.example.kora.core.KoraLog
import com.example.kora.tools.KoraToolRegistry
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
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.net.Inet4Address
import java.net.InetAddress
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.util.UUID

/**
 * Lightweight MCP HTTP JSON-RPC 2.0 Server (McpService + core/mcp):
 * Exposes Kora's Android device tools over HTTP (`/mcp`) with Bearer token auth so
 * Claude Desktop, Cursor, Antigravity, or any MCP client can control this phone.
 */
object KoraMcpServer {
    data class State(
        val enabled: Boolean = false,
        val running: Boolean = false,
        val port: Int = 8765,
        val localOnly: Boolean = false,
        val token: String = "",
        val requestCount: Int = 0,
        val lastError: String = "",
    )

    data class CallLog(
        val tsMs: Long,
        val method: String,
        val detail: String,
        val ok: Boolean,
    )

    private const val PREFS = "kora_mcp_server"
    private const val KEY_ENABLED = "enabled"
    private const val KEY_PORT = "port"
    private const val KEY_LOCAL_ONLY = "local_only"
    private const val KEY_TOKEN_ENC = "token_enc"

    private val json = Json { ignoreUnknownKeys = true }
    private val cipher = KeystoreKeyCipher("kora-mcp-server")
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state.asStateFlow()
    private val _logs = MutableStateFlow<List<CallLog>>(emptyList())
    val logs: StateFlow<List<CallLog>> = _logs.asStateFlow()

    @Volatile
    private var serverSocket: ServerSocket? = null

    @Volatile
    private var loaded = false

    fun ensureLoaded(context: Context) {
        if (loaded) return
        synchronized(this) {
            if (loaded) return
            loaded = true
            val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            val enc = prefs.getString(KEY_TOKEN_ENC, "").orEmpty()
            var token = if (enc.isNotEmpty()) {
                runCatching {
                    String(cipher.decrypt(Base64.decode(enc, Base64.NO_WRAP)), Charsets.UTF_8)
                }.getOrDefault("")
            } else ""
            if (token.isBlank()) {
                token = generateToken()
                saveToken(context, token)
            }
            val enabled = prefs.getBoolean(KEY_ENABLED, false)
            val port = prefs.getInt(KEY_PORT, 8765).coerceIn(1024, 65535)
            val localOnly = prefs.getBoolean(KEY_LOCAL_ONLY, false)
            _state.value = State(
                enabled = enabled,
                running = false,
                port = port,
                localOnly = localOnly,
                token = token,
            )
            if (enabled) start(context)
        }
    }

    fun start(context: Context) {
        ensureLoaded(context)
        stopInternal()
        val s = _state.value
        persistFlags(context, enabled = true, port = s.port, localOnly = s.localOnly)
        scope.launch {
            try {
                val bindAddr = if (s.localOnly) InetAddress.getByName("127.0.0.1") else InetAddress.getByName("0.0.0.0")
                val sock = ServerSocket(s.port, 16, bindAddr)
                serverSocket = sock
                _state.value = _state.value.copy(enabled = true, running = true, lastError = "")
                KoraLog.warn("mcp-srv", "Started on ${if (s.localOnly) "127.0.0.1" else "0.0.0.0"}:${s.port}/mcp")
                while (!sock.isClosed) {
                    val client = runCatching { sock.accept() }.getOrNull() ?: break
                    scope.launch {
                        runCatching { handleClient(client) }.onFailure { e ->
                            KoraLog.warn("mcp-srv", "Client error: ${e.message}")
                        }
                    }
                }
            } catch (e: Exception) {
                if (serverSocket != null) {
                    _state.value = _state.value.copy(running = false, lastError = e.message ?: "Server error")
                    KoraLog.warn("mcp-srv", "Error: ${e.message}")
                }
            }
        }
    }

    fun stop(context: Context) {
        ensureLoaded(context)
        val s = _state.value
        persistFlags(context, enabled = false, port = s.port, localOnly = s.localOnly)
        stopInternal()
        _state.value = _state.value.copy(enabled = false, running = false)
    }

    fun updateConfig(context: Context, port: Int, localOnly: Boolean) {
        ensureLoaded(context)
        val cleanPort = port.coerceIn(1024, 65535)
        val wasRunning = _state.value.running
        persistFlags(context, enabled = _state.value.enabled, port = cleanPort, localOnly = localOnly)
        _state.value = _state.value.copy(port = cleanPort, localOnly = localOnly)
        if (wasRunning) start(context)
    }

    fun rotateToken(context: Context): String {
        ensureLoaded(context)
        val fresh = generateToken()
        saveToken(context, fresh)
        _state.value = _state.value.copy(token = fresh)
        return fresh
    }

    fun tailscaleIpAddress(): String? = runCatching {
        NetworkInterface.getNetworkInterfaces()?.toList()?.forEach { iface ->
            iface.inetAddresses?.toList()?.forEach { addr ->
                if (!addr.isLoopbackAddress && addr is Inet4Address) {
                    val b = addr.address
                    // Tailscale uses CGNAT 100.64.0.0/10
                    if (b.size == 4 && (b[0].toInt() and 0xFF) == 100 && (b[1].toInt() and 0xC0) == 64) {
                        return@runCatching addr.hostAddress
                    }
                }
            }
        }
        null
    }.getOrNull()

    fun endpointUrl(hostOverride: String? = null): String {
        val s = _state.value
        val host = hostOverride ?: if (s.localOnly) "127.0.0.1" else localIpAddress()
        return "http://$host:${s.port}/mcp"
    }

    fun configSnippet(hostOverride: String? = null): String = buildJsonObject {
        put("mcpServers", buildJsonObject {
            put("kora", buildJsonObject {
                put("url", endpointUrl(hostOverride))
                put("headers", buildJsonObject {
                    put("Authorization", "Bearer ${_state.value.token}")
                })
            })
        })
    }.toString()

    private fun stopInternal() {
        runCatching { serverSocket?.close() }
        serverSocket = null
    }

    private suspend fun handleClient(socket: Socket) {
        socket.use { sock ->
            sock.soTimeout = 15_000
            val input = sock.getInputStream()
            val out = sock.getOutputStream()
            val requestLine = readHttpLine(input) ?: return
            val parts = requestLine.split(" ")
            val method = parts.getOrNull(0).orEmpty()
            val path = parts.getOrNull(1).orEmpty()

            val headers = mutableMapOf<String, String>()
            var line = readHttpLine(input)
            while (!line.isNullOrEmpty()) {
                val idx = line.indexOf(':')
                if (idx > 0) headers[line.substring(0, idx).trim().lowercase()] = line.substring(idx + 1).trim()
                line = readHttpLine(input)
            }

            // Auth check
            val auth = headers["authorization"].orEmpty()
            val expected = "Bearer ${_state.value.token}"
            if (auth != expected) {
                writeHttp(out, 401, "Unauthorized", """{"error":"Invalid or missing bearer token"}""")
                log("auth", "401 unauthorized $path", false)
                return
            }

            if (method == "GET") {
                val info = buildJsonObject {
                    put("name", "Kora MCP Server")
                    put("status", "ok")
                    put("endpoint", endpointUrl())
                    put("tools", KoraToolRegistry.specs().size)
                }.toString()
                writeHttp(out, 200, "OK", info)
                return
            }
            if (method != "POST" || !path.startsWith("/mcp")) {
                writeHttp(out, 404, "Not Found", """{"error":"Use POST /mcp"}""")
                return
            }

            val bodyBytes = readHttpBody(input, headers)
            if (bodyBytes == null) {
                writeHttp(out, 400, "Bad Request", """{"jsonrpc":"2.0","error":{"code":-32700,"message":"Malformed or oversized request body"}}""")
                return
            }
            val body = String(bodyBytes, Charsets.UTF_8)
            val req = runCatching { json.parseToJsonElement(body) as? JsonObject }.getOrNull()
            if (req == null) {
                writeHttp(out, 400, "Bad Request", """{"jsonrpc":"2.0","error":{"code":-32700,"message":"Invalid JSON"}}""")
                return
            }

            val rpcId = req["id"]
            val rpcMethod = (req["method"] as? JsonPrimitive)?.content.orEmpty()
            val params = req["params"] as? JsonObject
            _state.value = _state.value.copy(requestCount = _state.value.requestCount + 1)

            when (rpcMethod) {
                "initialize" -> {
                    val res = buildJsonObject {
                        put("jsonrpc", "2.0")
                        rpcId?.let { put("id", it) }
                        put("result", buildJsonObject {
                            put("protocolVersion", "2025-03-26")
                            put("capabilities", buildJsonObject { put("tools", buildJsonObject {}) })
                            put("serverInfo", buildJsonObject {
                                put("name", "Kora")
                                put("version", "1.0")
                            })
                        })
                    }.toString()
                    log("initialize", "Client connected", true)
                    writeHttp(out, 200, "OK", res)
                }
                "notifications/initialized" -> {
                    writeHttp(out, 202, "Accepted", "")
                }
                "tools/list" -> {
                    val mcpTools = buildJsonArray {
                        KoraToolRegistry.specs().forEach { spec ->
                            add(buildJsonObject {
                                put("name", spec.name)
                                put("description", spec.description)
                                put("inputSchema", spec.toJsonSchema())
                            })
                        }
                    }
                    val res = buildJsonObject {
                        put("jsonrpc", "2.0")
                        rpcId?.let { put("id", it) }
                        put("result", buildJsonObject { put("tools", mcpTools) })
                    }.toString()
                    log("tools/list", "${mcpTools.size} tools", true)
                    writeHttp(out, 200, "OK", res)
                }
                "tools/call" -> {
                    val toolName = (params?.get("name") as? JsonPrimitive)?.content.orEmpty()
                    val toolArgs = params?.get("arguments") as? JsonObject ?: buildJsonObject {}
                    val outcome = KoraToolRegistry.execute(toolName, toolArgs)
                    val ok = outcome.response["ok"]?.toString() == "true"
                    val res = buildJsonObject {
                        put("jsonrpc", "2.0")
                        rpcId?.let { put("id", it) }
                        put("result", buildJsonObject {
                            put("isError", !ok)
                            put("content", buildJsonArray {
                                add(buildJsonObject {
                                    put("type", "text")
                                    put("text", outcome.response.toString())
                                })
                                outcome.imageBase64Jpeg?.takeIf { it.isNotEmpty() }?.let { img ->
                                    add(buildJsonObject {
                                        put("type", "image")
                                        put("data", img)
                                        put("mimeType", "image/jpeg")
                                    })
                                }
                            })
                        })
                    }.toString()
                    log("tools/call", "$toolName -> ${if (ok) "ok" else "fail"}", ok)
                    writeHttp(out, 200, "OK", res)
                }
                else -> {
                    val res = buildJsonObject {
                        put("jsonrpc", "2.0")
                        rpcId?.let { put("id", it) }
                        put("error", buildJsonObject {
                            put("code", -32601)
                            put("message", "Method not found: $rpcMethod")
                        })
                    }.toString()
                    log(rpcMethod.ifBlank { "unknown" }, "unsupported", false)
                    writeHttp(out, 200, "OK", res)
                }
            }
        }
    }

    private fun writeHttp(out: java.io.OutputStream, code: Int, status: String, body: String) {
        val bytes = body.toByteArray(Charsets.UTF_8)
        val header = buildString {
            append("HTTP/1.1 $code $status\r\n")
            append("Content-Type: application/json\r\n")
            append("Content-Length: ${bytes.size}\r\n")
            append("Connection: close\r\n\r\n")
        }.toByteArray(Charsets.UTF_8)
        out.write(header)
        if (bytes.isNotEmpty()) out.write(bytes)
        out.flush()
    }

    private fun log(method: String, detail: String, ok: Boolean) {
        _logs.value = (listOf(CallLog(System.currentTimeMillis(), method, detail, ok)) + _logs.value).take(25)
    }

    private fun generateToken(): String = "kora_mcp_" + UUID.randomUUID().toString().replace("-", "").take(24)

    private fun saveToken(context: Context, token: String) {
        val enc = runCatching {
            Base64.encodeToString(cipher.encrypt(token.toByteArray(Charsets.UTF_8)), Base64.NO_WRAP)
        }.getOrDefault("")
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(KEY_TOKEN_ENC, enc)
            .apply()
    }

    private fun persistFlags(context: Context, enabled: Boolean, port: Int, localOnly: Boolean) {
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putBoolean(KEY_ENABLED, enabled)
            .putInt(KEY_PORT, port)
            .putBoolean(KEY_LOCAL_ONLY, localOnly)
            .apply()
    }

    private fun localIpAddress(): String = runCatching {
        NetworkInterface.getNetworkInterfaces()?.toList()?.forEach { iface ->
            iface.inetAddresses?.toList()?.forEach { addr ->
                if (!addr.isLoopbackAddress && addr is Inet4Address) {
                    return@runCatching addr.hostAddress ?: "127.0.0.1"
                }
            }
        }
        "127.0.0.1"
    }.getOrDefault("127.0.0.1")
}

internal const val MAX_MCP_BODY_BYTES = 1_000_000

/** Reads one CRLF/LF-terminated HTTP line as raw bytes (so binary/multibyte bodies are never desynced). */
internal fun readHttpLine(input: InputStream): String? {
    val buf = ByteArrayOutputStream()
    while (true) {
        val b = input.read()
        if (b == -1) return if (buf.size() == 0) null else buf.toString("UTF-8")
        if (b == '\n'.code) break
        if (b != '\r'.code) buf.write(b)
    }
    return buf.toString("UTF-8")
}

/** Reads a raw HTTP body by Content-Length bytes (UTF-8 safe) or Transfer-Encoding: chunked. */
internal fun readHttpBody(input: InputStream, headers: Map<String, String>, maxBytes: Int = MAX_MCP_BODY_BYTES): ByteArray? {
    val chunked = headers["transfer-encoding"]?.lowercase()?.contains("chunked") == true
    if (chunked) {
        val out = ByteArrayOutputStream()
        while (true) {
            val sizeLine = readHttpLine(input) ?: return null
            val size = sizeLine.substringBefore(';').trim().toIntOrNull(16) ?: return null
            if (size < 0) return null
            if (size == 0) {
                while (true) {
                    val trailer = readHttpLine(input) ?: break
                    if (trailer.isEmpty()) break
                }
                break
            }
            if (out.size() + size > maxBytes) return null
            val chunk = ByteArray(size)
            var off = 0
            while (off < size) {
                val n = input.read(chunk, off, size - off)
                if (n <= 0) return null
                off += n
            }
            out.write(chunk)
            readHttpLine(input) // trailing CRLF after chunk data
        }
        return out.toByteArray()
    }
    val rawLen = headers["content-length"]?.trim()
    val len = if (rawLen.isNullOrEmpty()) 0 else rawLen.toIntOrNull() ?: return null
    if (len < 0 || len > maxBytes) return null
    val body = ByteArray(len)
    var off = 0
    while (off < len) {
        val n = input.read(body, off, len - off)
        if (n <= 0) return null
        off += n
    }
    return body
}
