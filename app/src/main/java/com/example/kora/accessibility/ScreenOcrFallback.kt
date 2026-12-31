package com.example.kora.accessibility

import android.graphics.Rect
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import kotlinx.coroutines.suspendCancellableCoroutine
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.resume

/** Offline Latin-script OCR used only when Accessibility/UiAutomator exposes almost no text. */
object ScreenOcrFallback {
    private val recognizer by lazy { TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS) }

    suspend fun read(service: KoraAccessibilityService, startIndex: Int): List<ScreenElement> {
        val bitmap = ScreenshotCapture.captureRawBitmap(service) ?: return emptyList()
        val closed = AtomicBoolean(false)
        fun closeBitmap() {
            if (closed.compareAndSet(false, true) && !bitmap.isRecycled) bitmap.recycle()
        }
        return try {
            suspendCancellableCoroutine { continuation ->
                continuation.invokeOnCancellation { closeBitmap() }
                recognizer.process(InputImage.fromBitmap(bitmap, 0))
                    .addOnSuccessListener { result ->
                        if (continuation.isActive) continuation.resume(
                            toElements(
                                result.textBlocks.flatMap { block ->
                                    block.lines.mapNotNull { line -> line.boundingBox?.let { box -> OcrLine(line.text, box.left, box.top, box.right, box.bottom) } }
                                },
                                startIndex,
                            ),
                        )
                    }
                    .addOnFailureListener { if (continuation.isActive) continuation.resume(emptyList()) }
                    .addOnCompleteListener { closeBitmap() }
            }
        } catch (_: Exception) {
            emptyList()
        } finally {
            closeBitmap()
        }
    }

    internal data class OcrLine(val text: String, val left: Int, val top: Int, val right: Int, val bottom: Int)

    internal fun toElements(lines: List<OcrLine>, startIndex: Int): List<ScreenElement> {
        var index = startIndex
        return lines.mapNotNull { line ->
            val text = line.text.trim()
            if (text.isEmpty() || line.right - line.left < 2 || line.bottom - line.top < 2) return@mapNotNull null
            val bounds = Rect(line.left, line.top, line.right, line.bottom)
            ScreenElement(
                index = ++index,
                label = text.take(120),
                role = "ocr_text",
                bounds = Rect(bounds),
                clickable = false,
                editable = false,
                scrollable = false,
                checked = null,
                resourceId = "",
                positionTag = "visual",
            )
        }
    }

    internal fun supplement(existing: List<ScreenElement>, ocr: List<ScreenElement>): List<ScreenElement> =
        ocr.filterNot { found ->
            val normalized = found.label.trim().lowercase()
            existing.any { element ->
                val label = element.label.trim().lowercase()
                label == normalized || label.contains(normalized)
            }
        }
}
