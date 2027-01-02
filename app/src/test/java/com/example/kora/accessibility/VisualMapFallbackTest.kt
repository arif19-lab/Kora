package com.example.kora.accessibility

import android.graphics.Rect
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class VisualMapFallbackTest {
    @Test
    fun detectFromLuminanceFindsHighContrastButtonBox() {
        val w = 108
        val h = 240
        val lum = IntArray(w * h) { 20 }
        // Draw a bright rectangular button outline in the center (x=28..80, y=100..124).
        for (y in 100..124) {
            for (x in 28..80) {
                if (y == 100 || y == 124 || x == 28 || x == 80) {
                    lum[y * w + x] = 240
                }
            }
        }
        val boxes = VisualMapFallback.detectFromLuminance(lum, w, h)
        assertTrue("Expected at least one button box, got $boxes", boxes.isNotEmpty())
        val first = boxes.first()
        assertTrue(first.left in 24..34 && first.right in 76..86)
        assertTrue(first.top in 96..106 && first.bottom in 118..130)
    }

    @Test
    fun motionScrollEdgeDetectsEdgeAndMovement() {
        val same = IntArray(100) { 0x00404040 }
        val shifted = IntArray(100) { i -> if (i in 25..75) 0x00D0D0D0 else 0x00404040 }
        assertEquals(VisualMapFallback.ScrollMotion.EDGE_REACHED, VisualMapFallback.motionScrollEdge(same, same))
        assertEquals(VisualMapFallback.ScrollMotion.MOVED, VisualMapFallback.motionScrollEdge(same, shifted))
    }

    @Test
    fun fuseWithOcrMergesTextInsideBoxAndKeepsIcons() {
        val box = VisualMapFallback.RawBox(left = 20, top = 100, right = 80, bottom = 120, score = 90f)
        val ocrRect = Rect().apply { left = 350; top = 1050; right = 650; bottom = 1150 }
        val ocr = listOf(
            ScreenElement(
                index = 1,
                label = "PLAY",
                role = "ocr_text",
                bounds = ocrRect,
                clickable = false,
                editable = false,
                scrollable = false,
                checked = null,
                resourceId = "",
                positionTag = "visual",
            ),
        )
        val fused = VisualMapFallback.fuseWithOcr(listOf(box), 108, 240, 1080, 2400, ocr, 0)
        assertEquals(1, fused.size)
        assertEquals("visual_btn", fused.first().role)
        assertEquals("PLAY", fused.first().label)
    }
}
