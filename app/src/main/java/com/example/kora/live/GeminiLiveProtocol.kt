package com.example.kora.live

import com.example.kora.core.KoraConfig
import com.example.kora.tools.KoraToolRegistry
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

data class IncomingToolCall(
    val id: String?,
    val name: String,
    val args: JsonObject,
)

sealed interface LiveServerEvent {
    data object SetupComplete : LiveServerEvent
    data class AudioChunk(val base64Pcm24k: String) : LiveServerEvent
    data class UserTranscript(val text: String) : LiveServerEvent
    data class AgentTranscript(val text: String) : LiveServerEvent
    data class ToolCalls(val calls: List<IncomingToolCall>) : LiveServerEvent
    data object Interrupted : LiveServerEvent
    data object TurnComplete : LiveServerEvent
    data class Error(val message: String) : LiveServerEvent
}

object GeminiLiveProtocol {
    const val ENDPOINT =
        "wss://generativelanguage.googleapis.com/ws/google.ai.generativelanguage.v1beta.GenerativeService.BidiGenerateContent"

    private val json = Json { ignoreUnknownKeys = true }

    fun wsUrl(apiKey: String): String {
        val clean = apiKey.trim()
        return if (clean.startsWith("ya29.")) ENDPOINT
        else "$ENDPOINT?key=$clean"
    }

    fun isOAuthToken(apiKey: String): Boolean = apiKey.trim().startsWith("ya29.")

    fun setupMessage(config: KoraConfig): String = buildJsonObject {
        putJsonObject("setup") {
            val model = config.model.trim().ifBlank { KoraConfig.DEFAULT_MODEL }
            put("model", if (model.startsWith("models/")) model else "models/$model")

            putJsonObject("generationConfig") {
                put("temperature", 0.2)
                putJsonArray("responseModalities") { add(JsonPrimitive("AUDIO")) }
                putJsonObject("speechConfig") {
                    putJsonObject("voiceConfig") {
                        putJsonObject("prebuiltVoiceConfig") {
                            put("voiceName", config.voice.ifBlank { KoraConfig.DEFAULT_VOICE })
                        }
                    }
                }
            }

            val userRule = config.customPrompt.trim()
            val prompt = if (userRule.isNotEmpty()) {
                buildString {
                    appendLine(KoraToolRegistry.systemInstructions())
                    appendLine()
                    appendLine("## MANDATORY USER INSTRUCTIONS (HIGHEST PRIORITY)")
                    appendLine("You MUST strictly follow these user instructions on every single turn without exception. They override default tone, language, length, and style preferences:")
                    append(userRule)
                }
            } else {
                KoraToolRegistry.systemInstructions()
            }
            putJsonObject("systemInstruction") {
                putJsonArray("parts") {
                    addJsonObject { put("text", prompt) }
                }
            }

            putJsonObject("inputAudioTranscription") {}
            putJsonObject("outputAudioTranscription") {}

            // Official Gemini Live low-latency barge-in & turn detection config.
            putJsonObject("realtimeInputConfig") {
                put("activityHandling", "START_OF_ACTIVITY_INTERRUPTS")
                putJsonObject("automaticActivityDetection") {
                    put("disabled", false)
                    put("startOfSpeechSensitivity", "START_SENSITIVITY_HIGH")
                    put("endOfSpeechSensitivity", "END_SENSITIVITY_HIGH")
                    put("prefixPaddingMs", 100)
                    put("silenceDurationMs", 350)
                }
            }

            putJsonArray("tools") {
                addJsonObject {
                    put("functionDeclarations", KoraToolRegistry.geminiDeclarations())
                }
            }
        }
    }.toString()

    fun audioInput(base64Pcm16k: String): String = buildJsonObject {
        putJsonObject("realtimeInput") {
            putJsonObject("audio") {
                put("mimeType", "audio/pcm;rate=16000")
                put("data", base64Pcm16k)
            }
        }
    }.toString()

    fun imageInput(base64Jpeg: String): String = buildJsonObject {
        putJsonObject("realtimeInput") {
            putJsonObject("video") {
                put("mimeType", "image/jpeg")
                put("data", base64Jpeg)
            }
        }
    }.toString()

    fun toolResponse(callId: String?, name: String, result: JsonObject): String =
        toolResponses(listOf(Triple(callId, name, result)))

