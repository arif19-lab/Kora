package com.example.kora.ui.components

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.kora.ui.theme.KoraTheme
import kotlin.math.PI
import kotlin.math.sin

/**
 * Vox / Abstract 3D Motion Graphics Liquid-Metal Orb Shader Component:
 * - Static centered macro shot, extreme shallow depth of field, fixed camera
 * - Glossy liquid-metal sphere centered against dark soft-focus background
 * - Reflective chrome texture with rainbow chromatic aberration along curved edges
 * - Studio-style bright white highlights & deep blue shadows
 * - Rhythmic morphing top funnel indentation -> concentric ripples -> convex balloon smooth rim
 */
@Composable
fun VoxLiquidMetalOrbTest(
    modifier: Modifier = Modifier,
    overrideProgress: Float? = null,
) {
    val transition = rememberInfiniteTransition(label = "VoxOrbTransition")
    val animatedProgress by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 4000, easing = LinearEasing),
        ),
        label = "VoxOrbProgress",
    )
    val progress = overrideProgress ?: animatedProgress

    val darkBackground = Color(0xFF07070B)
    val chromeHighlight = Color(0xFFFFFFFF)
    val deepBlueShadow = Color(0xFF0F1A36)
    val electricCyan = Color(0xFF00E5FF)
    val vividViolet = Color(0xFF7C4DFF)
    val neonMagenta = Color(0xFFFF4081)

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(darkBackground),
        contentAlignment = Alignment.Center,
    ) {
        // 1. Soft Macro Background Glow (Bokeh / Shallow Depth of Field)
        Canvas(modifier = Modifier.size(360.dp)) {
            val center = Offset(size.width / 2f, size.height / 2f)
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(
                        electricCyan.copy(alpha = 0.18f),
                        vividViolet.copy(alpha = 0.10f),
                        Color.Transparent,
                    ),
                    center = center,
                    radius = size.width * 0.45f,
                ),
                radius = size.width * 0.45f,
                center = center,
            )
        }

        // 2. Central Liquid Metal Sphere with Morphing Indentation & Concentric Ripples
        Canvas(modifier = Modifier.size(260.dp)) {
            val center = Offset(size.width / 2f, size.height / 2f)
            val baseRadius = size.width * 0.38f
            val time = progress * 2f * PI.toFloat()

            // Concentric Ripples Traveling Outward Like Waves in a Pond
            for (i in 0..4) {
                val ripplePhase = (progress * 1.5f + i * 0.2f) % 1.0f
                val rippleRadius = baseRadius * (0.8f + ripplePhase * 0.65f)
                val rippleAlpha = (1.0f - ripplePhase) * 0.45f
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(
                            Color.Transparent,
                            electricCyan.copy(alpha = rippleAlpha * 0.6f),
                            vividViolet.copy(alpha = rippleAlpha * 0.3f),
                            Color.Transparent,
                        ),
                        center = center,
                        radius = rippleRadius,
                    ),
                    radius = rippleRadius,
                    center = center,
                    style = Stroke(width = 3.dp.toPx() * (1f - ripplePhase)),
                )
            }

            // Main Liquid Metal Sphere Shading (Glossy Chrome & Deep Shadows)
            val indentDepth = (sin(time) * 0.5f + 0.5f) // 0 (convex) to 1 (concave funnel)
            val topIndentOffset = center.y - baseRadius * 0.35f * indentDepth

            // Chrome Base Radial Gradient
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(
                        chromeHighlight.copy(alpha = 0.95f),
                        Color(0xFFD0E0FF),
                        Color(0xFF4A6FA5),
                        deepBlueShadow,
                        Color(0xFF050B18),
                    ),
                    center = Offset(center.x - baseRadius * 0.25f, topIndentOffset - baseRadius * 0.2f),
                    radius = baseRadius * 1.25f,
                ),
                radius = baseRadius,
                center = center,
            )

            // Top Section Indentation (Concave Funnel Shape Transformation)
            val path = Path().apply {
                reset()
                val topY = center.y - baseRadius + (baseRadius * 0.55f * indentDepth)
                moveTo(center.x - baseRadius * 0.85f, center.y - baseRadius * 0.3f)
                cubicTo(
                    center.x - baseRadius * 0.4f, topY,
                    center.x + baseRadius * 0.4f, topY,
                    center.x + baseRadius * 0.85f, center.y - baseRadius * 0.3f,
                )
                cubicTo(
                    center.x + baseRadius * 0.9f, center.y + baseRadius * 0.6f,
                    center.x - baseRadius * 0.9f, center.y + baseRadius * 0.6f,
                    center.x - baseRadius * 0.85f, center.y - baseRadius * 0.3f,
                )
            }

            // Funnel Cavity Shadow & Gloss Shading
            drawPath(
                path = path,
                brush = Brush.verticalGradient(
                    colors = listOf(
                        Color(0xFF02050D).copy(alpha = 0.85f * indentDepth),
                        Color(0xFF1E3A8A).copy(alpha = 0.5f),
                        chromeHighlight.copy(alpha = 0.8f),
                    ),
                    startY = center.y - baseRadius,
                    endY = center.y + baseRadius,
                ),
            )

            // Chromatic Aberration & Glowing Rainbow Outer Rim
            drawCircle(
                brush = Brush.sweepGradient(
                    colors = listOf(
                        electricCyan.copy(alpha = 0.90f),
                        neonMagenta.copy(alpha = 0.85f),
                        vividViolet.copy(alpha = 0.90f),
                        chromeHighlight.copy(alpha = 0.95f),
                        electricCyan.copy(alpha = 0.90f),
                    ),
                    center = center,
                ),
                radius = baseRadius + 1.dp.toPx(),
                center = center,
                style = Stroke(width = 4.dp.toPx()),
            )

            // Studio White Specular Reflection Arc
            val specPath = Path().apply {
                moveTo(center.x - baseRadius * 0.5f, center.y - baseRadius * 0.65f)
                cubicTo(
                    center.x - baseRadius * 0.2f, center.y - baseRadius * 0.85f,
                    center.x + baseRadius * 0.2f, center.y - baseRadius * 0.85f,
                    center.x + baseRadius * 0.5f, center.y - baseRadius * 0.65f,
                )
            }
            drawPath(
                path = specPath,
                color = chromeHighlight.copy(alpha = 0.9f),
                style = Stroke(width = 5.dp.toPx(), cap = StrokeCap.Round),
            )
        }
    }
}

@Preview(name = "Vox Liquid Metal Orb (Live Test)")
@Composable
fun VoxLiquidMetalOrbLivePreview() {
    KoraTheme(darkTheme = true) {
        VoxLiquidMetalOrbTest(
            overrideProgress = 0.25f,
            modifier = Modifier.fillMaxSize(),
        )
    }
}
