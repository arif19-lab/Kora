package com.example.kora.live

import com.example.kora.core.KoraConfig
import com.example.kora.core.KoraLog
import kotlinx.serialization.json.JsonObject
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import java.util.concurrent.TimeUnit

class GeminiLiveClient(
    private val onEvent: (LiveServerEvent) -> Unit,
    private val onClosed: (String?) -> Unit,
) {
    private val http = OkHttpClient.Builder()
        .readTimeout(0, TimeUnit.MILLISECONDS)
        .pingInterval(20, TimeUnit.SECONDS)
        .build()

    @Volatile
    private var ws: WebSocket? = null

    fun connect(config: KoraConfig) {
        val url = GeminiLiveProtocol.wsUrl(config.apiKey)
        val reqBuilder = Request.Builder().url(url)
        if (GeminiLiveProtocol.isOAuthToken(config.apiKey)) {
            reqBuilder.addHeader("Authorization", "Bearer ${config.apiKey.trim()}")
        }
        ws = http.newWebSocket(
            reqBuilder.build(),
            object : WebSocketListener() {
                override fun onOpen(webSocket: WebSocket, response: Response) {
                    if (webSocket !== ws) return
                    KoraLog.warn("ws", "Gemini Live connected (${config.model})")
                    webSocket.send(GeminiLiveProtocol.setupMessage(config))
                }

                override fun onMessage(webSocket: WebSocket, text: String) {
                    if (webSocket !== ws) return
                    GeminiLiveProtocol.parseServerMessage(text).forEach(onEvent)
                }

                override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
                    if (webSocket !== ws) return
                    GeminiLiveProtocol.parseServerMessage(bytes.utf8()).forEach(onEvent)
                }

                override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                    if (webSocket !== ws) return
                    val msg = t.message ?: "HTTP ${response?.code ?: "error"}"
                    KoraLog.warn("ws", "failure: $msg")
                    onClosed(msg)
                }

                override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                    if (webSocket !== ws) return
                    KoraLog.warn("ws", "closed: $code $reason")
                    onClosed(reason.ifBlank { null })
                }
            },
        )
    }

    fun sendAudio(base64Pcm16k: String) {
        ws?.send(GeminiLiveProtocol.audioInput(base64Pcm16k))
    }

    fun sendImage(base64Jpeg: String) {
        ws?.send(GeminiLiveProtocol.imageInput(base64Jpeg))
    }

    fun sendToolResponse(callId: String?, name: String, result: JsonObject) {
        ws?.send(GeminiLiveProtocol.toolResponse(callId, name, result))
    }

    fun sendToolResponses(items: List<Triple<String?, String, JsonObject>>) {
        if (items.isNotEmpty()) {
            ws?.send(GeminiLiveProtocol.toolResponses(items))
        }
    }

    fun sendText(text: String) {
        ws?.send(GeminiLiveProtocol.clientText(text))
    }

    fun close() {
        runCatching { ws?.close(1000, "bye") }
        ws = null
    }
}