    fun toolResponses(items: List<Triple<String?, String, JsonObject>>): String = buildJsonObject {
        putJsonObject("toolResponse") {
            putJsonArray("functionResponses") {
                items.forEach { (callId, name, result) ->
                    addJsonObject {
                        callId?.let { put("id", it) }
                        put("name", name)
                        putJsonObject("response") {
                            put("result", result.withWholeSurrogates())
                        }
                    }
                }
            }
        }
    }.toString()

    fun clientText(text: String): String = buildJsonObject {
        putJsonObject("clientContent") {
            putJsonArray("turns") {
                addJsonObject {
                    put("role", "user")
                    putJsonArray("parts") {
                        addJsonObject { put("text", text) }
                    }
                }
            }
            put("turnComplete", true)
        }
    }.toString()

    fun parseServerMessage(raw: String): List<LiveServerEvent> {
        val root = runCatching { json.parseToJsonElement(raw).jsonObject }.getOrNull() ?: return emptyList()
        val events = mutableListOf<LiveServerEvent>()

        if ("setupComplete" in root) events.add(LiveServerEvent.SetupComplete)

        (root["error"] as? JsonObject)?.let { err ->
            val msg = (err["message"] as? JsonPrimitive)?.contentOrNull ?: err.toString()
            events.add(LiveServerEvent.Error(msg))
        }

        (root["toolCall"] as? JsonObject)?.let { tc ->
            val calls = (tc["functionCalls"] as? JsonArray)?.mapNotNull { el ->
                val obj = el as? JsonObject ?: return@mapNotNull null
                val name = (obj["name"] as? JsonPrimitive)?.contentOrNull ?: return@mapNotNull null
                val id = (obj["id"] as? JsonPrimitive)?.contentOrNull
                val args = (obj["args"] as? JsonObject) ?: JsonObject(emptyMap())
                IncomingToolCall(id, name, args)
            }.orEmpty()
            if (calls.isNotEmpty()) events.add(LiveServerEvent.ToolCalls(calls))
        }

        (root["serverContent"] as? JsonObject)?.let { sc ->
            if ((sc["interrupted"] as? JsonPrimitive)?.contentOrNull == "true") {
                events.add(LiveServerEvent.Interrupted)
            }
            (sc["inputTranscription"] as? JsonObject)?.let { tr ->
                val t = (tr["text"] as? JsonPrimitive)?.contentOrNull.orEmpty()
                if (t.isNotEmpty()) events.add(LiveServerEvent.UserTranscript(t))
            }
            (sc["outputTranscription"] as? JsonObject)?.let { tr ->
                val t = (tr["text"] as? JsonPrimitive)?.contentOrNull.orEmpty()
                if (t.isNotEmpty()) events.add(LiveServerEvent.AgentTranscript(t))
            }
            (sc["modelTurn"] as? JsonObject)?.let { mt ->
                (mt["parts"] as? JsonArray)?.forEach { part ->
                    val inline = (part as? JsonObject)?.get("inlineData") as? JsonObject ?: return@forEach
                    val mime = (inline["mimeType"] as? JsonPrimitive)?.contentOrNull.orEmpty()
                    val data = (inline["data"] as? JsonPrimitive)?.contentOrNull.orEmpty()
                    if (mime.startsWith("audio/") && data.isNotEmpty()) {
                        events.add(LiveServerEvent.AudioChunk(data))
                    }
                }
            }
            if ((sc["turnComplete"] as? JsonPrimitive)?.contentOrNull == "true") {
                events.add(LiveServerEvent.TurnComplete)
            }
        }
        return events
    }

    private fun JsonElement.withWholeSurrogates(): JsonElement = when (this) {
        is JsonPrimitive -> if (isString) JsonPrimitive(sanitizeSurrogates(content)) else this
        is JsonObject -> JsonObject(mapValues { it.value.withWholeSurrogates() })
        is JsonArray -> JsonArray(map { it.withWholeSurrogates() })
    }

    private fun sanitizeSurrogates(s: String): String {
        if (s.none { it.isSurrogate() }) return s
        val out = StringBuilder(s.length)
        var i = 0
        while (i < s.length) {
            val c = s[i]
            when {
                c.isHighSurrogate() && i + 1 < s.length && s[i + 1].isLowSurrogate() -> {
                    out.append(c).append(s[i + 1]); i += 2
                }
                c.isSurrogate() -> { out.append('\uFFFD'); i++ }
                else -> { out.append(c); i++ }
            }
        }
        return out.toString()
    }
}
