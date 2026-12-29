package com.example.kora.mcp

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.util.Base64
import kotlinx.coroutines.Dispatchers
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
import java.net.InetAddress
import java.net.ServerSocket
import java.net.URL
import java.net.URLDecoder
import java.net.URLEncoder
import java.security.MessageDigest
import java.security.SecureRandom

/**
 * Lightweight MCP OAuth 2.1 + PKCE flow (ported from Mika's `McpOAuth.kt`):
 * Discovers authorization server metadata (RFC 9728 / RFC 8414), performs dynamic client
 * registration (RFC 7591), opens the system browser, catches the loopback callback,
 * and exchanges the authorization code for an access token.
 */
object McpOAuthFlow {
    private val json = Json { ignoreUnknownKeys = true }
    private val random = SecureRandom()

    suspend fun authorize(context: Context, serverUrl: String): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val base = URL(serverUrl.trim())
            val origin = "${base.protocol}://${base.host}${if (base.port > 0) ":${base.port}" else ""}"

            // 1. Discover protected-resource metadata (RFC 9728)
            val resourceMeta = fetchJsonOrNull("$origin/.well-known/oauth-protected-resource")
                ?: fetchJsonOrNull("$origin/.well-known/oauth-protected-resource${base.path}")
            val authOrigin = ((resourceMeta?.get("authorization_servers") as? JsonArray)
                ?.firstOrNull() as? JsonPrimitive)?.content
                ?.trimEnd('/')
                ?: origin

            // 2. Discover authorization server metadata (RFC 8414)
            val authMeta = fetchJsonOrNull("$authOrigin/.well-known/oauth-authorization-server")
                ?: fetchJsonOrNull("$authOrigin/.well-known/openid-configuration")
                ?: error("OAuth metadata not found on $authOrigin. Use a manual token or check docs.")

            val authEndpoint = authMeta["authorization_endpoint"].str()
                ?: error("Missing authorization_endpoint")
            val tokenEndpoint = authMeta["token_endpoint"].str()
                ?: error("Missing token_endpoint")
            val regEndpoint = authMeta["registration_endpoint"].str()
            val scope = ((resourceMeta?.get("scopes_supported") as? JsonArray)
                ?: (authMeta["scopes_supported"] as? JsonArray))
                ?.mapNotNull { it.str() }
                ?.take(6)
                ?.joinToString(" ")
                .orEmpty()

