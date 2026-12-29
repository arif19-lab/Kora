package com.example.kora.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.lerp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

enum class VoiceCallShape { Web, Globe, Wave, Orbits }

/** Exact Mika 3D Fibonacci dot sphere with Web / Globe / Wave / Orbits morphing shapes. */
@Composable
fun VoiceCallBall(
    shape: VoiceCallShape,
    level: Float,
    modifier: Modifier = Modifier,
    dotCount: Int = 340,
    dotRadius: Float = 0.023f,
    near: Color = Color(0xFF8EFAFF),
    far: Color = Color(0xFF123A72),
) {
    val ball = remember(dotCount) { DotBall(dotCount) }
    var timeNanos by remember { mutableLongStateOf(0L) }
    val lifecycleOwner = LocalLifecycleOwner.current
    LaunchedEffect(lifecycleOwner) {
        lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                withFrameNanos { timeNanos = it }
            }
        }
    }
    Canvas(modifier) {
        ball.draw(this, shape, level, timeNanos / 1e9f, dotRadius, near, far)
    }
}

private class Dot(
    val x: Float,
    val y: Float,
    val z: Float,
    val theta: Float,
    val orbit: Int,
    val orbitAngle: Float,
)

private class DotBall(count: Int) {
    private val dots: Array<Dot>
    private val webPairs: IntArray
    private val sx = FloatArray(count)
    private val sy = FloatArray(count)
    private val sr = FloatArray(count)
    private val sd = FloatArray(count)
    private val sz = FloatArray(count)
    private val order = IntArray(count) { it }
    private val weights = FloatArray(VoiceCallShape.entries.size)
    private var lastT = -1f
    private var smoothLevel = 0f

    private val orbitTiltX = floatArrayOf(0.5f, -0.9f, 1.9f)
    private val orbitTiltY = floatArrayOf(0f, 0.7f, -0.5f)
    private val orbitSpeed = floatArrayOf(0.9f, -0.7f, 1.15f)

    init {
        val golden = PI.toFloat() * (3f - sqrt(5f))
        dots = Array(count) { i ->
            val y = 1f - 2f * (i + 0.5f) / count
            val r = sqrt(1f - y * y)
            val theta = golden * i
            Dot(
                x = r * cos(theta),
                y = y,
                z = r * sin(theta),
                theta = theta,
                orbit = i % 3,
                orbitAngle = (i / 3) * (2f * PI.toFloat()) / (count / 3).coerceAtLeast(1),
            )
        }
        val pairs = ArrayList<Int>(count * 3)
        for (i in dots.indices) for (j in i + 1 until dots.size) {
            val dx = dots[i].x - dots[j].x
            val dy = dots[i].y - dots[j].y
            val dz = dots[i].z - dots[j].z
            if (dx * dx + dy * dy + dz * dz < 0.09f) {
                pairs.add(i)
                pairs.add(j)
            }
        }
        webPairs = pairs.toIntArray()
    }

    fun draw(
        scope: DrawScope,
        shape: VoiceCallShape,
        level: Float,
        t: Float,
        dotRadius: Float,
        near: Color,
        far: Color,
    ) {
        val radius = scope.size.minDimension / 2f
        val cx = scope.size.width / 2f
        val cy = scope.size.height / 2f
        val dt = if (lastT < 0f) 0f else (t - lastT).coerceIn(0f, 0.05f)
        for (k in weights.indices) {
            val target = if (k == shape.ordinal) 1f else 0f
            weights[k] = if (lastT < 0f) target else weights[k] + (target - weights[k]) * (dt * 8f).coerceAtMost(1f)
        }
        lastT = t
        smoothLevel += (level - smoothLevel) * (dt * 18f).coerceAtMost(1f)

        val angleY = t * 0.45f
        val cosY = cos(angleY)
        val sinY = sin(angleY)
        val cosT = cos(0.32f)
        val sinT = sin(0.32f)
        val w = weights
        val breath = 1f + 0.02f * w[1] * sin(t * 0.7f)
        val n = dots.size

        for (i in 0 until n) {
            val d = dots[i]
            val wave = 1f + 0.26f * smoothLevel * (0.35f + 0.65f * sin(3f * d.theta + t * 3.5f) * sin(2.5f * d.y + t * 2f))
            val oa = d.orbitAngle + t * orbitSpeed[d.orbit]
            var ox = cos(oa)
            var oy = 0f
            var oz = sin(oa)
            val ty = oy * cos(orbitTiltX[d.orbit]) - oz * sin(orbitTiltX[d.orbit])
            var tz = oy * sin(orbitTiltX[d.orbit]) + oz * cos(orbitTiltX[d.orbit])
            oy = ty
            oz = tz
            val tx = ox * cos(orbitTiltY[d.orbit]) + oz * sin(orbitTiltY[d.orbit])
            tz = -ox * sin(orbitTiltY[d.orbit]) + oz * cos(orbitTiltY[d.orbit])
            ox = tx
            oz = tz

            val bx = (w[0] + w[1]) * d.x + w[2] * d.x * wave + w[3] * ox
            val by = (w[0] + w[1]) * d.y + w[2] * d.y * wave + w[3] * oy
            val bz = (w[0] + w[1]) * d.z + w[2] * d.z * wave + w[3] * oz

            val rx = bx * cosY + bz * sinY
            val rz1 = -bx * sinY + bz * cosY
            val ry = by * cosT - rz1 * sinT
            val rz = by * sinT + rz1 * cosT
            val persp = 3.4f / (3.4f - rz)
            sx[i] = cx + rx * radius * persp * 0.82f * breath
            sy[i] = cy + ry * radius * persp * 0.82f * breath
            sr[i] = radius * dotRadius * persp
            sd[i] = ((rz + 1.3f) / 2.6f).coerceIn(0f, 1f)
            sz[i] = rz
        }

        for (i in 1 until n) {
            val v = order[i]
            val vz = sz[v]
            var j = i - 1
            while (j >= 0 && sz[order[j]] > vz) {
                order[j + 1] = order[j]
                j--
            }
            order[j + 1] = v
        }

        val webW = w[0]
        if (webW > 0.01f) {
            for (p in 0 until webPairs.size / 2) {
                val a = webPairs[2 * p]
                val b = webPairs[2 * p + 1]
                val depth = (sd[a] + sd[b]) / 2f
                scope.drawLine(
                    lerp(far, near, depth),
                    Offset(sx[a], sy[a]),
                    Offset(sx[b], sy[b]),
                    strokeWidth = radius * 0.006f,
                    alpha = webW * (0.05f + 0.3f * depth),
                )
            }
        }
        for (k in 0 until n) {
            val i = order[k]
            val depth = sd[i]
            var alpha = 0.38f + 0.62f * depth
            if (webW > 0.01f) alpha *= 1f - webW * (0.3f + 0.3f * sin(t * 2.4f - dots[i].y * 5f))
            scope.drawCircle(lerp(far, near, depth), sr[i], Offset(sx[i], sy[i]), alpha = alpha)
        }
    }
}
