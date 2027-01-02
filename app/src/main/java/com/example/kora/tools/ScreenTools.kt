package com.example.kora.tools

import android.accessibilityservice.AccessibilityService
import com.example.kora.accessibility.Decision2Client
import com.example.kora.accessibility.KoraAccessibilityService
import com.example.kora.accessibility.ScreenshotCapture
import com.example.kora.overlay.KoraOverlayFx
import kotlinx.coroutines.delay
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

object ScreenTools {
    private val observationSeq = java.util.concurrent.atomic.AtomicLong(0)

    private fun nextObservationId(): String =
        "obs_${System.currentTimeMillis().toString(36)}_${observationSeq.incrementAndGet()}"

    val specs: List<ToolSpec> = listOf(
        ToolSpec(
            name = "screen_look",
            description = "Read the current Android screen UI elements with #index numbers, labels, states, and positions.",
        ),
        ToolSpec(
            name = "screen_visual",
            description = "Capture a numbered Set-of-Mark screenshot of the current screen so you can see unlabeled icons, gears, arrows, images, and custom UI boxes. Pair with tap_at(x, y) to tap any visual element without text.",
        ),
        ToolSpec(
            name = "tap_visual",
            description = "Universal fast precision vision tap powered by gemini-decision-2 (~250ms) for ANY screen (especially dialogs, popups, WebViews, Flutter, games, or unlabeled icons where screen_look returns 0 items or misses the target). Picks the exact visual cell and verifies the tap via pixel diff.",
            params = listOf(
                ParamSpec("target", "STRING", "Clear description of the button/option/icon to tap (e.g. 'Light theme radio button', 'OK button', 'three dots menu').", required = true),
            ),
        ),
        ToolSpec(
            name = "tap_at",
            description = "Tap an exact visual coordinate seen in screen_visual() (ideal for unlabeled icon buttons, gears, arrows, menus, or custom boxes). Uses normalized 0..1000 coordinates (x=0 left, x=1000 right, y=0 top, y=1000 bottom).",
            params = listOf(
                ParamSpec("x", "STRING", "Horizontal position (0..1000, e.g. 867).", required = true),
                ParamSpec("y", "STRING", "Vertical position (0..1000, e.g. 81).", required = true),
                ParamSpec("label", "STRING", "Optional short name of what you are tapping."),
            ),
        ),
        ToolSpec(
            name = "press",
            description = "Tap one on-screen element by its #index or visible label. Use #index plus expected_label when labels repeat. Ambiguous labels are refused; use intent to distinguish controls sharing the same text.",
            params = listOf(
                ParamSpec("number", "STRING", "Element #index or exact visible label to tap.", required = true),
                ParamSpec("expected_label", "STRING", "Optional expected text to verify/self-heal if indices shifted."),
                ParamSpec("intent", "STRING", "Optional spatial or semantic context for a repeated label, such as 'minute wheel value' or 'right-side Save button'."),
                ParamSpec("hold", "BOOLEAN", "Long-press instead of a quick tap."),
                ParamSpec("double_tap", "BOOLEAN", "Double-tap the element."),
                ParamSpec("confirmed", "BOOLEAN", "Not used as approval. Kora displays an independent Allow/Deny prompt for risky actions."),
            ),
        ),
        ToolSpec(
            name = "press_sequence",
            description = "Tap multiple elements in strict order. Use exact visible labels only when unique; use fresh #index targets with expected_labels when labels repeat or occur in multiple controls.",
            params = listOf(
                ParamSpec("targets", "ARRAY", "Ordered list of unique visible labels or explicit #index references from the latest screen_look.", required = true, itemType = "STRING"),
                ParamSpec("expected_labels", "ARRAY", "Optional expected label for each step; required for #index targets and used to reject stale indices.", itemType = "STRING"),
            ),
        ),
        ToolSpec(
            name = "type_text",
            description = "Type text into the focused input field (with clipboard paste fallback). Supports mode='replace' (default), 'append', or 'clear'.",
            params = listOf(
                ParamSpec("text", "STRING", "Text to type (optional when mode='clear').", required = false),
                ParamSpec("submit", "BOOLEAN", "Press enter/search after typing."),
                ParamSpec("mode", "STRING", "Typing mode: replace (default), append, or clear.", required = false, enumValues = listOf("replace", "append", "clear")),
            ),
        ),
        ToolSpec(
            name = "press_type_submit",
            description = "Single-turn fast pipeline: tap an input field by label/number, type text, and optionally press enter/search in one fast atomic action (~350ms). Use for search boxes, forms, alarms, or messaging fields.",
            params = listOf(
                ParamSpec("target", "STRING", "Input field #index or label to tap.", required = true),
                ParamSpec("text", "STRING", "Text to type into the field.", required = true),
                ParamSpec("submit", "BOOLEAN", "Press enter/search after typing (default true).", required = false),
            ),
        ),
        ToolSpec(
            name = "scroll",
            description = "Scroll a current screen or a specific scrollable container. For a known multi-step picker/list movement, pass steps to perform the bounded number of verified swipes in one tool call.",
            params = listOf(
                ParamSpec("direction", "STRING", "Scroll direction.", required = true, enumValues = listOf("up", "down", "left", "right", "top", "bottom")),
                ParamSpec("target", "STRING", "Optional fresh scrollable #index or unique label to scroll (for a specific wheel/list)."),
                ParamSpec("expected_label", "STRING", "Expected visible label when target is a #index."),
                ParamSpec("steps", "INTEGER", "Optional number of same-direction swipes to perform in this call (1..60); stops early if the screen stops changing."),
                ParamSpec("until", "STRING", "Optional value or label to stop at on the target wheel/container (e.g. '22', 'PM', 'March'). Lets one call reach a target value safely and stops immediately when matched."),
            ),
        ),
        ToolSpec(
            name = "swipe",
            description = "Perform a directional swipe or drag-and-drop using normalized 0..1 coordinates. Optionally constrain both endpoints to a fresh scrollable container such as one picker wheel.",
            params = listOf(
                ParamSpec("x1", "STRING", "Start X (0..1).", required = true),
                ParamSpec("y1", "STRING", "Start Y (0..1).", required = true),
                ParamSpec("x2", "STRING", "End X (0..1).", required = true),
                ParamSpec("y2", "STRING", "End Y (0..1).", required = true),
                ParamSpec("duration_ms", "INTEGER", "Duration in ms (default 300)."),
                ParamSpec("hold_start_ms", "INTEGER", "Optional long-press hold before dragging (e.g. 350 for drag-and-drop)."),
                ParamSpec("target", "STRING", "Optional fresh scrollable #index or unique label to constrain swipe bounds."),
                ParamSpec("expected_label", "STRING", "Expected visible label when target is a #index."),
            ),
        ),
        ToolSpec(
            name = "pinch",
            description = "Perform a two-finger pinch gesture centered on normalized screen coordinates. Requires Android accessibility gesture support; dispatch does not prove the app accepted the zoom.",
            params = listOf(
                ParamSpec("x", "STRING", "Center X (0..1).", required = true),
                ParamSpec("y", "STRING", "Center Y (0..1).", required = true),
                ParamSpec("zoom_in", "BOOLEAN", "True to spread fingers (zoom in); false to pinch inward (zoom out).", required = true),
            ),
        ),
        ToolSpec(
            name = "wait_for_element",
            description = "Wait for a button/text label to appear on screen during downloads, installs, or loading screens, instead of stopping and asking the user to say 'ok'. Returns immediately when found or when timeout/Stop is hit.",
            params = listOf(
                ParamSpec("label", "STRING", "Text/button label to wait for (e.g. 'Open', 'Allow', 'Done', 'Continue').", required = true),
                ParamSpec("timeout_seconds", "INTEGER", "Max seconds to wait (1 to 300, default 60).", required = false),
            ),
        ),
        ToolSpec(
            name = "find",
            description = "Search and locate a target label on the current screen (automatically scrolling down if needed up to 3 times) in 1 single turn, returning the element's index, bounds, and screen location.",
            params = listOf(
                ParamSpec("label", "STRING", "Text or button label to find.", required = true),
                ParamSpec("max_scrolls", "INTEGER", "Maximum scrolls (1 to 5, default 3).", required = false),
            ),
        ),
    )

