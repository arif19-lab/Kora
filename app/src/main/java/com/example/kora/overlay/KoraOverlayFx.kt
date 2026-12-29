package com.example.kora.overlay

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import android.view.animation.LinearInterpolator
import android.view.animation.OvershootInterpolator
import android.view.animation.PathInterpolator
import com.example.kora.R

/**
 * Exact Hover/Mika-grade non-blocking visual FX:
 *  - Full-screen outer-edge sky-cyan glow + 3-stop ice-blue laser band (650ms)
 *  - Single expanding ripple ring + amber filled/stroked reticle + colored label pill (800ms)
 *  - Coral red alert pill for confirmations (1200ms)
 */
object KoraOverlayFx {
    private val mainHandler = Handler(Looper.getMainLooper())
    private var wm: WindowManager? = null
    private var view: FxView? = null
    private var appContext: Context? = null

    private val idleDetachRunnable = Runnable { detachNow() }
    private var keepAliveUntilMs = 0L

    fun attach(context: Context) {
        appContext = context.applicationContext
        // Do NOT mount a permanent full-screen overlay while idle — Android 12+ blocks touches
        // on Gmail account switchers, permission dialogs, and security panels when obscured.
    }

    fun detach() {
        mainHandler.post {
            mainHandler.removeCallbacks(idleDetachRunnable)
            keepAliveUntilMs = 0L
            detachNow()
        }
    }

    private fun detachNow() {
        val v = view
        if (v != null && wm != null) {
            runCatching { wm?.removeView(v) }
        }
        view = null
        wm = null
        keepAliveUntilMs = 0L
    }

    private fun scheduleIdleDetach(delayMs: Long) {
        val now = android.os.SystemClock.uptimeMillis()
        val target = now + delayMs
        // Never shorten an active timed visual_scan when shorter tap/swipe FX fire.
        if (target < keepAliveUntilMs) return
        keepAliveUntilMs = target
        mainHandler.removeCallbacks(idleDetachRunnable)
        mainHandler.postDelayed(idleDetachRunnable, delayMs)
    }

    fun showScan(durationMs: Long = 650L) {
        mainHandler.post {
            ensureView()?.triggerScan(durationMs)
            scheduleIdleDetach(durationMs + 250L)
        }
    }

    fun stopScan() {
        mainHandler.post {
            keepAliveUntilMs = 0L
            view?.cancelScan()
            scheduleIdleDetach(180L)
        }
    }

    fun showWakePulse(durationMs: Long = 1_150L) {
        mainHandler.post {
            ensureView()?.triggerWakePulse(durationMs)
            scheduleIdleDetach(durationMs + 250L)
        }
    }

    fun showTarget(bounds: Rect, label: String, color: Int = COLOR_AMBER, durationMs: Long = 800L) {
        val copy = Rect(bounds)
        mainHandler.post {
            ensureView()?.moveCursorAndClick(copy.exactCenterX(), copy.exactCenterY())
            scheduleIdleDetach(3_250L)
        }
    }

    fun showSwipe(x1: Float, y1: Float, x2: Float, y2: Float, durationMs: Long = 320L) {
        mainHandler.post {
            ensureView()?.moveCursorSwipe(x1, y1, x2, y2, durationMs)
            scheduleIdleDetach(durationMs + 2_050L)
        }
    }

    fun showConfirm(label: String) {
        mainHandler.post {
            ensureView()?.triggerConfirm(label.trim().take(30).ifEmpty { "CONFIRM" })
            scheduleIdleDetach(1_400L)
        }
    }

    private const val COLOR_CYAN = 0xFF38BDF8.toInt()
    private const val COLOR_ICE = 0xFFBAE6FD.toInt()
    private const val COLOR_AMBER = 0xFFF59E0B.toInt()
    private const val COLOR_RED = 0xFFEF4444.toInt()

