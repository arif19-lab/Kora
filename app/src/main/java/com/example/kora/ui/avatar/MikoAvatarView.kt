package com.example.kora.ui.avatar

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader
import android.view.Choreographer
import android.view.MotionEvent
import android.view.View
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random

/**
 * Native hardware-accelerated port of ref_rustdesk's GeminiMeshAvatar (Miko 2D Mesh Avatar)
 * using Android Canvas.drawBitmapMesh().
 */
class MikoAvatarView(context: Context) : View(context), Choreographer.FrameCallback {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val rng = Random.Default
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val blushPaint = Paint(Paint.ANTI_ALIAS_FLAG)

    @Volatile
    private var bitmaps: Map<String, Bitmap> = emptyMap()
    private var baseTopPad = 0f
    private var baseBottomPad = 0f
    private var baseMesh = MikoAvatarMath.buildRectMesh(
        0f, 0f, MikoAvatarMath.IMG_SIZE, MikoAvatarMath.IMG_SIZE,
        MikoAvatarMath.BASE_GRID, MikoAvatarMath.BASE_GRID,
    )
    private var handMesh = MikoAvatarMath.buildHandMesh()
    private val spriteMeshes = mutableMapOf<String, SpriteMesh>()

    // Live inputs driven from Compose
    var isSpeaking: Boolean = false
    var audioLevel: Float = 0f
    var expr: String = "normal"

    // Keyframed motion player (reaction + idle choreographies from miko_motions.dart)
    private var activeMotion: MikoMotionDef? = null
    private var motionStart = 0f
    private var nextIdleAt = 3.8f
    private var tapIdx = 0
    private var downTimeMs = 0L
    private var downX = 0f
    private var downY = 0f
    private var lastIdleId = ""

    // Real-time affective mood state (ported from gemini_mesh_avatar.dart _updateAutoMood)
    private var wasSpeaking = false
    private var prevAudioLevel = 0f
    private var speechQuietSec = 0f
    private var lastMoodBurstAt = -10f
    private var autoExpr = "normal"
    private var autoExprUntil = -1f
    private var nextSpeechBeat = 0f

    fun playMotion(id: String) {
        val def = MikoMotions.find(id) ?: return
        activeMotion = def
        motionStart = t
        if (!def.idle) nextIdleAt = t + def.dur + 5.5f + rng.nextFloat() * 5.0f
    }

    // Animation state
    private var running = false
    private var lastFrameNs = 0L
    private var t = 0f
    private var pointerX = 0f
    private var pointerY = 0f
    private var pointerActive = false

    private val cur = mutableMapOf(
        "angleX" to 0f, "angleY" to 0f, "angleZ" to 0f,
        "bodyAngleX" to 0f, "bodyAngleZ" to 0f,
        "breath" to 0f, "eyeLOpen" to 1f, "eyeROpen" to 1f,
        "eyeSmile" to 0f, "eyeSmileL" to 0f,
        "gazeX" to 0f, "gazeY" to 0f,
        "browY" to 0f, "browAngle" to 0f,
        "mouthOpen" to 0f, "mouthForm" to 0f,
        "blush" to 0f, "armAngle" to 0f, "handAngle" to 0f, "fingerTap" to 0f,
    )
    private val vel = cur.keys.associateWith { 0f }.toMutableMap()

    // Blinking, gaze saccades, breathing, finger tap
    private var breathPhase = 0f
    private var blinkNext = 1.8f
    private var blinkStart = -10f
    private var blinkDouble = false
    private var gazeTargetX = 0f
    private var gazeTargetY = 0f
    private var nextGaze = 1.1f
    private var tapNext = 4.2f
    private var tapUntil = -1f

    // Secondary physics (buns + tassels)
    private var bunLX = 0f
    private var bunLXV = 0f
    private var bunRX = 0f
    private var bunRXV = 0f
    private var tasselAngleL = 0f
    private var tasselVelL = 0f
    private var tasselAngleR = 0f
    private var tasselVelR = 0f
    private var prevAx = 0f

    // Syllable lip-sync
    private var lipOpen = 0f
    private var lipForm = 0f
    private var nextSyllable = 0f
    private var vowelForm = 0f

    init {
        initSpriteMeshes()
        loadAssetsAsync()
    }

