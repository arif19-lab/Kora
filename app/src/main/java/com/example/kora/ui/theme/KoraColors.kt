package com.example.kora.ui.theme

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver

@Immutable
data class KoraColors(
    val bg: Color,
    val surface: Color,
    val fill: Color,
    val ink: Color,
    val ink2: Color,
    val ink3: Color,
    val hair: Color,
    val accent: Color,
    val accentSoft: Color,
    val onAccent: Color,
    val ok: Color,
    val warn: Color,
    val bad: Color,
    val neutralSoft: Color,
    val answer: Color,
    val isDark: Boolean,
) {
    fun forChat(): KoraColors = copy(
        bg = if (isDark) bg else surface,
        answer = if (isDark) Color(0xFF1C1C1F) else Color(0xFFF4F5F7),
    )

    fun forPlainList(): KoraColors = copy(
        bg = if (isDark) Color(0xFF000000) else Color(0xFFF2F2F4),
        surface = if (isDark) Color(0xFF1C1C1E) else Color(0xFFFFFFFF),
    )

    val userBubble: Color
        get() = accent.copy(alpha = if (isDark) 0.24f else 0.10f).compositeOver(if (isDark) bg else surface)
}

val KoraLightColors = KoraColors(
    bg = Color(0xFFF7F7F8),
    surface = Color(0xFFFFFFFF),
    fill = Color(0x0A000000),
    ink = Color(0xFF1C1C1E),
    ink2 = Color(0xFF5F6068),
    ink3 = Color(0xFF9A9BA3),
    hair = Color(0x12000000),
    accent = Color(0xFF0A7CFF),
    accentSoft = Color(0x1A0A7CFF),
    onAccent = Color(0xFFFFFFFF),
    ok = Color(0xFF1F9D55),
    warn = Color(0xFFB86E00),
    bad = Color(0xFFE5483D),
    neutralSoft = Color(0x0B000000),
    answer = Color(0xFFF4F5F7),
    isDark = false,
)

val KoraDarkColors = KoraColors(
    bg = Color(0xFF0E0E10),
    surface = Color(0xFF1A1A1D),
    fill = Color(0x0FFFFFFF),
    ink = Color(0xFFF2F2F4),
    ink2 = Color(0xFFA4A5AD),
    ink3 = Color(0xFF6C6D75),
    hair = Color(0x14FFFFFF),
    accent = Color(0xFF3D97FF),
    accentSoft = Color(0x293D97FF),
    onAccent = Color(0xFFFFFFFF),
    ok = Color(0xFF3CCF7A),
    warn = Color(0xFFFFB340),
    bad = Color(0xFFFF6961),
    neutralSoft = Color(0x12FFFFFF),
    answer = Color(0xFF1C1C1F),
    isDark = true,
)

val LocalKoraColors = staticCompositionLocalOf { KoraLightColors }

object KoraUi {
    val colors: KoraColors
        @androidx.compose.runtime.Composable
        get() = LocalKoraColors.current
}
