package com.example.kora.overlay

import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.util.TypedValue
import android.view.Gravity
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import com.example.kora.accessibility.KoraAccessibilityService
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Lightweight Live Agent HUD overlay pill displaying real-time agent step labels
 * and an emergency Stop button that cancels active multi-step macros/tasks.
 */
object AgentHudOverlay {
    private val mainHandler = Handler(Looper.getMainLooper())
    private val cancelled = AtomicBoolean(false)

    private var wm: WindowManager? = null
    private var hudView: LinearLayout? = null
    private var statusText: TextView? = null
    private var dotView: TextView? = null
    private var stopButtonView: TextView? = null
    private var allowButtonView: TextView? = null
    private var denyButtonView: TextView? = null
    private var approval: CompletableDeferred<Boolean>? = null
    private var hideRunnable: Runnable? = null

    fun isCancelled(): Boolean = cancelled.get()

    fun resetCancel() {
        cancelled.set(false)
    }

    fun requestStop() {
        cancelled.set(true)
        approval?.complete(false)
        mainHandler.post {
            statusText?.text = "Stopping..."
            dotView?.setTextColor(Color.parseColor("#FF5C5C"))
            scheduleHide(1_400L)
        }
    }

    fun show(context: Context, message: String, autoHideMs: Long = 0L) {
        mainHandler.post {
            cancelPendingHide()
            ensureAttached(context)
            if (approval?.isActive == true) return@post
            statusText?.text = compactMessage(message)
            dotView?.setTextColor(
                if (cancelled.get()) Color.parseColor("#FF5C5C") else Color.parseColor("#4ADE80"),
            )
            stopButtonView?.visibility = android.view.View.VISIBLE
            hudView?.visibility = android.view.View.VISIBLE
            if (autoHideMs > 0L) {
                scheduleHide(autoHideMs)
            }
        }
    }

    fun complete(context: Context, message: String = "Done") {
        mainHandler.post {
            cancelPendingHide()
            ensureAttached(context)
            allowButtonView?.visibility = android.view.View.GONE
            denyButtonView?.visibility = android.view.View.GONE
            statusText?.text = compactMessage(message)
            dotView?.setTextColor(Color.parseColor("#4ADE80"))
            stopButtonView?.visibility = android.view.View.GONE
            hudView?.visibility = android.view.View.VISIBLE
            scheduleHide(3_200L)
        }
    }

    suspend fun requestApproval(context: Context, action: String, timeoutMs: Long = 60_000L): Boolean {
        val answer = CompletableDeferred<Boolean>()
        mainHandler.post {
            if (approval?.isActive == true) {
                answer.complete(false)
                return@post
            }
            ensureAttached(context)
            if (hudView == null || allowButtonView == null || denyButtonView == null) {
                answer.complete(false)
                return@post
            }
            approval = answer
            cancelPendingHide()
            statusText?.text = compactMessage("Allow: $action?")
            dotView?.setTextColor(Color.parseColor("#FBBF24"))
            stopButtonView?.visibility = android.view.View.VISIBLE
            allowButtonView?.visibility = android.view.View.VISIBLE
            denyButtonView?.visibility = android.view.View.VISIBLE
            hudView?.visibility = android.view.View.VISIBLE
        }
        return try {
            withTimeoutOrNull(timeoutMs) { answer.await() } == true
        } finally {
            mainHandler.post {
                if (approval === answer) approval = null
                allowButtonView?.visibility = android.view.View.GONE
                denyButtonView?.visibility = android.view.View.GONE
                if (hudView != null) scheduleHide(1_800L)
            }
        }
    }

    fun isApprovalPending(): Boolean = approval?.isActive == true

    suspend fun requestVoiceApproval(action: String, timeoutMs: Long = 60_000L): Boolean {
        val ctx = com.example.kora.live.VoiceCallSession.approvalContext() ?: com.example.kora.KoraApp.instance
        val answer = CompletableDeferred<Boolean>()
        mainHandler.post {
            if (approval?.isActive == true) {
                answer.complete(false)
                return@post
            }
            ensureAttached(ctx)
            approval = answer
            cancelPendingHide()
            statusText?.text = compactMessage("Allow: $action?")
            dotView?.setTextColor(Color.parseColor("#FBBF24"))
            stopButtonView?.visibility = android.view.View.VISIBLE
            allowButtonView?.visibility = android.view.View.VISIBLE
            denyButtonView?.visibility = android.view.View.VISIBLE
            hudView?.visibility = android.view.View.VISIBLE

            val spoken = action
            com.example.kora.live.VoiceCallSession.speakApprovalPrompt(spoken)
            com.example.kora.core.KoraLog.warn("approval", "Voice & Visual approval requested: $action")
        }
        return try {
            withTimeoutOrNull(timeoutMs) { answer.await() } == true
        } finally {
            mainHandler.post {
                if (approval === answer) approval = null
                allowButtonView?.visibility = android.view.View.GONE
                denyButtonView?.visibility = android.view.View.GONE
                if (hudView != null) scheduleHide(1_800L)
            }
        }
    }