    private fun initSpriteMeshes() {
        spriteMeshes["eye0_ball"] = MikoAvatarMath.buildRectMesh(442f, 446f, 104f, 67f, 6, 4)
        spriteMeshes["eye0_low"] = MikoAvatarMath.buildRectMesh(423f, 490f, 90f, 30f, 6, 3)
        spriteMeshes["eye0_lash"] = MikoAvatarMath.buildRectMesh(422f, 434f, 120f, 60f, 6, 4)
        spriteMeshes["eye0_crease"] = MikoAvatarMath.buildRectMesh(445f, 421f, 99f, 40f, 6, 3)
        spriteMeshes["eye1_ball"] = MikoAvatarMath.buildRectMesh(661f, 379f, 112f, 77f, 6, 4)
        spriteMeshes["eye1_low"] = MikoAvatarMath.buildRectMesh(651f, 420f, 78f, 29f, 6, 3)
        spriteMeshes["eye1_lash"] = MikoAvatarMath.buildRectMesh(645f, 363f, 126f, 61f, 6, 4)
        spriteMeshes["eye1_crease"] = MikoAvatarMath.buildRectMesh(662f, 361f, 107f, 34f, 6, 3)

        listOf("eyes_closed", "eyes_half", "eyes_smile", "eyes_sad", "eyes_surprise").forEach { k ->
            spriteMeshes["${k}_0"] = MikoAvatarMath.buildRectMesh(417f, 417f, 147f, 107f, 8, 6)
            spriteMeshes["${k}_1"] = MikoAvatarMath.buildRectMesh(641f, 347f, 133f, 119f, 8, 6)
        }
        listOf("mouth_a", "mouth_a_half", "mouth_i", "mouth_o", "mouth_sad", "mouth_angry").forEach { k ->
            spriteMeshes[k] = MikoAvatarMath.buildRectMesh(575f, 538f, 123f, 73f, 8, 6, isMouth = true)
        }
        spriteMeshes["tassel_l"] = MikoAvatarMath.buildRectMesh(241f, 411f, 112f, 198f, 4, 10)
        spriteMeshes["tassel_r"] = MikoAvatarMath.buildRectMesh(851f, 274f, 101f, 202f, 4, 10)
    }

