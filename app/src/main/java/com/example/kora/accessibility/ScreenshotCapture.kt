package com.example.kora.accessibility

import android.accessibilityservice.AccessibilityService
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.os.Build
import android.util.Base64
import android.view.Display
import com.example.kora.core.KoraLog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import kotlin.coroutines.resume

object ScreenshotCapture {
    private const val MAX_DIM = 960
    private const val JPEG_QUALITY = 75

    suspend fun captureRawBitmap(service: AccessibilityService): Bitmap? = takeRawBitmap(service)

    suspend fun captureAnnotatedJpeg(
        service: AccessibilityService,
        elements: List<ScreenElement>,
    ): String? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return null
        val raw = takeRawBitmap(service) ?: return null
        return withContext(Dispatchers.Default) {
            try {
                val scale = minOf(1f, MAX_DIM.toFloat() / maxOf(raw.width, raw.height).coerceAtLeast(1))
                val outW = (raw.width * scale).toInt().coerceAtLeast(1)
                val outH = (raw.height * scale).toInt().coerceAtLeast(1)
                val mutable = Bitmap.createScaledBitmap(raw, outW, outH, true)
                    .copy(Bitmap.Config.ARGB_8888, true)
                if (elements.size <= 3) {
                    drawNormalizedRuler(mutable)
                }
                if (elements.isNotEmpty()) {
                    drawSetOfMark(mutable, elements, scale)
                }
                val baos = ByteArrayOutputStream()
                mutable.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, baos)
                mutable.recycle()
                Base64.encodeToString(baos.toByteArray(), Base64.NO_WRAP)
            } finally {
                raw.recycle()
            }
        }
    }

    private fun drawSetOfMark(bitmap: Bitmap, elements: List<ScreenElement>, scale: Float) {
        val canvas = Canvas(bitmap)
        val boxPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(180, 0, 229, 255)
            style = Paint.Style.STROKE
            strokeWidth = 2f
        }
        val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(215, 10, 18, 28)
            style = Paint.Style.FILL
        }
        val txtPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = 18f
            isFakeBoldText = true
        }
        val maxArea = bitmap.width * bitmap.height * 0.70f
        val skipRoles = setOf("recyclerview", "scrollview", "listview", "webview")
        val placedTags = mutableListOf<RectF>()
        // Prioritize clickable/editable icon buttons & skip huge wrapper containers (ported from iCode PhoneMarks).
        val prioritized = elements.filter { e ->
            val area = (e.bounds.width() * scale) * (e.bounds.height() * scale)
            area in 144f..maxArea && e.role !in skipRoles
        }.sortedByDescending { if (it.clickable || it.editable) 1 else 0 }.take(60)
        prioritized.forEach { e ->
            val r = RectF(
                e.bounds.left * scale,
                e.bounds.top * scale,
                e.bounds.right * scale,
                e.bounds.bottom * scale,
            )
            if (r.width() < 8f || r.height() < 8f) return@forEach
            val isUnlabeledIcon = e.clickable && (e.label.endsWith(" icon") || e.label == "icon button")
            boxPaint.color = if (isUnlabeledIcon) Color.argb(220, 245, 158, 11) else Color.argb(180, 0, 229, 255)
            canvas.drawRect(r, boxPaint)
            val tag = e.index.toString()
            val tw = txtPaint.measureText(tag)
            val pad = 5f
            val bw = tw + pad * 2
            val bh = 22f
            val bl = r.left.coerceIn(0f, (bitmap.width - bw).coerceAtLeast(0f))
            val bt = (r.top - bh).let { if (it < 0f) r.top else it }.coerceIn(0f, (bitmap.height - bh).coerceAtLeast(0f))
            var badge = RectF(bl, bt, bl + bw, bt + bh)
            // Reposition overlapping badges to the box's bottom-right corner (collision-free SoM).
            if (placedTags.any { RectF.intersects(it, badge) }) {
                val altL = (r.right - bw).coerceIn(0f, (bitmap.width - bw).coerceAtLeast(0f))
                val altT = (r.bottom - bh).coerceIn(0f, (bitmap.height - bh).coerceAtLeast(0f))
                badge = RectF(altL, altT, altL + bw, altT + bh)
            }
            placedTags.add(badge)
            canvas.drawRoundRect(badge, 4f, 4f, bgPaint)
            canvas.drawText(tag, badge.left + pad, badge.bottom - 5f, txtPaint)
        }
    }

    /** Subtle 0..1000 coordinate ruler & hairlines drawn on sparse/game/Canvas screens so vision models never guess tap_at coordinates. */
    private fun drawNormalizedRuler(bitmap: Bitmap) {
        val canvas = Canvas(bitmap)
        val w = bitmap.width.toFloat()
        val h = bitmap.height.toFloat()
        val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(72, 0, 229, 255)
            strokeWidth = 1f
        }
        val tickPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(190, 0, 229, 255)
            strokeWidth = 1.5f
        }
        val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(190, 8, 12, 20)
            style = Paint.Style.FILL
        }
        val lblPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.rgb(0, 240, 255)
            textSize = 11f
            isFakeBoldText = true
        }
        // Vertical 0..1000 lines & labels (major every 100, minor ticks every 50)
        for (v in 50..950 step 50) {
            val x = (v / 1000f) * w
            if (v % 100 == 0) {
                canvas.drawLine(x, 0f, x, h, linePaint)
                val t = v.toString()
                val tw = lblPaint.measureText(t)
                val rx = (x - tw / 2f).coerceIn(1f, w - tw - 3f)
                canvas.drawRect(rx - 1f, h - 15f, rx + tw + 2f, h - 1f, bgPaint)
                canvas.drawText(t, rx, h - 4f, lblPaint)
            } else {
                canvas.drawLine(x, 0f, x, 8f, tickPaint)
                canvas.drawLine(x, h - 8f, x, h, tickPaint)
            }
        }
        // Horizontal 0..1000 lines & labels (major every 100, minor ticks every 50)
        for (v in 50..950 step 50) {
            val y = (v / 1000f) * h
            if (v % 100 == 0) {
                canvas.drawLine(0f, y, w, y, linePaint)
                val t = v.toString()
                val tw = lblPaint.measureText(t)
                val ry = (y + 4f).coerceIn(12f, h - 4f)
                canvas.drawRect(1f, ry - 10f, tw + 4f, ry + 2f, bgPaint)
                canvas.drawText(t, 2f, ry, lblPaint)
            } else {
                canvas.drawLine(0f, y, 8f, y, tickPaint)
                canvas.drawLine(w - 8f, y, w, y, tickPaint)
            }
        }
    }

    private suspend fun takeRawBitmap(service: AccessibilityService): Bitmap? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return null
        val (first, err) = takeOnce(service)
        if (first != null) return first
        if (err == AccessibilityService.ERROR_TAKE_SCREENSHOT_INTERVAL_TIME_SHORT) {
            delay(380L)
            return takeOnce(service).first
        }
        return null
    }

    private suspend fun takeOnce(service: AccessibilityService): Pair<Bitmap?, Int> =
        suspendCancellableCoroutine { cont ->
            runCatching {
                service.takeScreenshot(
                    Display.DEFAULT_DISPLAY,
                    service.mainExecutor,
                    object : AccessibilityService.TakeScreenshotCallback {
                        override fun onSuccess(screenshot: AccessibilityService.ScreenshotResult) {
                            val hw = screenshot.hardwareBuffer
                            val bmp = try {
                                Bitmap.wrapHardwareBuffer(hw, screenshot.colorSpace)
                                    ?.copy(Bitmap.Config.ARGB_8888, false)
                            } finally {
                                hw.close()
                            }
                            if (cont.isActive) cont.resume(bmp to 0) else bmp?.recycle()
                        }

                        override fun onFailure(errorCode: Int) {
                            KoraLog.warn("screenshot", "takeScreenshot failed code=$errorCode")
                            if (cont.isActive) cont.resume(null to errorCode)
                        }
                    },
                )
            }.onFailure {
                KoraLog.warn("screenshot", "takeScreenshot threw: ${it.message}")
                if (cont.isActive) cont.resume(null to -1)
            }
        }
}
