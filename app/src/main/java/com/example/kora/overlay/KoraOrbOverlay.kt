package com.example.kora.overlay

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.hardware.display.DisplayManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.view.Display
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.Surface
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import android.view.animation.LinearInterpolator
import android.widget.FrameLayout
import com.example.kora.accessibility.KoraAccessibilityService
import com.example.kora.live.CallState
import com.example.kora.live.VoiceCallSession
import com.example.kora.ui.VoiceCallActivity
import com.example.kora.ui.components.OrbGlParams
import com.example.kora.ui.components.OrbTextureView
import com.example.kora.ui.components.OrbVoiceMode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.pow
import kotlin.math.sin

/**
 * Floating wake-word overlay hosting the exact 3D SDF raymarched liquid-glass orb
 * from `VoxLiquidMetalOrbGLES.kt` (OpenGL ES 2.0 + transparent TextureView).
 *
 * Keeps all overlay interactions intact:
 *  - Shows over lock screen via TYPE_ACCESSIBILITY_OVERLAY + FLAG_SHOW_WHEN_LOCKED.
 *  - Silky 2-3x bounce drop-in on open, reverse shrink-up on close, idle float.
 *  - Live mic/speaker audio reactivity driven into GL `uAudio` + spring scale.
 *  - Single tap / drag toggles Orb <-> Dynamic Island pill.
 *  - Double tap on orb or long press closes the session cleanly.
 *  - Voice "call mode" opens full-screen VoiceCallActivity via [openCallMode].
 */
object KoraOrbOverlay {
    private val mainHandler = Handler(Looper.getMainLooper())
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var wm: WindowManager? = null
    private var displayManager: DisplayManager? = null
    private var orbView: OrbContainer? = null
    private var orbParams: WindowManager.LayoutParams? = null
    private var observerJob: Job? = null
    private var isHiding = false
    private val restoreTouchRunnable = Runnable { setPassThroughInternal(false) }
    private val displayListener = object : DisplayManager.DisplayListener {
        override fun onDisplayAdded(displayId: Int) = Unit
        override fun onDisplayRemoved(displayId: Int) = Unit
        override fun onDisplayChanged(displayId: Int) {
            if (displayId != Display.DEFAULT_DISPLAY) return
            mainHandler.post {
                val v = orbView ?: return@post
                val rot = displayRotation(v.context)
                v.setDisplayRotation(rot)
                setWindowBoundsForIsland(v.isTightWindow())
            }
        }
    }

    private fun displayRotation(context: Context): Int {
        val dm = context.getSystemService(DisplayManager::class.java)
        return dm?.getDisplay(Display.DEFAULT_DISPLAY)?.rotation ?: Surface.ROTATION_0
    }

    private fun gravityForRotation(rot: Int): Int = when (rot) {
        Surface.ROTATION_90 -> Gravity.LEFT or Gravity.CENTER_VERTICAL
        Surface.ROTATION_270 -> Gravity.RIGHT or Gravity.CENTER_VERTICAL
        Surface.ROTATION_180 -> Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
        else -> Gravity.TOP or Gravity.CENTER_HORIZONTAL
    }

    private fun contentRotationFor(rot: Int): Float = when (rot) {
        Surface.ROTATION_90 -> -90f
        Surface.ROTATION_270 -> 90f
        Surface.ROTATION_180 -> 180f
        else -> 0f
    }

    fun isShowing(): Boolean = orbView != null && !isHiding