    private fun loadAssetsAsync() {
        val assets = context.assets
        scope.launch {
            val baseDir = "avatar/miko"
            val files = mapOf(
                "base" to "$baseDir/base.png",
                "hand" to "$baseDir/hand.png",
                "tassel_l" to "$baseDir/tassel_l.png",
                "tassel_r" to "$baseDir/tassel_r.png",
                "eye0_ball" to "$baseDir/eye0_ball.png",
                "eye0_low" to "$baseDir/eye0_low.png",
                "eye0_lash" to "$baseDir/eye0_lash.png",
                "eye0_crease" to "$baseDir/eye0_crease.png",
                "eye1_ball" to "$baseDir/eye1_ball.png",
                "eye1_low" to "$baseDir/eye1_low.png",
                "eye1_lash" to "$baseDir/eye1_lash.png",
                "eye1_crease" to "$baseDir/eye1_crease.png",
                "eyes_closed_0" to "$baseDir/sprites/eyes_closed_0.png",
                "eyes_closed_1" to "$baseDir/sprites/eyes_closed_1.png",
                "eyes_half_0" to "$baseDir/sprites/eyes_half_0.png",
                "eyes_half_1" to "$baseDir/sprites/eyes_half_1.png",
                "eyes_smile_0" to "$baseDir/sprites/eyes_smile_0.png",
                "eyes_smile_1" to "$baseDir/sprites/eyes_smile_1.png",
                "eyes_sad_0" to "$baseDir/sprites/eyes_sad_0.png",
                "eyes_sad_1" to "$baseDir/sprites/eyes_sad_1.png",
                "eyes_surprise_0" to "$baseDir/sprites/eyes_surprise_0.png",
                "eyes_surprise_1" to "$baseDir/sprites/eyes_surprise_1.png",
                "mouth_a" to "$baseDir/sprites/mouth_a.png",
                "mouth_a_half" to "$baseDir/sprites/mouth_a_half.png",
                "mouth_i" to "$baseDir/sprites/mouth_i.png",
                "mouth_o" to "$baseDir/sprites/mouth_o.png",
                "mouth_sad" to "$baseDir/sprites/mouth_sad.png",
                "mouth_angry" to "$baseDir/sprites/mouth_angry.png",
            )
            val loaded = mutableMapOf<String, Bitmap>()
            for ((key, path) in files) {
                runCatching {
                    assets.open(path).use { stream ->
                        BitmapFactory.decodeStream(stream)?.let { loaded[key] = it }
                    }
                }
            }
            val baseBmp = loaded["base"]
            val handBmp = loaded["hand"]
            val extraTotal = if (baseBmp != null && baseBmp.height > MikoAvatarMath.IMG_SIZE) {
                baseBmp.height - MikoAvatarMath.IMG_SIZE
            } else 0f
            val topPad = if (extraTotal >= 80f) 80f else extraTotal
            val bottomPad = if (extraTotal > 80f) extraTotal - 80f else 0f
            val handExtraH = if (handBmp != null && handBmp.height > 650f) handBmp.height - 650f else 0f

            withContext(Dispatchers.Main) {
                baseTopPad = topPad
                baseBottomPad = bottomPad
                baseMesh = MikoAvatarMath.buildRectMesh(
                    0f, -topPad, MikoAvatarMath.IMG_SIZE, MikoAvatarMath.IMG_SIZE + topPad + bottomPad,
                    MikoAvatarMath.BASE_GRID, MikoAvatarMath.BASE_GRID,
                )
                handMesh = MikoAvatarMath.buildHandMesh(handExtraH)
                bitmaps = loaded
                invalidate()
            }
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        running = true
        lastFrameNs = 0L
        Choreographer.getInstance().postFrameCallback(this)
    }

    override fun onDetachedFromWindow() {
        running = false
        Choreographer.getInstance().removeFrameCallback(this)
        scope.cancel()
        super.onDetachedFromWindow()
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downTimeMs = System.currentTimeMillis()
                downX = event.x
                downY = event.y
                if (width > 0 && height > 0) {
                    pointerX = ((event.x / width) * 2f - 1f).coerceIn(-1f, 1f)
                    pointerY = -((event.y / height) * 2f - 1f).coerceIn(-1f, 1f)
                    pointerActive = true
                }
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                if (width > 0 && height > 0) {
                    pointerX = ((event.x / width) * 2f - 1f).coerceIn(-1f, 1f)
                    pointerY = -((event.y / height) * 2f - 1f).coerceIn(-1f, 1f)
                    pointerActive = true
                }
            }
            MotionEvent.ACTION_UP -> {
                pointerActive = false
                val dur = System.currentTimeMillis() - downTimeMs
                val moved = hypot(event.x - downX, event.y - downY)
                if (dur < 320L && moved < 36f) {
                    val reaction = MikoMotions.tapReactionIds[tapIdx % MikoMotions.tapReactionIds.size]
                    tapIdx++
                    playMotion(reaction)
                }
            }
            MotionEvent.ACTION_CANCEL -> pointerActive = false
        }
        return false
    }

    override fun doFrame(frameTimeNanos: Long) {
        if (!running) return
        val dt = if (lastFrameNs == 0L) 0.016f else ((frameTimeNanos - lastFrameNs) / 1_000_000_000f).coerceIn(0.001f, 0.05f)
        lastFrameNs = frameTimeNanos
        step(dt)
        invalidate()
        Choreographer.getInstance().postFrameCallback(this)
    }

    private fun springTo(key: String, target: Float, dt: Float) {
        val (k, damp) = MikoAvatarMath.springParams[key] ?: (80f to 0.85f)
        val c = 2f * damp * sqrt(k)
        val x = cur[key] ?: 0f
        val v = vel[key] ?: 0f
        val acc = k * (target - x) - c * v
        val nv = v + acc * dt
        cur[key] = x + nv * dt
        vel[key] = nv
    }

    private fun updateAutoMood(dt: Float) {
        val onset = audioLevel - prevAudioLevel
        prevAudioLevel = audioLevel

        if (isSpeaking && !wasSpeaking) {
            // Instant lively reaction when speech begins
            autoExpr = if (rng.nextFloat() < 0.7f) "happyTalk" else "relaxedTalk"
            autoExprUntil = t + 2.4f
            nextSpeechBeat = t + 2.1f + rng.nextFloat() * 1.4f
            speechQuietSec = 0f
            playMotion(if (rng.nextFloat() < 0.5f) "nod" else "tilt")
        } else if (!isSpeaking && wasSpeaking) {
            // Warm lingering smile when finishing a sentence
            autoExpr = if (rng.nextFloat() < 0.75f) "smile" else "shy"
            autoExprUntil = t + 1.5f
            speechQuietSec = 0f
        }
        wasSpeaking = isSpeaking

        if (isSpeaking && expr != "sadTalk" && expr != "angryTalk") {
            if (audioLevel < 0.045f) {
                speechQuietSec += dt
                // Natural phrase pause -> warm smile or gentle shy tilt
                if (speechQuietSec > 0.18f && t - lastMoodBurstAt > 1.1f) {
                    lastMoodBurstAt = t
                    autoExpr = if (rng.nextFloat() < 0.65f) "smile" else "shy"
                    autoExprUntil = t + 1.25f
                    if (activeMotion == null) {
                        playMotion(if (rng.nextFloat() < 0.5f) "tilt" else "nod")
                    }
                }
            } else {
                speechQuietSec = 0f
                if (((onset > 0.08f && audioLevel > 0.24f) || audioLevel > 0.38f) && t - lastMoodBurstAt > 0.85f) {
                    lastMoodBurstAt = t
                    autoExpr = if (audioLevel > 0.36f && rng.nextFloat() < 0.38f) "surprisedTalk" else "happyTalk"
                    autoExprUntil = t + 1.6f
                } else if (t >= nextSpeechBeat) {
                    // Keep continuous speech expressive even with steady volume
                    nextSpeechBeat = t + 2.2f + rng.nextFloat() * 2.0f
                    val roll = rng.nextFloat()
                    autoExpr = when {
                        roll < 0.36f -> "happyTalk"
                        roll < 0.64f -> "relaxedTalk"
                        roll < 0.82f -> "smile"
                        else -> "shy"
                    }
                    autoExprUntil = t + 1.5f
                    if (activeMotion == null && rng.nextFloat() < 0.55f) {
                        playMotion(if (rng.nextFloat() < 0.55f) "nod" else "tilt")
                    }
                }
            }
        } else if (t > autoExprUntil) {
            autoExpr = expr
        }
    }

    private fun step(dt: Float) {
        t += dt
        updateAutoMood(dt)
        val effectiveExpr = if (expr == "sadTalk" || expr == "angryTalk" || expr == "surprise" || expr == "jito" || expr == "wink") {
            expr
        } else if (t <= autoExprUntil) {
            autoExpr
        } else {
            expr
        }
        val preset = MikoAvatarMath.expressions[effectiveExpr] ?: MikoAvatarMath.expressions["normal"]!!

        // Advance active keyframed motion (or schedule a natural idle choreography)
        val curMotion = activeMotion
        if (curMotion != null && t - motionStart >= curMotion.dur) {
            activeMotion = null
            nextIdleAt = t + 3.8f + rng.nextFloat() * 5.2f
        } else if (activeMotion == null && !isSpeaking && expr == "normal" && t >= nextIdleAt) {
            val pool = MikoMotions.idles.keys.filter { it != lastIdleId }
            val pick = pool[rng.nextInt(pool.size)]
            lastIdleId = pick
            playMotion(pick)
        }
        val m = activeMotion
        val mTime = if (m != null) t - motionStart else 0f
        fun mAdd(track: String): Float = m?.tracks?.get(track)?.takeIf { track in MikoMotions.additiveTracks }?.let { MikoMotions.sampleTrack(it, mTime) } ?: 0f
        fun mFace(track: String): Float? = m?.tracks?.get(track)?.takeIf { track in MikoMotions.faceTracks }?.let { MikoMotions.sampleTrack(it, mTime) }
        fun mAbs(track: String): Float? = m?.tracks?.get(track)?.let { MikoMotions.sampleTrack(it, mTime) }

        // Breathing
        breathPhase += dt / 3.8f
        val baseBreath = 0.5f + 0.5f * sin(breathPhase * 2f * PI.toFloat())
        cur["breath"] = mAbs("breath") ?: baseBreath

        // Gaze saccades (or touch follow) + motion additive gaze
        if (t >= nextGaze) {
            nextGaze = t + 1.4f + rng.nextFloat() * 2.4f
            gazeTargetX = (rng.nextFloat() - 0.5f) * 0.7f
            gazeTargetY = (rng.nextFloat() - 0.5f) * 0.4f
        }
        val gxT = (if (pointerActive) pointerX else gazeTargetX + preset.gx) + mAdd("gazeX")
        val gyT = (if (pointerActive) pointerY else gazeTargetY + preset.gy) + mAdd("gazeY")
        springTo("gazeX", gxT, dt)
        springTo("gazeY", gyT, dt)

        // Head turn, nod, tilt & body sway + motion additive channels
        val talkNod = if (isSpeaking) sin(t * 6.5f) * 3.8f * max(0.35f, audioLevel) else 0f
        val axT = (if (pointerActive) pointerX * 16f else sin(t * 0.55f) * 4.5f + gazeTargetX * 7f) + mAdd("angleX")
        val ayT = (if (pointerActive) pointerY * 12f else sin(t * 0.41f) * 2.8f) + talkNod + mAdd("angleY")
        val azT = sin(t * 0.37f) * 2.6f + (if (isSpeaking) sin(t * 2.7f) * 2.4f else 0f) + mAdd("angleZ")
        springTo("angleX", axT, dt)
        springTo("angleY", ayT, dt)
        springTo("angleZ", azT, dt)
        springTo("bodyAngleX", sin(t * 0.31f) * 1.4f + mAdd("bodyAngleX"), dt)
        springTo("bodyAngleZ", sin(t * 0.29f) * 1.8f + mAdd("bodyAngleZ"), dt)

        // Finger tap & subtle arm sway + motion tracks
        if (t >= tapNext) {
            tapNext = t + 3.8f + rng.nextFloat() * 4.0f
            tapUntil = t + 0.34f
        }
        val tapTarget = mAbs("fingerTap") ?: (if (t < tapUntil) sin(((tapUntil - t) / 0.34f) * PI.toFloat()) else 0f)
        cur["fingerTap"] = lerp(cur["fingerTap"] ?: 0f, tapTarget, 1f - kotlin.math.exp(-16f * dt))
        springTo("armAngle", sin(t * 0.45f) * 3.2f + mAdd("armAngle"), dt)
        springTo("handAngle", sin(t * 0.72f) * 2.5f + mAdd("handAngle"), dt)

        // Auto blink (with occasional double blink) + independent left/right eyes for wink
        if (t >= blinkNext) {
            blinkStart = t
            blinkDouble = rng.nextFloat() < 0.22f
            blinkNext = t + if (blinkDouble) 0.30f else 2.2f + rng.nextFloat() * 3.4f
        }
        val blinkElapsed = t - blinkStart
        val blinkFactor = when {
            blinkElapsed < 0f || blinkElapsed > 0.19f -> 1f
            blinkElapsed < 0.08f -> 1f - blinkElapsed / 0.08f
            else -> (blinkElapsed - 0.08f) / 0.11f
        }.coerceIn(0f, 1f)
        val eyeROpenTarget = (mFace("eyeOpen") ?: preset.eyeOpen) * blinkFactor
        val eyeLOpenTarget = (mFace("eyeOpenL") ?: mFace("eyeOpen") ?: preset.eyeOpenL ?: preset.eyeOpen) * blinkFactor
        cur["eyeROpen"] = eyeROpenTarget
        cur["eyeLOpen"] = eyeLOpenTarget
        val smileRTarget = mFace("eyeSmile") ?: preset.eyeSmile
        val smileLTarget = mFace("eyeSmileL") ?: mFace("eyeSmile") ?: preset.eyeSmileL ?: preset.eyeSmile
        cur["eyeSmile"] = lerp(cur["eyeSmile"] ?: 0f, smileRTarget, 1f - kotlin.math.exp(-9f * dt))
        cur["eyeSmileL"] = lerp(cur["eyeSmileL"] ?: 0f, smileLTarget, 1f - kotlin.math.exp(-9f * dt))
        cur["browY"] = lerp(cur["browY"] ?: 0f, mFace("browY") ?: preset.browY, 1f - kotlin.math.exp(-8f * dt))
        cur["browAngle"] = lerp(cur["browAngle"] ?: 0f, mFace("browAngle") ?: preset.browAngle, 1f - kotlin.math.exp(-8f * dt))
        cur["blush"] = lerp(cur["blush"] ?: 0f, mFace("blush") ?: preset.blush, 1f - kotlin.math.exp(-5f * dt))

        // Syllable-driven lip-sync (or motion mouth tracks when silent)
        if (isSpeaking && audioLevel > 0.06f) {
            if (t >= nextSyllable) {
                nextSyllable = t + 0.11f + rng.nextFloat() * 0.13f
                vowelForm = when (rng.nextInt(4)) {
                    0 -> 0.0f // a
                    1 -> -0.65f // i
                    2 -> 0.52f // o
                    else -> -0.25f // e
                }
            }
            val wave = (0.55f + 0.45f * sin(t * 17.5f)) * (0.65f + 0.7f * audioLevel)
            lipOpen = lerp(lipOpen, wave.coerceIn(0.18f, 0.95f), 1f - kotlin.math.exp(-18f * dt))
            lipForm = lerp(lipForm, vowelForm, 1f - kotlin.math.exp(-11f * dt))
        } else {
            lipOpen = lerp(lipOpen, mFace("mouthOpen") ?: preset.mouthOpen, 1f - kotlin.math.exp(-14f * dt))
            lipForm = lerp(lipForm, mFace("mouthForm") ?: preset.mouthForm, 1f - kotlin.math.exp(-9f * dt))
        }
        cur["mouthOpen"] = lipOpen
        cur["mouthForm"] = lipForm

        // Secondary bun & tassel pendulum physics
        val axNow = (cur["angleX"] ?: 0f) / 30f
        val dAx = (axNow - prevAx) / max(0.008f, dt)
        prevAx = axNow
        val drive = (-dAx * 0.35f).coerceIn(-1.6f, 1.6f)

        val bAccL = -42f * bunLX - 6.5f * bunLXV + drive * 18f
        bunLXV += bAccL * dt
        bunLX += bunLXV * dt
        val bAccR = -38f * bunRX - 6.2f * bunRXV + drive * 18f
        bunRXV += bAccR * dt
        bunRX += bunRXV * dt

        val tAccL = -24f * tasselAngleL - 3.6f * tasselVelL + drive * 1.1f + sin(t * 1.1f) * 0.08f
        tasselVelL += tAccL * dt
        tasselAngleL = (tasselAngleL + tasselVelL * dt).coerceIn(-0.42f, 0.42f)
        val tAccR = -22f * tasselAngleR - 3.4f * tasselVelR + drive * 1.1f + sin(t * 1.05f + 0.5f) * 0.08f
        tasselVelR += tAccR * dt
        tasselAngleR = (tasselAngleR + tasselVelR * dt).coerceIn(-0.42f, 0.42f)
    }

    private fun deformPoint(w: VertexWeights, overrideX: Float = w.x, overrideY: Float = w.y): Pair<Float, Float> {
        val ax = (cur["angleX"] ?: 0f) / 30f
        val ay = (cur["angleY"] ?: 0f) / 30f
        val az = (cur["angleZ"] ?: 0f) / 30f
        val bx = (cur["bodyAngleX"] ?: 0f) / 10f
        val bz = (cur["bodyAngleZ"] ?: 0f) / 10f
        val breath = cur["breath"] ?: 0f
        val mouthOpen = cur["mouthOpen"] ?: 0f
        val browY = cur["browY"] ?: 0f
        val browAngle = cur["browAngle"] ?: 0f

        var px = overrideX + bunLX * w.bunL + bunRX * w.bunR
        var py = overrideY - browY * 7f * w.brow
        if (w.brow > 0.01f) {
            py += (px - 700f) * sin(browAngle * 0.12f * w.brow)
        }
        py += mouthOpen * 3.5f * w.jaw

        px += ax * (8f * w.nose + 5f * w.mouth) +
            (w.x - 493f) * 0.12f * ax * w.eyeA -
            (w.x - 713f) * 0.12f * ax * w.eyeB -
            ax * 9f * w.earR +
            ax * 4f * w.earL -
            ax * 10f * (w.bunL + w.bunR)
        py -= ay * (6f * w.nose + 3f * w.mouth)
        py += (w.y - 478f) * -0.06f * abs(ay) * w.eyeA +
            (w.y - 415f) * -0.06f * abs(ay) * w.eyeB

        px += ax * 50f * w.turnD * w.turn
        py -= ay * 40f * w.turnD * w.turn

        if (w.head > 0f) {
            val a = -az * 0.1570796f * w.head
            val c = cos(a)
            val s = sin(a)
            val dx = px - MikoAvatarMath.HEAD_PIVOT_X
            val dy = py - MikoAvatarMath.HEAD_PIVOT_Y
            px = MikoAvatarMath.HEAD_PIVOT_X + dx * c - dy * s
            py = MikoAvatarMath.HEAD_PIVOT_Y + dx * s + dy * c
        }

        py -= breath * (5f * w.breath + 4f * w.shoulder)
        px += (px - 660f) * 0.012f * breath * w.chest
        px += bx * (7f + 9f * w.chest)

        val ba = -bz * 0.0523598f * w.rollFade
        val bc = cos(ba)
        val bs = sin(ba)
        val bdx = px - MikoAvatarMath.BODY_PIVOT_X
        val bdy = py - MikoAvatarMath.BODY_PIVOT_Y
        px = MikoAvatarMath.BODY_PIVOT_X + bdx * bc - bdy * bs
        py = MikoAvatarMath.BODY_PIVOT_Y + bdx * bs + bdy * bc

        return px to py
    }

    private fun drawMesh(
        canvas: Canvas,
        key: String,
        mesh: SpriteMesh,
        offsetX: Float = 0f,
        offsetY: Float = 0f,
        mouthSquash: Float = 1f,
        mouthWidth: Float = 1f,
    ) {
        val bmp = bitmaps[key] ?: return
        val wArr = mesh.weights
        val pos = mesh.positions
        val inner = mesh.mouthInner
        for (i in wArr.indices) {
            val w = wArr[i]
            var x = w.x + offsetX
            var y = w.y + offsetY
            val iw = inner[i]
            if (iw > 0f) {
                val line = 567.5f + (x - 635.5f) * MikoAvatarMath.MOUTH_SLOPE
                y = line + (y - line) * (1f + (mouthSquash - 1f) * iw)
                x = 636f + (x - 636f) * (1f + (mouthWidth - 1f) * iw)
            }
            val (dx, dy) = deformPoint(w, x, y)
            pos[i * 2] = dx
            pos[i * 2 + 1] = dy
        }
        canvas.drawBitmapMesh(bmp, mesh.cols, mesh.rows, pos, 0, null, 0, paint)
    }

    private fun drawTassel(canvas: Canvas, key: String, pivX: Float, pivY: Float, angle: Float) {
        val bmp = bitmaps[key] ?: return
        val mesh = spriteMeshes[key] ?: return
        val (ax, ay) = deformPoint(MikoAvatarMath.computeWeight(pivX, pivY))
        val c = cos(angle)
        val s = sin(angle)
        val pos = mesh.positions
        for (i in mesh.weights.indices) {
            val w = mesh.weights[i]
            val vx = w.x - pivX
            val vy = w.y - pivY
            pos[i * 2] = ax + vx * c - vy * s
            pos[i * 2 + 1] = ay + vx * s + vy * c
        }
        canvas.drawBitmapMesh(bmp, mesh.cols, mesh.rows, pos, 0, null, 0, paint)
    }

    private fun drawArticulatedHand(canvas: Canvas) {
        val bmp = bitmaps["hand"] ?: return
        val contactX = 487f
        val contactY = 678f
        val wristX = 450f
        val wristY = 815f
        val elbowX = 335f
        val elbowY = 1230f

        val (cX, cY) = deformPoint(MikoAvatarMath.computeWeight(contactX, contactY))
        val bodyAngleX = (cur["bodyAngleX"] ?: 0f) / 10f
        val bodyAngleZ = (cur["bodyAngleZ"] ?: 0f) / 10f
        val ba = -bodyAngleZ * 0.0523598f * 0.25f
        val ca = cos(ba)
        val sa = sin(ba)
        fun tr(px: Float, py: Float): Pair<Float, Float> {
            val dx = px + bodyAngleX * 4f - elbowX
            val dy = py - elbowY
            return (elbowX + dx * ca - dy * sa) to (elbowY + dx * sa + dy * ca)
        }
        fun rot(px: Float, py: Float, ox: Float, oy: Float, cosV: Float, sinV: Float): Pair<Float, Float> {
            val dx = px - ox
            val dy = py - oy
            return (ox + dx * cosV - dy * sinV) to (oy + dx * sinV + dy * cosV)
        }

        val (wX, wY) = tr(wristX, wristY)
        val (c1X, c1Y) = tr(contactX, contactY)
        val b = atan2(cY - wY, cX - wX) - atan2(c1Y - wY, c1X - wX)
        val k = (hypot(cX - wX, cY - wY) / max(1e-4f, hypot(c1X - wX, c1Y - wY))).coerceIn(0.97f, 1.03f)

        val fingerTap = cur["fingerTap"] ?: 0f
        val handAngle = cur["handAngle"] ?: 0f
        val armAngle = cur["armAngle"] ?: 0f
        val pos = handMesh.positions
        for (i in handMesh.weights.indices) {
            val hw = handMesh.weights[i]
            var px = hw.x
            var py = hw.y
            val fa = fingerTap * 0.07f * hw.finger
            val r1 = rot(px, py, 487f, 705f, cos(fa), sin(fa))
            px = r1.first; py = r1.second
            val ha = -handAngle / 10f * 0.045f * hw.wrist
            val r2 = rot(px, py, wristX, wristY, cos(ha), sin(ha))
            px = r2.first; py = r2.second
            val aa = -armAngle / 10f * 0.015f * hw.arm
            val r3 = rot(px, py, elbowX, elbowY, cos(aa), sin(aa))
            px = r3.first; py = r3.second
            val r4 = tr(px, py)
            px = r4.first; py = r4.second
            val bw = b * hw.hand
            val kw = 1f + (k - 1f) * hw.hand
            val r5 = rot(px, py, wX, wY, cos(bw) * kw, sin(bw) * kw)
            px = r5.first
            py = r5.second + (hw.y - r5.second) * hw.pinBottom
            pos[i * 2] = px
            pos[i * 2 + 1] = py
        }
        canvas.drawBitmapMesh(bmp, handMesh.cols, handMesh.rows, pos, 0, null, 0, paint)
    }

    private fun drawBlush(canvas: Canvas) {
        val blush = (cur["blush"] ?: 0f).coerceIn(0f, 1f)
        if (blush <= 0.01f) return
        val cheeks = arrayOf(488f to 532f, 748f to 468f)
        for ((cx, cy) in cheeks) {
            val (dx, dy) = deformPoint(MikoAvatarMath.computeWeight(cx, cy))
            blushPaint.shader = RadialGradient(
                dx, dy, 48f,
                Color.argb((0.36f * blush * 255f).toInt(), 255, 110, 125),
                Color.argb(0, 255, 110, 125),
                Shader.TileMode.CLAMP,
            )
            canvas.drawCircle(dx, dy, 48f, blushPaint)
        }
    }

    private fun pickEyeSprite(open: Float, smile: Float): String? {
        if (expr == "sadTalk" && open >= 0.3f) return "eyes_sad"
        if (expr == "surprise" && open >= 0.3f) return "eyes_surprise"
        if (expr == "angryTalk" && open >= 0.3f) return "eyes_half"
        if ((expr == "smile" || (expr == "happyTalk" && smile >= 0.42f)) && open in 0.3f..0.84f) return "eyes_smile"
        if (open < 0.3f) return if (smile >= 0.45f) "eyes_smile" else "eyes_closed"
        if (open < 0.76f) return if (smile >= 0.45f) "eyes_smile" else "eyes_half"
        return null
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (bitmaps.isEmpty()) return

        val totalH = MikoAvatarMath.IMG_SIZE + baseTopPad + baseBottomPad
        val scale = min(width / MikoAvatarMath.IMG_SIZE, height / totalH)
        val xPad = (width - MikoAvatarMath.IMG_SIZE * scale) * 0.5f
        val yPad = (height - totalH * scale) * 0.5f + baseTopPad * scale
        canvas.save()
        canvas.translate(xPad, yPad)
        canvas.scale(scale, scale)

        // 1. Base body + face + hair
        drawMesh(canvas, "base", baseMesh)

        // 2. Soft cheek blush
        drawBlush(canvas)

        // 3. Hair tassels
        drawTassel(canvas, "tassel_l", 292f, 419f, tasselAngleL)
        drawTassel(canvas, "tassel_r", 868f, 282f, tasselAngleR)

        // 4. Eyes
        val eyeROpen = cur["eyeROpen"] ?: 1f
        val eyeLOpen = cur["eyeLOpen"] ?: 1f
        val eyeSmile = cur["eyeSmile"] ?: 0f
        val eyeSmileL = cur["eyeSmileL"] ?: eyeSmile
        val gx = (cur["gazeX"] ?: 0f) * 7f
        val gy = -(cur["gazeY"] ?: 0f) * 4.2f

        val s0 = pickEyeSprite(eyeROpen, eyeSmile)
        if (s0 != null) {
            spriteMeshes["${s0}_0"]?.let { drawMesh(canvas, "${s0}_0", it) }
        } else {
            spriteMeshes["eye0_ball"]?.let { drawMesh(canvas, "eye0_ball", it, offsetX = gx, offsetY = gy) }
            spriteMeshes["eye0_low"]?.let { drawMesh(canvas, "eye0_low", it) }
            spriteMeshes["eye0_crease"]?.let { drawMesh(canvas, "eye0_crease", it) }
            spriteMeshes["eye0_lash"]?.let { drawMesh(canvas, "eye0_lash", it) }
        }

        val s1 = pickEyeSprite(eyeLOpen, eyeSmileL)
        if (s1 != null) {
            spriteMeshes["${s1}_1"]?.let { drawMesh(canvas, "${s1}_1", it) }
        } else {
            spriteMeshes["eye1_ball"]?.let { drawMesh(canvas, "eye1_ball", it, offsetX = gx * 0.85f, offsetY = gy) }
            spriteMeshes["eye1_low"]?.let { drawMesh(canvas, "eye1_low", it) }
            spriteMeshes["eye1_crease"]?.let { drawMesh(canvas, "eye1_crease", it) }
            spriteMeshes["eye1_lash"]?.let { drawMesh(canvas, "eye1_lash", it) }
        }

        // 5. Lip-synced Mouth
        val mOpen = cur["mouthOpen"] ?: 0f
        val mForm = cur["mouthForm"] ?: 0f
        var mKey: String? = null
        var mSquash = 1f
        var mWidth = 1f
        if (mOpen >= 0.09f) {
            when {
                mForm < -0.55f -> { mKey = "mouth_i"; mSquash = (mOpen / 0.55f).coerceIn(0.35f, 1.25f) }
                mForm < -0.20f -> { mKey = "mouth_a_half"; mSquash = (mOpen / 0.65f).coerceIn(0.35f, 1.25f); mWidth = 1.06f }
                mForm < 0.35f -> {
                    if (mOpen >= 0.60f) { mKey = "mouth_a"; mSquash = (mOpen / 0.90f).coerceIn(0.45f, 1.15f) }
                    else { mKey = "mouth_a_half"; mSquash = (mOpen / 0.55f).coerceIn(0.35f, 1.25f) }
                }
                mForm < 0.75f -> { mKey = "mouth_o"; mSquash = (mOpen / 0.75f).coerceIn(0.4f, 1.2f) }
                else -> { mKey = "mouth_o"; mSquash = (mOpen / 0.75f).coerceIn(0.4f, 1.2f); mWidth = 0.78f }
            }
        } else if (expr == "angryTalk") {
            mKey = "mouth_angry"
        } else if (expr == "sadTalk") {
            mKey = "mouth_sad"
        }
        if (mKey != null) {
            spriteMeshes[mKey]?.let { drawMesh(canvas, mKey, it, mouthSquash = mSquash, mouthWidth = mWidth) }
        }

        // 6. Articulated Hand
        drawArticulatedHand(canvas)

        canvas.restore()
    }

    private fun lerp(a: Float, b: Float, f: Float): Float = a + (b - a) * f
}
