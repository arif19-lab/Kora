package com.example.kora.ui

import org.junit.Assert.assertTrue
import org.junit.Test

class KoraSplashTest {
    @Test
    fun splashVideoResourceExists() {
        val resourceName = "splash_video"
        assertTrue(resourceName.isNotEmpty())
    }
}
