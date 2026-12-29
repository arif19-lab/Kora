package com.example.kora.accessibility

import android.graphics.Rect
import com.example.kora.core.ShizukuHelper

/**
 * Layer 2 Shizuku fallback:
 * Uses `uiautomator dump --compressed` when AccessibilityService returns an empty/obscured tree
 * (common on certain WebViews, overlays, and OEM system dialogs).
 */
object UiAutomatorFallback {
    private val nodeRegex = Regex("""<node\b([^>]*)>""")
    private val attrRegex = Regex("""([a-zA-Z0-9_-]+)="([^"]*)"""")
    private val boundsRegex = Regex("""\[(\d+),(\d+)]\[(\d+),(\d+)]""")

    suspend fun dumpIfAvailable(sw: Int, sh: Int): ScreenSnapshot? {
        val cmd = "uiautomator dump --compressed /data/local/tmp/kora_ui.xml >/dev/null 2>&1 && cat /data/local/tmp/kora_ui.xml"
        val xml = ShizukuHelper.runCommand(cmd).getOrNull()?.takeIf { "<node" in it } ?: return null
        return parseXml(xml, sw, sh)
    }

    internal fun parseXml(xml: String, sw: Int, sh: Int): ScreenSnapshot? {
        val elements = mutableListOf<ScreenElement>()
        val seen = mutableSetOf<String>()
        var pkg = ""

        for (match in nodeRegex.findAll(xml)) {
            if (elements.size >= 140) break
            val attrs = attrRegex.findAll(match.groupValues[1]).associate { it.groupValues[1] to it.groupValues[2] }
            val text = attrs["text"].orEmpty().trim()
            val desc = attrs["content-desc"].orEmpty().trim()
            val resId = attrs["resource-id"].orEmpty().substringAfter(":id/", "")
            val cls = attrs["class"].orEmpty().substringAfterLast('.').lowercase()
            val clickable = attrs["clickable"] == "true"
            val scrollable = attrs["scrollable"] == "true"
            val checkable = attrs["checkable"] == "true"
            val checked = if (checkable) attrs["checked"] == "true" else null
            val editable = "edittext" in cls
            if (pkg.isEmpty()) {
                val p = attrs["package"].orEmpty()
                if (p.isNotEmpty() && p != "com.android.systemui") pkg = p
            }

            val b = boundsRegex.find(attrs["bounds"].orEmpty()) ?: continue
            val rect = Rect(
                b.groupValues[1].toIntOrNull() ?: continue,
                b.groupValues[2].toIntOrNull() ?: continue,
                b.groupValues[3].toIntOrNull() ?: continue,
                b.groupValues[4].toIntOrNull() ?: continue,
            )
            if (rect.width() <= 4 || rect.height() <= 4) continue

            val label = when {
                text.isNotEmpty() && desc.isNotEmpty() && !desc.equals(text, ignoreCase = true) -> "$text · $desc"
                text.isNotEmpty() -> text
                desc.isNotEmpty() -> desc
                clickable && resId.isNotEmpty() -> resId.replace('_', ' ')
                else -> ""
            }.take(90)
            if (label.isEmpty() && !editable && !scrollable) continue

            val key = "${label.lowercase()}|${rect.left / 12}|${rect.top / 12}"
            if (!seen.add(key)) continue

            val yRatio = rect.centerY().toFloat() / sh.coerceAtLeast(1)
            val xRatio = rect.centerX().toFloat() / sw.coerceAtLeast(1)
            val v = if (yRatio < 0.30f) "top" else if (yRatio > 0.70f) "bottom" else "mid"
            val h = if (xRatio < 0.33f) "left" else if (xRatio > 0.67f) "right" else "center"
            val role = when {
                "edittext" in cls -> "input"
                "button" in cls -> "button"
                "switch" in cls || "toggle" in cls -> "switch"
                "checkbox" in cls -> "checkbox"
                "image" in cls -> "image"
                "textview" in cls -> "text"
                else -> cls
            }
            elements += ScreenElement(
                index = elements.size + 1,
                label = label.ifEmpty { if (editable) "input" else "scrollable" },
                role = role,
                bounds = rect,
                clickable = clickable,
                editable = editable,
                scrollable = scrollable,
                checked = checked,
                resourceId = resId,
                positionTag = "$v-$h",
            )
        }
        if (elements.isEmpty()) return null
        val fused = ScreenSnapshotBuilder.fuseRowLabels(elements, sh)
        return ScreenSnapshot(
            packageName = pkg.ifEmpty { "unknown" },
            elements = fused,
            width = sw,
            height = sh,
        )
    }
}
