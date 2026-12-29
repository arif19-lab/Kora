package com.example.kora.live

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.NoiseSuppressor
import android.util.Base64
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/** Handles 16kHz PCM mic capture (with AEC) and 24kHz PCM playback with barge-in flush. */
class VoiceAudioEngine(
    context: Context,
    private val onMicChunkBase64: (String) -> Unit,
) {
    private val audioManager = context.applicationContext.getSystemService(AudioManager::class.java)
    private var recorder: AudioRecord? = null
    private var aec: AcousticEchoCanceler? = null
    private var ns: NoiseSuppressor? = null
    private var focusRequest: AudioFocusRequest? = null
    private var track: AudioTrack? = null
    private var recordJob: Job? = null

    @Volatile
    var muted: Boolean = false

    @SuppressLint("MissingPermission")
    fun start(scope: CoroutineScope) {
        // Duck background music/video (YouTube, Spotify) like Google Assistant/Siri so the mic hears the user cleanly.
        val focusAttrs = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_ASSISTANT)
            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
            .build()
        val req = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
            .setAudioAttributes(focusAttrs)
            .setAcceptsDelayedFocusGain(false)
            .build()
        focusRequest = req
        runCatching { audioManager.requestAudioFocus(req) }

        audioManager.mode = AudioManager.MODE_IN_COMMUNICATION
        @Suppress("DEPRECATION")
        audioManager.isSpeakerphoneOn = true

        startPlayback()
        startCapture(scope)
    }

    @SuppressLint("MissingPermission")
    private fun startCapture(scope: CoroutineScope) {
        val sampleRate = 16_000
        val minBuf = AudioRecord.getMinBufferSize(
            sampleRate,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
        ).coerceAtLeast(1280)
        val rec = runCatching {
            AudioRecord(
                MediaRecorder.AudioSource.VOICE_COMMUNICATION,
                sampleRate,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                minBuf * 2,
            )
        }.getOrNull() ?: return
        if (rec.state != AudioRecord.STATE_INITIALIZED) {
            rec.release()
            return
        }
        if (AcousticEchoCanceler.isAvailable()) {
            aec = runCatching { AcousticEchoCanceler.create(rec.audioSessionId)?.apply { enabled = true } }.getOrNull()
        }
        if (NoiseSuppressor.isAvailable()) {
            ns = runCatching { NoiseSuppressor.create(rec.audioSessionId)?.apply { enabled = true } }.getOrNull()
        }
        rec.startRecording()
        recorder = rec

        val chunkBytes = ByteArray(1280) // 40ms @ 16kHz mono PCM16
        recordJob = scope.launch(Dispatchers.IO) {
            while (isActive) {
                val read = rec.read(chunkBytes, 0, chunkBytes.size)
                if (read > 0 && !muted) {
                    VoiceCallSession.userAudioLevel = pcmLevel(chunkBytes, read)
                    val b64 = Base64.encodeToString(chunkBytes, 0, read, Base64.NO_WRAP)
                    onMicChunkBase64(b64)
                } else if (muted) {
                    VoiceCallSession.userAudioLevel = 0f
                }
            }
        }
    }

    private fun startPlayback() {
        val sampleRate = 24_000
        val minBuf = AudioTrack.getMinBufferSize(
            sampleRate,
            AudioFormat.CHANNEL_OUT_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
        ).coerceAtLeast(4800)
        val attrs = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
            .build()
        val format = AudioFormat.Builder()
            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
            .setSampleRate(sampleRate)
            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
            .build()
        val tr = runCatching {
            AudioTrack.Builder()
                .setAudioAttributes(attrs)
                .setAudioFormat(format)
                .setBufferSizeInBytes(minBuf)
                .setPerformanceMode(AudioTrack.PERFORMANCE_MODE_LOW_LATENCY)
                .setTransferMode(AudioTrack.MODE_STREAM)
                .build()
        }.getOrNull() ?: return
        if (tr.state != AudioTrack.STATE_INITIALIZED) {
            tr.release()
            return
        }
        tr.play()
        track = tr
    }

    fun playPcm24kBase64(base64Pcm: String) {
        val tr = track ?: return
        val bytes = runCatching { Base64.decode(base64Pcm, Base64.DEFAULT) }.getOrNull() ?: return
        VoiceCallSession.agentAudioLevel = pcmLevel(bytes, bytes.size)
        runCatching { tr.write(bytes, 0, bytes.size) }
    }

    /** Zero-allocation subsampled PCM16 RMS mapped to 0..1 for silky 60fps orb reactivity. */
    private fun pcmLevel(bytes: ByteArray, len: Int): Float {
        if (len < 4) return 0f
        var sumSq = 0.0
        var count = 0
        var i = 0
        while (i + 1 < len) {
            val s = ((bytes[i + 1].toInt() shl 8) or (bytes[i].toInt() and 0xFF)).toShort().toDouble() / 32768.0
            sumSq += s * s
            count++
            i += 8 // sample every 4th frame for near-zero CPU overhead
        }
        if (count == 0) return 0f
        val rms = kotlin.math.sqrt(sumSq / count)
        // Perceptual curve + low noise gate so user mic matches agent TTS loudness visually.
        return if (rms <= 0.005) 0f else kotlin.math.sqrt(((rms - 0.005) * 16.0).coerceIn(0.0, 1.0)).toFloat()
    }

    fun interruptPlayback() {
        val tr = track ?: return
        runCatching {
            tr.pause()
            tr.flush()
            tr.play()
        }
    }

    fun setSpeaker(enabled: Boolean) {
        @Suppress("DEPRECATION")
        audioManager.isSpeakerphoneOn = enabled
    }

    fun stop() {
        recordJob?.cancel()
        recordJob = null
        runCatching { aec?.release() }
        aec = null
        runCatching { ns?.release() }
        ns = null
        focusRequest?.let { runCatching { audioManager.abandonAudioFocusRequest(it) } }
        focusRequest = null
        runCatching {
            recorder?.stop()
            recorder?.release()
        }
        recorder = null
        runCatching {
            track?.pause()
            track?.flush()
            track?.release()
        }
        track = null
        audioManager.mode = AudioManager.MODE_NORMAL
    }
}
