package com.example.kora.wakeword

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.content.Context
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.nio.LongBuffer

/**
 * Official openWakeWord Silero VAD ONNX gate (assets/wakeword/silero_vad.onnx).
 * Supports both Silero v4 (h/c LSTM states) and v5 (combined state tensor).
 * Outputs peak speech probability (0..1) across an 80 ms (1280-sample) 16kHz chunk.
 */
class SileroVad(
    context: Context,
    modelAsset: String = MODEL_ASSET,
) : AutoCloseable {
    private val env = OrtEnvironment.getEnvironment()
    private val options = OrtSession.SessionOptions().apply {
        setInterOpNumThreads(1)
        setIntraOpNumThreads(1)
    }
    private val session = env.createSession(
        context.assets.open(modelAsset).use { it.readBytes() },
        options,
    )
    private val isV5 = "state" in session.inputNames

    // Silero v4 LSTM states: [2, 1, 64]
    private var hState = FloatArray(2 * 1 * 64)
    private var cState = FloatArray(2 * 1 * 64)
    // Silero v5 combined state: [2, 1, 128]
    private var v5State = FloatArray(2 * 1 * 128)
    private val remainder = ArrayDeque<Float>()

    fun reset() {
        hState = FloatArray(2 * 1 * 64)
        cState = FloatArray(2 * 1 * 64)
        v5State = FloatArray(2 * 1 * 128)
        remainder.clear()
    }

    /** Returns max speech probability (0..1) seen in this chunk. */
    fun speechProb(samples: ShortArray, count: Int = samples.size): Float {
        if (count <= 0) return 0f
        for (i in 0 until count) {
            remainder.addLast((samples[i] / 32768f).coerceIn(-1f, 1f))
        }
        var maxProb = 0f
        while (remainder.size >= WINDOW_SAMPLES) {
            val frame = FloatArray(WINDOW_SAMPLES) { remainder.removeFirst() }
            val prob = runFrame(frame)
            if (prob > maxProb) maxProb = prob
        }
        return maxProb
    }

    private fun runFrame(frame: FloatArray): Float {
        val srBuf = LongBuffer.allocate(1).apply { put(16_000L); rewind() }
        OnnxTensor.createTensor(env, directFloat(frame), longArrayOf(1, WINDOW_SAMPLES.toLong())).use { inputT ->
            OnnxTensor.createTensor(env, srBuf, longArrayOf()).use { srT ->
                return if (isV5) runV5(inputT, srT) else runV4(inputT, srT)
            }
        }
    }

    private fun runV4(inputT: OnnxTensor, srT: OnnxTensor): Float {
        OnnxTensor.createTensor(env, directFloat(hState), longArrayOf(2, 1, 64)).use { hT ->
            OnnxTensor.createTensor(env, directFloat(cState), longArrayOf(2, 1, 64)).use { cT ->
                val inputs = mapOf("input" to inputT, "sr" to srT, "h" to hT, "c" to cT)
                session.run(inputs).use { r ->
                    val prob = WakeWordDetector.flatten((r.get(0) as OnnxTensor).value).firstOrNull() ?: 0f
                    val hn = WakeWordDetector.flatten((r.get(1) as OnnxTensor).value)
                    val cn = WakeWordDetector.flatten((r.get(2) as OnnxTensor).value)
                    if (hn.size == hState.size) hState = hn
                    if (cn.size == cState.size) cState = cn
                    return prob
                }
            }
        }
    }

    private fun runV5(inputT: OnnxTensor, srT: OnnxTensor): Float {
        OnnxTensor.createTensor(env, directFloat(v5State), longArrayOf(2, 1, 128)).use { stT ->
            val inputs = mapOf("input" to inputT, "sr" to srT, "state" to stT)
            session.run(inputs).use { r ->
                val prob = WakeWordDetector.flatten((r.get(0) as OnnxTensor).value).firstOrNull() ?: 0f
                val sn = WakeWordDetector.flatten((r.get(1) as OnnxTensor).value)
                if (sn.size == v5State.size) v5State = sn
                return prob
            }
        }
    }

    override fun close() {
        session.close()
        options.close()
    }

    private fun directFloat(values: FloatArray): FloatBuffer =
        ByteBuffer.allocateDirect(values.size * 4)
            .order(ByteOrder.nativeOrder())
            .asFloatBuffer()
            .apply { put(values); rewind() }

    companion object {
        const val MODEL_ASSET = "wakeword/silero_vad.onnx"
        const val WINDOW_SAMPLES = 512
        const val DEFAULT_THRESHOLD = 0.30f
    }
}
