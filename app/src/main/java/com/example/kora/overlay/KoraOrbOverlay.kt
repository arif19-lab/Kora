package com.example.kora.overlay

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.RuntimeShader
import android.graphics.Shader
import android.graphics.SweepGradient
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.view.animation.LinearInterpolator
import androidx.annotation.RequiresApi
import com.example.kora.live.CallState
import com.example.kora.live.VoiceCallSession
import com.example.kora.ui.VoiceCallActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import kotlin.math.cos
import kotlin.math.sin

/**
 * iOS 26/27 Liquid Glass-inspired floating obsidian-chrome Siri orb anchored at bottom-center.
 * - Android 13+ (API 33+): Real per-pixel GPU AGSL RuntimeShader (surface normals, Fresnel edge,
 *   studio softbox reflection, domain-warped liquid mercury folds, live audio-reactive morphing).
 * - Android <= 12: Smooth Canvas obsidian-chrome fallback.
 * - Zero outside shadow/halo/color glow; compact 160dp window never blocks Gmail/system touches.
 * - Tap: open full-screen VoiceCallActivity ("call mode"). Long press: end call.
 */
object KoraOrbOverlay {
    private val mainHandler = Handler(Looper.getMainLooper())
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var wm: WindowManager? = null
    private var orbView: OrbView? = null
    private var orbParams: WindowManager.LayoutParams? = null
    private var observerJob: Job? = null
    private var isHiding = false
    private val restoreTouchRunnable = Runnable { setPassThroughInternal(false) }

    fun isShowing(): Boolean = orbView != null && !isHiding

