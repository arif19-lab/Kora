package com.example.kora.notifications

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.os.Build
import android.provider.Settings
import android.speech.tts.TextToSpeech
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.Locale

/** System TTS Engine Info discovered on this device. */
data class SystemTtsEngineInfo(
    val packageName: String,
    val label: String,
    val isDefault: Boolean = false,
)

/** Voice provided by the TTS Engine. */
data class SystemTtsVoiceInfo(
    val name: String,
    val locale: Locale? = null,
    val displayName: String = name,
)

/** Discovers installed System Text to Speech engines and available voices. */
object SystemTtsDiscovery {
    const val VOICES_TIMEOUT_MS = 5_000L

    suspend fun engines(context: Context): List<SystemTtsEngineInfo> = withContext(Dispatchers.IO) {
        val pm = context.packageManager
        val intent = Intent(TextToSpeech.Engine.INTENT_ACTION_TTS_SERVICE)
        val services = try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.queryIntentServices(intent, PackageManager.ResolveInfoFlags.of(0))
            } else {
                @Suppress("DEPRECATION")
                pm.queryIntentServices(intent, 0)
            }
        } catch (_: Exception) {
            emptyList()
        }
        val defaultPackage = try {
            Settings.Secure.getString(context.contentResolver, Settings.Secure.TTS_DEFAULT_SYNTH)
        } catch (_: Exception) {
            null
        }
        val engines = services.mapNotNull { info ->
            val pkg = info.serviceInfo?.packageName ?: return@mapNotNull null
            val label = runCatching { info.loadLabel(pm).toString() }.getOrNull()?.takeIf { it.isNotBlank() } ?: pkg
            SystemTtsEngineInfo(pkg, label, isDefault = pkg == defaultPackage)
        }.distinctBy { it.packageName }
        sortEngines(engines)
    }

    internal fun sortEngines(engines: List<SystemTtsEngineInfo>): List<SystemTtsEngineInfo> =
        engines.sortedWith(compareByDescending<SystemTtsEngineInfo> { it.isDefault }.thenBy { it.label.lowercase() })

    suspend fun voices(context: Context, enginePackage: String, preferred: Locale?): List<SystemTtsVoiceInfo> =
        withContext(Dispatchers.Main) {
            val ready = CompletableDeferred<Int>()
            val listener = TextToSpeech.OnInitListener { ready.complete(it) }
            val tts = try {
                if (enginePackage.isBlank()) TextToSpeech(context.applicationContext, listener)
                else TextToSpeech(context.applicationContext, listener, enginePackage)
            } catch (_: Exception) {
                return@withContext emptyList()
            }
            try {
                val status = withTimeoutOrNull(VOICES_TIMEOUT_MS) { ready.await() }
                if (status != TextToSpeech.SUCCESS) return@withContext emptyList()
                val voices = try {
                    tts.voices.orEmpty().filterNot { it.isNetworkConnectionRequired }.map { v ->
                        val language = v.locale?.displayName?.takeIf { it.isNotBlank() }
                        SystemTtsVoiceInfo(v.name, v.locale, if (language != null) "$language · ${v.name}" else v.name)
                    }
                } catch (_: Exception) {
                    emptyList()
                }
                sortVoices(voices, preferred)
            } finally {
                runCatching { tts.shutdown() }
            }
        }

    internal fun sortVoices(voices: List<SystemTtsVoiceInfo>, preferred: Locale?): List<SystemTtsVoiceInfo> =
        voices.sortedWith(
            compareByDescending<SystemTtsVoiceInfo> { preferred != null && it.locale?.language == preferred.language }
                .thenBy { it.displayName.lowercase() },
        )
}

/** Global strong-reference TTS speaker that handles auditioning and real speech playback without GC collection. */
object SystemTtsSpeaker {
    const val DEFAULT_UK_VOICE = "en-gb-x-gbc-local"

    @Volatile
    private var activeTts: TextToSpeech? = null
    @Volatile
    private var activePkg: String? = null
    @Volatile
    private var isReady = false

    fun speak(
        context: Context,
        text: String,
        enginePackage: String = "",
        voiceName: String = DEFAULT_UK_VOICE,
        speedRate: Float = 1.0f,
    ) {
        val appCtx = context.applicationContext
        val targetVoice = voiceName.ifBlank { DEFAULT_UK_VOICE }
        val reqPkg = enginePackage.ifBlank { "" }

        fun doPlay(tts: TextToSpeech) {
            runCatching {
                tts.setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build(),
                )
            }
            val fallbackLocale = if (targetVoice.contains("en-gb", ignoreCase = true)) Locale.UK else Locale.US
            runCatching { tts.language = fallbackLocale }

            val allVoices = runCatching { tts.voices }.getOrNull().orEmpty()
            val matchingVoice = allVoices.firstOrNull { it.name.equals(targetVoice, ignoreCase = true) }
                ?: allVoices.firstOrNull { it.name.contains(targetVoice, ignoreCase = true) }
                ?: allVoices.firstOrNull { targetVoice.contains("en-gb", ignoreCase = true) && it.name.contains("en-gb", ignoreCase = true) }
                ?: allVoices.firstOrNull { targetVoice.contains("en-gb", ignoreCase = true) && it.locale?.language == "en" && it.locale?.country == "GB" }

            if (matchingVoice != null) {
                runCatching { tts.language = matchingVoice.locale }
                runCatching { tts.voice = matchingVoice }
            }
            runCatching { tts.setSpeechRate(speedRate.coerceIn(0.2f, 3.0f)) }
            if (text.isNotBlank()) {
                runCatching { tts.speak(text, TextToSpeech.QUEUE_FLUSH, null, "kora_notice_${System.currentTimeMillis()}") }
            }
        }

        val existing = activeTts
        if (existing != null && isReady && activePkg == reqPkg) {
            doPlay(existing)
            return
        }

        runCatching {
            activeTts?.stop()
            activeTts?.shutdown()
        }
        isReady = false
        activePkg = reqPkg

        val listener = TextToSpeech.OnInitListener { status ->
            if (status == TextToSpeech.SUCCESS) {
                isReady = true
                activeTts?.let { doPlay(it) }
            }
        }

        activeTts = try {
            if (reqPkg.isNotBlank()) TextToSpeech(appCtx, listener, reqPkg)
            else TextToSpeech(appCtx, listener)
        } catch (_: Exception) {
            null
        }
    }

    fun stop() {
        runCatching {
            activeTts?.stop()
            activeTts?.shutdown()
            activeTts = null
            isReady = false
        }
    }
}
