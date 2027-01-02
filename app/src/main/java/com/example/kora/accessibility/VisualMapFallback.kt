package com.example.kora.accessibility

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Rect

/**
 * On-device Visual Geometry + Motion-Diff fallback for apps that expose little/no Accessibility tree
 * (games, Canvas, Unity, OpenGL, custom Flutter widgets). Zero cloud calls, zero hardcoding.
 */
object VisualMapFallback {
    enum class ScrollMotion { MOVED, SMALL_CHANGE, EDGE_REACHED }

    internal data class RawBox(val left: Int, val top: Int, val right: Int, val bottom: Int, val score: Float)

    private const val GRID_W = 108
    private const val GRID_H = 240
    private const val MAX_BOXES = 24

    /** Extract interactive button/icon candidates from a screenshot and fuse them with OCR lines. */
    fun extract(
        bitmap: Bitmap,
        screenW: Int,
        screenH: Int,
        ocr: List<ScreenElement>,
        startIndex: Int,
    ): List<ScreenElement> {
        val gridW = if (screenW > screenH) GRID_H else GRID_W
        val gridH = if (screenW > screenH) GRID_W else GRID_H
        val scaled = Bitmap.createScaledBitmap(bitmap, gridW, gridH, true)
        val lum = IntArray(gridW * gridH)
        val pixels = IntArray(gridW * gridH)
        scaled.getPixels(pixels, 0, gridW, 0, 0, gridW, gridH)
        if (scaled !== bitmap && !scaled.isRecycled) scaled.recycle()

        for (i in pixels.indices) {
            val p = pixels[i]
            lum[i] = (Color.red(p) * 3 + Color.green(p) * 6 + Color.blue(p)) / 10
        }
        val boxes = detectFromLuminance(lum, gridW, gridH)
        return fuseWithOcr(boxes, gridW, gridH, screenW, screenH, ocr, startIndex)
    }

    /** Pure JVM contour/box detector over a grayscale luminance grid. */
    internal fun detectFromLuminance(lum: IntArray, w: Int, h: Int): List<RawBox> {
        if (w < 8 || h < 8 || lum.size < w * h) return emptyList()
        val grad = IntArray(w * h)
        var sum = 0L
        var count = 0L
        val topSkip = (h * 0.045f).toInt().coerceAtLeast(1)
        val bottomSkip = (h * 0.965f).toInt().coerceAtMost(h - 2)

        for (y in topSkip until bottomSkip) {
            val row = y * w
            for (x in 1 until w - 1) {
                val gx = kotlin.math.abs(lum[row + x + 1] - lum[row + x - 1])
                val gy = kotlin.math.abs(lum[row + w + x] - lum[row - w + x])
                val g = gx + gy
                grad[row + x] = g
                sum += g
                count++
            }
        }
        if (count == 0L) return emptyList()
        val mean = sum.toFloat() / count
        var varSum = 0.0
        for (y in topSkip until bottomSkip) {
            val row = y * w
            for (x in 1 until w - 1) {
                val d = grad[row + x] - mean
                varSum += d * d
            }
        }
        val std = kotlin.math.sqrt(varSum / count).toFloat()
        val threshold = (mean + std * 1.45f).coerceAtLeast(38f)

        val visited = BooleanArray(w * h)
        val candidates = mutableListOf<RawBox>()
        val minW = (w * 0.07f).toInt().coerceAtLeast(4)
        val maxW = (w * 0.90f).toInt()
        val minH = (h * 0.025f).toInt().coerceAtLeast(4)
        val maxH = (h * 0.22f).toInt()
        val queue = IntArray(w * h)

        for (y in topSkip until bottomSkip) {
            for (x in 1 until w - 1) {
                val startIdx = y * w + x
                if (visited[startIdx] || grad[startIdx] < threshold) continue
                var head = 0
                var tail = 0
                queue[tail++] = startIdx
                visited[startIdx] = true
                var minX = x
                var maxX = x
                var minY = y
                var maxY = y
                var energy = 0f
                var hits = 0
                while (head < tail) {
                    val cur = queue[head++]
                    val cx = cur % w
                    val cy = cur / w
                    energy += grad[cur]
                    hits++
                    if (cx < minX) minX = cx
                    if (cx > maxX) maxX = cx
                    if (cy < minY) minY = cy
                    if (cy > maxY) maxY = cy
                    // 4-connected neighbors
                    if (cx > 1 && !visited[cur - 1] && grad[cur - 1] >= threshold) {
                        visited[cur - 1] = true; queue[tail++] = cur - 1
                    }
                    if (cx < w - 2 && !visited[cur + 1] && grad[cur + 1] >= threshold) {
                        visited[cur + 1] = true; queue[tail++] = cur + 1
                    }
                    if (cy > topSkip && !visited[cur - w] && grad[cur - w] >= threshold) {
                        visited[cur - w] = true; queue[tail++] = cur - w
                    }
                    if (cy < bottomSkip - 1 && !visited[cur + w] && grad[cur + w] >= threshold) {
                        visited[cur + w] = true; queue[tail++] = cur + w
                    }
                }
                val bw = maxX - minX + 1
                val bh = maxY - minY + 1
                if (bw in minW..maxW && bh in minH..maxH && hits >= 10) {
                    val area = (bw * bh).toFloat().coerceAtLeast(1f)
                    val density = hits / area
                    // Real UI buttons/icons have perimeter edges and cleaner interiors; noisy 3D foliage/textures fill the box.
                    val uiShapeBonus = if (density in 0.08f..0.62f) 1.35f else 0.70f
                    val aspect = bw.toFloat() / bh.toFloat()
                    val aspectBonus = if (aspect in 0.55f..4.5f) 1.15f else 0.75f
                    candidates.add(RawBox(minX, minY, maxX + 1, maxY + 1, (energy / hits) * uiShapeBonus * aspectBonus))
                }
            }
        }

        // Non-maximum suppression: drop smaller boxes heavily overlapping a stronger box.
        val sorted = candidates.sortedByDescending { it.score }
        val kept = mutableListOf<RawBox>()
        for (b in sorted) {
            if (kept.size >= MAX_BOXES) break
            val overlaps = kept.any { k -> iou(b, k) >= 0.45f }
            if (!overlaps) kept.add(b)
        }
        return kept
    }