    fun show(context: Context) {
        val app = context.applicationContext
        val hasA11y = com.example.kora.accessibility.KoraAccessibilityService.instance != null
        if (!hasA11y && !Settings.canDrawOverlays(app)) return
        mainHandler.post {
            if (orbView != null && !isHiding) return@post
            if (isHiding) {
                isHiding = false
                removeOrbNow()
            }
            val a11y = com.example.kora.accessibility.KoraAccessibilityService.instance
            val useA11yOverlay = a11y != null
            val manager = (a11y ?: app).getSystemService(WindowManager::class.java) ?: return@post
            val dp = app.resources.displayMetrics.density
            val sizePx = (188f * dp).toInt()
            val view = OrbView(
                context = app,
                onTap = { openCallMode(app) },
                onLongPress = {
                    VoiceCallSession.stop(app)
                    hide()
                },
            )
            @Suppress("DEPRECATION")
            val params = WindowManager.LayoutParams(
                sizePx,
                sizePx,
                if (useA11yOverlay) {
                    WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY
                } else {
                    WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                },
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                    WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
                    WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED,
                PixelFormat.TRANSLUCENT,
            ).apply {
                gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
                y = (0f * dp).toInt()
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
                }
            }
            val added = runCatching { manager.addView(view, params) }.isSuccess
            if (!added) return@post
            wm = manager
            orbView = view
            orbParams = params
            view.startAnim()
            observeSession()
        }
    }

    fun openCallMode(context: Context) {
        val app = context.applicationContext
        hide()
        runCatching {
            app.startActivity(VoiceCallActivity.intent(app, instantWake = false))
        }
    }

    /**
     * Makes the floating orb completely transparent to touches while Kora itself performs a tap
     * or swipe, so the orb never intercepts the agent's own gestures on bottom-center buttons.
     */
    fun temporarilyPassThrough(durationMs: Long = 450L) {
        if (orbView == null) return
        mainHandler.post {
            mainHandler.removeCallbacks(restoreTouchRunnable)
            setPassThroughInternal(true)
            mainHandler.postDelayed(restoreTouchRunnable, durationMs)
        }
    }

    private fun setPassThroughInternal(passThrough: Boolean) {
        val v = orbView ?: return
        val m = wm ?: return
        val p = orbParams ?: return
        val nextFlags = if (passThrough) {
            p.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        } else {
            p.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE.inv()
        }
        if (p.flags != nextFlags) {
            p.flags = nextFlags
            runCatching { m.updateViewLayout(v, p) }
            v.alpha = if (passThrough) 0.45f else 1f
        }
    }

    fun setIslandMode(island: Boolean) {
        if (orbView == null || isHiding) return
        mainHandler.post {
            val v = orbView ?: return@post
            if (isHiding) return@post
            v.setIslandModeAnimated(island)
        }
    }

    fun hide() {
        mainHandler.post {
            mainHandler.removeCallbacks(restoreTouchRunnable)
            observerJob?.cancel()
            observerJob = null
            val v = orbView
            if (v == null || wm == null) {
                removeOrbNow()
                return@post
            }
            if (isHiding) return@post
            isHiding = true
            v.startCloseAnim {
                mainHandler.post {
                    if (orbView === v) removeOrbNow()
                }
            }
        }
    }

    private fun removeOrbNow() {
        isHiding = false
        val v = orbView
        if (v != null && wm != null) {
            v.stopAnim()
            runCatching { wm?.removeView(v) }
        }
        orbView = null
        orbParams = null
        wm = null
    }

    private fun observeSession() {
        observerJob?.cancel()
        observerJob = scope.launch {
            combine(
                VoiceCallSession.state,
                VoiceCallSession.statusText,
            ) { state, status -> state to status }
                .collect { (state, status) ->
                    val v = orbView ?: return@collect
                    when (state) {
                        CallState.Idle, CallState.Error -> hide()
                        CallState.Connecting -> v.setMode(OrbMode.Connecting)
                        CallState.Live -> {
                            val m = if (status.startsWith("Speaking", ignoreCase = true)) {
                                OrbMode.AgentSpeaking
                            } else {
                                OrbMode.Listening
                            }
                            v.setMode(m)
                        }
                    }
                }
        }
    }

    private enum class OrbMode { Connecting, Listening, AgentSpeaking }

    private val ORB_AGSL get() = KoraOrbAgslShader.SOURCE

    private class OrbView(
        context: Context,
        private val onTap: () -> Unit,
        private val onLongPress: () -> Unit,
    ) : View(context) {
        private val dp = context.resources.displayMetrics.density
        private var mode = OrbMode.Connecting
        private var timeSec = 0f
        private var lastFrameNs = 0L
        private var smoothEnergy = 0.08f
        private var springScale = 0.25f
        private var springVel = 0f
        private var dropProg = 0f
        private var dropVel = 0f
        private var isIsland = false
        private var islandProg = 0f
        private var islandVel = 0f
        private var downX = 0f
        private var downY = 0f
        private var downAtMs = 0L
        private var lastOrbTapAtMs = 0L
        private val singleTapToggleRunnable = Runnable {
            if (!isClosing && !longPressed) {
                if (isIsland) expandFromIsland() else collapseToIsland()
            }
        }
        private var dragOffsetX = 0f
        private var dragOffsetY = 0f
        private var dragged = false
        private val dragSlopPx = android.view.ViewConfiguration.get(context).scaledTouchSlop.coerceAtLeast((14f * dp).toInt())
        private var isClosing = false
        private var onCloseFinished: (() -> Unit)? = null
        private var animator: ValueAnimator? = null
        private var longPressed = false

        // Single unified Canvas renderer so Android 8..16 phones look 100% identical.
        private val useAgsl = false
        private val shaderPaint = if (useAgsl) createAgslPaint() else null

        // Fallback Canvas paints for Android <= 12.
        private val bodyPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val sheenPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val ribbonPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
        }
        private val rimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 1.5f * dp
        }
        private val orbPath = android.graphics.Path()
        private val domePath = android.graphics.Path()
        private val ribbonPath = android.graphics.Path()
        private val shadowBowlRect = RectF()

        private val longPressRunnable = Runnable {
            performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
            longPressed = true
            onLongPress()
        }

        @RequiresApi(Build.VERSION_CODES.TIRAMISU)
        private fun createAgslPaint(): Paint? = runCatching {
            val rs = RuntimeShader(ORB_AGSL)
            Paint(Paint.ANTI_ALIAS_FLAG).apply { shader = rs }
        }.onFailure {
            com.example.kora.core.KoraLog.warn("orb", "AGSL shader failed: ${it.message}")
        }.getOrNull()

        fun setMode(newMode: OrbMode) {
            mode = newMode
        }

        fun startAnim() {
            animator?.cancel()
            lastFrameNs = System.nanoTime()
            isClosing = false
            isIsland = false
            islandProg = 0f
            islandVel = 0f
            dragOffsetX = 0f
            dragOffsetY = 0f
            dragged = false
            onCloseFinished = null
            springScale = 0.24f
            springVel = 0f
            dropProg = 0f
            dropVel = 0f
            alpha = 1f
            animator = ValueAnimator.ofFloat(0f, 1f).apply {
                duration = 60_000L
                repeatCount = ValueAnimator.INFINITE
                interpolator = LinearInterpolator()
                addUpdateListener {
                    val now = System.nanoTime()
                    val dt = ((now - lastFrameNs) / 1_000_000_000f).coerceIn(0.001f, 0.05f)
                    lastFrameNs = now
                    timeSec += dt

                    if (isClosing) {
                        // Reverse drop-in: smoothly shrink and pull back up into the camera notch.
                        dropVel = (dropVel + (-dropProg * 68f - dropVel * 13f) * dt)
                        dropProg = (dropProg + dropVel * dt).coerceAtLeast(0f)
                        springScale += (0.18f - springScale) * (dt * 7.5f).coerceIn(0f, 1f)
                        smoothEnergy *= (1f - dt * 6f).coerceIn(0f, 1f)
                        alpha = (dropProg / 0.30f).coerceIn(0f, 1f)
                        invalidate()
                        if (dropProg <= 0.015f) {
                            val done = onCloseFinished
                            onCloseFinished = null
                            stopAnim()
                            done?.invoke()
                        }
                        return@addUpdateListener
                    }

                    // Silky Apple-smooth underdamped spring: luxurious 2-3 gentle liquid bounces on open.
                    val dropAccel = (1f - dropProg) * 74f - dropVel * 7.6f
                    dropVel += dropAccel * dt
                    dropProg = (dropProg + dropVel * dt).coerceIn(0f, 1.16f)

                    // Smooth spring morph between full Liquid Glass Orb (0f) and Dynamic Island pill (1f).
                    val islandTarget = if (isIsland) 1f else 0f
                    val islandAccel = (islandTarget - islandProg) * 95f - islandVel * 14f
                    islandVel += islandAccel * dt
                    islandProg = (islandProg + islandVel * dt).coerceIn(0f, 1.06f)

                    // Rubber-band return when finger lifts.
                    if (!dragged) {
                        val damp = (dt * 12f).coerceIn(0f, 1f)
                        dragOffsetX *= (1f - damp)
                        dragOffsetY *= (1f - damp)
                    }

                    // Live zero-allocation audio RMS from mic (user) & speaker (agent) — identical vivid curve for both.
                    val userLvl = VoiceCallSession.userAudioLevel
                    val agentLvl = VoiceCallSession.agentAudioLevel
                    val liveLvl = maxOf(userLvl, agentLvl)
                    val targetEnergy = when (mode) {
                        OrbMode.Connecting -> (0.06f + userLvl * 0.85f).coerceIn(0f, 1f)
                        OrbMode.Listening, OrbMode.AgentSpeaking -> (0.14f + liveLvl * 0.92f).coerceIn(0f, 1f)
                    }
                    // Snappy real-time attack, smooth natural decay.
                    val rate = if (targetEnergy > smoothEnergy) 0.52f else 0.16f
                    smoothEnergy += (targetEnergy - smoothEnergy) * rate

                    // Second-order damped spring physics (exact same bounce for user & agent speech).
                    val targetScale = when (mode) {
                        OrbMode.Connecting -> 0.96f + smoothEnergy * 0.10f
                        OrbMode.Listening, OrbMode.AgentSpeaking -> 1.00f + smoothEnergy * 0.20f
                    }
                    val stiffness = 110f
                    val damping = 9.2f
                    val accel = (targetScale - springScale) * stiffness - springVel * damping
                    springVel += accel * dt
                    springScale = (springScale + springVel * dt).coerceIn(0.2f, 1.30f)

                    // Gently decay agent level so silence settles immediately between phrases.
                    VoiceCallSession.agentAudioLevel = (agentLvl - dt * 2.2f).coerceAtLeast(0f)
                    invalidate()
                }
                start()
            }
        }

        fun setIslandModeAnimated(island: Boolean) {
            if (isClosing || isIsland == island) return
            if (island) collapseToIsland() else expandFromIsland()
        }

        private fun collapseToIsland() {
            isIsland = true
            islandVel = 0.8f
            performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
        }

        private fun expandFromIsland() {
            isIsland = false
            islandVel = -1.4f
            springScale = 0.78f
            springVel = 3.2f
            performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
        }

        fun startCloseAnim(onDone: () -> Unit) {
            if (isClosing) return
            if (animator == null) {
                onDone()
                return
            }
            isClosing = true
            onCloseFinished = onDone
            dropVel = 0f
        }

        fun stopAnim() {
            removeCallbacks(longPressRunnable)
            removeCallbacks(singleTapToggleRunnable)
            animator?.cancel()
            animator = null
        }

        override fun onTouchEvent(event: MotionEvent): Boolean {
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    longPressed = false
                    dragged = false
                    downX = event.rawX
                    downY = event.rawY
                    downAtMs = android.os.SystemClock.uptimeMillis()
                    postDelayed(longPressRunnable, 550L)
                    springVel -= 2.4f
                    return true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = event.rawX - downX
                    val dy = event.rawY - downY
                    val slop = if (isIsland) (24f * dp) else dragSlopPx.toFloat()
                    if (!dragged && kotlin.math.hypot(dx, dy) > slop) {
                        dragged = true
                        removeCallbacks(longPressRunnable)
                    }
                    if (dragged) {
                        // Subtle elastic rubber-band follow instead of accidentally dismissing.
                        dragOffsetX = (dx * 0.22f).coerceIn(-18f * dp, 18f * dp)
                        dragOffsetY = (dy * 0.18f).coerceIn(-12f * dp, 16f * dp)
                    }
                    return true
                }
                MotionEvent.ACTION_UP -> {
                    removeCallbacks(longPressRunnable)
                    if (dragged) {
                        dragged = false
                        if (!isIsland) {
                            collapseToIsland()
                        } else {
                            expandFromIsland()
                        }
                    } else if (!longPressed) {
                        val nowMs = android.os.SystemClock.uptimeMillis()
                        if (!isIsland && (nowMs - lastOrbTapAtMs) < 280L) {
                            // Double-tap on the orb cleanly closes the session with smooth shrink-up animation.
                            removeCallbacks(singleTapToggleRunnable)
                            lastOrbTapAtMs = 0L
                            performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK)
                            onLongPress()
                        } else if (isIsland) {
                            lastOrbTapAtMs = 0L
                            removeCallbacks(singleTapToggleRunnable)
                            expandFromIsland()
                        } else {
                            lastOrbTapAtMs = nowMs
                            removeCallbacks(singleTapToggleRunnable)
                            postDelayed(singleTapToggleRunnable, 260L)
                        }
                    }
                    return true
                }
                MotionEvent.ACTION_CANCEL -> {
                    removeCallbacks(longPressRunnable)
                    val elapsed = android.os.SystemClock.uptimeMillis() - downAtMs
                    dragged = false
                    // ColorOS/SystemUI can cancel taps near the status bar edge; still expand the island on quick tap.
                    if (isIsland && !longPressed && elapsed < 380L) {
                        expandFromIsland()
                    }
                    return true
                }
            }
            return super.onTouchEvent(event)
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val w = width.toFloat()
            val h = height.toFloat()
            val baseR = 56f * dp
            val r = baseR * springScale
            val wobble = when (mode) {
                OrbMode.Connecting -> 0.006f
                OrbMode.Listening -> 0.012f + smoothEnergy * 0.040f
                OrbMode.AgentSpeaking -> 0.018f + smoothEnergy * 0.056f
            }

            if (useAgsl && shaderPaint != null) {
                val rs = shaderPaint.shader as RuntimeShader
                rs.setFloatUniform("uRes", w, h)
                rs.setFloatUniform("uTime", timeSec)
                rs.setFloatUniform("uEnergy", smoothEnergy)
                rs.setFloatUniform("uRadius", r)
                rs.setFloatUniform("uWobble", wobble)
                rs.setFloatUniform(
                    "uMode",
                    when (mode) {
                        OrbMode.Connecting -> 0f
                        OrbMode.Listening -> 1f
                        OrbMode.AgentSpeaking -> 2f
                    },
                )
                canvas.drawRect(0f, 0f, w, h, shaderPaint)
                return
            }

            // Fallback Canvas obsidian-chrome sphere for Android <= 12.
            drawCanvasFallback(canvas, w / 2f, h / 2f, r, wobble)
        }

        private fun drawCanvasFallback(canvas: Canvas, baseCx: Float, cy: Float, r: Float, wobbleAmp: Float) {
            // Reset shared paint alpha every frame so Dynamic Island crossfade never leaks into the black dome.
            bodyPaint.alpha = 255
            sheenPaint.alpha = 255
            val dClamped = dropProg.coerceIn(0f, 1f)
            val iP = islandProg.coerceIn(0f, 1f)
            val t = timeSec.toDouble()
            // Dual-harmonic organic idle float & sway so motion feels silky like floating liquid glass.
            val orbAlive = (1f - iP).coerceIn(0f, 1f)
            val idleSwayX = (sin(t * 1.15) * 0.72 + sin(t * 2.35 + 0.5) * 0.28).toFloat() * (3.0f * dp) * orbAlive
            val idleFloatY = (sin(t * 1.65 + 0.8) * 0.75 + cos(t * 3.10) * 0.25).toFloat() * (3.2f * dp) * orbAlive
            val cx = baseCx + dragOffsetX + idleSwayX
            // Floating pebble squircle (1.18 : 1.0) morphing smoothly into a Dynamic Island pill (108dp x 32dp).
            val orbDimX = r * (0.62f + 0.56f * dClamped + smoothEnergy * 0.06f)
            val orbDimY = r * (0.58f + 0.42f * dClamped + smoothEnergy * 0.06f)
            val orbCy = -orbDimY * 0.65f + (cy + orbDimY * 0.65f + 6f * dp) * dropProg

            val pillHalfW = (54f + smoothEnergy * 3f) * dp
            val pillHalfH = (16f + smoothEnergy * 0.75f) * dp
            val pillCy = (-pillHalfH * 0.8f) + (24f * dp + pillHalfH * 0.8f) * dropProg

            val dimX = orbDimX + (pillHalfW - orbDimX) * iP
            val dimY = orbDimY + (pillHalfH - orbDimY) * iP
            val dropCy = orbCy + (pillCy - orbCy) * iP + dragOffsetY + idleFloatY
            val superExp = 2.45 + (3.6 - 2.45) * iP

            // Rounded pebble superellipse morphing into a true iPhone 18 Pro Max capsule pill.
            orbPath.reset()
            if (iP > 0.88f) {
                shadowBowlRect.set(cx - dimX, dropCy - dimY, cx + dimX, dropCy + dimY)
                orbPath.addRoundRect(shadowBowlRect, dimY, dimY, android.graphics.Path.Direction.CW)
            } else {
                val steps = 72
                for (i in 0..steps) {
                    val a = (i.toDouble() / steps) * Math.PI * 2.0
                    val ca = cos(a)
                    val sa = sin(a)
                    val sx = if (ca >= 0.0) 1f else -1f
                    val sy = if (sa >= 0.0) 1f else -1f
                    val px = sx * Math.pow(Math.abs(ca), 2.0 / superExp).toFloat() * dimX
                    val py = sy * Math.pow(Math.abs(sa), 2.0 / superExp).toFloat() * dimY
                    if (i == 0) orbPath.moveTo(cx + px, dropCy + py) else orbPath.lineTo(cx + px, dropCy + py)
                }
                orbPath.close()
            }

            val saveCount = canvas.save()
            canvas.clipPath(orbPath)

            // When morphed near/at Dynamic Island pill state, render pure OLED #000000 capsule + hairline rim.
            if (iP > 0.82f) {
                val pillAlpha = ((iP - 0.15f) / 0.85f).coerceIn(0f, 1f)
                bodyPaint.shader = null
                bodyPaint.color = 0xFF000000.toInt()
                canvas.drawRect(cx - dimX - 2f, dropCy - dimY - 2f, cx + dimX + 2f, dropCy + dimY + 2f, bodyPaint)
                drawDynamicIslandInternals(canvas, cx, dropCy, dimX, dimY, pillAlpha, t)
                canvas.restoreToCount(saveCount)
                rimPaint.strokeWidth = 0.8f * dp
                rimPaint.shader = LinearGradient(
                    cx, dropCy - dimY, cx, dropCy + dimY,
                    intArrayOf(0x28FFFFFF, 0x16DCEBFF, 0x36FFFFFF),
                    floatArrayOf(0f, 0.5f, 1f),
                    Shader.TileMode.CLAMP,
                )
                canvas.drawPath(orbPath, rimPaint)
                return
            }

            // 1. Real Liquid Glass material: jet-black glossy upper dome -> thick refractive lens lower bowl.
            bodyPaint.shader = LinearGradient(
                cx, dropCy - dimY, cx, dropCy + dimY,
                intArrayOf(
                    0xFF000000.toInt(),
                    0xFF020306.toInt(),
                    0xD80A0D14.toInt(),
                    0x381C2330,
                    0x1E2A3342,
                    0x42101622,
                ),
                floatArrayOf(0f, 0.36f, 0.49f, 0.62f, 0.80f, 1f),
                Shader.TileMode.CLAMP,
            )
            canvas.drawRect(cx - dimX - 2f, dropCy - dimY - 2f, cx + dimX + 2f, dropCy + dimY + 2f, bodyPaint)

            // 1b. Curved optical Fresnel thickness inside the bottom glass bowl (no flat empty look).
            val lensFade = ((dClamped - 0.08f) / 0.92f).coerceIn(0f, 1f)
            if (lensFade > 0f) {
                shadowBowlRect.set(cx - dimX * 0.96f, dropCy - dimY * 0.10f, cx + dimX * 0.96f, dropCy + dimY * 1.00f)
                sheenPaint.shader = RadialGradient(
                    cx, dropCy + dimY * 0.48f, dimX * 0.96f,
                    intArrayOf(
                        Color.TRANSPARENT,
                        Color.argb((28 * lensFade).toInt(), 210, 224, 244),
                        Color.argb((96 * lensFade).toInt(), 12, 16, 24),
                        Color.argb((132 * lensFade).toInt(), 200, 218, 240),
                    ),
                    floatArrayOf(0f, 0.56f, 0.84f, 1f),
                    Shader.TileMode.CLAMP,
                )
                canvas.drawOval(shadowBowlRect, sheenPaint)

                // Soft concave internal glass reflection crescent near the lower-center belly.
                shadowBowlRect.set(cx - dimX * 0.72f, dropCy + dimY * 0.18f, cx + dimX * 0.72f, dropCy + dimY * 0.90f)
                sheenPaint.shader = RadialGradient(
                    cx - dimX * 0.08f, dropCy + dimY * 0.76f, dimX * 0.62f,
                    intArrayOf(
                        Color.argb((54 * lensFade).toInt(), 255, 255, 255),
                        Color.argb((16 * lensFade).toInt(), 210, 225, 245),
                        Color.TRANSPARENT,
                    ),
                    floatArrayOf(0f, 0.50f, 1f),
                    Shader.TileMode.CLAMP,
                )
                canvas.drawOval(shadowBowlRect, sheenPaint)

                // Subtle bottom-inner thick glass bevel highlight (pure glass meniscus, zero rainbow).
                val glassArcRect = android.graphics.RectF(
                    cx - dimX * 0.88f, dropCy - dimY * 0.86f,
                    cx + dimX * 0.88f, dropCy + dimY * 0.91f,
                )
                rimPaint.strokeWidth = 2.6f * dp
                rimPaint.shader = LinearGradient(
                    cx, dropCy + dimY * 0.15f, cx, dropCy + dimY * 0.94f,
                    intArrayOf(
                        Color.TRANSPARENT,
                        Color.argb((26 * lensFade).toInt(), 220, 232, 248),
                        Color.argb((138 * lensFade).toInt(), 245, 250, 255),
                    ),
                    floatArrayOf(0f, 0.55f, 1f),
                    Shader.TileMode.CLAMP,
                )
                canvas.drawArc(glassArcRect, 24f, 132f, false, rimPaint)

                // 1c. Colorless living liquid-water slosh inside the bottom glass bowl (zero added hue).
                val wSamples = 32
                val baseWaterY = dropCy + dimY * 0.56f
                val waterAmp = dimY * (0.045f + smoothEnergy * 0.055f)
                val waterTilt = sin(t * 1.15).toFloat() * dimY * (0.04f + smoothEnergy * 0.03f)

                // Back translucent smoky-silver water layer.
                domePath.reset()
                for (s in 0..wSamples) {
                    val nx = s.toFloat() / wSamples
                    val x = cx + (nx - 0.5f) * (dimX * 2.1f)
                    val tilt = (nx - 0.5f) * 2f * waterTilt
                    val y = baseWaterY - dimY * 0.03f + tilt +
                        sin(nx * Math.PI * 2.4 + t * 2.1).toFloat() * waterAmp * 0.85f
                    if (s == 0) domePath.moveTo(x, y) else domePath.lineTo(x, y)
                }
                domePath.lineTo(cx + dimX * 1.05f, dropCy + dimY * 1.05f)
                domePath.lineTo(cx - dimX * 1.05f, dropCy + dimY * 1.05f)
                domePath.close()
                sheenPaint.shader = LinearGradient(
                    cx, baseWaterY - waterAmp, cx, dropCy + dimY,
                    intArrayOf(
                        Color.argb((42 * lensFade).toInt(), 220, 232, 248),
                        Color.argb((24 * lensFade).toInt(), 180, 198, 224),
                        Color.argb((64 * lensFade).toInt(), 245, 250, 255),
                    ),
                    floatArrayOf(0f, 0.55f, 1f),
                    Shader.TileMode.CLAMP,
                )
                canvas.drawPath(domePath, sheenPaint)

                // Front clear crystal water crest + razor-thin white surface shimmer.
                domePath.reset()
                for (s in 0..wSamples) {
                    val nx = s.toFloat() / wSamples
                    val x = cx + (nx - 0.5f) * (dimX * 2.1f)
                    val tilt = (nx - 0.5f) * -1.4f * waterTilt
                    val y = baseWaterY + dimY * 0.03f + tilt +
                        sin(nx * Math.PI * 3.0 - t * 2.6 + 1.2).toFloat() * waterAmp
                    if (s == 0) domePath.moveTo(x, y) else domePath.lineTo(x, y)
                }
                rimPaint.strokeWidth = 1.6f * dp
                rimPaint.shader = LinearGradient(
                    cx - dimX * 0.85f, baseWaterY, cx + dimX * 0.85f, baseWaterY,
                    intArrayOf(
                        Color.TRANSPARENT,
                        Color.argb((125 * lensFade).toInt(), 238, 246, 255),
                        Color.argb((185 * lensFade).toInt(), 255, 255, 255),
                        Color.argb((110 * lensFade).toInt(), 228, 238, 252),
                        Color.TRANSPARENT,
                    ),
                    floatArrayOf(0f, 0.25f, 0.52f, 0.78f, 1f),
                    Shader.TileMode.CLAMP,
                )
                canvas.drawPath(domePath, rimPaint)
            }

            // 2. Opening smoky dark-crimson/amber tint inside the top dome (orb_sheet 1.4s).
            if (dClamped < 0.85f) {
                val dotAlpha = ((1f - dClamped / 0.85f) * 210f).toInt().coerceIn(0, 210)
                sheenPaint.shader = RadialGradient(
                    cx + dimX * 0.14f, dropCy - dimY * 0.12f, dimX * 0.56f,
                    intArrayOf(Color.argb(dotAlpha, 220, 48, 52), Color.argb(dotAlpha / 2, 160, 32, 65), Color.TRANSPARENT),
                    floatArrayOf(0f, 0.55f, 1f),
                    Shader.TileMode.CLAMP,
                )
                canvas.drawCircle(cx + dimX * 0.14f, dropCy - dimY * 0.12f, dimX * 0.56f, sheenPaint)
            }

            // 3. Soft feathered aurora bleed + pointed-eye double-crescent spindle (orb_sheet 1.8s-3.0s).
            val expand = ((dClamped - 0.12f) / 0.88f).coerceIn(0f, 1f)
            val eqY = dropCy + dimY * 0.02f
            val hShift = ((timeSec * 68f) % 360f)
            fun hsv(deg: Float, sat: Float, v: Float, a: Int): Int =
                Color.HSVToColor(a, floatArrayOf(((deg % 360f) + 360f) % 360f, sat, v))
            val halfH = dimY * (0.20f + 0.08f * sin(t * 3.4).toFloat() + 0.04f * cos(t * 5.1).toFloat() + smoothEnergy * 0.22f) * expand
            val peakShiftX = sin(t * 2.3).toFloat() * dimX * (0.12f + smoothEnergy * 0.14f)

            val leftRimHue = hShift + 215f
            val rightRimHue = hShift + 12f
            val waveLayer = canvas.saveLayer(cx - dimX, dropCy - dimY, cx + dimX, dropCy + dimY, null)
            val addXfer = android.graphics.PorterDuffXfermode(android.graphics.PorterDuff.Mode.ADD)
            val prevXfer = sheenPaint.xfermode
            sheenPaint.xfermode = addXfer

            // 3a. Very subtle outer aurora breath (kept low so rainbow stripes stay crisp, never muddy).
            val bleedA = ((38 + smoothEnergy * 24f) * expand).toInt().coerceIn(0, 68)
            shadowBowlRect.set(cx - dimX * 0.96f, eqY - halfH * 1.65f, cx + dimX * 0.16f, eqY + halfH * 1.65f)
            sheenPaint.shader = RadialGradient(
                cx - dimX * 0.42f, eqY, dimX * 0.56f,
                intArrayOf(hsv(leftRimHue - 24f, 0.96f, 1f, bleedA), Color.TRANSPARENT),
                floatArrayOf(0f, 1f),
                Shader.TileMode.CLAMP,
            )
            canvas.drawOval(shadowBowlRect, sheenPaint)

            shadowBowlRect.set(cx - dimX * 0.16f, eqY - halfH * 1.65f, cx + dimX * 0.96f, eqY + halfH * 1.65f)
            sheenPaint.shader = RadialGradient(
                cx + dimX * 0.42f, eqY, dimX * 0.56f,
                intArrayOf(hsv(rightRimHue - 28f, 0.96f, 1f, bleedA), Color.TRANSPARENT),
                floatArrayOf(0f, 1f),
                Shader.TileMode.CLAMP,
            )
            canvas.drawOval(shadowBowlRect, sheenPaint)

            // Draw spindle crescents with crisp SRC_OVER so every rainbow color stays vivid & distinct.
            sheenPaint.xfermode = prevXfer

            // 3b. Seamless ZERO-GAP 6-petal flowing silk aurora pinned tightly to both glass edges.
            val silkColors = floatArrayOf(190f, 222f, 268f, 322f, 12f, 48f)
            val silkCount = 6
            val baseSpan = dimY * (0.20f + smoothEnergy * 0.22f) * expand
            val samples = 48
            for (i in 0 until silkCount) {
                val fi = i.toFloat()
                val dir = if (i % 2 == 0) 1f else -1f
                val speed = 2.6 + i * 0.42 + smoothEnergy * 1.4
                val phaseOff = i * 1.05
                val petalH = baseSpan * (0.72f + 0.34f * sin(t * (2.1 + i * 0.35) + phaseOff).toFloat())
                val skew = sin(t * (1.7 + i * 0.28) + phaseOff).toFloat() * dimX * (0.14f + smoothEnergy * 0.12f)
                val colHue = hShift + silkColors[i]

                domePath.reset()
                // Upper edge pinned sharply at exact left & right anchors.
                for (s in 0..samples) {
                    val nx = s.toFloat() / samples
                    val x = cx + (nx - 0.5f) * (dimX * 2.0f)
                    val env = Math.pow(sin(nx * Math.PI).coerceAtLeast(0.0), 1.65).toFloat()
                    val xShift = (nx - 0.5f) * 2.0f
                    val wave = sin(xShift * Math.PI * 1.15 + t * speed + phaseOff).toFloat() *
                        dimY * (0.045f + smoothEnergy * 0.08f) * env
                    val skewEnv = 1f - (xShift - skew / dimX) * (xShift - skew / dimX) * 0.22f
                    val y = eqY - petalH * env * skewEnv.coerceIn(0.6f, 1.15f) + wave * dir
                    if (s == 0) domePath.moveTo(x, y) else domePath.lineTo(x, y)
                }
                // Lower edge mirrors seamlessly back to the exact same left anchor (zero gap!).
                for (s in samples downTo 0) {
                    val nx = s.toFloat() / samples
                    val x = cx + (nx - 0.5f) * (dimX * 2.0f)
                    val env = Math.pow(sin(nx * Math.PI).coerceAtLeast(0.0), 1.65).toFloat()
                    val xShift = (nx - 0.5f) * 2.0f
                    val wave = sin(xShift * Math.PI * 1.15 + t * speed + phaseOff).toFloat() *
                        dimY * (0.045f + smoothEnergy * 0.08f) * env
                    val y = eqY + petalH * 0.78f * env + wave * dir * 0.55f
                    domePath.lineTo(x, y)
                }
                domePath.close()

                val alphaMain = ((150 + smoothEnergy * 55f) * expand).toInt().coerceIn(0, 210)
                sheenPaint.shader = LinearGradient(
                    cx - dimX, eqY - petalH, cx + dimX, eqY + petalH,
                    intArrayOf(
                        hsv(colHue - 18f, 1f, 1f, alphaMain / 2),
                        hsv(colHue, 1f, 1f, alphaMain),
                        hsv(colHue + 28f, 0.96f, 1f, alphaMain),
                        hsv(colHue + 52f, 1f, 0.98f, alphaMain / 2),
                    ),
                    floatArrayOf(0f, 0.34f, 0.68f, 1f),
                    Shader.TileMode.CLAMP,
                )
                canvas.drawPath(domePath, sheenPaint)
            }

            // 3c. Crisp luminous center pearl highlight (ties all 6 silk petals cleanly together).
            sheenPaint.xfermode = addXfer
            shadowBowlRect.set(cx - dimX * 0.38f + peakShiftX * 0.4f, eqY - baseSpan * 0.42f, cx + dimX * 0.38f + peakShiftX * 0.4f, eqY + baseSpan * 0.36f)
            sheenPaint.shader = RadialGradient(
                cx + peakShiftX * 0.4f, eqY, dimX * 0.36f,
                intArrayOf(Color.argb(((165 + smoothEnergy * 55f) * expand).toInt().coerceIn(0, 225), 255, 255, 255), Color.TRANSPARENT),
                floatArrayOf(0f, 1f),
                Shader.TileMode.CLAMP,
            )
            canvas.drawOval(shadowBowlRect, sheenPaint)

            // 3e. Left & right glass-edge anchor glints (holds the center wave physically pinned to the border!).
            val anchorR = dimX * 0.18f
            val anchorA = ((190 + smoothEnergy * 55f) * expand).toInt().coerceIn(0, 245)
            sheenPaint.shader = RadialGradient(
                cx - dimX * 0.96f, eqY, anchorR,
                intArrayOf(Color.argb(anchorA, 255, 255, 255), hsv(leftRimHue, 1f, 1f, anchorA * 3 / 4), Color.TRANSPARENT),
                floatArrayOf(0f, 0.35f, 1f),
                Shader.TileMode.CLAMP,
            )
            canvas.drawCircle(cx - dimX * 0.96f, eqY, anchorR, sheenPaint)
            sheenPaint.shader = RadialGradient(
                cx + dimX * 0.96f, eqY, anchorR,
                intArrayOf(Color.argb(anchorA, 255, 255, 255), hsv(rightRimHue, 1f, 1f, anchorA * 3 / 4), Color.TRANSPARENT),
                floatArrayOf(0f, 0.35f, 1f),
                Shader.TileMode.CLAMP,
            )
            canvas.drawCircle(cx + dimX * 0.96f, eqY, anchorR, sheenPaint)
            sheenPaint.xfermode = prevXfer
            canvas.restoreToCount(waveLayer)

            // 4. 3D ROTATING INNER FIBER-OPTIC COLORED RIM — masked strictly OFF the bottom glass bowl!
            val borderRot = (timeSec * 52f) % 360f
            val rimAlpha = ((118 + smoothEnergy * 55f) * expand).toInt().coerceIn(0, 178)
            val rimLayer = canvas.saveLayer(cx - dimX - 4f, dropCy - dimY - 4f, cx + dimX + 4f, dropCy + dimY + 4f, null)
            rimPaint.strokeWidth = (4.2f + smoothEnergy * 1.2f) * dp
            rimPaint.shader = SweepGradient(
                cx, dropCy,
                intArrayOf(
                    hsv(rightRimHue, 1f, 1f, rimAlpha),
                    0x2ADCEBFF,
                    0x48FFFFFF,
                    0x2ADCEBFF,
                    hsv(leftRimHue, 1f, 1f, rimAlpha),
                    hsv(leftRimHue + 35f, 0.9f, 0.95f, rimAlpha / 2),
                    0x00E0E8F5,
                    hsv(rightRimHue - 30f, 0.9f, 0.95f, rimAlpha / 2),
                    hsv(rightRimHue, 1f, 1f, rimAlpha),
                ),
                null,
            ).apply {
                val m = android.graphics.Matrix()
                m.setRotate(borderRot, cx, dropCy)
                setLocalMatrix(m)
            }
            canvas.drawPath(orbPath, rimPaint)
            // Vertical DST_IN mask: zero colored rim on the bottom glassy half.
            val prevBodyXfer = bodyPaint.xfermode
            bodyPaint.xfermode = android.graphics.PorterDuffXfermode(android.graphics.PorterDuff.Mode.DST_IN)
            bodyPaint.shader = LinearGradient(
                cx, dropCy - dimY, cx, dropCy + dimY,
                intArrayOf(
                    0x44FFFFFF,
                    0xFFFFFFFF.toInt(),
                    0xFFFFFFFF.toInt(),
                    0x00FFFFFF,
                    0x00FFFFFF,
                ),
                floatArrayOf(0f, 0.34f, 0.54f, 0.68f, 1f),
                Shader.TileMode.CLAMP,
            )
            canvas.drawRect(cx - dimX - 4f, dropCy - dimY - 4f, cx + dimX + 4f, dropCy + dimY + 4f, bodyPaint)
            bodyPaint.xfermode = prevBodyXfer
            canvas.restoreToCount(rimLayer)

            // 4b. Pure glossy specular glass highlight arcs (top-left dome + curved bottom glass meniscus).
            val specLayer = canvas.saveLayer(cx - dimX, dropCy - dimY, cx + dimX, dropCy + dimY, null)
            rimPaint.strokeWidth = 2.1f * dp
            rimPaint.shader = LinearGradient(
                cx - dimX * 0.85f, dropCy - dimY * 0.85f, cx + dimX * 0.25f, dropCy - dimY * 0.10f,
                intArrayOf(0x00FFFFFF, 0x99EEF4FF.toInt(), 0x33FFFFFF, 0x00FFFFFF),
                floatArrayOf(0f, 0.42f, 0.72f, 1f),
                Shader.TileMode.CLAMP,
            )
            val topArc = android.graphics.RectF(cx - dimX * 0.90f, dropCy - dimY * 0.90f, cx + dimX * 0.90f, dropCy + dimY * 0.90f)
            val glassDrift = (sin(t * 1.10) * 0.7 + sin(t * 2.25 + 1.1) * 0.3).toFloat() * 18f
            canvas.drawArc(topArc, 200f + glassDrift * 0.6f, 68f, false, rimPaint)
            rimPaint.strokeWidth = 2.3f * dp
            rimPaint.shader = LinearGradient(
                cx + dimX * 0.20f, dropCy + dimY * 0.92f, cx + dimX * 0.92f, dropCy + dimY * 0.20f,
                intArrayOf(0x00FFFFFF, 0xCCFFFFFF.toInt(), 0x66DCEBFF, 0x00FFFFFF),
                floatArrayOf(0f, 0.45f, 0.78f, 1f),
                Shader.TileMode.CLAMP,
            )
            canvas.drawArc(topArc, 24f + glassDrift, 62f, false, rimPaint)
            canvas.restoreToCount(specLayer)
            // Smooth crossfade into Dynamic Island capsule during morph transition.
            if (iP > 0.12f) {
                val pillAlpha = ((iP - 0.12f) / 0.72f).coerceIn(0f, 1f)
                bodyPaint.shader = null
                bodyPaint.color = Color.argb((pillAlpha * 238f).toInt(), 4, 6, 10)
                canvas.drawRect(cx - dimX - 2f, dropCy - dimY - 2f, cx + dimX + 2f, dropCy + dimY + 2f, bodyPaint)
                drawDynamicIslandInternals(canvas, cx, dropCy, dimX, dimY, pillAlpha, t)
            }
            canvas.restoreToCount(saveCount)

            // 5. Razor-thin outer glass border — pure translucent silver/white at the bottom (zero rainbow leak).
            rimPaint.strokeWidth = (1.35f + smoothEnergy * 0.30f) * dp
            rimPaint.shader = LinearGradient(
                cx, dropCy - dimY, cx, dropCy + dimY,
                intArrayOf(
                    0x66C8D2E2,
                    0xD8FFFFFF.toInt(),
                    0x98DDE8F8.toInt(),
                    0xE6FFFFFF.toInt(),
                ),
                floatArrayOf(0f, 0.48f, 0.72f, 1f),
                Shader.TileMode.CLAMP,
            )
            canvas.drawPath(orbPath, rimPaint)
        }

        private fun drawDynamicIslandInternals(
            canvas: Canvas,
            cx: Float,
            cy: Float,
            halfW: Float,
            halfH: Float,
            alphaFrac: Float,
            t: Double,
        ) {
            val aMain = (alphaFrac * 255f).toInt().coerceIn(0, 255)
            val hue = ((timeSec * 72f) % 360f)
            fun hsv(deg: Float, sat: Float, v: Float, a: Int): Int =
                Color.HSVToColor(a, floatArrayOf(((deg % 360f) + 360f) % 360f, sat, v))

            val layer = canvas.saveLayer(cx - halfW, cy - halfH, cx + halfW, cy + halfH, null)
            val addXfer = android.graphics.PorterDuffXfermode(android.graphics.PorterDuff.Mode.ADD)
            val prevXfer = sheenPaint.xfermode
            sheenPaint.xfermode = addXfer

            val energyBoost = 0.28f + smoothEnergy * 0.72f
            val ribbonSpanW = halfW * 1.84f
            val samples = 44

            // 1. Subtle soft ambient chroma bloom inside the pill behind the ribbons.
            val bloomX = cx + sin(t * 1.9).toFloat() * halfW * 0.28f
            shadowBowlRect.set(bloomX - halfW * 0.72f, cy - halfH * 1.15f, bloomX + halfW * 0.72f, cy + halfH * 1.15f)
            sheenPaint.shader = RadialGradient(
                bloomX, cy, halfW * 0.68f,
                intArrayOf(
                    hsv(hue + 210f, 0.95f, 1f, (aMain * 0.30f * energyBoost).toInt().coerceIn(0, 120)),
                    Color.TRANSPARENT,
                ),
                floatArrayOf(0f, 1f),
                Shader.TileMode.CLAMP,
            )
            canvas.drawOval(shadowBowlRect, sheenPaint)

            // 2. Three overlapping flowing liquid silk ribbons pinned sharply to both capsule ends.
            val palette = floatArrayOf(192f, 268f, 336f)
            val speeds = doubleArrayOf(3.1, -2.5, 4.0)
            val freqs = doubleArrayOf(2.1, 2.7, 1.8)
            val phases = doubleArrayOf(0.0, 1.9, 3.6)

            for (i in 0..2) {
                val baseAmp = halfH * (0.34f + i * 0.06f) * (0.48f + smoothEnergy * 0.62f)
                val thickBase = halfH * (0.28f - i * 0.04f) * (0.55f + smoothEnergy * 0.45f)
                domePath.reset()
                // Upper curve.
                for (s in 0..samples) {
                    val nx = s.toFloat() / samples
                    val x = cx + (nx - 0.5f) * ribbonSpanW
                    val env = Math.pow(sin(nx * Math.PI).coerceAtLeast(0.0), 1.45).toFloat()
                    val yCenter = sin(nx * Math.PI * freqs[i] + t * speeds[i] + phases[i]).toFloat() * baseAmp * env
                    val y = cy + yCenter - thickBase * env
                    if (s == 0) domePath.moveTo(x, y) else domePath.lineTo(x, y)
                }
                // Lower curve mirrored smoothly back to the left tip.
                for (s in samples downTo 0) {
                    val nx = s.toFloat() / samples
                    val x = cx + (nx - 0.5f) * ribbonSpanW
                    val env = Math.pow(sin(nx * Math.PI).coerceAtLeast(0.0), 1.45).toFloat()
                    val yCenter = sin(nx * Math.PI * freqs[i] + t * speeds[i] + phases[i]).toFloat() * baseAmp * env
                    val y = cy + yCenter + thickBase * env
                    domePath.lineTo(x, y)
                }
                domePath.close()

                val rHue = hue + palette[i]
                val ribAlpha = (aMain * (0.68f + smoothEnergy * 0.28f)).toInt().coerceIn(0, 240)
                sheenPaint.shader = LinearGradient(
                    cx - halfW * 0.9f, cy, cx + halfW * 0.9f, cy,
                    intArrayOf(
                        hsv(rHue - 24f, 1f, 1f, ribAlpha / 4),
                        hsv(rHue, 1f, 1f, ribAlpha),
                        hsv(rHue + 38f, 0.92f, 1f, ribAlpha),
                        hsv(rHue + 74f, 1f, 1f, ribAlpha / 4),
                    ),
                    floatArrayOf(0f, 0.32f, 0.68f, 1f),
                    Shader.TileMode.CLAMP,
                )
                canvas.drawPath(domePath, sheenPaint)
            }

            // 3. Hot white-cyan core filament gliding gently along the center.
            val coreShiftX = sin(t * 2.4).toFloat() * halfW * 0.20f
            shadowBowlRect.set(
                cx + coreShiftX - halfW * 0.44f, cy - halfH * 0.24f,
                cx + coreShiftX + halfW * 0.44f, cy + halfH * 0.24f,
            )
            sheenPaint.shader = RadialGradient(
                cx + coreShiftX, cy, halfW * 0.42f,
                intArrayOf(
                    Color.argb((aMain * (0.65f + smoothEnergy * 0.32f)).toInt().coerceIn(0, 245), 255, 255, 255),
                    Color.TRANSPARENT,
                ),
                floatArrayOf(0f, 1f),
                Shader.TileMode.CLAMP,
            )
            canvas.drawOval(shadowBowlRect, sheenPaint)

            sheenPaint.xfermode = prevXfer
            canvas.restoreToCount(layer)
        }
    }
}
