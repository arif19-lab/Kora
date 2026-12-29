package com.example.kora.wakeword

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.content.Context
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import kotlin.math.abs
import kotlin.math.min
import kotlin.random.Random

/**
 * Port of Mika's openWakeWord ONNX streaming pipeline:
 * raw 16kHz PCM -> melspectrogram.onnx -> embedding_model.onnx -> hey_kora.onnx + hey_jarvis_v0.1.onnx -> wake score (0..1).
 */
class WakeWordDetector(
    context: Context,
    wakeModelAssets: List<String> = WAKE_MODELS,
) : AutoCloseable {
    private val env = OrtEnvironment.getEnvironment()
    private val options = OrtSession.SessionOptions().apply {
        setInterOpNumThreads(1)
        setIntraOpNumThreads(1)
    }
    private val melModel = env.createSession(readAsset(context, MEL_MODEL), options)
    private val embedModel = env.createSession(readAsset(context, EMBED_MODEL), options)
    private val wakeModels = wakeModelAssets.mapNotNull { asset ->
        runCatching { env.createSession(readAsset(context, asset), options) }.getOrNull()
    }

    private val initialFeatures by lazy { seedFeatures() }
    private val raw = ArrayDeque<Short>()
    private val mel = ArrayDeque<FloatArray>().apply {
        repeat(MEL_WINDOW) { addLast(FloatArray(MEL_FEATURES) { 1f }) }
    }
    private val features = ArrayDeque<FloatArray>().apply { addAll(initialFeatures) }
    private var accumulated = 0
    private val remainder = ArrayDeque<Short>()

    fun reset() {
        raw.clear()
        remainder.clear()
        accumulated = 0
        mel.clear()
        repeat(MEL_WINDOW) { mel.addLast(FloatArray(MEL_FEATURES) { 1f }) }
        features.clear()
        features.addAll(initialFeatures)
    }

    fun feed(samples: ShortArray, count: Int = samples.size): Float? {
        var x = samples.copyOf(count)
        if (remainder.isNotEmpty()) {
            val joined = ShortArray(remainder.size + x.size)
            var i = 0
            for (s in remainder) joined[i++] = s
            remainder.clear()
            x.copyInto(joined, i)
            x = joined
        }
        if (accumulated + x.size >= CHUNK) {
            val total = accumulated + x.size
            val rem = total % CHUNK
            if (rem != 0) {
                buffer(x, x.size - rem)
                accumulated += x.size - rem
                for (i in x.size - rem until x.size) remainder.addLast(x[i])
            } else {
                buffer(x, x.size)
                accumulated += x.size
            }
        } else {
            accumulated += x.size
            buffer(x, x.size)
        }
        if (accumulated < CHUNK || accumulated % CHUNK != 0) return null

        streamingMel()
        val chunks = accumulated / CHUNK
        for (i in chunks - 1 downTo 0) {
            var ndx = -STEP * i
            if (ndx == 0) ndx = mel.size
            val window = melWindow(ndx)
            if (window.size == MEL_WINDOW) features.addLast(runEmbedding(window))
        }
        accumulated = 0
        while (features.size > FEATURE_MAX) features.removeFirst()
        return if (features.size >= WAKE_FRAMES) runWake() else null
    }

    private fun buffer(x: ShortArray, count: Int) {
        for (i in 0 until count) raw.addLast(x[i])
        while (raw.size > RAW_MAX) raw.removeFirst()
    }

    private fun streamingMel() {
        val take = min(raw.size, accumulated + 160 * 3)
        val input = FloatArray(take) { raw.elementAt(raw.size - take + it).toFloat() }
        runMel(input).forEach { mel.addLast(it) }
        while (mel.size > MEL_MAX) mel.removeFirst()
    }

    private fun melWindow(ndx: Int): List<FloatArray> {
        val end = if (ndx > 0) ndx else mel.size + ndx
        val start = (end - MEL_WINDOW).coerceAtLeast(0)
        return mel.toList().subList(start, end.coerceAtMost(mel.size))
    }

    private fun runMel(samples: FloatArray): List<FloatArray> {
        OnnxTensor.createTensor(env, direct(samples), longArrayOf(1, samples.size.toLong())).use { t ->
            melModel.run(mapOf(melModel.inputNames.first() to t)).use { r ->
                val tensor = r.get(0) as OnnxTensor
                val flat = flatten(tensor.value)
                val feat = tensor.info.shape.last().toInt()
                val frames = flat.size / feat
                return (0 until frames).map { i ->
                    FloatArray(feat) { k -> flat[i * feat + k] / 10f + 2f }
                }
            }
        }
    }

    private fun runEmbedding(window: List<FloatArray>): FloatArray {
        val input = FloatArray(MEL_WINDOW * MEL_FEATURES)
        window.take(MEL_WINDOW).forEachIndexed { i, f -> f.copyInto(input, i * MEL_FEATURES) }
        OnnxTensor.createTensor(env, direct(input), longArrayOf(1, MEL_WINDOW.toLong(), MEL_FEATURES.toLong(), 1)).use { t ->
            embedModel.run(mapOf(embedModel.inputNames.first() to t)).use { r ->
                return flatten((r.get(0) as OnnxTensor).value)
            }
        }
    }

    private fun runWake(): Float {
        if (wakeModels.isEmpty()) return 0f
        val input = FloatArray(WAKE_FRAMES * FEATURE_DIM)
        features.toList().takeLast(WAKE_FRAMES).forEachIndexed { i, f -> f.copyInto(input, i * FEATURE_DIM) }
        var best = 0f
        OnnxTensor.createTensor(env, direct(input), longArrayOf(1, WAKE_FRAMES.toLong(), FEATURE_DIM.toLong())).use { t ->
            for (model in wakeModels) {
                model.run(mapOf(model.inputNames.first() to t)).use { r ->
                    val score = flatten((r.get(0) as OnnxTensor).value).firstOrNull() ?: 0f
                    if (score > best) best = score
                }
            }
        }
        return best
    }

    private fun seedFeatures(): List<FloatArray> {
        val random = Random(0)
        val samples = ShortArray(SAMPLE_RATE * 4) { random.nextInt(-1000, 1000).toShort() }
        val melFrames = runMel(FloatArray(samples.size) { samples[it].toFloat() })
        return (0 until melFrames.size step STEP).mapNotNull { i ->
            if (i + MEL_WINDOW <= melFrames.size) runEmbedding(melFrames.subList(i, i + MEL_WINDOW)) else null
        }
    }

    override fun close() {
        melModel.close()
        embedModel.close()
        wakeModels.forEach { it.close() }
        options.close()
    }

    /** Stateful smooth-envelope AGC so gain ramps smoothly across 80 ms frames without clicks. */
    internal class SmoothAgc {
        private var gain = 1.0f
        fun reset() { gain = 1.0f }

        fun process(samples: ShortArray, count: Int = samples.size): ShortArray {
            if (count <= 0) return ShortArray(0)
            var peak = 0
            for (i in 0 until count) {
                val absSample = abs(samples[i].toInt())
                if (absSample > peak) peak = absSample
            }
            val prevGain = gain
            if (peak >= NOISE_FLOOR_PEAK) {
                val desired = (TARGET_PEAK.toFloat() / peak).coerceIn(1.0f, MAX_FAR_FIELD_GAIN)
                val rate = if (desired < gain) 0.5f else 0.3f
                gain += (desired - gain) * rate
            } else {
                gain += (1.0f - gain) * 0.05f
            }
            if (prevGain == 1.0f && gain == 1.0f) return samples.copyOf(count)
            val delta = (gain - prevGain) / count
            return ShortArray(count) { i ->
                val g = prevGain + delta * i
                (samples[i] * g).toInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
            }
        }
    }

    companion object {
        const val SAMPLE_RATE = 16_000
        const val CHUNK = 1_280
        const val MEL_WINDOW = 76
        const val MEL_FEATURES = 32
        const val MEL_MAX = 970
        const val STEP = 8
        const val FEATURE_MAX = 120
        const val WAKE_FRAMES = 16
        const val FEATURE_DIM = 96
        const val RAW_MAX = SAMPLE_RATE * 10

        const val MEL_MODEL = "wakeword/melspectrogram.onnx"
        const val EMBED_MODEL = "wakeword/embedding_model.onnx"
        const val WAKE_MODEL = "wakeword/hey_jarvis_v0.1.onnx"
        const val WAKE_MODEL_KORA = "wakeword/hey_kora.onnx"
        // Use only the user's custom "Hey Kora" model to eliminate double false-positive surface.
        val WAKE_MODELS = listOf(WAKE_MODEL_KORA)

        private const val NOISE_FLOOR_PEAK = 120
        private const val TARGET_PEAK = 9_500
        private const val MAX_FAR_FIELD_GAIN = 5.2f

        internal fun flatten(value: Any?): FloatArray {
            val out = ArrayList<Float>()
            fun walk(v: Any?) {
                when (v) {
                    is FloatArray -> v.forEach { out.add(it) }
                    is Array<*> -> v.forEach(::walk)
                    is Float -> out.add(v)
                }
            }
            walk(value)
            return out.toFloatArray()
        }
    }
}

private fun readAsset(context: Context, path: String): ByteArray =
    context.assets.open(path).use { it.readBytes() }

private fun direct(values: FloatArray): FloatBuffer =
    ByteBuffer.allocateDirect(values.size * 4)
        .order(ByteOrder.nativeOrder())
        .asFloatBuffer()
        .apply { put(values); rewind() }
