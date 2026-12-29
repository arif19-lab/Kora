package com.example.kora.core

import android.content.Context
import android.media.AudioAttributes
import android.media.SoundPool
import com.example.kora.R

enum class KoraCue(val resId: Int, val volume: Float = 0.65f) {
    Wake(R.raw.kora_wake, 0.85f),
    Startup(R.raw.kora_startup, 0.65f),
    Listen(R.raw.kora_listen, 0.65f),
    Task(R.raw.kora_task, 0.55f),
    Done(R.raw.kora_done, 0.65f),
    Warning(R.raw.kora_warning, 0.70f),
    Dismiss(R.raw.kora_dismiss, 0.65f),
    Tick(R.raw.kora_tick, 0.45f),
}

/**
 * Low-latency (<5 ms) SoundPool player for ITACHI v2 UI & agent sound cues.
 * Uses USAGE_ASSISTANT (routed to STREAM_ASSISTANT/STREAM_MUSIC) so cues play even in Vibrate mode.
 */
object KoraSounds {
    @Volatile
    private var pool: SoundPool? = null
    private val sampleIds = mutableMapOf<KoraCue, Int>()
    private val loaded = mutableSetOf<Int>()

    fun init(context: Context) {
        if (pool != null) return
        synchronized(this) {
            if (pool != null) return
            val app = context.applicationContext
            val attrs = AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_ASSISTANT)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build()
            val sp = SoundPool.Builder()
                .setMaxStreams(4)
                .setAudioAttributes(attrs)
                .build()
            sp.setOnLoadCompleteListener { _, sampleId, status ->
                if (status == 0) synchronized(loaded) { loaded.add(sampleId) }
            }
            KoraCue.entries.forEach { cue ->
                runCatching { sampleIds[cue] = sp.load(app, cue.resId, 1) }
            }
            pool = sp
        }
    }

    fun play(context: Context, cue: KoraCue) {
        if (pool == null) init(context)
        val sp = pool ?: return
        val id = sampleIds[cue] ?: return
        val isReady = synchronized(loaded) { id in loaded }
        if (isReady) {
            runCatching { sp.play(id, cue.volume, cue.volume, 1, 0, 1.0f) }
        }
    }
}
