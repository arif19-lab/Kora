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
            description = "Tap one on-screen element by its #number or visible label. Always pass expected_label when tapping by number.",
            params = listOf(
                ParamSpec("number", "STRING", "Element #index or exact visible label to tap.", required = true),
                ParamSpec("expected_label", "STRING", "Optional expected text to verify/self-heal if indices shifted."),
                ParamSpec("hold", "BOOLEAN", "Long-press instead of a quick tap."),
                ParamSpec("double_tap", "BOOLEAN", "Double-tap the element."),
                ParamSpec("confirmed", "BOOLEAN", "Set true only after user explicitly confirms a destructive action."),
            ),
        ),
        ToolSpec(
            name = "press_sequence",
            description = "Tap multiple elements in strict order. Prefer exact visible labels over #index numbers so adjacent keys are never swapped.",
            params = listOf(
                ParamSpec("targets", "ARRAY", "Ordered list of exact visible labels (preferred) or #index numbers.", required = true, itemType = "STRING"),
                ParamSpec("expected_labels", "ARRAY", "Optional expected label for each step to verify and re-resolve if an index was off.", itemType = "STRING"),
            ),
        ),
        ToolSpec(
            name = "type_text",
            description = "Type text into the focused input field (with clipboard paste fallback).",
            params = listOf(
                ParamSpec("text", "STRING", "Text to type.", required = true),
                ParamSpec("submit", "BOOLEAN", "Press enter/search after typing."),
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
            description = "Scroll the current screen: up, down, left, right (single swipe), or top / bottom (auto-flings until the real top or bottom edge is reached).",
            params = listOf(
                ParamSpec("direction", "STRING", "Scroll direction.", required = true, enumValues = listOf("up", "down", "left", "right", "top", "bottom")),
            ),
        ),
        ToolSpec(
            name = "swipe",
            description = "Perform a directional swipe or drag-and-drop using normalized 0..1 coordinates.",
            params = listOf(
                ParamSpec("x1", "STRING", "Start X (0..1).", required = true),
                ParamSpec("y1", "STRING", "Start Y (0..1).", required = true),
                ParamSpec("x2", "STRING", "End X (0..1).", required = true),
                ParamSpec("y2", "STRING", "End Y (0..1).", required = true),
                ParamSpec("duration_ms", "INTEGER", "Duration in ms (default 300)."),
                ParamSpec("hold_start_ms", "INTEGER", "Optional long-press hold before dragging (e.g. 350 for drag-and-drop)."),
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
        var snap = runtime.capture(service)
        // Brief retry if an overlay/modal transition temporarily reports 0 items.
        var retries = 0
        while (snap.elements.isEmpty() && retries < 2) {
            delay(280L)
            snap = runtime.capture(service)
            retries++
        }
        // Layer 2 fallback: use Shizuku uiautomator dump when Accessibility tree is empty or obscured.
        var source = "accessibility"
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
        runtime.recordSuccess()
        return buildJsonObject {
            put("ok", true)
            put("app", snap.packageName)
            put("source", source)
            put("count", snap.elements.size)
            put("screen", snap.formatCompact())
        }
    }

    suspend fun captureVisual(service: KoraAccessibilityService, runtime: ToolRuntime): Pair<JsonObject, String?> {
        KoraOverlayFx.showScan()
        val snap = runtime.capture(service)
        val b64 = ScreenshotCapture.captureAnnotatedJpeg(service, snap.elements)
        val result = if (b64 != null) {
            runtime.recordSuccess()
            buildJsonObject {
                put("ok", true)
                put("app", snap.packageName)
                put("count", snap.elements.size)
                put(
                    "note",
                    if (snap.elements.isEmpty()) {
                        "Accessibility returned 0 items for this dialog/overlay. Use tap_visual(target=\"...\") for pixel-accurate vision grounding instead of guessing tap_at coordinates."
                    } else {
                        "Annotated Set-of-Mark screenshot sent to vision stream."
                    },
                )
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

        var (el, beforeSnap) = runtime.resolveElement(service, target, expected)

        // Fast Back Alias: if target is "back", check for clickable "Navigate up" / "Back" node, otherwise execute GLOBAL_ACTION_BACK instantly
        if (target.lowercase() == "back" || expected.lowercase() == "back") {
            val backEl = runtime.findByLabel(beforeSnap.elements, "Navigate up")
                ?: runtime.findByLabel(beforeSnap.elements, "Back")
            if (backEl != null && backEl.clickable) {
                el = backEl
            } else {
                val globBack = service.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK)
                val (afterSnap, changed) = runtime.awaitScreenSettled(service, beforeSnap.signature)
                runtime.recordSuccess()
                return buildJsonObject {
                    put("ok", globBack)
                    put("action", "back")
                    put("method", "global_action_back")
                    put("screen_changed", changed)
                    put("app", afterSnap.packageName)
                    put("screen", afterSnap.formatCompact())
                }
            }
        }
        if (runtime.isDuplicateSubmitPress(beforeSnap.packageName, expected.ifEmpty { target })) {
            return buildJsonObject {
                put("ok", true)
                put("skipped_duplicate_submit", true)
                put("note", "Already submitted by type_text(submit=true). Do NOT tap Search/Enter again; read the current screen.")
                put("app", beforeSnap.packageName)
                put("screen", beforeSnap.formatCompact())
            }
        }
        if (el == null && beforeSnap.elements.isNotEmpty()) {
            // Fast live-screen semantic recovery via Decision2Client before failing or calling slow tap_visual.
            val intent = args.strArg("intent")
            val resolvedIdx = Decision2Client.resolveElementIndex(
                context = service,
                target = target,
                expectedLabel = expected,
                intent = intent,
                screenCompact = beforeSnap.formatCompact(),
            )
            if (resolvedIdx != null) {
                el = beforeSnap.elements.firstOrNull { it.index == resolvedIdx }
            }
        }
        if (el == null) {
            val hint = if (beforeSnap.elements.isEmpty()) {
                "Accessibility returned 0 items for this dialog/overlay. Call tap_visual(target=\"$target\") for pixel-accurate vision grounding."
            } else {
                "Call screen_look() first to inspect the current live labels before retrying press(), or tap_visual(target=\"$target\") only if unlabeled."
            }
            return runtime.incident("element_not_found", "Could not find '$target'", hint)
        }
        KoraOverlayFx.showTarget(el.bounds, el.label)
        val tapped = service.clickElement(
            el = el,
            hold = args.boolArg("hold"),
            doubleTap = args.boolArg("double_tap"),
        )
        if (!tapped) {
            return runtime.incident("gesture_cancelled", "Tap failed on '${el.label}'", "Retry or scroll into view.")
        }
        var (afterSnap, changed) = runtime.awaitScreenSettled(service, beforeSnap.signature)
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
            put("tapped", el.label)
            put("index", el.index)
            put("screen_changed", changed)
            if (changed && afterSnap.elements.isEmpty()) {
                put("note", "Tap succeeded and opened an overlay/dialog with 0 accessibility items. Do NOT repeat press() — use tap_visual() to interact inside this open dialog.")
            } else {
                runtime.loopWarning()?.let { put("loop_warning", it) }
            }
            put("app", afterSnap.packageName)
            put("screen", afterSnap.formatCompact())
        }
    }

    suspend fun tapVisual(service: KoraAccessibilityService, runtime: ToolRuntime, args: JsonObject): JsonObject {
        val target = args.strArg("target").ifEmpty { args.strArg("label") }
        if (target.isEmpty()) {
            return runtime.incident("invalid_args", "Missing target description", "Pass target='exact button/option description'.")
        }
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
        val beforeSnap = runtime.lastSnapshot ?: runtime.capture(service)
        KoraOverlayFx.showTarget(targetRect, target)
        if (!service.tap(px, py)) {
            return runtime.incident("gesture_cancelled", "Tap cancelled on '$target'", "Retry tap_visual.")
        }
        val (afterSnap, a11yChanged) = runtime.awaitScreenSettled(service, beforeSnap.signature)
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
            put("verified", anyChanged)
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
        val beforeSnap = runtime.lastSnapshot ?: runtime.capture(service)
        KoraOverlayFx.showTarget(targetRect, label)
        if (!service.tap(px, py)) {
            return runtime.incident("gesture_cancelled", "Tap cancelled at ($rawX, $rawY)", "Retry tap_at or call screen_visual().")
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
            if (afterSnap.elements.isEmpty()) {
                put("note", "This overlay/dialog has 0 accessibility items, so screen_changed cannot be verified from the text tree. Call screen_visual() to check visually before pressing back.")
            } else {
                runtime.loopWarning()?.let { put("loop_warning", it) }
            }
            put("app", afterSnap.packageName)
            put("screen", afterSnap.formatCompact())
        }
    }

    suspend fun pressSequence(service: KoraAccessibilityService, runtime: ToolRuntime, args: JsonObject): JsonObject {
        val targets = args.strListArg("targets")
        val expectedLabels = args.strListArg("expected_labels")
        if (targets.isEmpty()) return runtime.incident("invalid_args", "Empty targets list", "Pass at least one target.")
        val beforeSnap = runtime.lastSnapshot ?: runtime.capture(service)
        val startWinChange = service.lastWindowChange
        val tapped = mutableListOf<String>()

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
            val snap = if (idx == 0) {
                val cached = runtime.lastSnapshot
                if (cached == null || cached.elements.isEmpty()) runtime.capture(service) else cached
            } else {
                runtime.capture(service)
            }
            val hashIdx = if (t.startsWith("#")) t.drop(1).toIntOrNull() else null
            val expected = expectedLabels.getOrNull(idx)?.trim().orEmpty()
            // Explicit "#10" ref first, then exact label so digits like "7" never hit index #7 by mistake.
            var el = hashIdx?.let { i -> snap.elements.firstOrNull { it.index == i } }
                ?: snap.elements.firstOrNull { it.label.equals(t, ignoreCase = true) }
                ?: t.toIntOrNull()?.let { i -> snap.elements.firstOrNull { it.index == i } }
                ?: runtime.findByLabel(snap.elements, t)
            // If expected_labels[idx] disagrees with the resolved element, re-resolve by label so we never tap the wrong key.
            if (expected.isNotEmpty() && (el == null || !el.label.contains(expected, ignoreCase = true))) {
                el = snap.elements.firstOrNull { it.label.equals(expected, ignoreCase = true) }
                    ?: runtime.findByLabel(snap.elements, expected)
            }
            if (el == null) {
                // UI may still be animating after the previous tap — wait briefly and re-capture once.
                delay(180L)
                val retrySnap = runtime.capture(service)
                el = hashIdx?.let { i -> retrySnap.elements.firstOrNull { it.index == i } }
                    ?: retrySnap.elements.firstOrNull { it.label.equals(t, ignoreCase = true) }
                    ?: t.toIntOrNull()?.let { i -> retrySnap.elements.firstOrNull { it.index == i } }
                    ?: runtime.findByLabel(retrySnap.elements, t)
                if (expected.isNotEmpty() && (el == null || !el.label.contains(expected, ignoreCase = true))) {
                    el = retrySnap.elements.firstOrNull { it.label.equals(expected, ignoreCase = true) }
                        ?: runtime.findByLabel(retrySnap.elements, expected)
                }
            }
            if (el == null) {
                return runtime.incident(
                    "sequence_miss",
                    "Step '$t' not found after ${tapped.joinToString()}",
                    "Call screen_look and continue from the current screen.",
                )
            }
            KoraOverlayFx.showTarget(el.bounds, el.label)
            if (!service.tap(el.centerX.toFloat(), el.centerY.toFloat())) {
                return runtime.incident("gesture_cancelled", "Tap cancelled on '${el.label}'", "Retry remaining steps.")
            }
            tapped.add(el.label)
            delay(130L)
        }
        var (afterSnap, changed) = runtime.awaitScreenSettled(service, beforeSnap.signature)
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
            put("tapped_sequence", tapped.joinToString(" -> "))
            put("screen_changed", changed)
            put("app", afterSnap.packageName)
            put("screen", afterSnap.formatCompact())
        }
    }

    suspend fun typeText(service: KoraAccessibilityService, runtime: ToolRuntime, args: JsonObject): JsonObject {
        val text = runtime.normalizeDigits(args.strArg("text"))
        val submit = args.boolArg("submit")
        if (text.isEmpty()) return runtime.incident("invalid_args", "Empty text", "Provide text to type.")
        val beforeSnap = runtime.lastSnapshot ?: runtime.capture(service)
        var ok = service.setTextOnFocused(text)
        var autoFocused: String? = null
        if (!ok) {
            // Self-healing auto-focus: find an editable field or search bar on the live screen, tap it, and retry once.
            val live = runtime.capture(service)
            val candidate = live.elements.firstOrNull { it.editable }
                ?: live.elements.firstOrNull { it.clickable && it.label.contains("search", ignoreCase = true) }
            if (candidate != null && service.clickElement(candidate)) {
                autoFocused = candidate.label
                runtime.awaitScreenSettled(service, live.signature, timeoutMs = 900L)
                ok = service.setTextOnFocused(text)
            }
        }
        if (!ok) {
            return runtime.incident("no_input_field", "No editable field focused", "Tap the input field first, then call type_text.")
        }
        // Settle the typed text first so submit verification only sees changes caused by submitting.
        var (afterSnap, _) = runtime.awaitScreenSettled(service, beforeSnap.signature)
        var submitted = false
        var submitDispatched = false
        if (submit) {
            submitDispatched = service.submitFocused()
            val settled = runtime.awaitScreenSettled(service, afterSnap.signature)
            afterSnap = settled.first
            submitted = submitDispatched && settled.second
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
        if (submitted) runtime.recordSubmitted(afterSnap.packageName)
        return buildJsonObject {
            put("ok", true)
            put("typed", text)
            put("submitted", submitted)
            if (submit) put("submit_dispatched", submitDispatched)
            if (autoFocused != null) put("auto_focused", autoFocused)
            put("screen_changed", changed)
            if (submit && !submitted) {
                put("submitted_verified", false)
                put("note", "Text was typed, but submitting did not change the screen. Tap the Search/Enter/Go button or call press(...).")
            } else if (submitted) {
                put("submitted_verified", true)
                put("note", "Already submitted. Do NOT tap Search/Enter again — read the results on screen.")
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
            val match = runtime.findByLabel(snap.elements, label, excludeEditable = true)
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
        val cx = sw * 0.5f
        val cy = sh * 0.5f

        if (dir == "top" || dir == "bottom") {
            val y1 = if (dir == "bottom") sh * 0.84f else sh * 0.20f
            val y2 = if (dir == "bottom") sh * 0.14f else sh * 0.84f
            val startSig = (runtime.lastSnapshot ?: runtime.capture(service)).signature
            var prevSig = startSig
            var count = 0
            var reachedEdge = false
            var sameCount = 0
            // 14 = 12 travel swipes + up to 2 unchanged swipes that confirm the real edge.
            for (step in 1..14) {
                val ok = service.swipe(cx, y1, cx, y2, 140L)
                if (!ok) break
                count++
                delay(280L)
                val now = runtime.capture(service)
                if (now.signature == prevSig) {
                    sameCount++
                    if (sameCount >= 2) {
                        reachedEdge = true
                        break
                    }
                } else {
                    sameCount = 0
                    prevSig = now.signature
                }
            }
            val finalSnap = runtime.capture(service)
            val realChanged = finalSnap.signature != startSig
            runtime.recordSuccess()
            return buildJsonObject {
                put("ok", count > 0)
                put("direction", dir)
                put("scroll_count", count)
                put("reached_edge", reachedEdge)
                put("screen_changed", realChanged)
                put("screen", finalSnap.formatCompact())
            }
        }

        val (x1, y1, x2, y2) = when (dir) {
            "down" -> listOf(cx, sh * 0.74f, cx, sh * 0.28f)
            "up" -> listOf(cx, sh * 0.28f, cx, sh * 0.74f)
            "left" -> listOf(sw * 0.80f, cy, sw * 0.20f, cy)
            "right" -> listOf(sw * 0.20f, cy, sw * 0.80f, cy)
            else -> return runtime.incident("invalid_args", "Invalid direction '$dir'", "Use up, down, left, right, top, or bottom.")
        }
        val beforeSnap = runtime.lastSnapshot ?: runtime.capture(service)
        // Prefer native semantic scroll; if it returns false OR didn't change the screen, fall back to physical swipe.
        val semanticOk = service.semanticScroll(dir)
        var (afterSnap, changed) = if (semanticOk) {
            runtime.awaitScreenSettled(service, beforeSnap.signature)
        } else {
            beforeSnap to false
        }
        if (!semanticOk || !changed) {
            KoraOverlayFx.showSwipe(x1, y1, x2, y2, 320L)
            val ok = service.swipe(x1, y1, x2, y2, 320L)
            if (!ok) return runtime.incident("gesture_cancelled", "Scroll cancelled", "Retry scroll.")
            val settled = runtime.awaitScreenSettled(service, beforeSnap.signature)
            afterSnap = settled.first
            changed = settled.second
        }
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
            put("direction", dir)
            put("screen_changed", changed)
            runtime.loopWarning()?.let { put("loop_warning", it) }
            put("screen", afterSnap.formatCompact())
        }
    }

    suspend fun swipe(service: KoraAccessibilityService, runtime: ToolRuntime, args: JsonObject): JsonObject {
        val x1n = args.strArg("x1").toFloatOrNull() ?: return runtime.incident("invalid_args", "Bad x1", "Use 0..1.")
        val y1n = args.strArg("y1").toFloatOrNull() ?: return runtime.incident("invalid_args", "Bad y1", "Use 0..1.")
        val x2n = args.strArg("x2").toFloatOrNull() ?: return runtime.incident("invalid_args", "Bad x2", "Use 0..1.")
        val y2n = args.strArg("y2").toFloatOrNull() ?: return runtime.incident("invalid_args", "Bad y2", "Use 0..1.")
        val dur = (args.intArg("duration_ms") ?: 300).coerceIn(80, 1500).toLong()
        val (sw, sh) = KoraAccessibilityService.screenSize(service)
        val beforeSnap = runtime.lastSnapshot ?: runtime.capture(service)
        if (x1n !in 0f..1f || y1n !in 0f..1f || x2n !in 0f..1f || y2n !in 0f..1f) {
            return runtime.incident("invalid_args", "Swipe coordinates out of range", "Use normalized 0..1 values for all four coordinates.")
        }
        val sx1 = (x1n * sw).coerceIn(0f, sw.toFloat())
        val sy1 = (y1n * sh).coerceIn(0f, sh.toFloat())
        val sx2 = (x2n * sw).coerceIn(0f, sw.toFloat())
        val sy2 = (y2n * sh).coerceIn(0f, sh.toFloat())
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
            put("screen", afterSnap.formatCompact())
        }
    }
}
