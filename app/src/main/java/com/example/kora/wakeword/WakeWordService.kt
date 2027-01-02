package com.example.kora.wakeword

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.MediaRecorder
import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.AutomaticGainControl
import android.media.audiofx.NoiseSuppressor
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import com.example.kora.MainActivity
import com.example.kora.assist.KoraVoiceInteractionService
import com.example.kora.assistant.AssistantRole
import com.example.kora.core.KoraLog
import com.example.kora.live.CallState
import com.example.kora.live.VoiceCallSession
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Continuous background wake-word service (WakeWordService).
 * Releases the mic while Kora's voice call is live and automatically re-arms after it ends.
 */
class WakeWordService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var listening: Job? = null
    private var detector: WakeWordDetector? = null
    private var vad: SileroVad? = null
    private val agc = WakeWordDetector.SmoothAgc()

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }
        val started = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                startForeground(NOTIF_ID, notification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
            } else {
                startForeground(NOTIF_ID, notification())
            }
        }.onFailure {
            KoraLog.warn("wake", "Could not start foreground mic service: ${it.message}")
            stopSelf()
        }.isSuccess
        if (!started) {
            running = false
            return START_NOT_STICKY
        }
        running = true
        if (listening == null) listening = scope.launch { listen() }
        return if (isEnabled(this)) START_STICKY else START_NOT_STICKY
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        if (!AssistantRole.held(this)) {
            stopSelf()
        }
        super.onTaskRemoved(rootIntent)
    }

    private enum class ListenResult { Woke, MicError, PermissionDenied }

    private suspend fun listen() {
        while (scope.isActive && isEnabled(this)) {
            if (VoiceCallSession.isCallActive()) {
                delay(500L)
                continue
            }
            when (listenOnce()) {
                ListenResult.PermissionDenied -> return
                ListenResult.MicError -> {
                    delay(RETRY_MIC_MS)
                    continue
                }
                ListenResult.Woke -> Unit
            }
            if (VoiceCallSession.isCallActive()) {
                delay(500L)
                continue
            }
            onWake()
            val becameActive = withTimeoutOrNull(CALL_START_WAIT_MS) {
                while (VoiceCallSession.state.value == CallState.Idle) delay(60)
                true
            } ?: false
            if (becameActive) {
                while (scope.isActive && VoiceCallSession.state.value != CallState.Idle) delay(60)
            }
            delay(REARM_MS)
        }
    }

    @android.annotation.SuppressLint("MissingPermission")
    private fun openRecorder(): AudioRecord? {
        val minBuffer = AudioRecord.getMinBufferSize(
            WakeWordDetector.SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT,
        )
        if (minBuffer <= 0) return null
        val bufferSize = maxOf(minBuffer, WakeWordDetector.CHUNK * 2 * 4)
        for (source in listOf(MediaRecorder.AudioSource.VOICE_RECOGNITION, MediaRecorder.AudioSource.MIC)) {
            val rec = runCatching {
                AudioRecord(source, WakeWordDetector.SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, bufferSize)
            }.getOrNull() ?: continue
            if (rec.state == AudioRecord.STATE_INITIALIZED) return rec
            rec.release()
        }
        return null
    }

    private suspend fun listenOnce(): ListenResult {
        if (VoiceCallSession.isCallActive()) return ListenResult.MicError
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            KoraLog.warn("wake", "No RECORD_AUDIO permission")
            stopSelf()
            return ListenResult.PermissionDenied
        }
        val am = getSystemService(AudioManager::class.java)
        if (am?.mode == AudioManager.MODE_IN_CALL || am?.mode == AudioManager.MODE_IN_COMMUNICATION) {
            return ListenResult.MicError
        }
        val record = openRecorder() ?: return ListenResult.MicError
        val hwNs = if (NoiseSuppressor.isAvailable()) {
            runCatching { NoiseSuppressor.create(record.audioSessionId)?.apply { enabled = true } }.getOrNull()
        } else null
        val activeDetector = (detector ?: WakeWordDetector(this).also { detector = it }).apply { reset() }
        val activeVad = runCatching { (vad ?: SileroVad(this).also { vad = it }).apply { reset() } }.getOrNull()
        agc.reset()
        try {
            record.startRecording()
            if (record.recordingState != AudioRecord.RECORDSTATE_RECORDING) return ListenResult.MicError
            val buffer = ShortArray(WakeWordDetector.CHUNK)
            var softHits = 0
            var zeroReads = 0
            var speechHangover = 0
            var warmupFrames = WARMUP_FRAMES
            while (scope.isActive) {
                if (VoiceCallSession.isCallActive()) return ListenResult.MicError
                val read = record.read(buffer, 0, buffer.size)
                if (read == 0) {
                    if (++zeroReads >= MAX_ZERO_READS) return ListenResult.MicError
                    delay(20L)
                    continue
                }
                if (read < 0) return ListenResult.MicError
                zeroReads = 0
                // Run SmoothAgc BEFORE both Silero VAD and openWakeWord when no media plays so
                // soft far-field "Hey Kora" isn't silently dropped by VAD before AGC can boost it.
                val mediaPlaying = am?.isMusicActive == true
                val detectPcm = if (!mediaPlaying) agc.process(buffer, read) else buffer
                val vadProb = activeVad?.let { runCatching { it.speechProb(detectPcm, read) }.getOrNull() } ?: 1f
                if (vadProb >= SileroVad.DEFAULT_THRESHOLD) {
                    speechHangover = VAD_HANGOVER_FRAMES
                } else if (speechHangover > 0) {
                    speechHangover--
                }
                val score = activeDetector.feed(detectPcm, read) ?: continue
                if (warmupFrames > 0) {
                    warmupFrames--
                    continue
                }
                if (activeVad != null && speechHangover == 0) {
                    softHits = 0
                    continue
                }
                val strongTh = if (mediaPlaying) STRONG_THRESHOLD + MEDIA_BOOST else STRONG_THRESHOLD
                val softTh = if (mediaPlaying) SOFT_THRESHOLD + MEDIA_BOOST else SOFT_THRESHOLD
                softHits = if (score >= softTh) softHits + 1 else 0
                if (score >= 0.22f) {
                    KoraLog.warn(
                        "wake",
                        "score=${"%.3f".format(score)} vad=${"%.2f".format(vadProb)} hits=$softHits media=$mediaPlaying",
                    )
                }
                if (score >= strongTh || (score >= softTh && softHits >= SOFT_PATIENCE)) {
                    KoraLog.warn(
                        "wake",
                        "TRIGGERED (score=${"%.3f".format(score)}, vad=${"%.2f".format(vadProb)}, hits=$softHits, media=$mediaPlaying)",
                    )
                    return ListenResult.Woke
                }
            }
            return ListenResult.MicError
        } catch (e: Exception) {
            KoraLog.warn("wake", "Wake loop failed: ${e.message}")
            return ListenResult.MicError
        } finally {
            runCatching { hwNs?.release() }
            runCatching { record.stop() }
            record.release()
        }
    }

    private fun onWake() {
        if (VoiceCallSession.isCallActive()) return
        wakeScreenIfOff()
        playWakeHaptic()
        com.example.kora.core.KoraSounds.play(this, com.example.kora.core.KoraCue.Wake)
        val config = com.example.kora.KoraApp.instance.settings.config.value
        if (config.isReady && android.provider.Settings.canDrawOverlays(this)) {
            com.example.kora.live.VoiceCallSession.start(this, config)
            com.example.kora.overlay.KoraOrbOverlay.show(this)
            return
        }
        if (KoraVoiceInteractionService.openVoiceCall(this, instantWake = true)) return
        val intent = com.example.kora.ui.VoiceCallActivity.intent(this, instantWake = true)
        val launched = runCatching { startActivity(intent) }.isSuccess
        if (!launched) showWakeNotification(intent)
    }

    @android.annotation.SuppressLint("MissingPermission")
    private fun playWakeHaptic() {
        runCatching {
            val vib = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                getSystemService(android.os.VibratorManager::class.java)?.defaultVibrator
            } else {
                @Suppress("DEPRECATION")
                getSystemService(android.os.Vibrator::class.java)
            } ?: return
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                vib.vibrate(android.os.VibrationEffect.createOneShot(45L, android.os.VibrationEffect.DEFAULT_AMPLITUDE))
            }
        }
    }

    private fun wakeScreenIfOff() {
        val pm = getSystemService(android.os.PowerManager::class.java) ?: return
        if (pm.isInteractive) return
        @Suppress("DEPRECATION")
        runCatching {
            val wl = pm.newWakeLock(
                android.os.PowerManager.SCREEN_BRIGHT_WAKE_LOCK or
                    android.os.PowerManager.ACQUIRE_CAUSES_WAKEUP or
                    android.os.PowerManager.ON_AFTER_RELEASE,
                "kora:wake_screen",
            )
            wl.acquire(4_000L)
        }
        if (com.example.kora.core.ShizukuHelper.status.value.ready) {
            scope.launch(kotlinx.coroutines.Dispatchers.IO) {
                com.example.kora.core.ShizukuHelper.runCommand("input keyevent 224")
            }
        }
    }

    private fun showWakeNotification(intent: Intent) {
        val manager = getSystemService(NotificationManager::class.java) ?: return
        val pending = PendingIntent.getActivity(
            this, WAKE_TAP_ID, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val alert = NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(com.example.kora.R.mipmap.ic_launcher_round)
            .setLargeIcon(com.example.kora.KoraApp.notificationLogo(this))
            .setContentTitle("Kora Wake Word")
            .setContentText("Tap to open voice call")
            .setContentIntent(pending)
            .setAutoCancel(true)
            .build()
        manager.notify(WAKE_TAP_ID, alert)
    }

    private fun notification(): Notification {
        val manager = getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && manager?.getNotificationChannel(CHANNEL) == null) {
            manager?.createNotificationChannel(
                NotificationChannel(CHANNEL, "Kora Wake Word", NotificationManager.IMPORTANCE_LOW),
            )
        }
        return NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(com.example.kora.R.mipmap.ic_launcher_round)
            .setLargeIcon(com.example.kora.KoraApp.notificationLogo(this))
            .setContentTitle("Kora Wake Word")
            .setContentText("Listening for \"Hey Kora\"")
            .setOngoing(true)
            .build()
    }

    override fun onDestroy() {
        running = false
        scope.cancel()
        runCatching { vad?.close() }
        vad = null
        runCatching { detector?.close() }
        detector = null
        super.onDestroy()
    }

    companion object {
        private const val CHANNEL = "kora_wake_word"
        private const val NOTIF_ID = 91_120
        private const val WAKE_TAP_ID = 91_121
        private const val PREF_KEY = "wake_word_enabled"
        private const val ACTION_STOP = "com.example.kora.wakeword.STOP"

        // Official openWakeWord default (0.50) + far-field SmoothAgc + strict media boost.
        internal const val STRONG_THRESHOLD = 0.50f
        internal const val SOFT_THRESHOLD = 0.30f
        internal const val SOFT_PATIENCE = 2 // ~160ms sustained phrase
        private const val MEDIA_BOOST = 0.24f // 0.74 strong / 0.54x2 soft while speaker plays media
        private const val WARMUP_FRAMES = 2 // ~160ms mic-open pop guard for instant reopen
        private const val VAD_HANGOVER_FRAMES = 8 // ~640ms natural speech tail
        private const val CALL_START_WAIT_MS = 10_000L
        private const val REARM_MS = 60L
        private const val RETRY_MIC_MS = 200L
        private const val MAX_ZERO_READS = 25

        @Volatile
        private var running = false

        fun isDetected(score: Float, softHits: Int): Boolean =
            score >= STRONG_THRESHOLD || (score >= SOFT_THRESHOLD && softHits >= SOFT_PATIENCE)

        fun isEnabled(context: Context): Boolean =
            context.applicationContext.getSharedPreferences("kora_settings", Context.MODE_PRIVATE)
                .getBoolean(PREF_KEY, false)

        fun setEnabled(context: Context, enabled: Boolean) {
            context.applicationContext.getSharedPreferences("kora_settings", Context.MODE_PRIVATE)
                .edit().putBoolean(PREF_KEY, enabled).apply()
            if (enabled) ensureRunning(context) else stop(context)
        }

        fun start(context: Context) {
            val intent = Intent(context, WakeWordService::class.java)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) context.startForegroundService(intent)
            else context.startService(intent)
        }

        fun ensureRunning(context: Context) {
            if (running || !isEnabled(context)) return
            if (context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) return
            runCatching { start(context) }
        }

        fun stop(context: Context) {
            running = false
            context.stopService(Intent(context, WakeWordService::class.java))
        }
    }
}
