package com.example.kora.accessibility

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AppStructureProbeTest {

    @Test
    fun parseHiddenPanels_detectsOffscreenDrawerAndGoneMenu_skipsNoise() {
        val sample = """
            com.google.android.material.navigation.NavigationView{7a4fec6 I.ED..... ......ID -840,0-0,2400 #7f0b06b8 app:id/drawer_nav_view aid=1073741923}
            android.support.v7.widget.AppCompatImageView{40fd3d0 GFED..C.. ......I. 0,0-0,0 #7f0b16a5 app:id/three_dots_menu}
            android.view.View{2412e3b G.ED..... ......ID 0,0-0,0 #7f0b0d65 app:id/navigation_bar_background_view}
            android.widget.FrameLayout{1234567 V.E...... ......ID 0,0-1080,2400 #7f0b0cd7 app:id/more_drawer_container}
            android.widget.FrameLayout{7654321 I.E...... ......ID 1080,0-1920,2400 #7f0b0999 app:id/right_sidebar}
        """.trimIndent()

        val result = AppStructureProbe.parseHiddenPanels(sample, screenW = 1080)
        assertEquals(
            listOf(
                "drawer_nav_view (offscreen-left)",
                "three_dots_menu (gone)",
                "right_sidebar (offscreen-right)",
            ),
            result,
        )
    }

    @Test
    fun parseExportedIntents_extractsActionsAndCustomSchemes() {
        val sample = """
            Action: "android.intent.action.APPLICATION_PREFERENCES"
            Category: "android.intent.category.NOTIFICATION_PREFERENCES"
            Scheme: "content"
            Scheme: "mailto"
            Scheme: "https"
            Scheme: "setting"
        """.trimIndent()

        val result = AppStructureProbe.parseExportedIntents(sample)
        assertTrue(result.contains("application_preferences"))
        assertTrue(result.contains("notification_preferences"))
        assertTrue(result.contains("mailto://"))
        assertTrue(result.contains("setting://"))
        assertTrue(result.none { it.startsWith("https") || it.startsWith("content") })
    }
}
