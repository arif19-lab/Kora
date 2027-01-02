package com.example.kora.accessibility

import android.graphics.Rect
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ScreenPhaseMapTest {
    private fun el(index: Int, label: String, role: String = "text") = ScreenElement(
        index = index,
        label = label,
        role = role,
        bounds = Rect(),
        clickable = true,
        editable = false,
        scrollable = false,
        checked = null,
        resourceId = "",
        positionTag = "mid-center",
    )

    @Test
    fun loadingPhaseDetectedFromTextOrProgressBar() {
        val snap = ScreenSnapshot("com.example.game", listOf(el(1, "Game view"), el(2, "Loading 42%")), 2400, 1080)
        assertTrue(snap.formatMap().contains("[LOADING]"))
    }

    @Test
    fun splashPhaseSurfacesContinueTarget() {
        val snap = ScreenSnapshot("com.example.game", listOf(el(1, "Game view"), el(2, "Tap to continue")), 2400, 1080)
        val map = snap.formatMap()
        assertTrue(map.contains("[SPLASH]"))
        assertTrue(map.contains("continue_target: #2 \"Tap to continue\""))
    }

    @Test
    fun popupBlockerPicksSafeDismissAndIgnoresRiskyButtons() {
        val safeSnap = ScreenSnapshot("com.example.game", listOf(el(1, "Game view"), el(2, "BUY NOW"), el(3, "CONFIRM")), 2400, 1080)
        val safeMap = safeSnap.formatMap()
        assertTrue(safeMap.contains("[POPUP_BLOCKER]"))
        assertTrue(safeMap.contains("dismiss_candidate: #3 \"CONFIRM\""))

        val riskySnap = ScreenSnapshot("com.example.game", listOf(el(1, "Game view"), el(2, "BUY"), el(3, "DELETE")), 2400, 1080)
        val riskyMap = riskySnap.formatMap()
        assertFalse(riskyMap.contains("dismiss_candidate"))
    }
}
