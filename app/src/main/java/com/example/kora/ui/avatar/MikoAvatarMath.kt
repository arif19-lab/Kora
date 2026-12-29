package com.example.kora.ui.avatar

import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.sin

internal data class VertexWeights(
    val x: Float,
    val y: Float,
    val head: Float,
    val turn: Float,
    val nose: Float,
    val mouth: Float,
    val eyeA: Float,
    val eyeB: Float,
    val earL: Float,
    val earR: Float,
    val bunL: Float,
    val bunR: Float,
    val brow: Float,
    val jaw: Float,
    val chest: Float,
    val breath: Float,
    val shoulder: Float,
    val rollFade: Float,
    val turnD: Float,
)

internal data class HandWeights(
    val x: Float,
    val y: Float,
    val arm: Float,
    val wrist: Float,
    val hand: Float,
    val finger: Float,
    val pinBottom: Float,
)

internal class SpriteMesh(
    val cols: Int,
    val rows: Int,
    val positions: FloatArray,
    val weights: Array<VertexWeights>,
    val mouthInner: FloatArray,
)

internal class HandMesh(
    val cols: Int,
    val rows: Int,
    val positions: FloatArray,
    val weights: Array<HandWeights>,
)

internal data class MikoExpression(
    val eyeOpen: Float = 1f,
    val eyeOpenL: Float? = null,
    val eyeSmile: Float = 0f,
    val eyeSmileL: Float? = null,
    val mouthOpen: Float = 0f,
    val mouthForm: Float = 0f,
    val blush: Float = 0f,
    val browY: Float = 0f,
    val browAngle: Float = 0f,
    val gx: Float = 0f,
    val gy: Float = 0f,
)

internal object MikoAvatarMath {
    const val IMG_SIZE = 1254f
    const val BASE_GRID = 28
    const val HEAD_PIVOT_X = 640f
    const val HEAD_PIVOT_Y = 700f
    const val BODY_PIVOT_X = 640f
    const val BODY_PIVOT_Y = 1650f
    const val MOUTH_SLOPE = -0.31502f

    val expressions: Map<String, MikoExpression> = mapOf(
        "normal" to MikoExpression(),
        "smile" to MikoExpression(eyeOpen = 0f, eyeSmile = 1f, blush = 0.35f, browY = 0.2f),
        "shy" to MikoExpression(eyeOpen = 0.78f, eyeSmile = 0.5f, blush = 1.0f, browAngle = -0.5f, browY = -0.1f, gx = 0.7f, gy = 0.35f),
        "jito" to MikoExpression(eyeOpen = 0.5f, browY = -0.5f, browAngle = 0.6f),
        "surprise" to MikoExpression(eyeOpen = 1.22f, browY = 1.0f, mouthOpen = 0.6f, mouthForm = 0.6f),
        "wink" to MikoExpression(eyeOpenL = 0f, eyeSmileL = 1f, blush = 0.3f),
        "happyTalk" to MikoExpression(eyeOpen = 0.76f, eyeSmile = 0.55f, blush = 0.42f, browY = 0.25f, mouthForm = -0.5f),
        "sadTalk" to MikoExpression(eyeOpen = 0.78f, browAngle = -0.8f, browY = -0.2f, mouthForm = 0.3f, gy = -0.35f),
        "angryTalk" to MikoExpression(eyeOpen = 0.72f, browAngle = 0.85f, browY = -0.55f, mouthForm = 0.2f),
        "surprisedTalk" to MikoExpression(eyeOpen = 1.18f, browY = 0.9f, mouthForm = 0.9f),
        "relaxedTalk" to MikoExpression(eyeOpen = 0.84f, eyeSmile = 0.35f, blush = 0.18f, browY = 0.1f),
    )

    val springParams: Map<String, Pair<Float, Float>> = mapOf(
        "gazeX" to (260f to 0.9f),
        "gazeY" to (260f to 0.9f),
        "angleX" to (55f to 0.72f),
        "angleY" to (55f to 0.72f),
        "angleZ" to (45f to 0.75f),
        "bodyAngleX" to (14f to 0.9f),
        "bodyAngleZ" to (12f to 0.9f),
        "armAngle" to (20f to 0.85f),
        "handAngle" to (30f to 0.8f),
    )

    fun sstep(a: Float, b: Float, x: Float): Float {
        val t = ((x - a) / (b - a)).coerceIn(0f, 1f)
        return t * t * (3f - 2f * t)
    }