    fun show(context: Context) {
        val app = context.applicationContext
        val hasA11y = KoraAccessibilityService.instance != null
        if (!hasA11y && !Settings.canDrawOverlays(app)) return
        mainHandler.post {
            if (orbView != null && !isHiding) return@post
            if (isHiding) {
                isHiding = false
                removeOrbNow()
            }
            val a11y = KoraAccessibilityService.instance
            val useA11yOverlay = a11y != null
            val manager = (a11y ?: app).getSystemService(WindowManager::class.java) ?: return@post
            val dp = app.resources.displayMetrics.density
            val rot = displayRotation(app)
            val isRotated = rot == Surface.ROTATION_90 || rot == Surface.ROTATION_270
            val sizePx = ((if (isRotated) 148f else 188f) * dp).toInt()
            val initialGravity = gravityForRotation(rot)
            val view = OrbContainer(
                context = app,
                initialRotation = rot,
                onTap = { openCallMode(app) },
                onLongPress = {
                    VoiceCallSession.stop(app)
                    hide()
                },
                onBoundsModeChanged = { tightIsland ->
                    setWindowBoundsForIsland(tightIsland)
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
                (if (callScreenActive) WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE else 0) or
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                    WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED,
                PixelFormat.TRANSLUCENT,
            ).apply {
                gravity = initialGravity
                x = 0
                y = 0
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
                }
            }
            val added = runCatching { manager.addView(view, params) }.isSuccess
            if (!added) return@post
            wm = manager
            orbView = view
            orbParams = params
            displayManager = app.getSystemService(DisplayManager::class.java)?.also {
                runCatching { it.registerDisplayListener(displayListener, mainHandler) }
            }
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
     * or swipe, so the orb never intercepts the agent's own gestures.
     */
    fun temporarilyPassThrough(durationMs: Long = 450L) {
        if (orbView == null) return
        mainHandler.post {
            mainHandler.removeCallbacks(restoreTouchRunnable)
            setPassThroughInternal(true)
            mainHandler.postDelayed(restoreTouchRunnable, durationMs)
        }
    }

    private fun setWindowBoundsForIsland(tightIsland: Boolean) {
        val v = orbView ?: return
        val m = wm ?: return
        val p = orbParams ?: return
        val dp = v.resources.displayMetrics.density
        // Exact original pill center is y=24dp (top=8dp, bottom=40dp, width=108dp).
        val rot = displayRotation(v.context)
        val desiredGravity = gravityForRotation(rot)
        val isRotated = rot == Surface.ROTATION_90 || rot == Surface.ROTATION_270
        val orbSizeDp = if (isRotated) 148f else 188f
        val targetW = if (tightIsland) {
            if (isRotated) (40f * dp).toInt() else (116f * dp).toInt()
        } else {
            (orbSizeDp * dp).toInt()
        }
        val targetH = if (tightIsland) {
            if (isRotated) (116f * dp).toInt() else (40f * dp).toInt()
        } else {
            (orbSizeDp * dp).toInt()
        }
        val targetX = if (tightIsland && isRotated) (4f * dp).toInt() else 0
        val targetY = if (tightIsland && !isRotated) (4f * dp).toInt() else 0
        if (p.gravity != desiredGravity || p.x != targetX || p.width != targetW || p.height != targetH || p.y != targetY) {
            p.gravity = desiredGravity
            p.x = targetX
            p.width = targetW
            p.height = targetH
            p.y = targetY
            runCatching { m.updateViewLayout(v, p) }
        }
    }

    private fun setPassThroughInternal(passThrough: Boolean) {
        val v = orbView ?: return
        val m = wm ?: return
        val p = orbParams ?: return
        val effectivePassThrough = passThrough || callScreenActive
        val nextFlags = if (effectivePassThrough) {
            p.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        } else {
            p.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE.inv()
        }
        if (p.flags != nextFlags) {
            p.flags = nextFlags
            runCatching { m.updateViewLayout(v, p) }
            v.alpha = 1f
        }
    }

    @Volatile
    private var callScreenActive = false

    fun setCallScreenActive(active: Boolean) {
        callScreenActive = active
        mainHandler.post {
            val v = orbView ?: return@post
            if (active) {
                v.setIslandModeAnimated(true)
            }
        }
    }

    fun isCallScreenActive(): Boolean = callScreenActive

    fun setTheme(theme: com.example.kora.ui.components.OrbColorTheme, autoCycle: Boolean = false) {
        if (orbView == null) return
        mainHandler.post {
            val v = orbView ?: return@post
            v.setTheme(theme, autoCycle)
        }
    }

    fun setAutoCycle(enabled: Boolean) {
        if (orbView == null) return
        mainHandler.post {
            val v = orbView ?: return@post
            v.setAutoCycle(enabled)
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
        displayManager?.let { dm -> runCatching { dm.unregisterDisplayListener(displayListener) } }
        displayManager = null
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

    private class OrbContainer(
        context: Context,
        initialRotation: Int,
        @Suppress("unused") private val onTap: () -> Unit,
        private val onLongPress: () -> Unit,
        private val onBoundsModeChanged: (Boolean) -> Unit,
    ) : FrameLayout(context) {
        private var displayRot: Int = initialRotation
        private val dp = context.resources.displayMetrics.density
        private val orbPx = (118f * dp).toInt()
        private val glParams = OrbGlParams().apply {
            isPlaying = true
            speed = 1.0f
            funnelDepth = 1.0f
            rippleStrength = 1.0f
            chromatic = 1.0f
            chromeMix = 0.35f
            horizonContrast = 1.0f
            cameraTiltDeg = 0.0f
            audioLevel = 0.0f
            userAudioLevel = 0.0f
            agentAudioLevel = 0.0f
            voiceMode = OrbVoiceMode.IDLE
            colorTheme = com.example.kora.ui.components.OrbThemePrefs.loadTheme(context)
            autoColorCycle = com.example.kora.ui.components.OrbThemePrefs.loadAutoCycle(context)
            autoColorIntervalSec = 6.0f
            lightningStrength = 1.0f
        }
        private val orbTextureView = OrbTextureView(context, glParams)
        private val islandView = IslandPillView(context)

        private var mode = OrbMode.Connecting
        private var timeSec = 0f
        private var lastFrameNs = 0L
        private var smoothEnergy = 0.08f
        private var springScale = 0.24f
        private var springVel = 0f
        private var dropProg = 0f
        private var dropVel = 0f
        private var isIsland = false
        private var tightWindowActive = false
        private var islandProg = 0f
        private var islandVel = 0f
        private var downX = 0f
        private var downY = 0f
        private var downAtMs = 0L
        private var lastOrbTapAtMs = 0L
        private var dragOffsetX = 0f
        private var dragOffsetY = 0f
        private var tightWindow = false
        private var dragged = false
        private val dragSlopPx = ViewConfiguration.get(context).scaledTouchSlop.coerceAtLeast((14f * dp).toInt())
        private var isClosing = false
        private var onCloseFinished: (() -> Unit)? = null
        private var animator: ValueAnimator? = null
        private var longPressed = false

        private val singleTapToggleRunnable = Runnable {
            if (!isClosing && !longPressed) {
                if (isIsland) expandFromIsland() else collapseToIsland()
            }
        }
        private val longPressRunnable = Runnable {
            longPressed = true
            performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
            onLongPress()
        }

        init {
            clipChildren = false
            clipToPadding = false
            val isRotated = displayRot == Surface.ROTATION_90 || displayRot == Surface.ROTATION_270
            val actualOrbPx = if (isRotated) (108f * dp).toInt() else orbPx
            addView(
                orbTextureView,
                LayoutParams(actualOrbPx, actualOrbPx, Gravity.CENTER),
            )
            orbTextureView.rotation = contentRotationFor(displayRot)
            addView(
                islandView,
                LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT),
            )
            islandView.alpha = 0f
        }

        fun setDisplayRotation(rot: Int) {
            if (displayRot == rot) return
            displayRot = rot
            orbTextureView.rotation = contentRotationFor(rot)
            val isRotated = rot == Surface.ROTATION_90 || rot == Surface.ROTATION_270
            val actualOrbPx = if (isRotated) (108f * dp).toInt() else orbPx
            val lp = orbTextureView.layoutParams as? LayoutParams
            if (lp != null && (lp.width != actualOrbPx || lp.height != actualOrbPx)) {
                lp.width = actualOrbPx
                lp.height = actualOrbPx
                lp.gravity = Gravity.CENTER
                orbTextureView.layoutParams = lp
            }
        }

        fun isTightWindow(): Boolean = tightWindowActive

        fun setMode(newMode: OrbMode) {
            mode = newMode
        }

        fun setTheme(theme: com.example.kora.ui.components.OrbColorTheme, autoCycle: Boolean = false) {
            glParams.colorTheme = theme
            glParams.autoColorCycle = autoCycle
            glParams.markDirty()
            orbTextureView.notifyParamsUpdated()
        }

        fun setAutoCycle(enabled: Boolean) {
            glParams.autoColorCycle = enabled
            glParams.markDirty()
            orbTextureView.notifyParamsUpdated()
        }

        fun startAnim() {
            animator?.cancel()
            lastFrameNs = System.nanoTime()
            isClosing = false
            isIsland = callScreenActive
            tightWindowActive = false
            islandProg = if (callScreenActive) 1f else 0f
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
                        dropVel += (-dropProg * 68f - dropVel * 13f) * dt
                        dropProg = (dropProg + dropVel * dt).coerceAtLeast(0f)
                        springScale += (0.18f - springScale) * (dt * 7.5f).coerceIn(0f, 1f)
                        smoothEnergy *= (1f - dt * 6f).coerceIn(0f, 1f)
                        alpha = (dropProg / 0.30f).coerceIn(0f, 1f)
                        applyTransforms()
                        if (dropProg <= 0.015f) {
                            val done = onCloseFinished
                            onCloseFinished = null
                            stopAnim()
                            done?.invoke()
                        }
                        return@addUpdateListener
                    }

                    // Silky underdamped drop-in spring: 2-3 gentle liquid bounces on open.
                    val dropAccel = (1f - dropProg) * 74f - dropVel * 7.6f
                    dropVel += dropAccel * dt
                    dropProg = (dropProg + dropVel * dt).coerceIn(0f, 1.16f)

                    // Smooth spring morph between 3D Liquid-Metal Orb (0f) and Dynamic Island pill (1f).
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

                    // Live audio RMS from mic (user) & speaker (agent) — identical vivid curve for both.
                    val userLvl = VoiceCallSession.userAudioLevel
                    val agentLvl = VoiceCallSession.agentAudioLevel
                    val liveLvl = maxOf(userLvl, agentLvl)
                    val targetEnergy = when (mode) {
                        OrbMode.Connecting -> (0.06f + userLvl * 0.85f).coerceIn(0f, 1f)
                        OrbMode.Listening, OrbMode.AgentSpeaking -> (0.14f + liveLvl * 0.92f).coerceIn(0f, 1f)
                    }
                    val rate = if (targetEnergy > smoothEnergy) 0.52f else 0.16f
                    smoothEnergy += (targetEnergy - smoothEnergy) * rate

                    // Second-order damped spring physics (exact same bounce for user & agent speech).
                    val targetScale = when (mode) {
                        OrbMode.Connecting -> 0.96f + smoothEnergy * 0.10f
                        OrbMode.Listening, OrbMode.AgentSpeaking -> 1.00f + smoothEnergy * 0.18f
                    }
                    val accel = (targetScale - springScale) * 110f - springVel * 9.2f
                    springVel += accel * dt
                    springScale = (springScale + springVel * dt).coerceIn(0.2f, 1.30f)

                    // Gently decay agent level so silence settles immediately between phrases.
                    VoiceCallSession.agentAudioLevel = (agentLvl - dt * 2.2f).coerceAtLeast(0f)

                    // Drive the new GLSL shader's separate user (bottom pearl lava) & agent (top wing lava) channels.
                    glParams.voiceMode = if (mode == OrbMode.Connecting) {
                        OrbVoiceMode.IDLE
                    } else {
                        OrbVoiceMode.LIVE
                    }
                    glParams.userAudioLevel = userLvl.coerceIn(0f, 1.25f)
                    glParams.agentAudioLevel = agentLvl.coerceIn(0f, 1.25f)
                    glParams.audioLevel = maxOf(userLvl, agentLvl).coerceIn(0f, 1.25f)
                    glParams.speed = 1.0f + smoothEnergy * 0.45f
                    glParams.lightningStrength = 1.0f
                    glParams.markDirty()
                    orbTextureView.notifyParamsUpdated()

                    applyTransforms()
                }
                start()
            }
        }

        private fun applyTransforms() {
            val dClamped = dropProg.coerceIn(0f, 1f)
            val iP = islandProg.coerceIn(0f, 1f)
            val orbAlive = (1f - iP).coerceIn(0f, 1f)
            val t = timeSec.toDouble()

            // Dual-harmonic organic idle float & sway on the orb.
            val idleSwayX = (sin(t * 1.15) * 0.72 + sin(t * 2.35 + 0.5) * 0.28).toFloat() * (3.0f * dp) * orbAlive
            val idleFloatY = (sin(t * 1.65 + 0.8) * 0.75 + cos(t * 3.10) * 0.25).toFloat() * (3.2f * dp) * orbAlive

            // Drop inward from the physical top camera edge for every display rotation.
            val orbOffsetX = when (displayRot) {
                Surface.ROTATION_90 -> (-68f * dp) * (1f - dropProg) + (12f * dp) * dClamped
                Surface.ROTATION_270 -> (68f * dp) * (1f - dropProg) - (12f * dp) * dClamped
                else -> 0f
            }
            val orbOffsetY = when (displayRot) {
                Surface.ROTATION_180 -> (78f * dp) * (1f - dropProg) - (6f * dp) * dClamped
                Surface.ROTATION_90, Surface.ROTATION_270 -> 0f
                else -> (-78f * dp) * (1f - dropProg) + (6f * dp) * dClamped
            }
            val pillTargetOffsetY = when (displayRot) {
                Surface.ROTATION_180 -> 54f * dp
                Surface.ROTATION_90, Surface.ROTATION_270 -> 0f
                else -> -54f * dp
            }

            // Smooth cross-scale + crossfade between the exact 3D GLSL orb and Dynamic Island pill.
            val orbAlpha = (1f - ((iP - 0.12f) / 0.58f)).coerceIn(0f, 1f)
            orbTextureView.alpha = orbAlpha
            orbTextureView.scaleX = (springScale * (1f - 0.36f * iP)).coerceAtLeast(0.05f)
            orbTextureView.scaleY = (springScale * (1f - 0.72f * iP)).coerceAtLeast(0.05f)
            orbTextureView.translationX = orbOffsetX * (1f - iP) + dragOffsetX + idleSwayX
            orbTextureView.translationY = orbOffsetY + (pillTargetOffsetY - orbOffsetY) * iP + dragOffsetY + idleFloatY
            orbTextureView.visibility = if (orbAlpha > 0.01f) View.VISIBLE else View.INVISIBLE

            val islandAlpha = ((iP - 0.18f) / 0.62f).coerceIn(0f, 1f)
            islandView.alpha = islandAlpha
            islandView.visibility = if (islandAlpha > 0.01f) View.VISIBLE else View.INVISIBLE
            if (islandAlpha > 0.01f) {
                val shouldTight = isIsland && iP > 0.94f && !isClosing
                if (shouldTight != tightWindowActive) {
                    tightWindowActive = shouldTight
                    onBoundsModeChanged(shouldTight)
                }
                islandView.updateState(
                    timeSec = timeSec,
                    smoothEnergy = smoothEnergy,
                    dropProg = dropProg,
                    islandProg = iP,
                    dragOffsetX = dragOffsetX,
                    dragOffsetY = dragOffsetY,
                    tightWindow = tightWindowActive,
                    displayRot = displayRot,
                )
            } else if (tightWindowActive) {
                tightWindowActive = false
                onBoundsModeChanged(false)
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
            if (callScreenActive) return
            if (tightWindowActive) {
                tightWindowActive = false
                onBoundsModeChanged(false)
            }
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
            if (tightWindowActive) {
                tightWindowActive = false
                onBoundsModeChanged(false)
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
            orbTextureView.releaseRenderer()
        }

        override fun onDetachedFromWindow() {
            stopAnim()
            super.onDetachedFromWindow()
        }

        override fun onInterceptTouchEvent(ev: MotionEvent?): Boolean = true

        override fun onTouchEvent(event: MotionEvent): Boolean {
            if (callScreenActive) return false
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    longPressed = false
                    dragged = false
                    downX = event.rawX
                    downY = event.rawY
                    downAtMs = SystemClock.uptimeMillis()
                    postDelayed(longPressRunnable, 550L)
                    springVel -= 2.4f
                    return true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = event.rawX - downX
                    val dy = event.rawY - downY
                    val slop = if (isIsland) (24f * dp) else dragSlopPx.toFloat()
                    if (!dragged && hypot(dx, dy) > slop) {
                        dragged = true
                        removeCallbacks(longPressRunnable)
                    }
                    if (dragged) {
                        dragOffsetX = (dx * 0.22f).coerceIn(-18f * dp, 18f * dp)
                        dragOffsetY = (dy * 0.18f).coerceIn(-12f * dp, 16f * dp)
                    }
                    return true
                }
                MotionEvent.ACTION_UP -> {
                    removeCallbacks(longPressRunnable)
                    if (dragged) {
                        dragged = false
                        if (!isIsland) collapseToIsland() else expandFromIsland()
                    } else if (!longPressed) {
                        val nowMs = SystemClock.uptimeMillis()
                        if (!isIsland && (nowMs - lastOrbTapAtMs) < 280L) {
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
                    val elapsed = SystemClock.uptimeMillis() - downAtMs
                    dragged = false
                    // ColorOS/SystemUI can cancel taps near the status bar edge; still expand on quick tap.
                    if (isIsland && !longPressed && elapsed < 380L) {
                        expandFromIsland()
                    }
                    return true
                }
            }
            return super.onTouchEvent(event)
        }
    }

    /** Sleek iPhone 18 Pro Max OLED capsule with 3-layer flowing liquid silk ribbon waves. */
    internal class IslandPillView(context: Context) : View(context) {
        private val dp = context.resources.displayMetrics.density
        private var timeSec = 0f
        private var smoothEnergy = 0.08f
        private var dropProg = 0f
        private var islandProg = 0f
        private var dragOffsetX = 0f
        private var dragOffsetY = 0f
        private var tightWindow = false
        private var displayRot = Surface.ROTATION_0

        private val pillPath = Path()
        private val ribbonPath = Path()
        private val pillRect = RectF()
        private val bloomRect = RectF()
        private val bodyPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF000000.toInt() }
        private val sheenPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val rimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 0.8f * dp
        }
        private val addXfer = PorterDuffXfermode(PorterDuff.Mode.ADD)

        fun updateState(
            timeSec: Float,
            smoothEnergy: Float,
            dropProg: Float,
            islandProg: Float,
            dragOffsetX: Float,
            dragOffsetY: Float,
            tightWindow: Boolean,
            displayRot: Int = Surface.ROTATION_0,
        ) {
            this.timeSec = timeSec
            this.smoothEnergy = smoothEnergy
            this.dropProg = dropProg
            this.islandProg = islandProg
            this.dragOffsetX = dragOffsetX
            this.dragOffsetY = dragOffsetY
            this.tightWindow = tightWindow
            this.displayRot = displayRot
            invalidate()
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val isRotated = displayRot == Surface.ROTATION_90 || displayRot == Surface.ROTATION_270
            val halfW = (54f + smoothEnergy * 3f) * dp * (0.72f + 0.28f * islandProg)
            val halfH = (16f + smoothEnergy * 0.75f) * dp * (0.85f + 0.15f * islandProg)
            val cx = if (tightWindow || !isRotated) {
                width / 2f + dragOffsetX
            } else if (displayRot == Surface.ROTATION_90) {
                (-halfH * 0.8f) + (24f * dp + halfH * 0.8f) * dropProg + dragOffsetX
            } else {
                width + (halfH * 0.8f) - (24f * dp + halfH * 0.8f) * dropProg + dragOffsetX
            }
            val cy = if (tightWindow || isRotated) {
                height / 2f + dragOffsetY
            } else if (displayRot == Surface.ROTATION_180) {
                height + (halfH * 0.8f) - (24f * dp + halfH * 0.8f) * dropProg + dragOffsetY
            } else {
                (-halfH * 0.8f) + (24f * dp + halfH * 0.8f) * dropProg + dragOffsetY
            }

            pillRect.set(cx - halfW, cy - halfH, cx + halfW, cy + halfH)
            pillPath.reset()
            pillPath.addRoundRect(pillRect, halfH, halfH, Path.Direction.CW)

            val saveCount = canvas.save()
            val rotDeg = contentRotationFor(displayRot)
            if (rotDeg != 0f) {
                canvas.rotate(rotDeg, cx, cy)
            }
            canvas.clipPath(pillPath)
            canvas.drawRect(cx - halfW - 2f, cy - halfH - 2f, cx + halfW + 2f, cy + halfH + 2f, bodyPaint)
            drawSilkWave(canvas, cx, cy, halfW, halfH, timeSec.toDouble())
            canvas.restoreToCount(saveCount)

            val rimSave = canvas.save()
            if (rotDeg != 0f) {
                canvas.rotate(rotDeg, cx, cy)
            }
            rimPaint.shader = LinearGradient(
                cx, cy - halfH, cx, cy + halfH,
                intArrayOf(0x28FFFFFF, 0x16DCEBFF, 0x36FFFFFF),
                floatArrayOf(0f, 0.5f, 1f),
                Shader.TileMode.CLAMP,
            )
            canvas.drawPath(pillPath, rimPaint)
            canvas.restoreToCount(rimSave)
        }

        private fun drawSilkWave(canvas: Canvas, cx: Float, cy: Float, halfW: Float, halfH: Float, t: Double) {
            val hue = (timeSec * 72f) % 360f
            fun hsv(deg: Float, sat: Float, v: Float, a: Int): Int =
                Color.HSVToColor(a, floatArrayOf(((deg % 360f) + 360f) % 360f, sat, v))

            val layer = canvas.saveLayer(cx - halfW, cy - halfH, cx + halfW, cy + halfH, null)
            val prevXfer = sheenPaint.xfermode
            sheenPaint.xfermode = addXfer

            val energyBoost = 0.28f + smoothEnergy * 0.72f
            val ribbonSpanW = halfW * 1.84f
            val samples = 44

            val bloomX = cx + sin(t * 1.9).toFloat() * halfW * 0.28f
            bloomRect.set(bloomX - halfW * 0.72f, cy - halfH * 1.15f, bloomX + halfW * 0.72f, cy + halfH * 1.15f)
            sheenPaint.shader = RadialGradient(
                bloomX, cy, halfW * 0.68f,
                intArrayOf(
                    hsv(hue + 210f, 0.95f, 1f, (76f * energyBoost).toInt().coerceIn(0, 120)),
                    Color.TRANSPARENT,
                ),
                floatArrayOf(0f, 1f),
                Shader.TileMode.CLAMP,
            )
            canvas.drawOval(bloomRect, sheenPaint)

            val palette = floatArrayOf(192f, 268f, 336f)
            val speeds = doubleArrayOf(3.1, -2.5, 4.0)
            val freqs = doubleArrayOf(2.1, 2.7, 1.8)
            val phases = doubleArrayOf(0.0, 1.9, 3.6)

            for (i in 0..2) {
                val baseAmp = halfH * (0.34f + i * 0.06f) * (0.48f + smoothEnergy * 0.62f)
                val thickBase = halfH * (0.28f - i * 0.04f) * (0.55f + smoothEnergy * 0.45f)
                ribbonPath.reset()
                for (s in 0..samples) {
                    val nx = s.toFloat() / samples
                    val x = cx + (nx - 0.5f) * ribbonSpanW
                    val env = sin(nx * Math.PI).coerceAtLeast(0.0).pow(1.45).toFloat()
                    val yCenter = sin(nx * Math.PI * freqs[i] + t * speeds[i] + phases[i]).toFloat() * baseAmp * env
                    val y = cy + yCenter - thickBase * env
                    if (s == 0) ribbonPath.moveTo(x, y) else ribbonPath.lineTo(x, y)
                }
                for (s in samples downTo 0) {
                    val nx = s.toFloat() / samples
                    val x = cx + (nx - 0.5f) * ribbonSpanW
                    val env = sin(nx * Math.PI).coerceAtLeast(0.0).pow(1.45).toFloat()
                    val yCenter = sin(nx * Math.PI * freqs[i] + t * speeds[i] + phases[i]).toFloat() * baseAmp * env
                    val y = cy + yCenter + thickBase * env
                    ribbonPath.lineTo(x, y)
                }
                ribbonPath.close()

                val rHue = hue + palette[i]
                val ribAlpha = (255f * (0.68f + smoothEnergy * 0.28f)).toInt().coerceIn(0, 240)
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
                canvas.drawPath(ribbonPath, sheenPaint)
            }

            val coreShiftX = sin(t * 2.4).toFloat() * halfW * 0.20f
            bloomRect.set(
                cx + coreShiftX - halfW * 0.44f, cy - halfH * 0.24f,
                cx + coreShiftX + halfW * 0.44f, cy + halfH * 0.24f,
            )
            sheenPaint.shader = RadialGradient(
                cx + coreShiftX, cy, halfW * 0.42f,
                intArrayOf(
                    Color.argb((255f * (0.65f + smoothEnergy * 0.32f)).toInt().coerceIn(0, 245), 255, 255, 255),
                    Color.TRANSPARENT,
                ),
                floatArrayOf(0f, 1f),
                Shader.TileMode.CLAMP,
            )
            canvas.drawOval(bloomRect, sheenPaint)

            sheenPaint.xfermode = prevXfer
            canvas.restoreToCount(layer)
        }
    }
}
