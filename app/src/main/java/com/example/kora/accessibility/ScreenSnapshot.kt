package com.example.kora.accessibility

import android.accessibilityservice.AccessibilityService
import android.graphics.Rect
import android.os.Build
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo

data class ScreenElement(
    val index: Int,
    val label: String,
    val role: String,
    val bounds: Rect,
    val clickable: Boolean,
    val editable: Boolean,
    val scrollable: Boolean,
    val checked: Boolean?,
    val resourceId: String,
    val positionTag: String,
    val progress: String = "",
    val canScrollForward: Boolean = false,
    val canScrollBackward: Boolean = false,
) {
    val centerX: Int get() = bounds.centerX()
    val centerY: Int get() = bounds.centerY()
}

data class ScreenSnapshot(
    val packageName: String,
    val elements: List<ScreenElement>,
    val width: Int,
    val height: Int,
) {
    val signature: String
        get() = buildString {
            append(packageName)
            elements.forEach { e ->
                append('|').append(e.label.take(24))
                    .append(':').append(e.bounds.left).append(',').append(e.bounds.top)
                    .append(':').append(e.checked ?: "")
                    .append(':').append(e.progress)
            }
        }

    fun formatCompact(): String = buildString {
        appendLine("app: $packageName (${width}x$height, ${elements.size} items)")
        elements.forEach { e ->
            val flags = buildList {
                if (e.editable) add("input")
                if (e.checked == true) add("ON")
                if (e.checked == false) add("OFF")
                if (e.scrollable) {
                    add("scroll")
                    when {
                        e.canScrollBackward && e.canScrollForward -> {
                            add("more_up")
                            add("more_down")
                        }
                        e.canScrollForward -> add("at_top")
                        e.canScrollBackward -> add("at_bottom")
                    }
                }
                if (e.progress.isNotEmpty()) add("val=${e.progress}")
            }.joinToString(",")
            append("#${e.index} ")
            append(if (e.role.isNotEmpty()) "${e.role}: " else "")
            append("\"${e.label}\"")
            if (flags.isNotEmpty()) append(" [$flags]")
            append(" bounds=[${e.bounds.left},${e.bounds.top},${e.bounds.right},${e.bounds.bottom}] (${e.positionTag})")
            appendLine()
        }
    }.trimEnd()
}

internal fun targetBoundsMatch(
    observedLabel: String,
    observedLeft: Int,
    observedTop: Int,
    observedRight: Int,
    observedBottom: Int,
    targetLabel: String,
    targetLeft: Int,
    targetTop: Int,
    targetRight: Int,
    targetBottom: Int,
): Boolean = observedLabel == targetLabel && observedLeft == targetLeft && observedTop == targetTop &&
    observedRight == targetRight && observedBottom == targetBottom

internal fun ScreenSnapshot.currentTargetMatch(target: ScreenElement): ScreenElement? =
    elements.firstOrNull {
        targetBoundsMatch(
            it.label, it.bounds.left, it.bounds.top, it.bounds.right, it.bounds.bottom,
            target.label, target.bounds.left, target.bounds.top, target.bounds.right, target.bounds.bottom,
        ) &&
            (it.clickable || it.editable || it.scrollable)
    }

object ScreenSnapshotBuilder {
    private const val MAX_ELEMENTS = 140
    private val NOISE_ROLES = setOf("layout", "viewgroup", "framelayout", "linearlayout", "relativelayout")

    fun capture(service: AccessibilityService): ScreenSnapshot {
        val (sw, sh) = KoraAccessibilityService.screenSize(service)
        val roots = collectRoots(service)
        val seenKeys = mutableSetOf<String>()
        val items = mutableListOf<ScreenElement>()
        var resolvedPkg = ""

        for (root in roots) {
            runCatching { root.refresh() }
            val before = items.size
            visit(root, sw, sh, items, seenKeys)
            // Per-window recovery: if a foreground dialog/popup emitted 0 items, retry it ignoring visibility
            // even when a background activity window below it has elements.
            if (items.size == before) {
                visit(root, sw, sh, items, seenKeys, ignoreVisibility = true)
            }
            val pkg = root.packageName?.toString().orEmpty()
            if (items.size > before && pkg.isNotEmpty() && pkg != "com.android.systemui") {
                if (resolvedPkg.isEmpty()) resolvedPkg = pkg
            }
            if (items.size >= MAX_ELEMENTS) break
        }
        // Root fallback: if window traversal yielded 0 items globally, try rootInActiveWindow directly.
        if (items.isEmpty()) {
            service.rootInActiveWindow?.let { activeRoot ->
                runCatching { activeRoot.refresh() }
                visit(activeRoot, sw, sh, items, seenKeys)
                if (items.isEmpty()) {
                    visit(activeRoot, sw, sh, items, seenKeys, ignoreVisibility = true)
                }
                if (items.isNotEmpty()) resolvedPkg = activeRoot.packageName?.toString().orEmpty()
            }
        }
        val finalPkg = resolvedPkg.ifBlank {
            roots.firstOrNull()?.packageName?.toString().orEmpty()
        }.ifBlank {
            service.rootInActiveWindow?.packageName?.toString().orEmpty()
        }.ifBlank { "unknown" }
        val fused = fuseRowLabels(items, sh)
        return ScreenSnapshot(
            packageName = finalPkg,
            elements = fused,
            width = sw,
            height = sh,
        )
    }