    private fun ensureView(): FxView? {
        val ctx = appContext ?: return null
        if (!Settings.canDrawOverlays(ctx)) return null
        view?.let { return it }
        val manager = ctx.getSystemService(WindowManager::class.java) ?: return null
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            // Stay below Android 12+ maximumObscuringOpacityForTouch (0.8f) even while animating.
            alpha = 0.79f
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }
        val fx = FxView(ctx)
        return runCatching {
            manager.addView(fx, params)
            wm = manager
            view = fx
            fx
        }.getOrNull()
    }

    private class FxView(context: Context) : View(context) {
        private val dp = context.resources.displayMetrics.density

        private var scanActive = false
        private var scanProgress = -0.25f
        private var prevScanProgress = -0.25f
        private var scanGoingDown = true
        private var scanStartedMs = 0L
        private var scanTotalMs = 650L
        private var wakePulseActive = false
        private var wakePulseProg = 0f
        private var wakePulseLastNs = 0L
        private var wakePulseInitDone = false
        private var wakePulseAnim: ValueAnimator? = null
        private val wakePaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val wakePetalRect = RectF()
        // Live physics state per particle: [x, y, vx, vy, sizeDp, colorIdx, kind(0=marble,1=petal,2=sand), rotDeg, spin, squash]
        private val wakeParticles: Array<FloatArray> = Array(18 + 20 + 42) { FloatArray(10) }
        private val wakeRnd = java.util.Random(2026L)
        private val scanPath = android.graphics.Path()
        private val scanRect = RectF()
        private val scanRotMatrix = android.graphics.Matrix()
        private val scanGlowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
        }
        private val scanCornerRadii = FloatArray(8)
        private val scanColors = intArrayOf(
            0xFF22D3EE.toInt(), // cyan
            0xFF3B82F6.toInt(), // sapphire
            0xFF8B5CF6.toInt(), // violet
            0xFFEC4899.toInt(), // magenta
            0xFFFB7185.toInt(), // coral
            0xFFFBBF24.toInt(), // amber
            0xFF22D3EE.toInt(), // loop cleanly
        )

        private var targetActive = false
        private var targetRect: RectF? = null
        private var targetLabel = ""
        private var targetColor = COLOR_AMBER
        private var targetPulse = 0f

        private var confirmActive = false
        private var confirmLabel = ""
        private var confirmAlpha = 0f

        // Joyride/Skydive 3D cursor (R.drawable.kora_cursor, 44dp, tip at 4dp,4dp, edge-flip, double-ring pulse).
        private val glideInterp = PathInterpolator(0.2f, 0f, 0.15f, 1f)
        private val pressOvershoot = OvershootInterpolator(2f)
        private val cursorSizePx = (44f * dp).toInt()
        private val cursorPivotPx = 4f * dp
        private val cursorBitmap = BitmapFactory.decodeResource(context.resources, R.drawable.kora_cursor)?.let {
            android.graphics.Bitmap.createScaledBitmap(it, cursorSizePx, cursorSizePx, true)
        }
        private val cursorBitmapPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
            setShadowLayer(2.5f * dp, 0f, 1f * dp, 0xBD10142C.toInt())
        }
        private val pulseInkPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            color = 0xFF161522.toInt()
            strokeWidth = 5f * dp
        }
        private val pulseWhitePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            color = Color.WHITE
            strokeWidth = 3f * dp
        }

        private var cursorVisible = false
        private var cursorAlpha = 0f
        private var cursorX = -1f
        private var cursorY = -1f
        private var cursorScaleX = 1f
        private var cursorScaleY = 1f
        private var cursorRipple = 0f
        private var cursorRippleActive = false
        private var cursorMoveAnim: ValueAnimator? = null
        private var cursorClickAnim: ValueAnimator? = null
        private var cursorFadeAnim: ValueAnimator? = null
        private val hideCursorRunnable = Runnable {
            cursorFadeAnim?.cancel()
            cursorFadeAnim = ValueAnimator.ofFloat(cursorAlpha, 0f).apply {
                duration = 320L
                addUpdateListener {
                    cursorAlpha = it.animatedValue as Float
                    if (cursorAlpha <= 0.01f) cursorVisible = false
                    invalidate()
                }
                start()
            }
        }

        private val edgePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 6f * dp
            color = withAlpha(COLOR_CYAN, 0.85f)
        }
        private val tintPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = withAlpha(COLOR_CYAN, 0.10f)
        }
        private val laserPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val ripplePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 2.5f * dp
        }
        private val targetFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
        }
        private val targetStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 2.5f * dp
        }
        private val pillBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
        }
        private val pillBorderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 1f * dp
            color = withAlpha(Color.WHITE, 0.50f)
        }
        private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_SP,
                11f,
                context.resources.displayMetrics,
            )
            isFakeBoldText = true
        }

        private var scanAnim: ValueAnimator? = null
        private var targetAnim: ValueAnimator? = null
        private var confirmAnim: ValueAnimator? = null
        private val hideScan = Runnable { scanAnim?.cancel(); scanActive = false; invalidate() }
        private val hideTarget = Runnable { targetAnim?.cancel(); targetActive = false; invalidate() }
        private val hideConfirm = Runnable { confirmAnim?.cancel(); confirmActive = false; invalidate() }

        fun triggerScan(durationMs: Long) {
            val now = android.os.SystemClock.uptimeMillis()
            val requestedMs = durationMs.coerceAtLeast(300L)
            if (scanActive) {
                val remainingMs = (scanStartedMs + scanTotalMs) - now
                // Keep a longer active timed scan running when quick 650ms screen_look calls fire.
                if (remainingMs > requestedMs) return
            }
            removeCallbacks(hideScan)
            scanAnim?.cancel()
            scanActive = true
            scanStartedMs = now
            scanTotalMs = requestedMs
            prevScanProgress = -0.25f
            scanGoingDown = true
            val sweepMs = if (scanTotalMs > 1_500L) 1_400L else scanTotalMs
            scanAnim = ValueAnimator.ofFloat(-0.25f, 1.05f).apply {
                duration = sweepMs
                repeatCount = if (scanTotalMs > 1_500L) ValueAnimator.INFINITE else 0
                repeatMode = ValueAnimator.REVERSE
                interpolator = LinearInterpolator()
                addUpdateListener {
                    val next = it.animatedValue as Float
                    scanGoingDown = next >= prevScanProgress
                    prevScanProgress = next
                    scanProgress = next
                    invalidate()
                }
                start()
            }
            postDelayed(hideScan, scanTotalMs + 30L)
        }

        fun cancelScan() {
            removeCallbacks(hideScan)
            scanAnim?.cancel()
            scanActive = false
            invalidate()
        }

        fun triggerWakePulse(durationMs: Long) {
            wakePulseAnim?.cancel()
            wakePulseActive = true
            wakePulseProg = 0f
            wakePulseInitDone = false
            wakePulseLastNs = System.nanoTime()
            wakePulseAnim = ValueAnimator.ofFloat(0f, 1f).apply {
                duration = durationMs.coerceIn(500L, 1_500L)
                interpolator = android.view.animation.PathInterpolator(0.42f, 0f, 0.58f, 1f)
                addUpdateListener {
                    wakePulseProg = it.animatedValue as Float
                    invalidate()
                }
                addListener(object : android.animation.AnimatorListenerAdapter() {
                    override fun onAnimationEnd(animation: android.animation.Animator) {
                        wakePulseActive = false
                        invalidate()
                    }
                })
                start()
            }
        }

        private fun initWakeParticles(w: Float, h: Float) {
            val cx = w / 2f
            val cy = h / 2f
            val scale = dp
            for (i in wakeParticles.indices) {
                val pt = wakeParticles[i]
                val kind = when {
                    i < 18 -> 0f
                    i < 38 -> 1f
                    else -> 2f
                }
                val angle = (wakeRnd.nextFloat() * Math.PI * 2.0).toFloat()
                val speedPx = when (kind) {
                    0f -> (520f + wakeRnd.nextFloat() * 580f) * scale
                    1f -> (360f + wakeRnd.nextFloat() * 480f) * scale
                    else -> (240f + wakeRnd.nextFloat() * 680f) * scale
                }
                pt[0] = cx
                pt[1] = cy
                pt[2] = kotlin.math.cos(angle.toDouble()).toFloat() * speedPx
                pt[3] = kotlin.math.sin(angle.toDouble()).toFloat() * speedPx - (if (kind == 0f) 240f else 150f) * scale
                pt[4] = when (kind) {
                    0f -> 9.0f + wakeRnd.nextFloat() * 10.5f
                    1f -> 7.5f + wakeRnd.nextFloat() * 8.0f
                    else -> 2.0f + wakeRnd.nextFloat() * 3.0f
                }
                pt[5] = wakeRnd.nextInt(6).toFloat()
                pt[6] = kind
                pt[7] = Math.toDegrees(angle.toDouble()).toFloat()
                pt[8] = (wakeRnd.nextFloat() - 0.5f) * 440f
                pt[9] = 0f
            }
            wakePulseInitDone = true
        }

        fun triggerTarget(bounds: Rect, badge: String, color: Int, durationMs: Long) {
            removeCallbacks(hideTarget)
            targetAnim?.cancel()
            val pad = 8f * dp
            targetRect = RectF(
                (bounds.left - pad).coerceAtLeast(0f),
                (bounds.top - pad).coerceAtLeast(0f),
                bounds.right + pad,
                bounds.bottom + pad,
            )
            targetLabel = badge
            targetColor = color
            targetActive = true
            targetPulse = 0f
            targetAnim = ValueAnimator.ofFloat(0f, 1f).apply {
                duration = 600L
                repeatCount = ValueAnimator.INFINITE
                interpolator = LinearInterpolator()
                addUpdateListener {
                    targetPulse = it.animatedValue as Float
                    invalidate()
                }
                start()
            }
            postDelayed(hideTarget, durationMs)
        }

        fun moveCursorAndClick(targetX: Float, targetY: Float) {
            removeCallbacks(hideCursorRunnable)
            cursorFadeAnim?.cancel()
            cursorMoveAnim?.cancel()
            cursorClickAnim?.cancel()

            if (!cursorVisible || cursorX < 0f || cursorY < 0f) {
                cursorX = if (width > 0) width * 0.38f else targetX
                cursorY = if (height > 0) height / 3f else targetY + 120f * dp
            }
            val startX = cursorX
            val startY = cursorY
            cursorVisible = true
            cursorAlpha = 1f
            cursorScaleX = 1f
            cursorScaleY = 1f

            cursorMoveAnim = ValueAnimator.ofFloat(0f, 1f).apply {
                duration = 260L
                interpolator = glideInterp
                addUpdateListener {
                    val t = it.animatedValue as Float
                    cursorX = startX + (targetX - startX) * t
                    cursorY = startY + (targetY - startY) * t
                    invalidate()
                }
                start()
            }
            postDelayed({ triggerCursorClickPulse() }, 210L)
            postDelayed(hideCursorRunnable, 2_800L)
        }

        fun moveCursorSwipe(x1: Float, y1: Float, x2: Float, y2: Float, durationMs: Long) {
            removeCallbacks(hideCursorRunnable)
            cursorFadeAnim?.cancel()
            cursorMoveAnim?.cancel()
            cursorVisible = true
            cursorAlpha = 1f
            cursorX = x1
            cursorY = y1
            cursorScaleX = 0.88f
            cursorScaleY = 0.82f
            cursorMoveAnim = ValueAnimator.ofFloat(0f, 1f).apply {
                duration = durationMs.coerceIn(160L, 650L)
                interpolator = glideInterp
                addUpdateListener {
                    val t = it.animatedValue as Float
                    cursorX = x1 + (x2 - x1) * t
                    cursorY = y1 + (y2 - y1) * t
                    if (t >= 0.99f) {
                        cursorScaleX = 1f
                        cursorScaleY = 1f
                    }
                    invalidate()
                }
                start()
            }
            postDelayed(hideCursorRunnable, durationMs + 1_600L)
        }

        private fun triggerCursorClickPulse() {
            cursorClickAnim?.cancel()
            cursorRippleActive = true
            cursorClickAnim = ValueAnimator.ofFloat(0f, 1f).apply {
                duration = 310L
                addUpdateListener {
                    val t = it.animatedValue as Float
                    cursorRipple = t
                    val bounce = pressOvershoot.getInterpolation((t / 0.65f).coerceIn(0f, 1f))
                    cursorScaleX = 0.82f + (1f - 0.82f) * bounce
                    cursorScaleY = 0.74f + (1f - 0.74f) * bounce
                    if (t >= 0.99f) {
                        cursorScaleX = 1f
                        cursorScaleY = 1f
                        cursorRippleActive = false
                    }
                    invalidate()
                }
                start()
            }
        }

        fun triggerConfirm(label: String) {
            removeCallbacks(hideConfirm)
            confirmAnim?.cancel()
            confirmLabel = label
            confirmActive = true
            confirmAnim = ValueAnimator.ofFloat(1f, 0f).apply {
                duration = 1200L
                addUpdateListener {
                    confirmAlpha = it.animatedValue as Float
                    invalidate()
                }
                start()
            }
            postDelayed(hideConfirm, 1220L)
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val w = width.toFloat()
            val h = height.toFloat()

            if (wakePulseActive) {
                val p = wakePulseProg.coerceIn(0f, 1f)
                val maxR = kotlin.math.hypot(w.toDouble(), h.toDouble()).toFloat() * 1.22f
                val originX = w
                val originY = 0f

                // 3 staggered multi-layer Liquid Glass EVEN_ODD wipes matching the Orb's exact smoky-silver glass palette.
                val layerDelays = floatArrayOf(0f, 0.11f, 0.22f)
                val layerTopAlphas = floatArrayOf(0.58f, 0.42f, 0.30f)
                val layerRimWidths = floatArrayOf(5.5f, 3.8f, 2.4f)

                for (i in 0..2) {
                    val lp = ((p - layerDelays[i]) / (1f - layerDelays[i])).coerceIn(0f, 1f)
                    if (lp <= 0f) continue
                    val radius = lp * maxR
                    val fadeOut = (1f - lp * 0.62f).coerceIn(0f, 1f)
                    val a = layerTopAlphas[i] * fadeOut

                    scanPath.reset()
                    scanPath.fillType = android.graphics.Path.FillType.EVEN_ODD
                    scanPath.addRect(0f, 0f, w, h, android.graphics.Path.Direction.CW)
                    scanPath.addCircle(originX, originY, radius, android.graphics.Path.Direction.CW)

                    val wSave = canvas.save()
                    canvas.clipPath(scanPath)
                    wakePaint.style = Paint.Style.FILL
                    wakePaint.shader = LinearGradient(
                        w, 0f, 0f, h,
                        intArrayOf(
                            withAlpha(0xFF0A0D14.toInt(), a * 0.85f),
                            withAlpha(0xFF1C2330.toInt(), a * 0.90f),
                            withAlpha(0xFF94A3B8.toInt(), a * 0.62f),
                            withAlpha(0xFFE2ECF8.toInt(), a * 0.72f),
                        ),
                        floatArrayOf(0f, 0.32f, 0.68f, 1f),
                        Shader.TileMode.CLAMP,
                    )
                    canvas.drawRect(0f, 0f, w, h, wakePaint)
                    canvas.restoreToCount(wSave)
                    scanPath.fillType = android.graphics.Path.FillType.WINDING

                    // Thick frosted glass meniscus + sharp white specular edge along each expanding layer.
                    if (radius > 2f) {
                        val edgeEnv = kotlin.math.sin(lp * Math.PI).toFloat().coerceIn(0f, 1f)
                        wakePaint.style = Paint.Style.STROKE
                        wakePaint.shader = null
                        wakePaint.strokeWidth = (22f - i * 5f) * dp * edgeEnv + 2f * dp
                        wakePaint.color = withAlpha(0xFFC8DAEE.toInt(), (0.48f - i * 0.10f) * edgeEnv)
                        canvas.drawCircle(originX, originY, radius, wakePaint)

                        wakePaint.strokeWidth = layerRimWidths[i] * dp * edgeEnv + 0.8f * dp
                        wakePaint.color = withAlpha(Color.WHITE, (0.96f - i * 0.14f) * edgeEnv)
                        canvas.drawCircle(originX, originY, radius, wakePaint)
                        wakePaint.style = Paint.Style.FILL
                    }
                }
                wakePaint.shader = null
            }

            if (scanActive) {
                val elapsedMs = (android.os.SystemClock.uptimeMillis() - scanStartedMs).coerceAtLeast(0L)
                val envelope = if (scanTotalMs > 1_500L) {
                    val fadeIn = (elapsedMs / 350f).coerceIn(0f, 1f)
                    val fadeOut = ((scanTotalMs - elapsedMs) / 450f).coerceIn(0f, 1f)
                    minOf(fadeIn, fadeOut)
                } else {
                    val norm = ((scanProgress + 0.25f) / 1.30f).coerceIn(0f, 1f)
                    kotlin.math.sin(norm * Math.PI).toFloat().coerceIn(0f, 1f)
                }
                val rotDeg = (elapsedMs / 1000f) * 140f

                // Auto-detect exact physical rounded display corners on ANY Android 12+ phone (safe fallback below 12).
                val fallbackR = 28f * dp
                val tl: Float
                val tr: Float
                val br: Float
                val bl: Float
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    val insets = rootWindowInsets
                    tl = insets?.getRoundedCorner(android.view.RoundedCorner.POSITION_TOP_LEFT)?.radius?.toFloat()?.takeIf { it > 0f } ?: fallbackR
                    tr = insets?.getRoundedCorner(android.view.RoundedCorner.POSITION_TOP_RIGHT)?.radius?.toFloat()?.takeIf { it > 0f } ?: fallbackR
                    br = insets?.getRoundedCorner(android.view.RoundedCorner.POSITION_BOTTOM_RIGHT)?.radius?.toFloat()?.takeIf { it > 0f } ?: fallbackR
                    bl = insets?.getRoundedCorner(android.view.RoundedCorner.POSITION_BOTTOM_LEFT)?.radius?.toFloat()?.takeIf { it > 0f } ?: fallbackR
                } else {
                    tl = fallbackR; tr = fallbackR; br = fallbackR; bl = fallbackR
                }

                // Clip scan veil & beam strictly to the phone's real rounded screen shape.
                scanCornerRadii[0] = tl; scanCornerRadii[1] = tl
                scanCornerRadii[2] = tr; scanCornerRadii[3] = tr
                scanCornerRadii[4] = br; scanCornerRadii[5] = br
                scanCornerRadii[6] = bl; scanCornerRadii[7] = bl
                scanRect.set(0f, 0f, w, h)
                scanPath.reset()
                scanPath.addRoundRect(scanRect, scanCornerRadii, android.graphics.Path.Direction.CW)

                val clipSave = canvas.save()
                canvas.clipPath(scanPath)

                // Soft iridescent ambient tint veil.
                tintPaint.color = withAlpha(0xFF6366F1.toInt(), 0.055f * envelope)
                canvas.drawRect(0f, 0f, w, h, tintPaint)

                // Smooth curved liquid-aurora scan wave bowing forward (top->bottom, then bottom->top).
                val bandH = h * 0.28f
                val dir = if (scanGoingDown) 1f else -1f
                val leadY = if (scanGoingDown) h * scanProgress + bandH else h * scanProgress
                val archH = 54f * dp * dir
                val trailY = leadY - bandH * dir
                val midX = w / 2f

                // Filled curved aurora curtain.
                domePathScanReset(scanPath, w, trailY, leadY, archH)
                laserPaint.shader = LinearGradient(
                    0f, trailY, 0f, leadY + archH * 0.5f,
                    intArrayOf(
                        Color.TRANSPARENT,
                        withAlpha(0xFF6366F1.toInt(), 0.14f * envelope),
                        withAlpha(0xFFA855F7.toInt(), 0.28f * envelope),
                        withAlpha(0xFFEC4899.toInt(), 0.34f * envelope),
                        withAlpha(0xFF38BDF8.toInt(), 0.42f * envelope),
                    ),
                    floatArrayOf(0f, 0.34f, 0.62f, 0.84f, 1f),
                    Shader.TileMode.CLAMP,
                )
                canvas.drawPath(scanPath, laserPaint)

                // Crisp glowing rounded leading-edge arc across the center.
                scanPath.reset()
                scanPath.moveTo(0f, leadY)
                scanPath.quadTo(midX, leadY + archH, w, leadY)
                scanGlowPaint.shader = LinearGradient(
                    0f, leadY, w, leadY,
                    intArrayOf(
                        Color.TRANSPARENT,
                        withAlpha(0xFF38BDF8.toInt(), 0.72f * envelope),
                        withAlpha(Color.WHITE, 0.96f * envelope),
                        withAlpha(0xFFEC4899.toInt(), 0.78f * envelope),
                        Color.TRANSPARENT,
                    ),
                    floatArrayOf(0f, 0.22f, 0.5f, 0.78f, 1f),
                    Shader.TileMode.CLAMP,
                )
                scanGlowPaint.strokeWidth = 6.5f * dp
                scanGlowPaint.alpha = (110f * envelope).toInt().coerceIn(0, 140)
                canvas.drawPath(scanPath, scanGlowPaint)
                scanGlowPaint.strokeWidth = 2.6f * dp
                scanGlowPaint.alpha = (245f * envelope).toInt().coerceIn(0, 255)
                canvas.drawPath(scanPath, scanGlowPaint)

                // Restore the rounded-screen border path before drawing the wide rotating inner edge aura.
                scanCornerRadii[0] = tl; scanCornerRadii[1] = tl
                scanCornerRadii[2] = tr; scanCornerRadii[3] = tr
                scanCornerRadii[4] = br; scanCornerRadii[5] = br
                scanCornerRadii[6] = bl; scanCornerRadii[7] = bl
                scanRect.set(0f, 0f, w, h)
                scanPath.reset()
                scanPath.addRoundRect(scanRect, scanCornerRadii, android.graphics.Path.Direction.CW)

                // Wide feathered rotating Apple-Intelligence-style inner edge glow (zero clipped corners!).
                val sweep = android.graphics.SweepGradient(w / 2f, h / 2f, scanColors, null)
                scanRotMatrix.setRotate(rotDeg, w / 2f, h / 2f)
                sweep.setLocalMatrix(scanRotMatrix)
                scanGlowPaint.shader = sweep

                val auraW = 22f * dp
                scanGlowPaint.strokeWidth = auraW
                scanGlowPaint.alpha = (88f * envelope).toInt().coerceIn(0, 110)
                canvas.drawPath(scanPath, scanGlowPaint)

                val midW = 10f * dp
                scanGlowPaint.strokeWidth = midW
                scanGlowPaint.alpha = (155f * envelope).toInt().coerceIn(0, 180)
                canvas.drawPath(scanPath, scanGlowPaint)

                // Crisp inset border rim right inside the glass bezel so colors never clip on any phone.
                val rimW = 3.8f * dp
                val rimInset = rimW / 2f + 0.5f * dp
                scanCornerRadii[0] = (tl - rimInset).coerceAtLeast(0f); scanCornerRadii[1] = scanCornerRadii[0]
                scanCornerRadii[2] = (tr - rimInset).coerceAtLeast(0f); scanCornerRadii[3] = scanCornerRadii[2]
                scanCornerRadii[4] = (br - rimInset).coerceAtLeast(0f); scanCornerRadii[5] = scanCornerRadii[4]
                scanCornerRadii[6] = (bl - rimInset).coerceAtLeast(0f); scanCornerRadii[7] = scanCornerRadii[6]
                scanRect.set(rimInset, rimInset, w - rimInset, h - rimInset)
                scanPath.reset()
                scanPath.addRoundRect(scanRect, scanCornerRadii, android.graphics.Path.Direction.CW)
                scanGlowPaint.strokeWidth = rimW
                scanGlowPaint.alpha = (235f * envelope).toInt().coerceIn(0, 245)
                canvas.drawPath(scanPath, scanGlowPaint)

                canvas.restoreToCount(clipSave)
            }

            if (confirmActive && confirmAlpha > 0.01f) {
                val msg = "CONFIRM: $confirmLabel"
                val tw = textPaint.measureText(msg)
                val pillH = 28f * dp
                val pillW = tw + 24f * dp
                val pillLeft = (w - pillW) / 2f
                val pillTop = 52f * dp
                val pillRect = RectF(pillLeft, pillTop, pillLeft + pillW, pillTop + pillH)
                pillBgPaint.color = withAlpha(COLOR_RED, confirmAlpha)
                textPaint.alpha = (confirmAlpha * 255f).toInt().coerceIn(0, 255)
                canvas.drawRoundRect(pillRect, pillH / 2f, pillH / 2f, pillBgPaint)
                val textY = pillRect.centerY() - (textPaint.descent() + textPaint.ascent()) / 2f
                canvas.drawText(msg, pillRect.left + 12f * dp, textY, textPaint)
            }

            if (cursorVisible && cursorAlpha > 0.01f && cursorBitmap != null) {
                val loc = IntArray(2)
                getLocationOnScreen(loc)
                val drawX = cursorX - loc[0].toFloat()
                val drawY = cursorY - loc[1].toFloat()

                // Joyride double-ring expanding pulse (ink outer + white inner).
                if (cursorRippleActive) {
                    val radius = (0.25f + 0.75f * cursorRipple) * 27f * dp
                    val pAlpha = ((1f - cursorRipple) * cursorAlpha * 255f).toInt().coerceIn(0, 255)
                    pulseInkPaint.alpha = pAlpha
                    pulseWhitePaint.alpha = pAlpha
                    canvas.drawCircle(drawX, drawY, radius, pulseInkPaint)
                    canvas.drawCircle(drawX, drawY, radius, pulseWhitePaint)
                }

                // Smart edge flip so the cursor never clips off the right or bottom edge.
                val flipX = if (drawX + 41f * dp > w) -1f else 1f
                val flipY = if (drawY + 41f * dp > h) -1f else 1f
                canvas.save()
                canvas.translate(drawX, drawY)
                canvas.scale(flipX * cursorScaleX, flipY * cursorScaleY)
                cursorBitmapPaint.alpha = (cursorAlpha * 255f).toInt().coerceIn(0, 255)
                canvas.drawBitmap(cursorBitmap, -cursorPivotPx, -cursorPivotPx, cursorBitmapPaint)
                canvas.restore()
            }
        }

        private fun domePathScanReset(path: android.graphics.Path, w: Float, trailY: Float, leadY: Float, archH: Float) {
            path.reset()
            path.moveTo(0f, trailY)
            path.quadTo(w / 2f, trailY + archH * 0.45f, w, trailY)
            path.lineTo(w, leadY)
            path.quadTo(w / 2f, leadY + archH, 0f, leadY)
            path.close()
        }

        private fun withAlpha(color: Int, alpha: Float): Int {
            val a = (alpha.coerceIn(0f, 1f) * 255f).toInt()
            return Color.argb(a, Color.red(color), Color.green(color), Color.blue(color))
        }
    }
}