    suspend fun look(service: KoraAccessibilityService, runtime: ToolRuntime): JsonObject {
        KoraOverlayFx.showScan()
        val (snap, source) = observe(service, runtime)
        runtime.recordSuccess()
        val hasMoreBelow = snap.elements.any { it.scrollable && it.canScrollForward }
        val hasMoreAbove = snap.elements.any { it.scrollable && it.canScrollBackward }
        return buildJsonObject {
            put("ok", true)
            put("observation_id", nextObservationId())
            put("timestamp_ms", System.currentTimeMillis())
            put("freshness", "live")
            put("app", snap.packageName)
            put("package", snap.packageName)
            put("width", snap.width)
            put("height", snap.height)
            put("source", source)
            put("count", snap.elements.size)
            put("has_more_below", hasMoreBelow)
            put("has_more_above", hasMoreAbove)
            if (hasMoreBelow || hasMoreAbove) {
                val hint = when {
                    hasMoreBelow && hasMoreAbove -> "More items exist both above and below. Scroll or call find(label=...) before concluding an option is missing."
                    hasMoreBelow -> "More items exist below the fold. Scroll down or call find(label=...) before concluding an option is missing."
                    else -> "More items exist above. Scroll up before concluding an option is missing."
                }
                put("scroll_hint", hint)
            }
            put("screen_map", snap.formatMap())
            put("screen", snap.formatCompact())
        }
    }

    internal suspend fun observe(service: KoraAccessibilityService, runtime: ToolRuntime): Pair<com.example.kora.accessibility.ScreenSnapshot, String> {
        var snap = runtime.capture(service)
        // Brief retry if an overlay/modal transition temporarily reports 0 items.
        var retries = 0
        while (snap.elements.isEmpty() && retries < 2) {
            delay(280L)
            snap = runtime.capture(service)
            retries++
        }
        var source = "accessibility"
        val needsVisualMap = snap.elements.size <= 3
        // Capture ONE screenshot bitmap BEFORE any UiAutomator fallback — running `uiautomator dump`
        // unbinds KoraAccessibilityService on Android, causing takeScreenshot() to fail with code=1.
        val sharedBmp = if (needsVisualMap) ScreenshotCapture.captureRawBitmap(service) else null
        try {
            val ocr = com.example.kora.accessibility.ScreenOcrFallback.read(
                service,
                snap.elements.maxOfOrNull { it.index } ?: 0,
                providedBitmap = sharedBmp,
            ).let { com.example.kora.accessibility.ScreenOcrFallback.supplement(snap.elements, it) }
            if (needsVisualMap && sharedBmp != null) {
                val (sw, sh) = KoraAccessibilityService.screenSize(service)
                val visual = com.example.kora.accessibility.VisualMapFallback.extract(
                    bitmap = sharedBmp,
                    screenW = sw,
                    screenH = sh,
                    ocr = ocr,
                    startIndex = snap.elements.maxOfOrNull { it.index } ?: 0,
                )
                if (visual.isNotEmpty()) {
                    snap = snap.copy(elements = snap.elements + visual)
                    runtime.storeLiveSnapshot(snap)
                    runtime.recordVisualMapSnapshot(snap)
                    source = if (ocr.isNotEmpty()) "visual_geometry+ocr" else "visual_geometry"
                    return snap to source
                }
            }
            if (ocr.isNotEmpty()) {
                snap = snap.copy(elements = snap.elements + ocr)
                runtime.storeLiveSnapshot(snap)
                source = if (source == "accessibility") "accessibility+ocr" else "$source+ocr"
            }
        } finally {
            if (sharedBmp != null && !sharedBmp.isRecycled) sharedBmp.recycle()
        }
        // Layer 2 fallback: only call Shizuku uiautomator dump if Accessibility + visual capture still yielded <= 1 item.
        if (snap.elements.size <= 1) {
            val (sw, sh) = KoraAccessibilityService.screenSize(service)
            com.example.kora.accessibility.UiAutomatorFallback.dumpIfAvailable(sw, sh)?.let { dumped ->
                if (dumped.elements.size > snap.elements.size) {
                    snap = dumped
                    runtime.storeLiveSnapshot(dumped)
                    source = "uiautomator"
                }
            }
        }
        return snap to source
    }

    suspend fun captureVisual(service: KoraAccessibilityService, runtime: ToolRuntime): Pair<JsonObject, String?> {
        KoraOverlayFx.showScan()
        val rawSnap = runtime.capture(service)
        val (snap, source) = if (rawSnap.elements.size <= 3) {
            observe(service, runtime)
        } else {
            rawSnap to "accessibility"
        }
        val b64 = ScreenshotCapture.captureAnnotatedJpeg(service, snap.elements)
        val result = if (b64 != null) {
            runtime.recordVisualObservation(snap.signature)
            runtime.recordSuccess()
            buildJsonObject {
                put("ok", true)
                put("observation_id", nextObservationId())
                put("timestamp_ms", System.currentTimeMillis())
                put("freshness", "live")
                put("app", snap.packageName)
                put("package", snap.packageName)
                put("width", snap.width)
                put("height", snap.height)
                put("source", source)
                put("count", snap.elements.size)
                put("screen_signature", snap.signature)
                put(
                    "note",
                    if (snap.elements.isEmpty()) {
                        "Accessibility and OCR returned 0 items for this dialog/overlay. Use tap_visual(target=\"...\") for pixel-accurate vision grounding instead of guessing tap_at coordinates."
                    } else if (source.startsWith("visual_geometry")) {
                        "Annotated Set-of-Mark screenshot with visual_geometry+ocr fallback sent to vision stream."
                    } else {
                        "Annotated Set-of-Mark screenshot sent to vision stream."
                    },
                )
                put("screen_map", snap.formatMap())
                put("screen", snap.formatCompact())
            }
        } else {
            runtime.incident("screenshot_failed", "Screenshot unavailable", "Use screen_look text tree instead.")
        }
        return result to b64
    }