    /**
     * Layer 1 Row/Sibling Text Fusion:
     * Gives generic switches/checkboxes/radios ("Off", "On") the label of their nearest same-row text.
     */
    internal fun fuseRowLabels(elements: List<ScreenElement>, screenHeight: Int): List<ScreenElement> {
        val generic = setOf("", "on", "off", "switch", "checkbox", "toggle", "radio", "true", "false")
        val rowTolerance = (screenHeight * 0.035f).toInt().coerceAtLeast(32)
        return elements.map { el ->
            val isToggle = el.role == "switch" || el.role == "checkbox" || el.role == "radio"
            if (!isToggle || el.label.lowercase().trim() !in generic) return@map el
            val neighbor = elements
                .filter { other ->
                    other.index != el.index &&
                        other.label.isNotBlank() &&
                        other.label.lowercase().trim() !in generic &&
                        kotlin.math.abs(other.centerY - el.centerY) <= rowTolerance
                }
                .minByOrNull { kotlin.math.abs(it.centerY - el.centerY) * 2 + kotlin.math.abs(it.centerX - el.centerX) / 4 }
            if (neighbor != null) el.copy(label = neighbor.label.take(90)) else el
        }
    }

    internal fun collectRoots(service: AccessibilityService): List<AccessibilityNodeInfo> {
        val out = mutableListOf<AccessibilityNodeInfo>()
        val windows = runCatching { service.windows }.getOrNull().orEmpty()
        val (_, sh) = KoraAccessibilityService.screenSize(service)
        val filtered = windows.filter { w ->
            when (w.type) {
                AccessibilityWindowInfo.TYPE_APPLICATION,
                AccessibilityWindowInfo.TYPE_INPUT_METHOD -> true
                AccessibilityWindowInfo.TYPE_SYSTEM -> {
                    // Only keep full-screen/dialog system panels (Quick Settings, permission/system dialogs);
                    // skip thin status bar & navigation bar strips so they don't eat elements or steal activePkg.
                    val b = Rect()
                    w.getBoundsInScreen(b)
                    b.height() >= (sh * 0.25f).toInt()
                }
                else -> false
            }
        }.sortedWith(
            compareByDescending<AccessibilityWindowInfo> { it.isFocused }
                .thenByDescending { it.isActive }
                .thenByDescending { it.type == AccessibilityWindowInfo.TYPE_APPLICATION }
                .thenByDescending { it.layer },
        )
        for (w in filtered) {
            // Android 13+ hybrid prefetch fetches the tree in far fewer IPC round-trips (ported from iCode PhoneTree).
            val root = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                runCatching { w.getRoot(AccessibilityNodeInfo.FLAG_PREFETCH_DESCENDANTS_HYBRID) }.getOrNull() ?: w.root
            } else {
                w.root
            } ?: continue
            // Skip Kora's own overlay window when another app window is present.
            if (w.type == AccessibilityWindowInfo.TYPE_SYSTEM && root.packageName?.toString() == service.packageName) continue
            out.add(root)
        }
        if (out.isEmpty()) {
            service.rootInActiveWindow?.let { out.add(it) }
        }
        return out
    }

    private fun visit(
        node: AccessibilityNodeInfo?,
        sw: Int,
        sh: Int,
        out: MutableList<ScreenElement>,
        seenKeys: MutableSet<String>,
        insideLabeledClickable: Boolean = false,
        depth: Int = 0,
        ignoreVisibility: Boolean = false,
    ) {
        if (node == null || out.size >= MAX_ELEMENTS) return
        if (ignoreVisibility && depth > 0) runCatching { node.refresh() }
        if (!ignoreVisibility && depth > 0 && !node.isVisibleToUser) return
        val rect = Rect()
        node.getBoundsInScreen(rect)
        val inBounds = rect.width() > 4 && rect.height() > 4 &&
            rect.right > 0 && rect.bottom > 0 && rect.left < sw && rect.top < sh

        val clickable = node.isClickable || node.isLongClickable
        val editable = node.isEditable
        val scrollable = node.isScrollable
        val checkable = node.isCheckable
        val role = shortRole(node.className?.toString().orEmpty())
        val ownText = cleanText(node.text?.toString())
        val ownDesc = cleanText(node.contentDescription?.toString())
        val resId = readableResourceId(node.viewIdResourceName)

        var label = when {
            ownText.isNotEmpty() && ownDesc.isNotEmpty() && !ownDesc.equals(ownText, ignoreCase = true) ->
                "$ownText · $ownDesc"
            ownText.isNotEmpty() -> ownText
            ownDesc.isNotEmpty() -> ownDesc
            else -> ""
        }
        if (label.isEmpty()) {
            val hint = cleanText(node.hintText?.toString())
            if (hint.isNotEmpty()) label = hint
        }
        if (label.isEmpty() && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val state = cleanText(node.stateDescription?.toString())
            if (state.isNotEmpty()) label = state
        }

        // Aggregate short child labels when a clickable container itself has no text/desc.
        if (label.isEmpty() && clickable && inBounds) {
            val childLabels = mutableListOf<String>()
            collectChildLabels(node, childLabels, depth = 0, ignoreVisibility = ignoreVisibility)
            label = childLabels.distinct().take(3).joinToString(" · ")
        }
        if (label.isEmpty() && (clickable || editable) && resId.isNotEmpty()) {
            label = resId
        }

        val interactive = clickable || editable || scrollable || checkable
        val iconButtonSize = clickable && inBounds &&
            rect.width() in 28..(sw * 0.45f).toInt() &&
            rect.height() in 28..(sh * 0.16f).toInt()
        val skipPlainText = insideLabeledClickable && !interactive
        val ghostBox = label.isEmpty() && !editable && !scrollable && !checkable && !iconButtonSize && (role.isEmpty() || role in NOISE_ROLES)

        var emittedHere = false
        if (inBounds && !skipPlainText && !ghostBox && (interactive || label.isNotEmpty())) {
            val dedupKey = "${label.lowercase()}|${rect.left / 12}|${rect.top / 12}|${rect.width() / 24}"
            if (label.isNotEmpty() || editable || scrollable || iconButtonSize) {
                if (seenKeys.add(dedupKey)) {
                    val resolvedLabel = label.ifEmpty {
                        when {
                            editable -> "input"
                            scrollable -> "scrollable"
                            role.isNotEmpty() && role !in NOISE_ROLES -> "$role icon"
                            else -> "icon button"
                        }
                    }.take(90)
                    out.add(
                        ScreenElement(
                            index = out.size + 1,
                            label = resolvedLabel,
                            role = if (role in NOISE_ROLES) "" else role,
                            bounds = rect,
                            clickable = clickable,
                            editable = editable,
                            scrollable = scrollable,
                            checked = if (checkable) node.isChecked else null,
                            resourceId = resId,
                            positionTag = positionTag(rect, sw, sh),
                            progress = node.rangeInfo?.let {
                                val c = if (it.max <= 1.5f) "%.2f".format(it.current) else "${it.current.toInt()}"
                                val m = if (it.max <= 1.5f) "%.2f".format(it.max) else "${it.max.toInt()}"
                                "$c/$m"
                            }.orEmpty(),
                            canScrollForward = scrollable && node.actionList.any { it.id == AccessibilityNodeInfo.ACTION_SCROLL_FORWARD },
                            canScrollBackward = scrollable && node.actionList.any { it.id == AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD },
                        ),
                    )
                    emittedHere = true
                }
            }
        }

        val suppressChildPlain = insideLabeledClickable || (emittedHere && clickable && label.isNotEmpty())
        val count = node.childCount
        for (i in 0 until count) {
            if (out.size >= MAX_ELEMENTS) break
            visit(node.getChild(i), sw, sh, out, seenKeys, suppressChildPlain, depth + 1, ignoreVisibility)
        }
    }

    private fun collectChildLabels(
        node: AccessibilityNodeInfo,
        acc: MutableList<String>,
        depth: Int,
        ignoreVisibility: Boolean = false,
    ) {
        if (depth > 3 || acc.size >= 4) return
        for (i in 0 until node.childCount) {
            val child = node.getChild(i) ?: continue
            if (!ignoreVisibility && !child.isVisibleToUser) continue
            val t = cleanText(child.text?.toString())
            val d = cleanText(child.contentDescription?.toString())
            val best = t.ifEmpty { d }
            if (best.isNotEmpty() && best.length <= 48) acc.add(best)
            else collectChildLabels(child, acc, depth + 1)
            if (acc.size >= 4) return
        }
    }

    private fun positionTag(r: Rect, sw: Int, sh: Int): String {
        val xRatio = r.centerX().toFloat() / sw.coerceAtLeast(1)
        val yRatio = r.centerY().toFloat() / sh.coerceAtLeast(1)
        val v = when {
            yRatio < 0.30f -> "top"
            yRatio > 0.70f -> "bottom"
            else -> "mid"
        }
        val h = when {
            xRatio < 0.33f -> "left"
            xRatio > 0.67f -> "right"
            else -> "center"
        }
        return "$v-$h"
    }

    private fun shortRole(className: String): String {
        val simple = className.substringAfterLast('.').lowercase()
        return when {
            "edittext" in simple -> "input"
            "button" in simple -> "button"
            "switch" in simple || "toggle" in simple -> "switch"
            "checkbox" in simple -> "checkbox"
            "radiobutton" in simple -> "radio"
            "image" in simple -> "image"
            "textview" in simple -> "text"
            else -> simple
        }
    }

    private fun readableResourceId(raw: String?): String {
        val id = raw?.substringAfter(":id/", missingDelimiterValue = "").orEmpty()
        if (id.isEmpty() || id.length > 40) return ""
        return id.replace('_', ' ').trim()
    }

    private fun cleanText(raw: String?): String =
        raw?.replace(Regex("\\s+"), " ")?.trim().orEmpty()
}
