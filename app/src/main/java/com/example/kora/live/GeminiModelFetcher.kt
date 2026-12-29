package com.example.kora.live

import com.example.kora.core.KoraConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.TimeUnit

data class GeminiModelInfo(
    val id: String,
    val displayName: String,
    val description: String,
    val supportsLive: Boolean,
)

data class GeminiVoiceInfo(
    val id: String,
    val displayName: String,
    val gender: String = "",
    val languageCode: String = "",
    val description: String = "",
    val isCore: Boolean = false,
)

data class VoicePage(
    val voices: List<GeminiVoiceInfo>,
    val nextPageToken: String?,
)

object GeminiModelFetcher {
    private val json = Json { ignoreUnknownKeys = true }
    private val client = OkHttpClient.Builder()
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .build()

    suspend fun fetchModels(apiKey: String): Result<List<GeminiModelInfo>> = withContext(Dispatchers.IO) {
        val clean = apiKey.trim()
        if (clean.isEmpty()) {
            return@withContext Result.failure(IllegalArgumentException("Add your Gemini API key first."))
        }
        runCatching {
            val isOAuth = GeminiLiveProtocol.isOAuthToken(clean)
            val url = if (isOAuth) {
                "https://generativelanguage.googleapis.com/v1beta/models?pageSize=200"
            } else {
                "https://generativelanguage.googleapis.com/v1beta/models?pageSize=200&key=$clean"
            }
            val req = Request.Builder().url(url).apply {
                if (isOAuth) addHeader("Authorization", "Bearer $clean")
            }.build()

            client.newCall(req).execute().use { resp ->
                val body = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    val err = parseApiError(body)
                    throw IllegalStateException(err ?: "HTTP ${resp.code}")
                }

                val root = json.parseToJsonElement(body).jsonObject
                val arr = root["models"]?.jsonArray ?: return@use emptyList()
                arr.mapNotNull { elem ->
                    val obj = elem.jsonObject
                    val rawName = obj["name"]?.jsonPrimitive?.content ?: return@mapNotNull null
                    val id = rawName.removePrefix("models/")
                    if (!id.contains("gemini", ignoreCase = true)) return@mapNotNull null
                    val displayName = obj["displayName"]?.jsonPrimitive?.content.orEmpty().ifBlank { id }
                    val description = obj["description"]?.jsonPrimitive?.content.orEmpty()
                    val methods = obj["supportedGenerationMethods"]?.jsonArray
                        ?.mapNotNull { runCatching { it.jsonPrimitive.content }.getOrNull() }
                        .orEmpty()
                    val supportsLive = methods.any { it.equals("bidiGenerateContent", ignoreCase = true) } ||
                        id.contains("live", ignoreCase = true) ||
                        id.contains("native-audio", ignoreCase = true)
                    GeminiModelInfo(
                        id = id,
                        displayName = displayName,
                        description = description,
                        supportsLive = supportsLive,
                    )
                }.sortedWith(
                    compareByDescending<GeminiModelInfo> { it.supportsLive }
                        .thenBy { it.id.length }
                        .thenBy { it.id.lowercase() },
                )
            }
        }
    }

    suspend fun fetchVoicesPage(
        apiKey: String,
        pageToken: String? = null,
        pageSize: Int = 60,
    ): Result<VoicePage> = withContext(Dispatchers.IO) {
        val clean = apiKey.trim()
        if (clean.isEmpty()) {
            return@withContext Result.failure(IllegalArgumentException("Add your Gemini API key first."))
        }
        runCatching {
            val isOAuth = GeminiLiveProtocol.isOAuthToken(clean)
            val coreIndex = KoraConfig.AVAILABLE_VOICES.withIndex().associate { it.value.lowercase() to it.index }
            val tokenQuery = if (!pageToken.isNullOrBlank()) "&pageToken=$pageToken" else ""
            val url = "https://generativelanguage.googleapis.com/v1beta/voices?type=prebuilt&pageSize=$pageSize$tokenQuery"
            val req = Request.Builder().url(url).apply {
                if (isOAuth) addHeader("Authorization", "Bearer $clean")
                else addHeader("x-goog-api-key", clean)
            }.build()

            client.newCall(req).execute().use { resp ->
                val body = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    val err = parseApiError(body)
                    throw IllegalStateException(err ?: "HTTP ${resp.code}")
                }

                val root = json.parseToJsonElement(body).jsonObject
                val arr = root["voices"]?.jsonArray ?: return@use VoicePage(emptyList(), null)
                val list = arr.mapNotNull { elem ->
                    val obj = elem.jsonObject
                    val id = obj["id"]?.jsonPrimitive?.content
                        ?.ifBlank { null }
                        ?: obj["name"]?.jsonPrimitive?.content?.removePrefix("voices/")
                        ?: return@mapNotNull null

                    val displayName = obj["display_name"]?.jsonPrimitive?.content.orEmpty()
                        .ifBlank { obj["displayName"]?.jsonPrimitive?.content.orEmpty() }
                        .ifBlank { id }
                    val gender = obj["gender"]?.jsonPrimitive?.content.orEmpty()
                    val languageCode = obj["language_code"]?.jsonPrimitive?.content.orEmpty()
                        .ifBlank { obj["languageCode"]?.jsonPrimitive?.content.orEmpty() }
                    val description = obj["description"]?.jsonPrimitive?.content.orEmpty()
                    val isCore = coreIndex.containsKey(id.lowercase()) || coreIndex.containsKey(displayName.lowercase())
                    GeminiVoiceInfo(
                        id = id,
                        displayName = displayName,
                        gender = gender,
                        languageCode = languageCode,
                        description = description,
                        isCore = isCore,
                    )
                }.sortedWith(
                    compareBy<GeminiVoiceInfo> {
                        coreIndex[it.id.lowercase()] ?: coreIndex[it.displayName.lowercase()] ?: Int.MAX_VALUE
                    }.thenBy { it.displayName.length }
                        .thenBy { it.displayName.lowercase() },
                )

                val next = root["next_page_token"]?.jsonPrimitive?.content?.ifBlank { null }
                    ?: root["nextPageToken"]?.jsonPrimitive?.content?.ifBlank { null }
                VoicePage(list, next)
            }
        }
    }

    private fun parseApiError(body: String): String? = runCatching {
        json.parseToJsonElement(body).jsonObject["error"]
            ?.jsonObject?.get("message")?.jsonPrimitive?.content
    }.getOrNull()
}
