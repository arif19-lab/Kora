package com.example.kora.accessibility

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityServiceInfo
import android.accessibilityservice.GestureDescription
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Path
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.util.DisplayMetrics
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import com.example.kora.core.KoraLog
import com.example.kora.overlay.KoraOverlayFx
import com.example.kora.tools.KoraToolRegistry
import com.example.kora.tools.SystemTools
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

class KoraAccessibilityService : AccessibilityService() {

    private val svcScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var liveScanJob: Job? = null

    // Reactive event clock (ported from iCode PhoneSettler) so awaitScreenSettled wakes immediately.
    @Volatile
    var lastEvent: Long = 0L
        private set
    @Volatile
    var lastWindowChange: Long = 0L
        private set
    val eventTicks = MutableStateFlow(0L)

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        _connected.value = true
        runCatching {
            serviceInfo = serviceInfo?.apply {
                flags = flags or
                    AccessibilityServiceInfo.DEFAULT or
                    AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS or
                    AccessibilityServiceInfo.FLAG_REPORT_VIEW_IDS or
                    AccessibilityServiceInfo.FLAG_INCLUDE_NOT_IMPORTANT_VIEWS
            }
        }
        KoraOverlayFx.attach(this)
        // Pre-warm app list once so the very first open_app call is instant (~1s).
        svcScope.launch {
            runCatching { SystemTools.warmAppCache(this@KoraAccessibilityService) }
        }
        KoraLog.warn("a11y", "KoraAccessibilityService connected")
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        val type = event?.eventType ?: return
        if (type == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED ||
            type == AccessibilityEvent.TYPE_WINDOWS_CHANGED ||
            type == AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED ||
            type == AccessibilityEvent.TYPE_VIEW_SCROLLED
        ) {
            val now = SystemClock.uptimeMillis()
            lastEvent = now
            eventTicks.value = now
        }
        if (type != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED &&
            type != AccessibilityEvent.TYPE_WINDOWS_CHANGED
        ) return
        lastWindowChange = SystemClock.uptimeMillis()
        val pkg = event.packageName?.toString().orEmpty()
        if (type == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED &&
            (pkg.isEmpty() || pkg == "com.android.systemui" || pkg == "android")
        ) return
        // Debounce 350ms so we snapshot once after the new screen finishes settling.
        liveScanJob?.cancel()
        liveScanJob = svcScope.launch {
            delay(350L)
            runCatching {
                val snap = ScreenSnapshotBuilder.capture(this@KoraAccessibilityService)
                KoraToolRegistry.onLiveSnapshot(snap)
            }
        }
    }

    override fun onInterrupt() {
        KoraLog.warn("a11y", "KoraAccessibilityService interrupted")
    }

    override fun onUnbind(intent: android.content.Intent?): Boolean {
        KoraOverlayFx.detach()
        if (instance === this) {
            instance = null
            _connected.value = false
        }
        KoraLog.warn("a11y", "KoraAccessibilityService unbound")
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        liveScanJob?.cancel()
        svcScope.cancel()
        KoraOverlayFx.detach()
        if (instance === this) {
            instance = null
            _connected.value = false
        }
        super.onDestroy()
    }

    fun snapshot(): ScreenSnapshot = ScreenSnapshotBuilder.capture(this)

    suspend fun tap(x: Float, y: Float, durationMs: Long = 55L): Boolean {
        com.example.kora.overlay.KoraOrbOverlay.temporarilyPassThrough(durationMs + 420L)
        val path = Path().apply { moveTo(x, y) }
        return dispatch(GestureDescription.StrokeDescription(path, 0L, durationMs))
    }

    suspend fun doubleTap(x: Float, y: Float): Boolean {
        val p1 = Path().apply { moveTo(x, y); lineTo(x, y) }
        val p2 = Path().apply { moveTo(x, y); lineTo(x, y) }
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(p1, 0L, 48L))
            .addStroke(GestureDescription.StrokeDescription(p2, 110L, 48L))
            .build()
        return dispatchGestureAsync(gesture)
    }

    suspend fun holdDrag(
        x1: Float,
        y1: Float,
        x2: Float,
        y2: Float,
        holdMs: Long = 350L,
        moveMs: Long = 320L,
    ): Boolean {
        val holdPath = Path().apply { moveTo(x1, y1) }
        val movePath = Path().apply { moveTo(x1, y1); lineTo(x2, y2) }
        val holdStroke = GestureDescription.StrokeDescription(holdPath, 0L, holdMs.coerceIn(100L, 1500L), true)
        val moveStroke = holdStroke.continueStroke(movePath, holdMs.coerceIn(100L, 1500L), moveMs.coerceIn(80L, 1500L), false)
        val gesture = GestureDescription.Builder().addStroke(holdStroke).addStroke(moveStroke).build()
        return dispatchGestureAsync(gesture)
    }

    suspend fun pinch(x: Float, y: Float, zoomIn: Boolean = true): Boolean {
        val (_, sh) = screenSize(this)
        val span = (sh * 0.14f).coerceIn(120f, 360f)
        val start = if (zoomIn) 36f else span
        val end = if (zoomIn) span else 36f
        val s1 = GestureDescription.StrokeDescription(
            Path().apply { moveTo(x - start, y); lineTo(x - end, y) }, 0L, 320L,
        )
        val s2 = GestureDescription.StrokeDescription(
            Path().apply { moveTo(x + start, y); lineTo(x + end, y) }, 0L, 320L,
        )
        return dispatchGestureAsync(GestureDescription.Builder().addStroke(s1).addStroke(s2).build())
    }

    /**
     * Ported from iCode PhoneNodeActions: brings node on screen via ACTION_SHOW_ON_SCREEN,
     * uses fast semantic ACTION_CLICK / ACTION_LONG_CLICK on native views first,
     * and falls back to physical touch (or touch-first on WebViews).
     */
    suspend fun clickElement(
        el: ScreenElement,
        hold: Boolean = false,
        doubleTap: Boolean = false,
        requireCurrentMatch: Boolean = false,
    ): Boolean {
        val target = if (requireCurrentMatch) snapshot().currentTargetMatch(el) ?: return false else el
        if (doubleTap) return doubleTap(target.centerX.toFloat(), target.centerY.toFloat())
        val node = findNodeByBounds(target.bounds, exactOnly = requireCurrentMatch)
        if (requireCurrentMatch && node == null) return false
        val inWeb = node?.className?.toString()?.contains("WebView", ignoreCase = true) == true
        if (node != null) {
            runCatching {
                if (node.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SHOW_ON_SCREEN.id)) {
                    delay(80L)
                    node.refresh()
                }
            }
            val act = if (hold) AccessibilityNodeInfo.ACTION_LONG_CLICK else AccessibilityNodeInfo.ACTION_CLICK
            if (!inWeb && runCatching { node.performAction(act) }.getOrDefault(false)) {
                return true
            }
        }
        val ok = tap(target.centerX.toFloat(), target.centerY.toFloat(), if (hold) 550L else 55L)
        if (ok) return true
        if (node != null && inWeb) {
            val act = if (hold) AccessibilityNodeInfo.ACTION_LONG_CLICK else AccessibilityNodeInfo.ACTION_CLICK
            return runCatching { node.performAction(act) }.getOrDefault(false)
        }
        return false
    }

    /** Native semantic scroll (ACTION_SCROLL_UP/DOWN/LEFT/RIGHT -> FORWARD/BACKWARD) ported from iCode. */
    fun semanticScroll(direction: String): Boolean {
        val exact = when (direction.lowercase()) {
            "up" -> AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_UP.id
            "down" -> AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_DOWN.id
            "left" -> AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_LEFT.id
            "right" -> AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_RIGHT.id
            else -> return false
        }
        val fallback = if (direction == "down" || direction == "right") {
            AccessibilityNodeInfo.ACTION_SCROLL_FORWARD
        } else {
            AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD
        }
        fun findScrollable(node: AccessibilityNodeInfo?): AccessibilityNodeInfo? {
            if (node == null || !node.isVisibleToUser) return null
            if (node.isScrollable) return node
            for (i in 0 until node.childCount) {
                findScrollable(node.getChild(i))?.let { return it }
            }
            return null
        }
        for (root in ScreenSnapshotBuilder.collectRoots(this)) {
            val sc = findScrollable(root) ?: continue
            val supportsExact = sc.actionList.any { it.id == exact }
            if ((supportsExact && sc.performAction(exact)) || sc.performAction(fallback)) return true
        }
        return false
    }

    private fun findNodeByBounds(target: android.graphics.Rect, exactOnly: Boolean = false): AccessibilityNodeInfo? {
        var best: AccessibilityNodeInfo? = null
        var bestDist = Int.MAX_VALUE
        fun walk(node: AccessibilityNodeInfo?) {
            if (node == null || !node.isVisibleToUser) return
            val r = android.graphics.Rect()
            node.getBoundsInScreen(r)
            if (r == target && (node.isClickable || node.isLongClickable || node.isCheckable)) {
                best = node
                bestDist = 0
                return
            }
            if (exactOnly) {
                for (i in 0 until node.childCount) walk(node.getChild(i))
                return
            }
            val dist = kotlin.math.abs(r.centerX() - target.centerX()) + kotlin.math.abs(r.centerY() - target.centerY())
            if ((node.isClickable || node.isLongClickable) && dist < 36 && dist < bestDist) {
                bestDist = dist
                best = node
            }
            for (i in 0 until node.childCount) {
                if (bestDist == 0) return
                walk(node.getChild(i))
            }
        }
        for (root in ScreenSnapshotBuilder.collectRoots(this)) {
            walk(root)
            if (bestDist == 0) return best
        }
        return best
    }

    private suspend fun dispatchGestureAsync(gesture: GestureDescription): Boolean =
        suspendCancellableCoroutine { cont ->
            val ok = dispatchGesture(
                gesture,
                object : GestureResultCallback() {
                    override fun onCompleted(gestureDescription: GestureDescription?) {
                        if (cont.isActive) cont.resume(true)
                    }

                    override fun onCancelled(gestureDescription: GestureDescription?) {
                        if (cont.isActive) cont.resume(false)
                    }
                },
                null,
            )
            if (!ok && cont.isActive) cont.resume(false)
        }

    suspend fun swipe(
        x1: Float,
        y1: Float,
        x2: Float,
        y2: Float,
        durationMs: Long = 280L,
    ): Boolean {
        com.example.kora.overlay.KoraOrbOverlay.temporarilyPassThrough(durationMs + 420L)
        val path = Path().apply {
            moveTo(x1, y1)
            lineTo(x2, y2)
        }
        return dispatch(GestureDescription.StrokeDescription(path, 0L, durationMs))
    }

    private suspend fun dispatch(stroke: GestureDescription.StrokeDescription): Boolean =
        suspendCancellableCoroutine { cont ->
            val gesture = GestureDescription.Builder().addStroke(stroke).build()
            val ok = dispatchGesture(
                gesture,
                object : GestureResultCallback() {
                    override fun onCompleted(gestureDescription: GestureDescription?) {
                        if (cont.isActive) cont.resume(true)
                    }

                    override fun onCancelled(gestureDescription: GestureDescription?) {
                        if (cont.isActive) cont.resume(false)
                    }
                },
                null,
            )
            if (!ok && cont.isActive) cont.resume(false)
        }

    /**
     * Ported from iCode PhoneInput: routes WebView/multiline directly through ACTION_PASTE
     * (so JS input events fire), verifies text arrival via refresh() readback, and never double-types.
     */
    fun setTextOnFocused(text: String): Boolean {
        val target = findFocusedEditable() ?: return false
        runCatching { target.refresh() }

        val rawText = target.text?.toString().orEmpty()
        val hintText = target.hintText?.toString().orEmpty()

        // Ignore hint / placeholder text when evaluating existing field text
        val isHintText = rawText.isNotEmpty() && (
            rawText.equals(hintText, ignoreCase = true) ||
            (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && target.isShowingHintText) ||
            (rawText.length > 3 && (rawText.contains("search", ignoreCase = true) || rawText.contains("type a", ignoreCase = true)))
        )
        val existing = if (isHintText) "" else rawText

        // 1. Exact match: requested text is already present in the field!
        if (existing.isNotEmpty() && existing == text) return true

        // 2. Incremental prefix match: field has "1234", requested text is "1234567" -> paste delta "567"
        val payloadText = if (existing.isNotEmpty() && text.startsWith(existing)) {
            text.substring(existing.length)
        } else {
            text
        }

        val inWeb = target.className?.toString()?.contains("WebView", ignoreCase = true) == true
        val allowSetText = !('\n' in text) && !(inWeb && target.isMultiLine) &&
            target.actionList.any { it.id == AccessibilityNodeInfo.ACTION_SET_TEXT }

        var applied = false
        if (allowSetText && payloadText == text) {
            val args = Bundle().apply {
                putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
            }
            applied = target.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
            if (applied) {
                runCatching { target.refresh() }
                val actual = target.text?.toString().orEmpty()
                if (!target.isPassword && actual.isEmpty()) {
                    applied = false
                }
            }
        }
        if (!applied) {
            // Clipboard paste fallback for WebViews, multiline, custom editors, and incremental deltas.
            val cm = getSystemService(ClipboardManager::class.java)
            cm?.setPrimaryClip(ClipData.newPlainText("kora", payloadText))
            applied = target.performAction(AccessibilityNodeInfo.ACTION_PASTE)
        }
        return applied
    }

    /** Dispatches Enter/Search to the focused editor; falls back to shell keyevent 66 when the IME action is rejected. */
    suspend fun submitFocused(): Boolean {
        val target = findFocusedEditable()
        val imeAccepted = target != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R &&
            target.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.id)
        if (imeAccepted) return true
        return com.example.kora.core.ShizukuHelper.runCommand("input keyevent 66").isSuccess
    }

    private fun findFocusedEditable(): AccessibilityNodeInfo? {
        val root = rootInActiveWindow ?: return null
        root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)?.takeIf { it.isEditable }?.let { return it }
        return findFirstEditable(root)
    }

    private fun findFirstEditable(node: AccessibilityNodeInfo?): AccessibilityNodeInfo? {
        if (node == null) return null
        if (node.isVisibleToUser && node.isEditable) return node
        for (i in 0 until node.childCount) {
            findFirstEditable(node.getChild(i))?.let { return it }
        }
        return null
    }

    /**
     * Adjusts the visible SeekBar/range slider closest to targetY across ALL interactive windows
     * using Android's native ACTION_SET_PROGRESS, verifying the progress actually changed.
     */
    fun setSeekBarProgress(targetY: Float, fraction: Float): Boolean {
        val roots = ScreenSnapshotBuilder.collectRoots(this)
        val candidates = mutableListOf<Pair<AccessibilityNodeInfo, Float>>()
        fun collect(node: AccessibilityNodeInfo?) {
            if (node == null || !node.isVisibleToUser) return
            val info = node.rangeInfo
            if (info != null && info.max > info.min && node.isEnabled) {
                val supportsSet = node.actionList.any {
                    it.id == AccessibilityNodeInfo.AccessibilityAction.ACTION_SET_PROGRESS.id
                }
                if (supportsSet) {
                    val r = android.graphics.Rect()
                    node.getBoundsInScreen(r)
                    val pad = (r.height().coerceAtLeast(48) * 0.6f)
                    if (targetY in (r.top - pad)..(r.bottom + pad)) {
                        val dist = kotlin.math.abs(r.centerY().toFloat() - targetY)
                        candidates.add(node to dist)
                    }
                }
            }
            for (i in 0 until node.childCount) collect(node.getChild(i))
        }
        for (root in roots) collect(root)
        val best = candidates.minByOrNull { it.second }?.first ?: return false
        val info = best.rangeInfo ?: return false
        val before = info.current
        val value = info.min + (info.max - info.min) * fraction.coerceIn(0f, 1f)
        val args = Bundle().apply {
            putFloat(AccessibilityNodeInfo.ACTION_ARGUMENT_PROGRESS_VALUE, value)
        }
        if (!best.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SET_PROGRESS.id, args)) {
            return false
        }
        runCatching { best.refresh() }
        val after = best.rangeInfo?.current ?: before
        return kotlin.math.abs(after - before) > 0.001f || kotlin.math.abs(value - before) < 0.001f
    }

    companion object {
        private val _connected = MutableStateFlow(false)
        val connected: StateFlow<Boolean> = _connected.asStateFlow()

        @Volatile
        var instance: KoraAccessibilityService? = null
            private set

        fun screenSize(context: Context): Pair<Int, Int> {
            val wm = context.getSystemService(WindowManager::class.java)
            return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                val b = wm.currentWindowMetrics.bounds
                b.width() to b.height()
            } else {
                val dm = DisplayMetrics()
                @Suppress("DEPRECATION")
                wm.defaultDisplay.getRealMetrics(dm)
                dm.widthPixels to dm.heightPixels
            }
        }
    }

    fun windowsOn(displayId: Int): List<android.view.accessibility.AccessibilityWindowInfo> {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val all = runCatching { windowsOnAllDisplays }.getOrNull()
            if (all != null) {
                val list = all.get(displayId)
                if (list != null) return list
            }
        }
        @Suppress("DEPRECATION")
        return runCatching { windows }.getOrDefault(emptyList())
    }
}
