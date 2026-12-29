package com.example.kora.live

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.concurrent.TimeUnit

object VoicePreviewPlayer {
    private val json = Json { ignoreUnknownKeys = true }
    private val client = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .build()

    private val cache = object : LinkedHashMap<String, ByteArray>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, ByteArray>?): Boolean = size > 20
    }

    private val ttsModels = listOf(
        "gemini-3.8-flash-lite-tts",
        "gemini-2.5-flash-preview-tts",
    )

    @Volatile
    private var activeTrack: AudioTrack? = null

    fun stop() {
        val t = activeTrack
        activeTrack = null
        if (t != null) {
            runCatching { t.setVolume(0f) }
            runCatching { t.pause() }
            runCatching { t.flush() }
            runCatching { t.stop() }
            runCatching { t.release() }
        }
    }

    suspend fun preview(
        apiKey: String,
        voiceId: String,
        displayName: String,
        onStarted: () -> Unit,
        onFinished: () -> Unit,
    ): Result<Unit> = withContext(Dispatchers.IO) {
        val clean = apiKey.trim()
        if (clean.isEmpty()) {
            return@withContext Result.failure(IllegalArgumentException("Add your API key first."))
        }
        stop()
        val cacheKey = voiceId.lowercase()
        val pcm = synchronized(cache) { cache[cacheKey] } ?: fetchPcm(clean, voiceId, displayName)
            .getOrElse { return@withContext Result.failure(it) }
            .let(::applyFadeOut)
            .also { bytes -> synchronized(cache) { cache[cacheKey] = bytes } }

        playPcm24k(pcm, onStarted, onFinished)
        Result.success(Unit)
    }

    private fun fetchPcm(apiKey: String, voiceId: String, displayName: String): Result<ByteArray> {
        val isOAuth = GeminiLiveProtocol.isOAuthToken(apiKey)
        val payload = buildJsonObject {
            putJsonArray("contents") {
                addJsonObject {
                    putJsonArray("parts") {
                        addJsonObject { put("text", "Hi, I am $displayName.") }
                    }
                }
            }
            putJsonObject("generationConfig") {
                putJsonArray("responseModalities") { add(kotlinx.serialization.json.JsonPrimitive("AUDIO")) }
                putJsonObject("speechConfig") {
                    putJsonObject("voiceConfig") {
                        putJsonObject("prebuiltVoiceConfig") {
                            put("voiceName", voiceId)
                        }
                    }
                }
            }
        }.toString()

        var lastError: Throwable? = null
        for (model in ttsModels) {
            val res = runCatching {
                val url = "https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent"
                val req = Request.Builder()
                    .url(url)
                    .post(payload.toRequestBody("application/json".toMediaType()))
                    .apply {
                        if (isOAuth) addHeader("Authorization", "Bearer $apiKey")
                        else addHeader("x-goog-api-key", apiKey)
                    }
                    .build()

                client.newCall(req).execute().use { resp ->
                    val body = resp.body?.string().orEmpty()
                    if (!resp.isSuccessful) {
                        if (resp.code == 429) {
                            throw IllegalStateException("TTS preview quota reached. Wait a bit and retry.")
                        }
                        val err = runCatching {
                            json.parseToJsonElement(body).jsonObject["error"]
                                ?.jsonObject?.get("message")?.jsonPrimitive?.content
                        }.getOrNull()
                        throw IllegalStateException(err ?: "HTTP ${resp.code}")
                    }
                    val root = json.parseToJsonElement(body).jsonObject
                    val parts = root["candidates"]?.jsonArray?.firstOrNull()
                        ?.jsonObject?.get("content")?.jsonObject?.get("parts")?.jsonArray
                        ?: throw IllegalStateException("No audio returned")
                    val b64 = parts.firstNotNullOfOrNull { p ->
                        p.jsonObject["inlineData"]?.jsonObject?.get("data")?.jsonPrimitive?.content
                            ?: p.jsonObject["inline_data"]?.jsonObject?.get("data")?.jsonPrimitive?.content
                    } ?: throw IllegalStateException("No audio data")
                    val raw = Base64.decode(b64, Base64.DEFAULT)
                    extractWavPcm(raw)
                }
            }
            if (res.isSuccess) return res
            lastError = res.exceptionOrNull()
        }
        return Result.failure(lastError ?: IllegalStateException("Preview failed"))
    }

    /** Parses RIFF/WAVE chunks and extracts ONLY the "data" PCM bytes, dropping trailing metadata/C2PA chunks. */
    private fun extractWavPcm(raw: ByteArray): ByteArray {
        if (raw.size < 12 ||
            raw[0] != 'R'.code.toByte() || raw[1] != 'I'.code.toByte() ||
            raw[2] != 'F'.code.toByte() || raw[3] != 'F'.code.toByte() ||
            raw[8] != 'W'.code.toByte() || raw[9] != 'A'.code.toByte() ||
            raw[10] != 'V'.code.toByte() || raw[11] != 'E'.code.toByte()
        ) {
            return raw
        }
        var offset = 12
        while (offset + 8 <= raw.size) {
            val id = String(raw, offset, 4, Charsets.US_ASCII)
            val size = (raw[offset + 4].toInt() and 0xFF) or
                ((raw[offset + 5].toInt() and 0xFF) shl 8) or
                ((raw[offset + 6].toInt() and 0xFF) shl 16) or
                ((raw[offset + 7].toInt() and 0xFF) shl 24)
            val dataStart = offset + 8
            if (size < 0 || dataStart + size > raw.size) break
            if (id == "data") {
                return raw.copyOfRange(dataStart, dataStart + size)
            }
            // RIFF chunks are word-aligned (even byte boundary).
            offset = dataStart + size + (size and 1)
        }
        return if (raw.size > 44) raw.copyOfRange(44, raw.size) else raw
    }

    /** Smooth 15ms fade-out + 50ms zero tail so the speaker never pops or clicks at EOF. */
    private fun applyFadeOut(raw: ByteArray): ByteArray {
        val evenLen = raw.size and 1.inv()
        val sampleCount = evenLen / 2
        val fadeSamples = minOf(360, sampleCount)
        val tailBytes = 2400 // 50ms silence at 24kHz 16-bit mono
        val out = ByteArray(evenLen + tailBytes)
        System.arraycopy(raw, 0, out, 0, evenLen)
        val fadeStart = sampleCount - fadeSamples
        for (i in 0 until fadeSamples) {
            val factor = 1f - (i.toFloat() / fadeSamples.toFloat())
            val idx = (fadeStart + i) * 2
            val s = ((out[idx].toInt() and 0xFF) or (out[idx + 1].toInt() shl 8)).toShort()
            val scaled = (s * factor).toInt().toShort()
            out[idx] = (scaled.toInt() and 0xFF).toByte()
            out[idx + 1] = ((scaled.toInt() shr 8) and 0xFF).toByte()
        }
        return out
    }

    private fun playPcm24k(pcm: ByteArray, onStarted: () -> Unit, onFinished: () -> Unit) {
        val sampleRate = 24000
        val minBuf = AudioTrack.getMinBufferSize(
            sampleRate,
            AudioFormat.CHANNEL_OUT_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
        ).coerceAtLeast(pcm.size)
        val track = AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build(),
            )
            .setAudioFormat(
                AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(sampleRate)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .build(),
            )
            .setTransferMode(AudioTrack.MODE_STATIC)
            .setBufferSizeInBytes(minBuf)
            .build()

        activeTrack = track
        runCatching {
            val totalFrames = pcm.size / 2
            track.write(pcm, 0, pcm.size)
            track.play()
            onStarted()
            val deadlineMs = System.currentTimeMillis() + ((totalFrames * 1000L) / sampleRate) + 3_000L
            while (activeTrack === track && System.currentTimeMillis() < deadlineMs) {
                if (track.playbackHeadPosition >= totalFrames) break
                Thread.sleep(40L)
            }
            if (activeTrack === track) {
                runCatching { track.setVolume(0f) }
                Thread.sleep(100L)
            }
        }
        if (activeTrack === track) {
            stop()
            onFinished()
        }
    }
}