    fun resolveVoiceApproval(allowed: Boolean): Boolean {
        val pending = approval ?: return false
        return pending.complete(allowed)
    }

    fun hide() {
        mainHandler.post {
            cancelPendingHide()
            val v = hudView ?: return@post
            approval?.complete(false)
            approval = null
            runCatching { wm?.removeView(v) }
            hudView = null
            statusText = null
            dotView = null
            stopButtonView = null
            allowButtonView = null
            denyButtonView = null
            wm = null
        }
    }

    private fun ensureAttached(context: Context) {
        if (hudView != null) return
        val appCtx = context.applicationContext
        val canDrawOverlay = Build.VERSION.SDK_INT < Build.VERSION_CODES.M || Settings.canDrawOverlays(appCtx)
        val serviceCtx = KoraAccessibilityService.instance
        val useContext = if (canDrawOverlay) appCtx else (serviceCtx ?: return)
        val windowType = if (canDrawOverlay) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
            } else {
                @Suppress("DEPRECATION")
                WindowManager.LayoutParams.TYPE_PHONE
            }
        } else {
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY
        }

        val manager = useContext.getSystemService(WindowManager::class.java) ?: return
        val density = useContext.resources.displayMetrics.density
        fun dp(v: Int) = (v * density).toInt()

        val pill = LinearLayout(useContext).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(7), dp(10), dp(7))
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(24).toFloat()
                setColor(Color.parseColor("#E6121417"))
                setStroke(dp(1), Color.parseColor("#33FFFFFF"))
            }
            elevation = dp(6).toFloat()
        }

        val dot = TextView(useContext).apply {
            text = "●"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)
            setTextColor(Color.parseColor("#4ADE80"))
            setPadding(0, 0, dp(6), 0)
        }

        val maxLabelPx = minOf(dp(190), (useContext.resources.displayMetrics.widthPixels * 0.56f).toInt())
        val label = TextView(useContext).apply {
            text = "Working..."
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setTextColor(Color.WHITE)
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
            maxWidth = maxLabelPx
            setPadding(0, 0, dp(10), 0)
        }

        val stopBtn = TextView(useContext).apply {
            text = "Stop"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            setTextColor(Color.parseColor("#FCA5A5"))
            setPadding(dp(8), dp(3), dp(8), dp(3))
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(12).toFloat()
                setColor(Color.parseColor("#2BFF5C5C"))
            }
            setOnClickListener { requestStop() }
        }

        fun approvalButton(text: String, color: String, bg: String, result: Boolean) = TextView(useContext).apply {
            this.text = text
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            setTextColor(Color.parseColor(color))
            setPadding(dp(8), dp(3), dp(8), dp(3))
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(12).toFloat()
                setColor(Color.parseColor(bg))
            }
            visibility = android.view.View.GONE
            setOnClickListener { approval?.complete(result) }
        }
        val allowBtn = approvalButton("Allow", "#BBF7D0", "#334ADE80", true)
        val denyBtn = approvalButton("Deny", "#FCA5A5", "#33FF5C5C", false)

        pill.addView(dot)
        pill.addView(label)
        pill.addView(stopBtn)
        pill.addView(allowBtn)
        pill.addView(denyBtn)

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            windowType,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            y = dp(42)
        }

        runCatching {
            manager.addView(pill, params)
            wm = manager
            hudView = pill
            statusText = label
            dotView = dot
            stopButtonView = stopBtn
            allowButtonView = allowBtn
            denyButtonView = denyBtn
        }
    }

    private fun compactMessage(raw: String): String =
        raw.replace(Regex("mcp__[a-zA-Z0-9_]+__"), "").trim().take(36)

    private fun scheduleHide(delayMs: Long) {
        cancelPendingHide()
        val r = Runnable { hide() }
        hideRunnable = r
        mainHandler.postDelayed(r, delayMs)
    }

    private fun cancelPendingHide() {
        hideRunnable?.let { mainHandler.removeCallbacks(it) }
        hideRunnable = null
    }
}