    /** Fuse detected visual boxes with OCR text lines; unlabeled boxes remain spatial icon hints. */
    internal fun fuseWithOcr(
        boxes: List<RawBox>,
        gridW: Int,
        gridH: Int,
        screenW: Int,
        screenH: Int,
        ocr: List<ScreenElement>,
        startIndex: Int,
    ): List<ScreenElement> {
        var idx = startIndex
        val sx = screenW.toFloat() / gridW
        val sy = screenH.toFloat() / gridH
        val usedOcr = mutableSetOf<Int>()
        val out = mutableListOf<ScreenElement>()

        boxes.forEach { b ->
            val left = (b.left * sx).toInt().coerceIn(0, screenW)
            val top = (b.top * sy).toInt().coerceIn(0, screenH)
            val right = (b.right * sx).toInt().coerceIn(left + 1, screenW)
            val bottom = (b.bottom * sy).toInt().coerceIn(top + 1, screenH)
            val rect = Rect(left, top, right, bottom)
            val inside = ocr.filter { o ->
                val cx = (o.bounds.left + o.bounds.right) / 2
                val cy = (o.bounds.top + o.bounds.bottom) / 2
                cx in left..right && cy in top..bottom
            }
            val vPos = when {
                (top + bottom) / 2 < screenH / 3 -> "top"
                (top + bottom) / 2 > (screenH * 2) / 3 -> "bottom"
                else -> "mid"
            }
            val hPos = when {
                (left + right) / 2 < screenW / 3 -> "left"
                (left + right) / 2 > (screenW * 2) / 3 -> "right"
                else -> "center"
            }
            val pos = "$vPos-$hPos"
            val bwPx = right - left
            val bhPx = bottom - top
            val aspect = bwPx.toFloat() / bhPx.coerceAtLeast(1).toFloat()
            val shapeHint = when {
                aspect in 0.75f..1.35f && bwPx <= screenW * 0.14f -> "sq_icon"
                aspect >= 2.1f -> "wide_pill"
                else -> "box"
            }
            val label = if (inside.isNotEmpty()) {
                inside.forEach { usedOcr.add(it.index) }
                inside.joinToString(" ") { it.label }.take(80)
            } else {
                "visual_icon [$shapeHint] ($pos)"
            }
            out.add(
                ScreenElement(
                    index = ++idx,
                    label = label,
                    role = if (inside.isNotEmpty()) "visual_btn" else "visual_icon",
                    bounds = rect,
                    clickable = true,
                    editable = false,
                    scrollable = false,
                    checked = null,
                    resourceId = "",
                    positionTag = pos,
                ),
            )
        }
        // Keep OCR lines not enclosed in any detected box.
        ocr.filter { it.index !in usedOcr }.forEach { o ->
            out.add(o.copy(index = ++idx))
        }
        return out
    }

    /** Compare two Decision2Client.thumb() arrays across the middle band to detect scroll motion on games/Canvas. */
    fun motionScrollEdge(beforeThumb: IntArray, afterThumb: IntArray): ScrollMotion {
        if (beforeThumb.isEmpty() || beforeThumb.size != afterThumb.size) return ScrollMotion.SMALL_CHANGE
        val start = (beforeThumb.size * 0.22f).toInt()
        val end = (beforeThumb.size * 0.80f).toInt()
        var diffSum = 0L
        val n = (end - start).coerceAtLeast(1)
        for (i in start until end) {
            val a = beforeThumb[i]
            val b = afterThumb[i]
            val dr = kotlin.math.abs(((a shr 16) and 0xFF) - ((b shr 16) and 0xFF))
            val dg = kotlin.math.abs(((a shr 8) and 0xFF) - ((b shr 8) and 0xFF))
            val db = kotlin.math.abs((a and 0xFF) - (b and 0xFF))
            diffSum += (dr + dg + db) / 3
        }
        val pct = (diffSum.toFloat() / (n * 255f)) * 100f
        return when {
            pct < 1.2f -> ScrollMotion.EDGE_REACHED
            pct >= 3.0f -> ScrollMotion.MOVED
            else -> ScrollMotion.SMALL_CHANGE
        }
    }

    private fun iou(a: RawBox, b: RawBox): Float {
        val il = maxOf(a.left, b.left)
        val it = maxOf(a.top, b.top)
        val ir = minOf(a.right, b.right)
        val ib = minOf(a.bottom, b.bottom)
        val inter = (ir - il).coerceAtLeast(0) * (ib - it).coerceAtLeast(0)
        if (inter == 0) return 0f
        val areaA = (a.right - a.left) * (a.bottom - a.top)
        val areaB = (b.right - b.left) * (b.bottom - b.top)
        return inter.toFloat() / (areaA + areaB - inter).coerceAtLeast(1)
    }
}
