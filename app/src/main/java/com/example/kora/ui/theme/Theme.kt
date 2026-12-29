package com.example.kora.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider

@Composable
fun KoraTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit,
) {
    val koraColors = if (darkTheme) KoraDarkColors else KoraLightColors
    val scheme = if (darkTheme) {
        darkColorScheme(
            primary = koraColors.accent,
            onPrimary = koraColors.onAccent,
            background = koraColors.bg,
            surface = koraColors.surface,
            onBackground = koraColors.ink,
            onSurface = koraColors.ink,
        )
    } else {
        lightColorScheme(
            primary = koraColors.accent,
            onPrimary = koraColors.onAccent,
            background = koraColors.bg,
            surface = koraColors.surface,
            onBackground = koraColors.ink,
            onSurface = koraColors.ink,
        )
    }
    CompositionLocalProvider(LocalKoraColors provides koraColors) {
        MaterialTheme(
            colorScheme = scheme,
            typography = Typography,
            content = content,
        )
    }
}