    suspend fun press(service: KoraAccessibilityService, runtime: ToolRuntime, args: JsonObject): JsonObject {
        val expected = runtime.normalizeDigits(args.strArg("expected_label"))
        val rawTarget = args.strArg("number").ifEmpty { args.strArg("target") }.ifEmpty { args.strArg("label") }.ifEmpty { expected }
        val target = runtime.normalizeDigits(rawTarget)
        if (target.isEmpty()) return runtime.incident("invalid_args", "Missing number/label", "Pass #index or label.")

        val beforeSnap = runtime.capture(service)
        val cachedSnap = runtime.recentVisualMapSnapshot(beforeSnap.packageName) ?: runtime.lastSnapshot
        val resolution = runtime.resolveTarget(beforeSnap, target, expected)
        var el = resolution.element

        // Support tapping visual_btn / visual_icon / ocr_text elements from the latest VisualMapFallback observation
        // on games / Canvas / Flutter screens where the native Accessibility tree exposes <= 3 nodes.
        if (el == null && beforeSnap.elements.size <= 3 && cachedSnap != null &&
            (cachedSnap.packageName == beforeSnap.packageName || beforeSnap.packageName == "unknown")
        ) {
            val visualPool = cachedSnap.elements.filter {
                it.role == "visual_btn" || it.role == "visual_icon" || it.role == "ocr_text"
            }
            if (visualPool.isNotEmpty()) {
                val idxNum = target.removePrefix("#").toIntOrNull()
                val vEl = when {
                    idxNum != null -> visualPool.firstOrNull {
                        it.index == idxNum &&
                            (expected.isBlank() || it.label.contains(expected, ignoreCase = true) || expected.contains(it.label, ignoreCase = true))
                    }
                    else -> visualPool.firstOrNull { it.label.equals(target, ignoreCase = true) }
                        ?: visualPool.firstOrNull { it.label.contains(target, ignoreCase = true) }
                        ?: if (expected.isNotBlank()) visualPool.firstOrNull { it.label.contains(expected, ignoreCase = true) } else null
                }
                if (vEl != null) {
                    val vx = vEl.bounds.exactCenterX()
                    val vy = vEl.bounds.exactCenterY()
                    val hold = args.boolArg("hold")
                    val dbl = args.boolArg("double_tap")
                    KoraOverlayFx.showTarget(vEl.bounds, vEl.label)
                    val tappedOk = when {
                        dbl -> {
                            val a = service.tap(vx, vy)
                            delay(90L)
                            a && service.tap(vx, vy)
                        }
                        hold -> service.swipe(vx, vy, vx, vy, 650L)
                        else -> service.tap(vx, vy)
                    }
                    delay(420L)
                    val (afterSnap, source) = observe(service, runtime)
                    runtime.recordSuccess()
                    return buildJsonObject {
                        put("ok", tappedOk)
                        put("tapped", vEl.label)
                        put("index", vEl.index)
                        put("method", "visual_geometry")
                        put("source", source)
                        put("x", vx.toInt())
                        put("y", vy.toInt())
                        put("screen_changed", afterSnap.signature != cachedSnap.signature)
                        put("app", afterSnap.packageName)
                        afterSnap.formatDelta(cachedSnap).takeIf { it.isNotEmpty() }?.let { put("delta", it) }
                        put("screen_map", afterSnap.formatMap())
                        put("screen", afterSnap.formatCompact())
                    }
                }
            }
        }

        // Fast Back Alias: if target is "back", check for clickable "Navigate up" / "Back" node, otherwise execute GLOBAL_ACTION_BACK instantly
        if (target.lowercase() == "back" || expected.lowercase() == "back") {
            val backEl = runtime.findByLabel(beforeSnap.elements, "Navigate up")
                ?: runtime.findByLabel(beforeSnap.elements, "Back")
            if (backEl != null && backEl.clickable) {
                el = backEl
            } else {
                val globBack = service.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK)
                val settle = runtime.awaitScreenSettled(service, beforeSnap.signature)
                val afterSnap = settle.snapshot
                val changed = settle.changed
                runtime.recordSuccess()
                return buildJsonObject {
                    put("ok", globBack)
                    put("action", "back")
                    put("method", "global_action_back")
                    put("screen_changed", changed)
                    put("screen_settled", settle.settled)
                    put("app", afterSnap.packageName)
                    put("screen", afterSnap.formatCompact())
                }
            }
        }
        if (runtime.isDuplicateSubmitPress(beforeSnap.packageName, expected.ifEmpty { target })) {
            return buildJsonObject {
                put("ok", true)
                put("skipped_duplicate_submit", true)
                put("note", "Submit action dispatched and screen changed. Inspect the result before claiming completion; do not immediately repeat it.")
                put("app", beforeSnap.packageName)
                put("screen", beforeSnap.formatCompact())
            }
        }
        val intent = args.strArg("intent")
        if (el == null && beforeSnap.elements.isNotEmpty() && (resolution.ambiguous.isEmpty() || intent.isNotBlank())) {
            // Fast live-screen semantic recovery via Decision2Client before failing or calling slow tap_visual.
            val resolvedIdx = Decision2Client.resolveElementIndex(
                context = service,
                target = target,
                expectedLabel = expected,
                intent = intent,
                screenCompact = beforeSnap.formatCompact(),
            )
            if (resolvedIdx != null) {
                val candidate = beforeSnap.elements.firstOrNull { it.index == resolvedIdx }
                if (candidate != null && (expected.isEmpty() || runtime.normalizeDigits(candidate.label).contains(expected, ignoreCase = true))) {
                    el = candidate
                }
            }
        }
        if (el == null) {
            if (resolution.ambiguous.isNotEmpty()) {
                val candidates = resolution.ambiguous.joinToString { "#${it.index} '${it.label}' at (${it.centerX},${it.centerY})" }
                return runtime.incident(
                    "ambiguous_target",
                    "'$target' matches multiple visible controls: $candidates",
                    "Use a fresh #index with expected_label, or add intent describing which repeated control is meant.",
                )
            }
            if (resolution.mismatch.isNotEmpty()) {
                return runtime.incident("stale_target", resolution.mismatch, "Call screen_look and choose a current #index with its exact expected_label.")
            }
            val hint = if (beforeSnap.elements.isEmpty()) {
                "Accessibility returned 0 items for this dialog/overlay. Call tap_visual(target=\"$target\") for pixel-accurate vision grounding."
            } else {
                "Call screen_look() first to inspect the current live labels before retrying press(), or tap_visual(target=\"$target\") only if unlabeled."
            }
            return runtime.incident("element_not_found", "Could not find '$target'", hint)
        }
        KoraOverlayFx.showTarget(el.bounds, el.label)
        val beforeThumb = try {
            ScreenshotCapture.captureRawBitmap(service)?.let { bmp ->
                try {
                    Decision2Client.thumb(bmp)
                } finally {
                    bmp.recycle()
                }
            } ?: IntArray(0)
        } catch (_: Exception) {
            IntArray(0)
        }
        val tapped = service.clickElement(
            el = el,
            hold = args.boolArg("hold"),
            doubleTap = args.boolArg("double_tap"),
            requireCurrentMatch = true,
        )
        if (!tapped) {
            return runtime.incident("gesture_cancelled", "Tap failed on '${el.label}'", "Retry or scroll into view.")
        }
        val settle = runtime.awaitScreenSettled(service, beforeSnap.signature)
        var afterSnap = settle.snapshot
        var changed = settle.changed
        var source = "accessibility"
        var visualDiffPct = 0f
        // If a11y reported no change, check pixel diff to catch dialogs/overlays that render outside rootInActiveWindow.
        if (!changed && beforeThumb.isNotEmpty()) {
            delay(260L)
            val afterBmp = ScreenshotCapture.captureRawBitmap(service)
            if (afterBmp != null) {
                try {
                    visualDiffPct = Decision2Client.diffPercent(beforeThumb, Decision2Client.thumb(afterBmp))
                } finally {
                    afterBmp.recycle()
                }
            }
            if (visualDiffPct >= 1.2f) {
                changed = true
                // Re-read via observe() so the dialog/overlay gets OCR + visual_geometry elements immediately.
                val (observed, obsSource) = observe(service, runtime)
                if (observed.elements.isNotEmpty() || obsSource != "accessibility") {
                    afterSnap = observed
                    source = obsSource
                }
            }
        }
        // If a modal/popup is mid-animation (0 items), wait briefly and fall back to visual+OCR map.
        if (afterSnap.elements.isEmpty()) {
            val (observed, obsSource) = observe(service, runtime)
            afterSnap = observed
            source = obsSource
        }
        runtime.recordSuccess()
        return buildJsonObject {
            put("ok", true)
            put("tapped", el.label)
            put("index", el.index)
            put("screen_changed", changed)
            put("screen_settled", settle.settled)
            put("postcondition_verified", false)
            put("source", source)
            if (visualDiffPct > 0f) put("visual_diff_pct", "%.2f".format(visualDiffPct))
            if (changed && !settle.changed && source.startsWith("visual_geometry")) {
                put("note", "Tap opened a visual dialog/overlay outside the accessibility tree (visual_diff=${"%.2f".format(visualDiffPct)}%). Do NOT repeat the previous press() — inspect screen_map/screen or use tap_visual() for options inside this dialog.")
            } else if (changed && afterSnap.elements.isEmpty()) {
                put("note", "Tap succeeded and opened an overlay/dialog with 0 accessibility items. Do NOT repeat press() — use tap_visual() to interact inside this open dialog.")
            } else {
                runtime.loopWarning()?.let { put("loop_warning", it) }
            }
            put("app", afterSnap.packageName)
            afterSnap.formatDelta(beforeSnap).takeIf { it.isNotEmpty() }?.let { put("delta", it) }
            put("screen_map", afterSnap.formatMap())
            put("screen", afterSnap.formatCompact())
        }
    }

    suspend fun tapVisual(service: KoraAccessibilityService, runtime: ToolRuntime, args: JsonObject): JsonObject {
        val target = args.strArg("target").ifEmpty { args.strArg("label") }
        if (target.isEmpty()) {
            return runtime.incident("invalid_args", "Missing target description", "Pass target='exact button/option description'.")
        }
        val beforeSnap = runtime.capture(service)
        KoraOverlayFx.showScan()
        val beforeBmp = ScreenshotCapture.captureRawBitmap(service)
            ?: return runtime.incident("screenshot_failed", "Screenshot unavailable", "Use screen_look or press instead.")
        val beforeThumb = try {
            Decision2Client.thumb(beforeBmp)
        } catch (_: Exception) {
            IntArray(0)
        }
        val grounded = try {
            Decision2Client.locateOnGrid(service, beforeBmp, target)
        } finally {
            beforeBmp.recycle()
        }
        if (!grounded.found) {
            return runtime.incident(
                "visual_not_found",
                "Could not visually locate '$target': ${grounded.reason}",
                "Verify the target is on screen or scroll into view.",
            )
        }
        // Wide rows/buttons often split probability across 2-3 fine-grid cells; accept >=0.30 when clarity is strong.
        val confident = grounded.confidence >= 0.50 || (grounded.clarity >= 1.15 && grounded.confidence >= 0.30)
        if (!confident) {
            return runtime.incident(
                "low_confidence",
                "Decision 2 was unsure about '$target' (cell=${grounded.cellId}, conf=${"%.2f".format(grounded.confidence)}, clarity=${"%.2f".format(grounded.clarity)}). Refused to blind-tap.",
                "Use press(#number) if the element is in screen_look, or describe the target more specifically.",
            )
        }
        if (runtime.capture(service).signature != beforeSnap.signature) {
            return runtime.incident("stale_visual_target", "Screen changed while locating '$target'. Refused to tap the old visual position.", "Capture the current screen again and re-locate the target.")
        }
        val (sw, sh) = KoraAccessibilityService.screenSize(service)
        val px = (grounded.xNorm * sw).coerceIn(8f, (sw - 8).toFloat())
        val py = (grounded.yNorm * sh).coerceIn(8f, (sh - 8).toFloat())
        val half = 42
        val targetRect = android.graphics.Rect(
            (px - half).toInt().coerceAtLeast(0),
            (py - half).toInt().coerceAtLeast(0),
            (px + half).toInt().coerceAtMost(sw),
            (py + half).toInt().coerceAtMost(sh),
        )
        KoraOverlayFx.showTarget(targetRect, target)
        if (!service.tap(px, py)) {
            return runtime.incident("gesture_cancelled", "Tap cancelled on '$target'", "Retry tap_visual.")
        }
        val settle = runtime.awaitScreenSettled(service, beforeSnap.signature)
        val afterSnap = settle.snapshot
        val a11yChanged = settle.changed
        delay(220L)
        val afterBmp = ScreenshotCapture.captureRawBitmap(service)
        var globalDiff = 0f
        var localDiff = 0f
        val visualVerified = afterBmp != null && beforeThumb.isNotEmpty()
        if (afterBmp != null && beforeThumb.isNotEmpty()) {
            try {
                val afterThumb = Decision2Client.thumb(afterBmp)
                globalDiff = Decision2Client.diffPercent(beforeThumb, afterThumb)
                localDiff = Decision2Client.localDiffPercent(beforeThumb, afterThumb, grounded.xNorm, grounded.yNorm)
            } finally {
                afterBmp.recycle()
            }
        }
        // Local patch diff catches tiny 24dp radio/checkbox toggles even when global diff is <0.2%.
        val visualChanged = localDiff >= 1.8f || globalDiff >= 0.25f
        val anyChanged = a11yChanged || visualChanged
        if (visualVerified && !anyChanged) {
            return buildJsonObject {
                put("ok", false)
                put("verified", false)
                put("incident_category", "no_effect")
                put("error", "Tapped '$target' (cell=${grounded.cellId}) but neither the UI tree nor pixels changed.")
                put("cell", grounded.cellId)
                put("visual_diff_pct", "%.2f".format(globalDiff))
                put("local_diff_pct", "%.2f".format(localDiff))
                put("screen_changed", false)
                put("app", afterSnap.packageName)
                put("screen", afterSnap.formatCompact())
            }
        }
        runtime.recordSuccess()
        return buildJsonObject {
            put("ok", true)
            put("verified", false)
            put("change_detected", anyChanged)
            put("screen_settled", settle.settled)
            put("postcondition_verified", false)
            put("tapped", target)
            put("cell", grounded.cellId)
            put("confidence", "%.2f".format(grounded.confidence))
            put("clarity", "%.2f".format(grounded.clarity))
            put("x", "%.3f".format(grounded.xNorm))
            put("y", "%.3f".format(grounded.yNorm))
            put("visual_changed", visualChanged)
            put("visual_diff_pct", "%.2f".format(globalDiff))
            put("local_diff_pct", "%.2f".format(localDiff))
            put("screen_changed", anyChanged)
            put("app", afterSnap.packageName)
            afterSnap.formatDelta(beforeSnap).takeIf { it.isNotEmpty() }?.let { put("delta", it) }
            put("screen_map", afterSnap.formatMap())
            put("screen", afterSnap.formatCompact())
        }
    }

    suspend fun tapAt(service: KoraAccessibilityService, runtime: ToolRuntime, args: JsonObject): JsonObject {
        val (sw, sh) = KoraAccessibilityService.screenSize(service)
        val rawX = args.strArg("x").toFloatOrNull()
        val rawY = args.strArg("y").toFloatOrNull()
        val label = args.strArg("label").ifBlank { "visual target" }
        if (rawX == null || rawY == null || rawX !in 0f..1000f || rawY !in 0f..1000f) {
            return runtime.incident("invalid_args", "Invalid x/y coordinates", "Pass normalized 0..1000 x and y coordinates.")
        }
        val px = ((rawX / 1000f) * sw).coerceIn(8f, (sw - 8).toFloat())
        val py = ((rawY / 1000f) * sh).coerceIn(8f, (sh - 8).toFloat())
        val half = 42
        val targetRect = android.graphics.Rect(
            (px - half).toInt().coerceAtLeast(0),
            (py - half).toInt().coerceAtLeast(0),
            (px + half).toInt().coerceAtMost(sw),
            (py + half).toInt().coerceAtMost(sh),
        )
        val observedSignature = runtime.consumeVisualObservation()
            ?: return runtime.incident("stale_visual_target", "tap_at requires a recent screen_visual observation.", "Call screen_visual() and use coordinates from that screenshot.")
        val beforeSnap = runtime.capture(service)
        if (beforeSnap.signature != observedSignature) {
            return runtime.incident("stale_visual_target", "The screen changed since screen_visual(). Refused to tap stale coordinates.", "Capture the current screen again and reselect the target.")
        }
        val usePixelDiff = beforeSnap.elements.size <= 3
        val beforeThumb = if (usePixelDiff) {
            ScreenshotCapture.captureRawBitmap(service)?.let { b ->
                try { Decision2Client.thumb(b) } finally { if (!b.isRecycled) b.recycle() }
            }
        } else null
        KoraOverlayFx.showTarget(targetRect, label)
        if (!service.tap(px, py)) {
            return runtime.incident("gesture_cancelled", "Tap cancelled at ($rawX, $rawY)", "Retry tap_at or call screen_visual().")
        }
        val settle = runtime.awaitScreenSettled(service, beforeSnap.signature)
        var afterSnap = settle.snapshot
        var changed = settle.changed
        var verifiedBy = if (changed) "accessibility" else "none"
        var pixelDiffPct = 0f
        if (!changed && usePixelDiff && beforeThumb != null) {
            delay(300L)
            val afterThumb = ScreenshotCapture.captureRawBitmap(service)?.let { b ->
                try { Decision2Client.thumb(b) } finally { if (!b.isRecycled) b.recycle() }
            }
            if (afterThumb != null) {
                pixelDiffPct = Decision2Client.diffPercent(beforeThumb, afterThumb)
                if (pixelDiffPct >= 1.8f) {
                    changed = true
                    verifiedBy = "pixel_diff"
                }
            }
        }
        // If a modal/popup is mid-animation (0 items), wait briefly so the real elements appear.
        var retries = 0
        while (afterSnap.elements.isEmpty() && retries < 2) {
            delay(320L)
            afterSnap = runtime.capture(service)
            retries++
        }
        if (!changed && afterSnap.elements.isNotEmpty()) {
            return buildJsonObject {
                put("ok", false)
                put("verified", false)
                put("incident_category", "no_effect")
                put("error", "Tapped '$label' at ($rawX, $rawY) but the screen did not change.")
                put("tapped", label)
                put("screen_changed", false)
                put("app", afterSnap.packageName)
                put("screen", afterSnap.formatCompact())
            }
        }
        runtime.recordSuccess()
        return buildJsonObject {
            put("ok", true)
            put("tapped", label)
            put("x", "%.3f".format(px / sw))
            put("y", "%.3f".format(py / sh))
            put("screen_changed", changed)
            put("verified_by", verifiedBy)
            if (pixelDiffPct > 0f) put("pixel_diff_pct", "%.2f".format(pixelDiffPct))
            put("screen_settled", settle.settled)
            put("postcondition_verified", false)
            if (afterSnap.elements.isEmpty()) {
                put("note", "This overlay/dialog has 0 accessibility items, so screen_changed cannot be verified from the text tree. Call screen_visual() to check visually before pressing back.")
            } else {
                runtime.loopWarning()?.let { put("loop_warning", it) }
            }
            put("app", afterSnap.packageName)
            afterSnap.formatDelta(beforeSnap).takeIf { it.isNotEmpty() }?.let { put("delta", it) }
            put("screen_map", afterSnap.formatMap())
            put("screen", afterSnap.formatCompact())
        }
    }

    suspend fun pressSequence(service: KoraAccessibilityService, runtime: ToolRuntime, args: JsonObject): JsonObject {
        val targets = args.strListArg("targets")
        val expectedLabels = args.strListArg("expected_labels")
        if (targets.isEmpty()) return runtime.incident("invalid_args", "Empty targets list", "Pass at least one target.")
        val missingExpected = missingExpectedLabels(targets, expectedLabels)
        if (missingExpected.isNotEmpty()) {
            return runtime.incident(
                "missing_expected_labels",
                "Index target(s) ${missingExpected.joinToString()} require matching expected_labels",
                "Re-read the current screen and pass expected_labels for every #index target (or use unique visible labels). Indices shift when the screen changes.",
            )
        }
        val beforeSnap = runtime.capture(service)
        val startWinChange = service.lastWindowChange
        val tapped = mutableListOf<String>()
        var currentSnap = beforeSnap

        for ((idx, t) in targets.withIndex()) {
            // Abort batch immediately if a surprise dialog/app popped up mid-sequence (ported from iCode PhoneActionBatch).
            if (idx > 0 && service.lastWindowChange > startWinChange) {
                val curSnap = runtime.capture(service)
                if (curSnap.packageName != beforeSnap.packageName) {
                    return buildJsonObject {
                        put("ok", false)
                        put("verified", false)
                        put("incident_category", "window_changed")
                        put("tapped_sequence", tapped.joinToString(" -> "))
                        put("error", "Stopped before '$t' because the active app/window unexpectedly changed.")
                        put("app", curSnap.packageName)
                        put("screen", curSnap.formatCompact())
                    }
                }
            }
            val snap = runtime.capture(service)
            currentSnap = snap
            val expected = expectedLabels.getOrNull(idx)?.trim().orEmpty()
            var resolution = runtime.resolveTarget(snap, t, expected)
            var el = resolution.element
            if (expected.isBlank() && t.trim().startsWith("#")) {
                return runtime.incident(
                    "missing_expected_label",
                    "Numeric target '$t' is unsafe in a changing sequence without an expected label.",
                    "Re-read the screen and pass a fresh index with its expected_labels entry, or use an exact unique visible label.",
                )
            }
            if (el != null && !el.clickable) {
                return runtime.incident(
                    "target_not_clickable",
                    "Sequence target '$t' resolved to non-clickable text '${el.label}'.",
                    "Use the corresponding clickable control from a fresh screen snapshot.",
                )
            }
            if (el == null) {
                // UI may still be animating after the previous tap — wait briefly and re-capture once.
                delay(180L)
                val retrySnap = runtime.capture(service)
                resolution = runtime.resolveTarget(retrySnap, t, expected)
                el = resolution.element
            }
            if (el == null) {
                if (resolution.ambiguous.isNotEmpty()) {
                    val candidates = resolution.ambiguous.joinToString { "#${it.index} '${it.label}' at (${it.centerX},${it.centerY})" }
                    return runtime.incident(
                        "ambiguous_target",
                        "Step '$t' matches multiple visible controls: $candidates",
                        "Replan with the intended fresh #index and expected_labels; repeated labels are never picked by first-match order.",
                    )
                }
                if (resolution.mismatch.isNotEmpty()) {
                    return runtime.incident("stale_target", resolution.mismatch, "Re-read the current screen and use a current #index with expected_labels.")
                }
                return runtime.incident(
                    "sequence_miss",
                    "Step '$t' not found after ${tapped.joinToString()}",
                    "Call screen_look and continue from the current screen.",
                )
            }
            KoraOverlayFx.showTarget(el.bounds, el.label)
            if (!service.clickElement(el, requireCurrentMatch = true)) {
                return runtime.incident("gesture_cancelled", "Tap cancelled on '${el.label}'", "Retry remaining steps.")
            }
            tapped.add(el.label)
            val settled = runtime.awaitScreenSettled(service, snap.signature)
            if (!settled.settled) {
                return buildJsonObject {
                    put("ok", false)
                    put("error", "Screen did not settle after sequence step '${el.label}'. Stopped before the next target.")
                    put("screen_settled", false)
                    put("tapped_sequence", tapped.joinToString(" -> "))
                    put("app", settled.snapshot.packageName)
                    put("screen", settled.snapshot.formatCompact())
                }
            }
            currentSnap = settled.snapshot
        }
        val finalSettle = runtime.awaitScreenSettled(service, currentSnap.signature)
        var afterSnap = finalSettle.snapshot
        val changed = afterSnap.signature != beforeSnap.signature
        // If a modal/popup is mid-animation (0 items), wait briefly so the real elements appear.
        var retries = 0
        while (afterSnap.elements.isEmpty() && retries < 2) {
            delay(320L)
            afterSnap = runtime.capture(service)
            retries++
        }
        runtime.recordSuccess()
        return buildJsonObject {
                put("ok", true)
                put("sequence_complete", tapped.size == targets.size)
                put("screen_settled", finalSettle.settled)
                put("postcondition_verified", false)
                put("tapped_sequence", tapped.joinToString(" -> "))
                put("tapped_count", tapped.size)
                put("requested_count", targets.size)
            put("screen_changed", changed)
            put("app", afterSnap.packageName)
            afterSnap.formatDelta(beforeSnap).takeIf { it.isNotEmpty() }?.let { put("delta", it) }
            put("screen_map", afterSnap.formatMap())
            put("screen", afterSnap.formatCompact())
        }
    }

    /** Explicit #index targets are only safe when paired with the expected visible label from the same snapshot. */
    internal fun missingExpectedLabels(targets: List<String>, expectedLabels: List<String>): List<String> =
        targets.filterIndexed { idx, target ->
            target.trim().startsWith("#") && expectedLabels.getOrNull(idx).orEmpty().isBlank()
        }

    suspend fun typeText(service: KoraAccessibilityService, runtime: ToolRuntime, args: JsonObject): JsonObject {
        val mode = args.strArg("mode").lowercase().ifEmpty { "replace" }
        val text = runtime.normalizeDigits(args.strArg("text"))
        val submit = args.boolArg("submit")
        if (mode == "clear") {
            if (service.isFocusedFieldPassword()) {
                return runtime.incident("secure_field_blocked", "Refusing to modify a password/secure field", "Ask the user to clear passwords, PINs, and OTPs manually.")
            }
            val before = runtime.capture(service)
            val cleared = service.clearFocusedText()
            if (!cleared) return runtime.incident("no_input_field", "Could not clear focused field", "Tap the input field first, then retry.")
            val after = runtime.awaitScreenSettled(service, before.signature).snapshot
            runtime.recordSuccess()
            return buildJsonObject {
                put("ok", true)
                put("mode", "clear")
                put("cleared", true)
                put("screen_changed", after.signature != before.signature)
                put("screen", after.formatCompact())
            }
        }
        if (text.isEmpty()) return runtime.incident("invalid_args", "Empty text", "Provide text to type, or use mode='clear'.")
        if (service.isFocusedFieldPassword()) {
            return runtime.incident("secure_field_blocked", "Refusing to type into a password/secure field", "Ask the user to enter passwords, PINs, and OTPs manually.")
        }
        val beforeSnap = runtime.capture(service)
        var ok = if (mode == "append") service.appendFocusedText(text) else service.setTextOnFocused(text)
        var autoFocused: String? = null
        if (!ok) {
            // Self-healing auto-focus: find an editable field or search bar on the live screen, tap it, and retry once.
            val live = runtime.capture(service)
            val candidate = live.elements.firstOrNull { it.editable }
                ?: live.elements.firstOrNull { it.clickable && it.label.contains("search", ignoreCase = true) }
            if (candidate != null && service.clickElement(candidate, requireCurrentMatch = true)) {
                autoFocused = candidate.label
                runtime.awaitScreenSettled(service, live.signature, timeoutMs = 900L)
                if (service.isFocusedFieldPassword()) {
                    return runtime.incident("secure_field_blocked", "Refusing to type into a password/secure field", "Ask the user to enter passwords, PINs, and OTPs manually.")
                }
                ok = if (mode == "append") service.appendFocusedText(text) else service.setTextOnFocused(text)
            }
        }
        if (!ok) {
            return runtime.incident("no_input_field", "No editable field focused", "Tap the input field first, then call type_text.")
        }
        // Settle the typed text first so submit verification only sees changes caused by submitting.
        var afterSnap = runtime.awaitScreenSettled(service, beforeSnap.signature).snapshot
        var submitted = false
        var submitDispatched = false
        if (submit) {
            // Fields focused via ACTION_CLICK do not attach the IME, so IME_ENTER is silently dropped.
            if (!service.isImeAcceptingText()) {
                service.showImeForFocusedField()
                afterSnap = runtime.awaitScreenSettled(service, afterSnap.signature).snapshot
            }
            submitDispatched = service.submitFocused()
            val settled = runtime.awaitScreenSettled(service, afterSnap.signature)
            afterSnap = settled.snapshot
            submitted = submitDispatched && settled.settled && settled.changed
            if (!submitted && submitDispatched && service.isImeAcceptingText()) {
                val keyOk = com.example.kora.core.ShizukuHelper.runCommand("input keyevent 66").isSuccess
                if (keyOk) {
                    val fallback = runtime.awaitScreenSettled(service, afterSnap.signature)
                    afterSnap = fallback.snapshot
                    submitted = fallback.settled && fallback.changed
                }
            }
        }
        val changed = afterSnap.signature != beforeSnap.signature
        // If a modal/popup is mid-animation (0 items), wait briefly so the real elements appear.
        var retries = 0
        while (afterSnap.elements.isEmpty() && retries < 2) {
            delay(320L)
            afterSnap = runtime.capture(service)
            retries++
        }
        runtime.recordSuccess()
        if (submitDispatched) runtime.recordSubmitted(afterSnap.packageName)
        return buildJsonObject {
            put("ok", true)
            put("postcondition_verified", false)
            put("typed", text)
            put("submitted", submitted)
            if (submit) put("submit_dispatched", submitDispatched)
            if (autoFocused != null) put("auto_focused", autoFocused)
            put("screen_changed", changed)
            put("screen_settled", if (submit) submitted else true)
            if (submit && !submitted) {
                put("submitted_verified", false)
                put("note", if (submitDispatched) "Submit was dispatched but no screen change was observed. Inspect the current screen before deciding whether to retry." else "Text was typed, but submit was not dispatched. Inspect the current screen before retrying.")
            } else if (submitted) {
                put("submitted_verified", false)
                put("note", "Submit action dispatched and screen changed. Inspect the result before claiming completion; do not immediately repeat it.")
            }
            put("screen", afterSnap.formatCompact())
        }
    }

    suspend fun pressTypeSubmit(service: KoraAccessibilityService, runtime: ToolRuntime, args: JsonObject): JsonObject {
        val target = args.strArg("target").ifEmpty { args.strArg("number") }.ifEmpty { args.strArg("label") }
        val text = args.strArg("text")
        val submit = if (args.containsKey("submit")) args.boolArg("submit") else true
        if (target.isEmpty() || text.isEmpty()) {
            return runtime.incident("invalid_args", "Missing target or text", "Pass target='field name/number' and text='text to type'.")
        }
        val pressRes = press(service, runtime, buildJsonObject { put("number", target) })
        if (pressRes["ok"]?.toString()?.lowercase() != "true") {
            return pressRes
        }
        delay(120L)
        return typeText(service, runtime, buildJsonObject {
            put("text", text)
            if (submit) put("submit", true)
        })
    }

    suspend fun find(service: KoraAccessibilityService, runtime: ToolRuntime, args: JsonObject): JsonObject {
        val label = args.strArg("label")
        if (label.isEmpty()) return runtime.incident("invalid_args", "Missing label", "Pass label='target text/button'.")
        val maxScrolls = (args.intArg("max_scrolls") ?: 3).coerceIn(1, 5)

        var snap = runtime.lastSnapshot ?: runtime.capture(service)
        var match = runtime.findByLabel(snap.elements, label)
        var scrollsDone = 0

        while (match == null && scrollsDone < maxScrolls) {
            val scrollRes = scroll(service, runtime, buildJsonObject { put("direction", "down") })
            scrollsDone++
            snap = runtime.capture(service)
            match = runtime.findByLabel(snap.elements, label)
            if (scrollRes["ok"]?.toString() != "true" || snap.elements.isEmpty()) break
        }

        if (match == null) {
            return runtime.incident("element_not_found", "Could not find '$label' after $scrollsDone scrolls", "Try another label or tap_visual.")
        }
        runtime.recordSuccess()
        return buildJsonObject {
            put("ok", true)
            put("found", match.label)
            put("index", match.index)
            put("scrolls_done", scrollsDone)
            put("bounds", "[${match.bounds.left},${match.bounds.top},${match.bounds.right},${match.bounds.bottom}]")
            put("app", snap.packageName)
            put("screen", snap.formatCompact())
        }
    }

    /** Polls the live screen until `label` appears, respecting the HUD Stop button. */
    suspend fun waitForElement(service: KoraAccessibilityService, runtime: ToolRuntime, args: JsonObject): JsonObject {
        val label = args.strArg("label")
        if (label.isEmpty()) return runtime.incident("invalid_args", "Missing label", "Pass the text/button label to wait for.")
        val timeoutSec = (args.intArg("timeout_seconds") ?: 60).coerceIn(1, 300)
        val deadlineMs = System.currentTimeMillis() + timeoutSec * 1_000L
        val ctx = com.example.kora.KoraApp.instance
        com.example.kora.overlay.AgentHudOverlay.resetCancel()
        val startedAt = System.currentTimeMillis()
        while (System.currentTimeMillis() < deadlineMs) {
            if (com.example.kora.overlay.AgentHudOverlay.isCancelled()) {
                com.example.kora.overlay.AgentHudOverlay.complete(ctx, "Stopped waiting")
                return buildJsonObject {
                    put("ok", false)
                    put("error", "stopped_by_user")
                    put("waited_for", label)
                }
            }
            val elapsedSec = ((System.currentTimeMillis() - startedAt) / 1_000L).toInt()
            com.example.kora.overlay.AgentHudOverlay.show(ctx, "Waiting for '$label' (${elapsedSec}s)...")
            val snap = runtime.capture(service)
            val match = runtime.findByLabel(snap.elements, label, excludeEditable = true, allowSubstring = false)
            if (match != null) {
                runtime.recordSuccess()
                com.example.kora.overlay.AgentHudOverlay.show(ctx, "Found '${match.label}'", autoHideMs = 1_500L)
                return buildJsonObject {
                    put("ok", true)
                    put("found", match.label)
                    put("index", match.index)
                    put("waited_ms", System.currentTimeMillis() - startedAt)
                    put("app", snap.packageName)
                    put("screen", snap.formatCompact())
                }
            }
            delay(800L)
        }
        com.example.kora.overlay.AgentHudOverlay.complete(ctx, "Timeout waiting for '$label'")
        val latest = runtime.capture(service)
        return buildJsonObject {
            put("ok", false)
            put("error", "timeout")
            put("waited_for", label)
            put("timeout_seconds", timeoutSec)
            put("app", latest.packageName)
            put("screen", latest.formatCompact())
        }
    }

    suspend fun scroll(service: KoraAccessibilityService, runtime: ToolRuntime, args: JsonObject): JsonObject {
        val dir = args.strArg("direction").lowercase()
        val (sw, sh) = KoraAccessibilityService.screenSize(service)
        val beforeSnap = runtime.capture(service)
        if (dir !in setOf("up", "down", "left", "right", "top", "bottom")) {
            return runtime.incident("invalid_args", "Invalid direction '$dir'", "Use up, down, left, right, top, or bottom.")
        }
        val rawTarget = args.strArg("target").trim()
        val normalizedScrollTarget = rawTarget.takeIf { it.toIntOrNull() != null }?.let { "#$it" } ?: rawTarget
        val explicitScrollIdx = normalizedScrollTarget.takeIf { it.startsWith("#") }?.removePrefix("#")?.toIntOrNull()
        val requestedTarget = if (normalizedScrollTarget.isNotBlank()) {
            // Bare/explicit numeric targets on scroll() always refer to a container #index; ignore search-goal expected_label mismatches.
            val directScrollable = explicitScrollIdx?.let { idx -> beforeSnap.elements.firstOrNull { it.index == idx && it.scrollable } }
            directScrollable
                ?: runtime.resolveTarget(beforeSnap, normalizedScrollTarget, args.strArg("expected_label")).element
                ?: return runtime.incident("stale_target", "Scroll target '$rawTarget' is not uniquely visible", "Re-read screen_look and pass a fresh target and expected_label.")
        } else null
        if (requestedTarget != null && !requestedTarget.scrollable) {
            return runtime.incident("invalid_target", "Scroll target '${requestedTarget.label}' is not scrollable", "Choose a visible scrollable container or picker wheel.")
        }
        val scrollTarget = requestedTarget?.takeIf { it.scrollable } ?: if (requestedTarget == null) beforeSnap.elements
            .filter { it.scrollable && it.bounds.contains(sw / 2, sh / 2) && it.bounds.width() >= sw * 0.35f && it.bounds.height() >= sh * 0.15f }
            .minByOrNull { it.bounds.width() * it.bounds.height() } else null
        val area = scrollTarget?.bounds ?: android.graphics.Rect(0, 0, sw, sh)
        val cx = area.exactCenterX()
        val cy = area.exactCenterY()
        val untilValue = args.strArg("until").trim()
        val maxSteps = when {
            args.intArg("steps") != null -> args.intArg("steps")!!.coerceIn(1, 60)
            untilValue.isNotBlank() -> 60
            else -> 1
        }
        val isCompactWheel = scrollTarget != null && area.height() < sh * 0.45f
        val wheelLabelNow: (com.example.kora.accessibility.ScreenSnapshot) -> String = { snap ->
            if (scrollTarget == null) ""
            else snap.elements.firstOrNull { it.scrollable && it.bounds == area }?.label
                ?: snap.elements.firstOrNull { it.bounds == area }?.label
                ?: ""
        }
        if (untilValue.isNotBlank() && scrollTarget != null && matchesScrollUntil(wheelLabelNow(beforeSnap), untilValue, runtime)) {
            val currentLabel = wheelLabelNow(beforeSnap)
            runtime.recordSuccess()
            return buildJsonObject {
                put("ok", true)
                put("screen_settled", true)
                put("postcondition_verified", true)
                put("target_reached", true)
                put("current_value", currentLabel)
                put("direction", dir)
                put("steps_requested", maxSteps)
                put("steps_completed", 0)
                put("screen_changed", false)
                put("screen", beforeSnap.formatCompact())
            }
        }

        if (dir == "top" || dir == "bottom") {
            val startSig = beforeSnap.signature
            fun scrollNode(snap: com.example.kora.accessibility.ScreenSnapshot) =
                snap.elements.firstOrNull { it.scrollable && it.bounds == area }
            fun atRequestedEdge(el: com.example.kora.accessibility.ScreenElement?): Boolean {
                if (el == null) return false
                // Native Android edge signal: only trust when the node explicitly reports directional scroll state.
                if (!el.canScrollForward && !el.canScrollBackward) return false
                return if (dir == "bottom") !el.canScrollForward else !el.canScrollBackward
            }
            if (atRequestedEdge(scrollNode(beforeSnap))) {
                runtime.recordSuccess()
                return buildJsonObject {
                    put("ok", true)
                    put("direction", dir)
                    put("scroll_count", 0)
                    put("reached_edge", true)
                    put("edge_source", "accessibility_action")
                    put("screen_changed", false)
                    put("screen", beforeSnap.formatCompact())
                }
            }
            fun contentKey(snap: com.example.kora.accessibility.ScreenSnapshot): String =
                snap.elements
                    .filter { it.label.isNotBlank() && !it.scrollable && area.contains(it.bounds.centerX(), it.bounds.centerY()) }
                    .joinToString("|") { it.label.trim() }
            var prevSig = startSig
            var prevContent = contentKey(beforeSnap)
            val useVisualMotion = beforeSnap.elements.size <= 3
            var prevThumb: IntArray? = if (useVisualMotion) {
                ScreenshotCapture.captureRawBitmap(service)?.let { b ->
                    try { Decision2Client.thumb(b) } finally { if (!b.isRecycled) b.recycle() }
                }
            } else null
            var count = 0
            var reachedEdge = false
            var edgeSource = "content_unchanged"
            var sameCount = 0
            // Stop immediately when Android reports no further scroll action in that direction; fall back to visual motion or label comparison for custom views.
            for (step in 1..14) {
                val localY1 = if (dir == "bottom") area.bottom - area.height() * 0.16f else area.top + area.height() * 0.20f
                val localY2 = if (dir == "bottom") area.top + area.height() * 0.14f else area.bottom - area.height() * 0.16f
                val ok = service.swipe(cx, localY1, cx, localY2, 160L)
                if (!ok) break
                count++
                delay(280L)
                if (useVisualMotion && prevThumb != null) {
                    val curThumb = ScreenshotCapture.captureRawBitmap(service)?.let { b ->
                        try { Decision2Client.thumb(b) } finally { if (!b.isRecycled) b.recycle() }
                    }
                    if (curThumb != null) {
                        val motion = com.example.kora.accessibility.VisualMapFallback.motionScrollEdge(prevThumb, curThumb)
                        prevThumb = curThumb
                        if (motion == com.example.kora.accessibility.VisualMapFallback.ScrollMotion.EDGE_REACHED) {
                            reachedEdge = true
                            edgeSource = "visual_motion"
                            break
                        }
                        if (motion == com.example.kora.accessibility.VisualMapFallback.ScrollMotion.MOVED) {
                            sameCount = 0
                            continue
                        }
                    }
                }
                val now = runtime.capture(service)
                if (atRequestedEdge(scrollNode(now))) {
                    reachedEdge = true
                    edgeSource = "accessibility_action"
                    break
                }
                val nowContent = contentKey(now)
                if (now.signature == prevSig || (prevContent.isNotBlank() && nowContent == prevContent)) {
                    sameCount++
                    if (sameCount >= 2) {
                        reachedEdge = true
                        break
                    }
                } else {
                    sameCount = 0
                    prevSig = now.signature
                    prevContent = nowContent
                }
            }
            val finalSnap = runtime.capture(service)
            val realChanged = finalSnap.signature != startSig
            runtime.recordSuccess()
            return buildJsonObject {
                put("ok", count > 0 || reachedEdge)
                put("direction", dir)
                put("scroll_count", count)
                put("reached_edge", reachedEdge)
                put("edge_source", edgeSource)
                put("screen_changed", realChanged)
                finalSnap.formatDelta(beforeSnap).takeIf { it.isNotEmpty() }?.let { put("delta", it) }
                put("screen_map", finalSnap.formatMap())
                put("screen", finalSnap.formatCompact())
            }
        }

        val startFrac = if (isCompactWheel) 0.64f else 0.74f
        val endFrac = if (isCompactWheel) 0.36f else 0.28f
        val (x1, y1, x2, y2) = when (dir) {
            "down" -> listOf(cx, area.top + area.height() * startFrac, cx, area.top + area.height() * endFrac)
            "up" -> listOf(cx, area.top + area.height() * endFrac, cx, area.top + area.height() * startFrac)
            "left" -> listOf(area.left + area.width() * 0.80f, cy, area.left + area.width() * 0.20f, cy)
            "right" -> listOf(area.left + area.width() * 0.20f, cy, area.left + area.width() * 0.80f, cy)
            else -> return runtime.incident("invalid_args", "Invalid direction '$dir'", "Use up, down, left, right, top, or bottom.")
        }
        val isAtEdgeFor: (com.example.kora.accessibility.ScreenElement?) -> Boolean = { el ->
            el != null && (el.canScrollForward || el.canScrollBackward) && when (dir) {
                "down", "right" -> !el.canScrollForward
                "up", "left" -> !el.canScrollBackward
                else -> false
            }
        }
        if (dir in setOf("down", "up", "left", "right") && isAtEdgeFor(scrollTarget)) {
            runtime.recordSuccess()
            return buildJsonObject {
                put("ok", true)
                put("direction", dir)
                put("steps_requested", maxSteps)
                put("steps_completed", 0)
                put("reached_edge", true)
                put("edge_source", "accessibility_action")
                put("screen_changed", false)
                put("screen_map", beforeSnap.formatMap())
                put("screen", beforeSnap.formatCompact())
            }
        }
        // Prefer the visible scroll container under the viewport center; a screen may expose
        // several nested scrollables (e.g. wheels plus a settings list).
        var settle: ScreenSettleResult? = null
        var afterSnap = beforeSnap
        var changed = false
        var completedSteps = 0
        var targetReached = false
        var reachedEdge = false
        var unchangedWheelSteps = 0
        for (step in 0 until maxSteps) {
            val stepStart = afterSnap.signature
            val prevWheelValue = wheelLabelNow(afterSnap)
            var acted = false
            // On wheel pickers, tapping the adjacent child (±1) avoids swipe fling/inertia overshoot.
            if (isCompactWheel && untilValue.isNotBlank() && (dir == "up" || dir == "down")) {
                val adj = afterSnap.elements.firstOrNull {
                    it.bounds != area &&
                        area.contains(it.bounds) &&
                        if (dir == "up") it.bounds.centerY() < area.centerY() - area.height() / 6
                        else it.bounds.centerY() > area.centerY() + area.height() / 6
                }
                if (adj != null) {
                    acted = service.tap(adj.bounds.exactCenterX(), adj.bounds.exactCenterY())
                    if (acted) {
                        delay(180L)
                        afterSnap = runtime.capture(service)
                        settle = null
                    }
                }
            }
            val wheelChanged = prevWheelValue.isNotBlank() && wheelLabelNow(afterSnap) != prevWheelValue
            if (!acted || (!wheelChanged && afterSnap.signature == stepStart)) {
                val semanticOk = scrollTarget != null && service.semanticScroll(dir, scrollTarget.bounds)
                if (semanticOk) {
                    if (maxSteps == 1) {
                        settle = runtime.awaitScreenSettled(service, stepStart)
                        afterSnap = settle.snapshot
                    } else {
                        delay(260L)
                        afterSnap = runtime.capture(service)
                        settle = null
                    }
                }
                val afterSemanticChanged = if (prevWheelValue.isNotBlank()) wheelLabelNow(afterSnap) != prevWheelValue else afterSnap.signature != stepStart
                val semanticNodeNow = afterSnap.elements.firstOrNull { it.scrollable && it.bounds == area }
                if (isAtEdgeFor(semanticNodeNow)) {
                    reachedEdge = true
                    if (afterSemanticChanged) {
                        changed = true
                        completedSteps++
                    }
                    break
                }
                if (!semanticOk || !afterSemanticChanged) {
                    val swipeMs = if (isCompactWheel) 340L else if (maxSteps == 1) 320L else 240L
                    KoraOverlayFx.showSwipe(x1, y1, x2, y2, swipeMs)
                    if (!service.swipe(x1, y1, x2, y2, swipeMs)) {
                        if (completedSteps == 0) return runtime.incident("gesture_cancelled", "Scroll cancelled", "Re-read the screen and retry.")
                        break
                    }
                    delay(if (isCompactWheel) 320L else if (maxSteps == 1) 100L else 120L)
                    afterSnap = runtime.capture(service)
                    settle = null
                }
            }
            val newWheelValue = wheelLabelNow(afterSnap)
            val progressed = if (untilValue.isNotBlank() && prevWheelValue.isNotBlank()) {
                newWheelValue != prevWheelValue
            } else {
                afterSnap.signature != stepStart
            }
            if (!progressed) {
                unchangedWheelSteps++
                if (unchangedWheelSteps >= 2) break
            } else {
                unchangedWheelSteps = 0
                changed = true
                completedSteps++
            }
            if (isAtEdgeFor(afterSnap.elements.firstOrNull { it.scrollable && it.bounds == area })) {
                reachedEdge = true
                break
            }
            if (untilValue.isNotBlank() && scrollTarget != null && matchesScrollUntil(newWheelValue, untilValue, runtime)) {
                // Re-read after wheel momentum settles so we never claim a mid-fling value.
                delay(280L)
                afterSnap = runtime.capture(service)
                if (matchesScrollUntil(wheelLabelNow(afterSnap), untilValue, runtime)) {
                    targetReached = true
                    break
                }
            }
        }
        // If a modal/popup is mid-animation (0 items), wait briefly so the real elements appear.
        var retries = 0
        while (afterSnap.elements.isEmpty() && retries < 2) {
            delay(320L)
            afterSnap = runtime.capture(service)
            retries++
        }
        runtime.recordSuccess()
        val finalWheelValue = wheelLabelNow(afterSnap)
        return buildJsonObject {
            put("ok", true)
            put("screen_settled", settle?.settled == true)
            put("postcondition_verified", untilValue.isNotBlank() && targetReached)
            if (untilValue.isNotBlank()) put("target_reached", targetReached)
            if (finalWheelValue.isNotBlank()) put("current_value", finalWheelValue)
            put("direction", dir)
            put("steps_requested", maxSteps)
            put("steps_completed", completedSteps)
            if (reachedEdge) {
                put("reached_edge", true)
                put("edge_source", "accessibility_action")
            }
            put("screen_changed", changed)
            runtime.loopWarning()?.let { put("loop_warning", it) }
            afterSnap.formatDelta(beforeSnap).takeIf { it.isNotEmpty() }?.let { put("delta", it) }
            put("screen_map", afterSnap.formatMap())
            put("screen", afterSnap.formatCompact())
        }
    }

    /** Generic target matcher for picker/wheel scrolls: numeric equality ignores leading zeros & unit hints. */
    internal fun matchesScrollUntil(currentLabel: String, until: String, runtime: ToolRuntime = ToolRuntime()): Boolean {
        val normCurrent = runtime.normalizeDigits(currentLabel).trim()
        val normUntil = runtime.normalizeDigits(until).trim()
        if (normCurrent.isEmpty() || normUntil.isEmpty()) return false
        if (normUntil.all { it.isDigit() }) {
            val leadNum = Regex("^\\s*(\\d+)").find(normCurrent)?.groupValues?.get(1)?.toLongOrNull() ?: return false
            val targetNum = normUntil.toLongOrNull() ?: return false
            return leadNum == targetNum
        }
        val cleanCurrent = normCurrent.substringBefore("You are now using a picker").trim()
        return cleanCurrent.equals(normUntil, ignoreCase = true) ||
            cleanCurrent.startsWith(normUntil, ignoreCase = true) ||
            Regex("\\b${Regex.escape(normUntil)}\\b", RegexOption.IGNORE_CASE).containsMatchIn(cleanCurrent)
    }

    suspend fun swipe(service: KoraAccessibilityService, runtime: ToolRuntime, args: JsonObject): JsonObject {
        val x1n = args.strArg("x1").toFloatOrNull() ?: return runtime.incident("invalid_args", "Bad x1", "Use 0..1.")
        val y1n = args.strArg("y1").toFloatOrNull() ?: return runtime.incident("invalid_args", "Bad y1", "Use 0..1.")
        val x2n = args.strArg("x2").toFloatOrNull() ?: return runtime.incident("invalid_args", "Bad x2", "Use 0..1.")
        val y2n = args.strArg("y2").toFloatOrNull() ?: return runtime.incident("invalid_args", "Bad y2", "Use 0..1.")
        val dur = (args.intArg("duration_ms") ?: 300).coerceIn(80, 1500).toLong()
        val (sw, sh) = KoraAccessibilityService.screenSize(service)
        val beforeSnap = runtime.capture(service)
        if (x1n !in 0f..1f || y1n !in 0f..1f || x2n !in 0f..1f || y2n !in 0f..1f) {
            return runtime.incident("invalid_args", "Swipe coordinates out of range", "Use normalized 0..1 values for all four coordinates.")
        }
        val rawTarget = args.strArg("target").trim()
        val normalizedSwipeTarget = rawTarget.takeIf { it.toIntOrNull() != null }?.let { "#$it" } ?: rawTarget
        val target = if (normalizedSwipeTarget.isNotBlank()) runtime.resolveTarget(beforeSnap, normalizedSwipeTarget, args.strArg("expected_label")).element
            ?: return runtime.incident("stale_target", "Swipe target '$rawTarget' is not uniquely visible", "Re-read screen_look and pass a fresh target and expected_label.")
        else null
        if (target != null && !target.scrollable) return runtime.incident("invalid_target", "Swipe target '${target.label}' is not scrollable", "Choose a visible scrollable container or picker wheel.")
        val region = target?.bounds
        val sx1 = (x1n * sw).coerceIn(region?.left?.toFloat() ?: 0f, region?.right?.toFloat() ?: sw.toFloat())
        val sy1 = (y1n * sh).coerceIn(region?.top?.toFloat() ?: 0f, region?.bottom?.toFloat() ?: sh.toFloat())
        val sx2 = (x2n * sw).coerceIn(region?.left?.toFloat() ?: 0f, region?.right?.toFloat() ?: sw.toFloat())
        val sy2 = (y2n * sh).coerceIn(region?.top?.toFloat() ?: 0f, region?.bottom?.toFloat() ?: sh.toFloat())
        val holdMs = (args.intArg("hold_start_ms") ?: 0).coerceIn(0, 1500).toLong()
        val isHorizontal = kotlin.math.abs(sy2 - sy1) < sh * 0.08f
        val usedSeekBar = holdMs == 0L && isHorizontal && service.setSeekBarProgress(sy1, (sx2 / sw).coerceIn(0f, 1f))
        if (!usedSeekBar) {
            KoraOverlayFx.showSwipe(sx1, sy1, sx2, sy2, dur)
            val ok = if (holdMs > 0L) {
                service.holdDrag(sx1, sy1, sx2, sy2, holdMs, dur)
            } else {
                service.swipe(sx1, sy1, sx2, sy2, dur)
            }
            if (!ok) return runtime.incident("gesture_cancelled", "Swipe cancelled", "Retry swipe.")
        }
        var (afterSnap, changed) = runtime.awaitScreenSettled(service, beforeSnap.signature)
        // If a modal/popup is mid-animation (0 items), wait briefly so the real elements appear.
        var retries = 0
        while (afterSnap.elements.isEmpty() && retries < 2) {
            delay(320L)
            afterSnap = runtime.capture(service)
            retries++
        }
        if (!changed && afterSnap.elements.isNotEmpty()) {
            return buildJsonObject {
                put("ok", false)
                put("verified", false)
                put("incident_category", "no_effect")
                put("error", "Swipe did not change the screen or slider value.")
                put("screen_changed", false)
                runtime.loopWarning()?.let { put("loop_warning", it) }
                put("screen", afterSnap.formatCompact())
            }
        }
        runtime.recordSuccess()
        return buildJsonObject {
            put("ok", true)
            put("verified", true)
            put("method", if (usedSeekBar) "seekbar_set_progress" else "swipe")
            put("screen_changed", changed)
            runtime.loopWarning()?.let { put("loop_warning", it) }
            afterSnap.formatDelta(beforeSnap).takeIf { it.isNotEmpty() }?.let { put("delta", it) }
            put("screen_map", afterSnap.formatMap())
            put("screen", afterSnap.formatCompact())
        }
    }

    suspend fun pinch(service: KoraAccessibilityService, runtime: ToolRuntime, args: JsonObject): JsonObject {
        val x = args.strArg("x").toFloatOrNull()
        val y = args.strArg("y").toFloatOrNull()
        if (x == null || y == null || x !in 0f..1f || y !in 0f..1f) {
            return runtime.incident("invalid_args", "Invalid pinch center", "Pass x and y in normalized 0..1 coordinates.")
        }
        val before = runtime.capture(service)
        if (!service.pinch(x * before.width, y * before.height, args.boolArg("zoom_in"))) {
            return runtime.incident("gesture_cancelled", "Pinch gesture was rejected", "The current Android accessibility gesture path may not support this gesture.")
        }
        val settle = runtime.awaitScreenSettled(service, before.signature)
        if (settle.changed) runtime.recordSuccess()
        return buildJsonObject {
            put("ok", settle.settled)
            put("dispatched", true)
            put("verified", false)
            put("screen_changed", settle.changed)
            put("screen_settled", settle.settled)
            put("app", settle.snapshot.packageName)
            if (!settle.changed) put("note", "Gesture was dispatched but no screen change was observed; inspect before retrying.")
            put("screen", settle.snapshot.formatCompact())
        }
    }
}