            // 3. Prepare loopback callback server & PKCE
            val callbackServer = ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))
            val callbackPort = callbackServer.localPort
            val redirectUri = "http://127.0.0.1:$callbackPort/callback"
            val state = randomUrlSafe(24)
            val verifier = randomUrlSafe(48)
            val challenge = pkceChallenge(verifier)

            callbackServer.use { srv ->
                srv.soTimeout = 180_000

                // 4. Dynamic client registration (RFC 7591)
                if (regEndpoint.isNullOrBlank()) {
                    error("This provider does not support dynamic OAuth registration. Paste a token manually.")
                }
                val regBody = buildJsonObject {
                    put("client_name", "Kora")
                    put("redirect_uris", buildJsonArray { add(JsonPrimitive(redirectUri)) })
                    put("grant_types", buildJsonArray {
                        add(JsonPrimitive("authorization_code"))
                        add(JsonPrimitive("refresh_token"))
                    })
                    put("response_types", buildJsonArray { add(JsonPrimitive("code")) })
                    put("token_endpoint_auth_method", "none")
                }.toString()
                val regResp = postJson(regEndpoint, regBody)
                val clientId = regResp["client_id"].str()
                    ?: error("Dynamic client registration failed")
                val clientSecret = regResp["client_secret"].str()

                // 5. Open browser authorization URL
                val authUrl = buildString {
                    append(authEndpoint)
                    append(if (authEndpoint.contains('?')) "&" else "?")
                    append("response_type=code")
                    append("&client_id=").append(enc(clientId))
                    append("&redirect_uri=").append(enc(redirectUri))
                    append("&state=").append(enc(state))
                    append("&code_challenge=").append(enc(challenge))
                    append("&code_challenge_method=S256")
                    if (scope.isNotBlank()) append("&scope=").append(enc(scope))
                }
                withContext(Dispatchers.Main) {
                    context.startActivity(
                        Intent(Intent.ACTION_VIEW, Uri.parse(authUrl))
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                    )
                }

                // 6. Wait for loopback redirect callback
                val clientSock = srv.accept()
                val query = clientSock.use { sock ->
                    val reader = BufferedReader(InputStreamReader(sock.getInputStream(), Charsets.UTF_8))
                    val reqLine = reader.readLine().orEmpty()
                    val path = reqLine.split(" ").getOrNull(1).orEmpty()
                    val html = "<html><body style='font-family:sans-serif;text-align:center;padding:40px'><h2>Signed in to Kora</h2><p>You can close this tab and return to Kora.</p></body></html>"
                    val bytes = html.toByteArray(Charsets.UTF_8)
                    val out = sock.getOutputStream()
                    out.write("HTTP/1.1 200 OK\r\nContent-Type: text/html; charset=utf-8\r\nContent-Length: ${bytes.size}\r\nConnection: close\r\n\r\n".toByteArray())
                    out.write(bytes)
                    out.flush()
                    path.substringAfter('?', "")
                }

                val params = parseQuery(query)
                val err = params["error"]
                if (!err.isNullOrBlank()) error("OAuth denied: ${params["error_description"] ?: err}")
                if (params["state"] != state) error("OAuth state mismatch")
                val code = params["code"] ?: error("Missing authorization code")

                // 7. Exchange code for access token
                val form = buildString {
                    append("grant_type=authorization_code")
                    append("&code=").append(enc(code))
                    append("&redirect_uri=").append(enc(redirectUri))
                    append("&client_id=").append(enc(clientId))
                    append("&code_verifier=").append(enc(verifier))
                    if (!clientSecret.isNullOrBlank()) append("&client_secret=").append(enc(clientSecret))
                }
                val tokenResp = postForm(tokenEndpoint, form)
                tokenResp["access_token"].str()?.takeIf { it.isNotBlank() }
                    ?: error("Token exchange returned no access_token")
            }
        }
    }

    private fun fetchJsonOrNull(url: String): JsonObject? = runCatching {
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 5_000
            readTimeout = 8_000
            setRequestProperty("Accept", "application/json")
        }
        try {
            if (conn.responseCode !in 200..299) return@runCatching null
            val raw = BufferedReader(InputStreamReader(conn.inputStream)).use(BufferedReader::readText)
            json.parseToJsonElement(raw) as? JsonObject
        } finally {
            conn.disconnect()
        }
    }.getOrNull()

    private fun postJson(url: String, body: String): JsonObject {
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            doOutput = true
            connectTimeout = 6_000
            readTimeout = 10_000
            setRequestProperty("Content-Type", "application/json")
            setRequestProperty("Accept", "application/json")
        }
        try {
            OutputStreamWriter(conn.outputStream, Charsets.UTF_8).use { it.write(body) }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val raw = stream?.let { BufferedReader(InputStreamReader(it)).use(BufferedReader::readText) }.orEmpty()
            if (code !in 200..299) error("Registration HTTP $code: ${raw.take(140)}")
            return json.parseToJsonElement(raw) as? JsonObject ?: buildJsonObject {}
        } finally {
            conn.disconnect()
        }
    }

    private fun postForm(url: String, formBody: String): JsonObject {
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            doOutput = true
            connectTimeout = 6_000
            readTimeout = 10_000
            setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
            setRequestProperty("Accept", "application/json")
        }
        try {
            OutputStreamWriter(conn.outputStream, Charsets.UTF_8).use { it.write(formBody) }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val raw = stream?.let { BufferedReader(InputStreamReader(it)).use(BufferedReader::readText) }.orEmpty()
            if (code !in 200..299) error("Token HTTP $code: ${raw.take(140)}")
            return json.parseToJsonElement(raw) as? JsonObject ?: buildJsonObject {}
        } finally {
            conn.disconnect()
        }
    }

    private fun parseQuery(q: String): Map<String, String> =
        q.split('&').mapNotNull { part ->
            val idx = part.indexOf('=')
            if (idx <= 0) null
            else URLDecoder.decode(part.substring(0, idx), "UTF-8") to URLDecoder.decode(part.substring(idx + 1), "UTF-8")
        }.toMap()

    private fun pkceChallenge(verifier: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray(Charsets.US_ASCII))
        return Base64.encodeToString(digest, Base64.URL_SAFE or Base64.NO_PADDING or Base64.NO_WRAP)
    }

    private fun randomUrlSafe(bytes: Int): String {
        val buf = ByteArray(bytes)
        random.nextBytes(buf)
        return Base64.encodeToString(buf, Base64.URL_SAFE or Base64.NO_PADDING or Base64.NO_WRAP)
    }

    private fun enc(s: String): String = URLEncoder.encode(s, "UTF-8")

    private fun kotlinx.serialization.json.JsonElement?.str(): String? {
        val p = this as? JsonPrimitive ?: return null
        return if (p.isString) p.content else null
    }
}