    fun gauss(x: Float, y: Float, cx: Float, cy: Float, rx: Float, ry: Float): Float {
        val dx = (x - cx) / rx
        val dy = (y - cy) / ry
        return exp(-(dx * dx + dy * dy))
    }

    fun computeWeight(x: Float, y: Float): VertexWeights {
        val head = 1f - sstep(630f, 800f, y)
        val turn = 1f - sstep(640f, 900f, y)
        val nx = (x - 615f) / 430f
        val ny = (y - 400f) / 470f
        val t = 1f - nx * nx - ny * ny
        val turnD = if (t > 0f) sstep(0f, 0.84f, t) else 0f

        return VertexWeights(
            x = x,
            y = y,
            head = head,
            turn = turn,
            nose = gauss(x, y, 615f, 515f, 45f, 45f),
            mouth = gauss(x, y, 635f, 568f, 60f, 30f),
            eyeA = gauss(x, y, 493f, 478f, 80f, 55f),
            eyeB = gauss(x, y, 713f, 415f, 75f, 55f),
            earR = gauss(x, y, 828f, 400f, 35f, 60f),
            earL = gauss(x, y, 418f, 520f, 30f, 55f),
            bunL = gauss(x, y, 262f, 250f, 105f, 115f),
            bunR = gauss(x, y, 820f, 110f, 115f, 105f),
            brow = gauss(x, y, 700f, 326f, 78f, 20f) * (1f - sstep(346f, 358f, y)),
            jaw = gauss(x, y, 632f, 625f, 100f, 55f) * sstep(572f, 598f, y),
            chest = gauss(x, y, 660f, 960f, 260f, 200f),
            breath = 1f - sstep(1040f, 1254f, y),
            shoulder = gauss(x, y, 230f, 800f, 160f, 120f) + gauss(x, y, 1040f, 870f, 160f, 120f),
            rollFade = 1f - sstep(950f, 1254f, y),
            turnD = turnD,
        )
    }

    private fun mouthInner(x: Float, y: Float): Float {
        val cx = 636f
        val cy = 574f
        val rx = 62f
        val ry = 34f
        val ang = -0.244346f
        val c = cos(-ang)
        val s = sin(-ang)
        val dx = x - cx
        val dy = y - cy
        val u = (dx * c - dy * s) / rx
        val v = (dx * s + dy * c) / ry
        return 1f - sstep(0.55f, 0.95f, hypot(u, v))
    }

    fun buildRectMesh(
        rx: Float,
        ry: Float,
        rw: Float,
        rh: Float,
        cols: Int,
        rows: Int,
        isMouth: Boolean = false,
    ): SpriteMesh {
        val vCount = (cols + 1) * (rows + 1)
        val pos = FloatArray(vCount * 2)
        val weights = ArrayList<VertexWeights>(vCount)
        val inner = FloatArray(vCount)
        var vi = 0
        for (r in 0..rows) {
            val vf = r.toFloat() / rows
            val y = ry + vf * rh
            for (c in 0..cols) {
                val uf = c.toFloat() / cols
                val x = rx + uf * rw
                pos[vi * 2] = x
                pos[vi * 2 + 1] = y
                weights.add(computeWeight(x, y))
                inner[vi] = if (isMouth) mouthInner(x, y) else 0f
                vi++
            }
        }
        return SpriteMesh(cols, rows, pos, weights.toTypedArray(), inner)
    }

    fun buildHandMesh(extraH: Float = 0f): HandMesh {
        val rx = 237f
        val ry = 604f
        val rw = 347f
        val rh = 650f + extraH
        val cols = 10
        val rows = 20
        val vCount = (cols + 1) * (rows + 1)
        val pos = FloatArray(vCount * 2)
        val weights = ArrayList<HandWeights>(vCount)
        var vi = 0
        for (r in 0..rows) {
            val vf = r.toFloat() / rows
            val y = ry + vf * rh
            for (c in 0..cols) {
                val uf = c.toFloat() / cols
                val x = rx + uf * rw
                pos[vi * 2] = x
                pos[vi * 2 + 1] = y
                weights.add(
                    HandWeights(
                        x = x,
                        y = y,
                        arm = 1f - sstep(1180f + extraH, 1300f + extraH, y),
                        wrist = 1f - sstep(790f, 900f, y),
                        hand = 1f - sstep(800f, 900f, y),
                        finger = sstep(482f, 540f, x) * (1f - sstep(678f, 722f, y)),
                        pinBottom = sstep(1180f + extraH, 1254f + extraH, y),
                    ),
                )
                vi++
            }
        }
        return HandMesh(cols, rows, pos, weights.toTypedArray())
    }
}
