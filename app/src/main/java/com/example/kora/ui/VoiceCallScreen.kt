package com.example.kora.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.animateOffsetAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.kora.live.CallState
import com.example.kora.live.TranscriptEntry
import com.example.kora.ui.avatar.MikoMeshAvatar
import com.example.kora.ui.theme.KoraIcons
import com.kyant.backdrop.Backdrop
import com.kyant.backdrop.backdrops.layerBackdrop
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import com.kyant.backdrop.drawBackdrop
import com.kyant.backdrop.effects.blur
import com.kyant.backdrop.effects.lens
import com.kyant.backdrop.effects.vibrancy
import kotlinx.coroutines.delay

private fun callIcon(name: String, vararg paths: String): ImageVector =
    ImageVector.Builder(name, 26.dp, 26.dp, 24f, 24f).apply {
        paths.forEach {
            addPath(
                addPathNodes(it),
                stroke = SolidColor(Color.Black),
                strokeLineWidth = 2.0f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
            )
        }
    }.build()

private val TranscriptIcon = callIcon(
    "transcript",
    "M5 6 h14 a2 2 0 0 1 2 2 v7 a2 2 0 0 1 -2 2 H9 l-4 3 V8 a2 2 0 0 1 2 -2 z",
    "M8.5 10.5 h7 M8.5 13.5 h4.5",
)

private val ScanIcon = callIcon(
    "scan",
    "M4 9 V6 a2 2 0 0 1 2 -2 h3 M15 4 h3 a2 2 0 0 1 2 2 v3 M20 15 v3 a2 2 0 0 1 -2 2 h-3 M9 20 H6 a2 2 0 0 1 -2 -2 v-3 M7 12 h10",
)

private val CollapseDoubleLeftIcon = callIcon(
    "collapse-double-left",
    "M13 6 l-5 6 l5 6",
    "M19 6 l-5 6 l5 6",
)

/** Real iOS 26 Liquid Glass Call Screen powered by Kyant0/AndroidLiquidGlass (`backdrop` AGSL lens + blur + vibrancy). */
@Composable
fun VoiceCallScreen(
    callState: CallState,
    statusText: String,
    transcript: List<TranscriptEntry>,
    muted: Boolean,
    speaker: Boolean,
    onToggleMute: () -> Unit,
    onToggleSpeaker: () -> Unit,
    onSendText: (String) -> Unit,
    onCollapse: () -> Unit,
    onEndCall: () -> Unit,
) {
    // Transcript (including tool logs together) is OFF by default for a clean call screen.
    var showTranscript by remember { mutableStateOf(false) }
    var typing by remember { mutableStateOf(false) }
    var draft by remember { mutableStateOf("") }
    var startedAt by remember { mutableLongStateOf(0L) }
    var elapsedSec by remember { mutableLongStateOf(0L) }

    val active = callState == CallState.Live
    val runningTool = statusText.startsWith("Running", ignoreCase = true)
    val speaking = statusText.startsWith("Speaking", ignoreCase = true)

    LaunchedEffect(callState) {
        if (callState == CallState.Live && startedAt == 0L) {
            startedAt = System.currentTimeMillis()
        } else if (callState == CallState.Idle) {
            startedAt = 0L
            elapsedSec = 0L
        }
    }
    LaunchedEffect(startedAt) {
        if (startedAt == 0L) return@LaunchedEffect
        while (true) {
            elapsedSec = ((System.currentTimeMillis() - startedAt) / 1000L).coerceAtLeast(0L)
            delay(500L)
        }
    }

    val clock = remember(elapsedSec) {
        val m = elapsedSec / 60L
        val s = elapsedSec % 60L
        "%02d:%02d".format(m, s)
    }

    val listState = rememberLazyListState()
    LaunchedEffect(transcript.size, showTranscript) {
        if (showTranscript && transcript.isNotEmpty()) {
            listState.animateScrollToItem(transcript.lastIndex)
        }
    }

    val avatarExpr = when {
        callState == CallState.Error -> "sadTalk"
        runningTool -> "normal"
        speaking -> "relaxedTalk"
        else -> "normal"
    }
    var motionId by remember { mutableStateOf<String?>(null) }
    var motionTrigger by remember { mutableLongStateOf(0L) }
    var lastReactedCount by remember { mutableLongStateOf(0L) }
    LaunchedEffect(callState) {
        when (callState) {
            CallState.Live -> { motionId = "greet"; motionTrigger++ }
            CallState.Error -> { motionId = "sigh"; motionTrigger++ }
            else -> {}
        }
    }
    LaunchedEffect(runningTool) {
        if (runningTool) {
            motionId = "think"
            motionTrigger++
        }
    }
    // Live reactions to transcript flow (pure punctuation/role cues, language-agnostic)
    LaunchedEffect(transcript.size) {
        val count = transcript.size.toLong()
        if (count > lastReactedCount && transcript.isNotEmpty()) {
            lastReactedCount = count
            val latest = transcript.last()
            when (latest.role) {
                "user" -> {
                    motionId = "nod"
                    motionTrigger++
                }
                "assistant", "kora", "model" -> {
                    val text = latest.text
                    val reaction = when {
                        text.contains('!') -> "giggle"
                        text.contains('?') -> "tilt"
                        text.contains("😊") || text.contains("😄") || text.contains("❤") -> "shy"
                        else -> null
                    }
                    if (reaction != null) {
                        motionId = reaction
                        motionTrigger++
                    }
                }
            }
        }
    }
    val level = when {
        !active -> 0f
        speaking -> 0.72f
        muted -> 0f
        runningTool -> 0.28f
        else -> 0.14f
    }

    val avatarAlpha by animateFloatAsState(
        targetValue = if (showTranscript) 0f else 1f,
        animationSpec = spring(stiffness = Spring.StiffnessLow),
        label = "avatarAlpha",
    )
    val glowAlpha by animateFloatAsState(
        targetValue = when {
            showTranscript -> 0f
            callState == CallState.Error -> 0.22f
            speaking -> 0.26f
            runningTool -> 0.20f
            else -> 0.14f
        },
        animationSpec = spring(stiffness = Spring.StiffnessLow),
        label = "glowAlpha",
    )
    val glowColor = when {
        callState == CallState.Error -> Color(0xFFFF6B63)
        speaking -> Color(0xFFF0C97E)
        else -> Color(0xFFCBB68E)
    }

    val auraTransition = rememberInfiniteTransition(label = "aura3d")
    val orbitDeg by auraTransition.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(tween(durationMillis = 16000, easing = LinearEasing)),
        label = "orbitDeg",
    )
    val ripplePhase by auraTransition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(durationMillis = 2400, easing = LinearEasing)),
        label = "ripplePhase",
    )
    val breathPhase by auraTransition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            tween(durationMillis = 3200, easing = LinearEasing),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "breathPhase",
    )

    val bgBrush = Brush.verticalGradient(
        colors = listOf(Color(0xFF1F1F22), Color(0xFF151518), Color(0xFF0E0E10)),
    )

    val backdrop = rememberLayerBackdrop {
        drawRect(Color(0xFF151518))
        drawContent()
    }

    Box(modifier = Modifier.fillMaxSize()) {
        // Backdrop layer: stage gradient + 3D volumetric audio-reactive aura (refracted by the Liquid Glass circle & buttons)
        Box(
            modifier = Modifier
                .fillMaxSize()
                .layerBackdrop(backdrop)
                .background(bgBrush),
        ) {
            if (avatarAlpha > 0.01f) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .graphicsLayer { alpha = avatarAlpha },
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .drawBehind {
                                val cx = size.width * 0.5f
                                val cy = size.height * 0.435f
                                val baseR = size.minDimension * 0.42f
                                val pulseBoost = if (speaking) 1f + 0.07f * breathPhase else 1f + 0.025f * breathPhase
                                val coreR = baseR * 1.48f * pulseBoost

                                // 1. Outer soft volumetric bloom (gives floating 3D depth against dark charcoal)
                                drawCircle(
                                    brush = Brush.radialGradient(
                                        colors = listOf(
                                            glowColor.copy(alpha = glowAlpha * 0.95f),
                                            Color(0xFF7D5C2B).copy(alpha = glowAlpha * 0.42f),
                                            Color(0xFF2B2219).copy(alpha = glowAlpha * 0.16f),
                                            Color.Transparent,
                                        ),
                                        center = Offset(cx, cy),
                                        radius = coreR,
                                    ),
                                    center = Offset(cx, cy),
                                    radius = coreR,
                                )

                                // 2. Inner crisp backlit rim halo hugging the circular glass avatar
                                drawCircle(
                                    brush = Brush.radialGradient(
                                        colors = listOf(
                                            Color.Transparent,
                                            glowColor.copy(alpha = glowAlpha * (if (speaking) 0.95f else 0.45f)),
                                            Color.Transparent,
                                        ),
                                        center = Offset(cx, cy),
                                        radius = baseR * 1.08f,
                                    ),
                                    center = Offset(cx, cy),
                                    radius = baseR * 1.08f,
                                )

                                // 3. Two tilted 3D-perspective orbital rings slowly counter-rotating
                                val ringAlpha = if (speaking) 0.34f else 0.14f
                                val ringW1 = baseR * (if (speaking) 2.26f else 2.08f) * pulseBoost
                                val ringH1 = ringW1 * 0.42f
                                rotate(degrees = -18f + orbitDeg * 0.08f, pivot = Offset(cx, cy)) {
                                    drawOval(
                                        brush = Brush.sweepGradient(
                                            colors = listOf(
                                                glowColor.copy(alpha = ringAlpha),
                                                Color.White.copy(alpha = ringAlpha * 0.7f),
                                                glowColor.copy(alpha = 0.02f),
                                                glowColor.copy(alpha = ringAlpha * 0.65f),
                                                glowColor.copy(alpha = ringAlpha),
                                            ),
                                            center = Offset(cx, cy),
                                        ),
                                        topLeft = Offset(cx - ringW1 * 0.5f, cy - ringH1 * 0.5f),
                                        size = Size(ringW1, ringH1),
                                        style = Stroke(width = if (speaking) 2.2.dp.toPx() else 1.2.dp.toPx()),
                                    )
                                }

                                val ringW2 = baseR * (if (speaking) 2.48f else 2.24f)
                                val ringH2 = ringW2 * 0.36f
                                rotate(degrees = 24f - orbitDeg * 0.06f, pivot = Offset(cx, cy)) {
                                    drawOval(
                                        brush = Brush.sweepGradient(
                                            colors = listOf(
                                                Color.White.copy(alpha = ringAlpha * 0.45f),
                                                glowColor.copy(alpha = 0.01f),
                                                glowColor.copy(alpha = ringAlpha * 0.75f),
                                                Color.White.copy(alpha = ringAlpha * 0.2f),
                                                Color.White.copy(alpha = ringAlpha * 0.45f),
                                            ),
                                            center = Offset(cx, cy),
                                        ),
                                        topLeft = Offset(cx - ringW2 * 0.5f, cy - ringH2 * 0.5f),
                                        size = Size(ringW2, ringH2),
                                        style = Stroke(width = if (speaking) 1.6.dp.toPx() else 1.0.dp.toPx()),
                                    )
                                }

                                // 4. Dual expanding translucent voice ripple waves when speaking
                                if (speaking) {
                                    for (i in 0..1) {
                                        val p = (ripplePhase + i * 0.5f) % 1f
                                        val r = baseR * (0.90f + 0.58f * p)
                                        val a = (1f - p) * (1f - p) * 0.38f
                                        drawCircle(
                                            color = glowColor.copy(alpha = a),
                                            radius = r,
                                            center = Offset(cx, cy),
                                            style = Stroke(width = (1.8f + (1f - p) * 1.4f).dp.toPx()),
                                        )
                                    }
                                }
                            },
                    )
                }
            }
        }

        // Foreground layout: header | weight(1f) clear stage or non-clipping transcript+logs | composer | 2x3 glass controls
        Column(
            modifier = Modifier
                .fillMaxSize()
                .navigationBarsPadding()
                .imePadding(),
        ) {
            // Top header: centered timer + Kora title; when transcript is ON, show a medium avatar box on the top-left
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .statusBarsPadding()
                    .padding(horizontal = 16.dp, vertical = 14.dp),
            ) {
                androidx.compose.animation.AnimatedVisibility(
                    visible = showTranscript,
                    enter = fadeIn() + scaleIn(initialScale = 0.85f),
                    exit = fadeOut() + scaleOut(targetScale = 0.85f),
                    modifier = Modifier.align(Alignment.CenterStart),
                ) {
                    val miniShape = RoundedCornerShape(22.dp)
                    Box(
                        modifier = Modifier
                            .size(width = 92.dp, height = 106.dp)
                            .clip(miniShape)
                            .drawBackdrop(
                                backdrop = backdrop,
                                shape = { miniShape },
                                effects = {
                                    vibrancy()
                                    blur(14.dp.toPx())
                                },
                                onDrawSurface = { drawRect(Color(0xFF1E1E22).copy(alpha = 0.72f)) },
                            )
                            .border(0.8.dp, Color.White.copy(alpha = 0.24f), miniShape)
                            .drawBehind {
                                drawCircle(
                                    brush = Brush.radialGradient(
                                        colors = listOf(
                                            glowColor.copy(alpha = if (speaking) 0.30f else 0.16f),
                                            Color.Transparent,
                                        ),
                                        center = Offset(size.width * 0.5f, size.height * 0.48f),
                                        radius = size.maxDimension * 0.65f,
                                    ),
                                    center = Offset(size.width * 0.5f, size.height * 0.48f),
                                    radius = size.maxDimension * 0.65f,
                                )
                            },
                        contentAlignment = Alignment.BottomCenter,
                    ) {
                        MikoMeshAvatar(
                            speaking = speaking,
                            audioLevel = level,
                            expr = avatarExpr,
                            motion = motionId,
                            motionTrigger = motionTrigger.toInt(),
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(start = 4.dp, end = 4.dp, top = 8.dp),
                        )
                    }
                }

                Column(
                    modifier = Modifier.align(Alignment.Center),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Text(
                        text = if (active) clock else statusText,
                        color = if (callState == CallState.Error) Color(0xFFFF6B63) else Color.White.copy(alpha = 0.80f),
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Medium,
                        letterSpacing = 0.4.sp,
                        maxLines = 1,
                    )
                    Text(
                        text = "Kora",
                        color = Color.White,
                        fontSize = 22.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                    )
                }
            }

            // Properly bounded middle area — NEVER clips behind the header or bottom buttons
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                contentAlignment = Alignment.Center,
            ) {
                if (!showTranscript) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .padding(bottom = 26.dp)
                            .size(296.dp)
                            .clip(CircleShape)
                            .drawBackdrop(
                                backdrop = backdrop,
                                shape = { CircleShape },
                                effects = {
                                    vibrancy()
                                    blur(18.dp.toPx())
                                },
                                onDrawSurface = { drawRect(Color(0xFF1D1D21).copy(alpha = 0.58f)) },
                            )
                            .border(1.dp, Color.White.copy(alpha = 0.24f), CircleShape)
                            .drawBehind {
                                drawCircle(
                                    brush = Brush.radialGradient(
                                        colors = listOf(
                                            glowColor.copy(alpha = if (speaking) 0.30f else 0.14f),
                                            Color.Transparent,
                                        ),
                                        center = Offset(size.width * 0.5f, size.height * 0.48f),
                                        radius = size.maxDimension * 0.56f,
                                    ),
                                    center = Offset(size.width * 0.5f, size.height * 0.48f),
                                    radius = size.maxDimension * 0.56f,
                                )
                            },
                        contentAlignment = Alignment.BottomCenter,
                    ) {
                        MikoMeshAvatar(
                            speaking = speaking,
                            audioLevel = level,
                            expr = avatarExpr,
                            motion = motionId,
                            motionTrigger = motionTrigger.toInt(),
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(start = 18.dp, end = 18.dp, top = 16.dp),
                        )
                    }
                } else if (transcript.isEmpty()) {
                    Text(
                        text = "No transcript yet",
                        color = Color.White.copy(alpha = 0.45f),
                        fontSize = 14.sp,
                    )
                } else {
                    LazyColumn(
                        state = listState,
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(horizontal = 18.dp, vertical = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        items(transcript) { entry ->
                            val isUser = entry.role == "user"
                            val isTool = entry.role == "tool"
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = if (isUser) Arrangement.End else Arrangement.Start,
                            ) {
                                Box(
                                    modifier = Modifier
                                        .clip(
                                            if (isUser) RoundedCornerShape(16.dp, 16.dp, 6.dp, 16.dp)
                                            else RoundedCornerShape(16.dp, 16.dp, 16.dp, 6.dp),
                                        )
                                        .background(
                                            when {
                                                isUser -> Color.White.copy(alpha = 0.16f)
                                                isTool -> Color(0xFF2A2A2E)
                                                else -> Color.White.copy(alpha = 0.10f)
                                            },
                                        )
                                        .padding(horizontal = 14.dp, vertical = 10.dp),
                                ) {
                                    Text(
                                        text = entry.text,
                                        color = if (isTool) Color.White.copy(alpha = 0.72f) else Color.White,
                                        fontSize = if (isTool) 12.5.sp else 14.5.sp,
                                        lineHeight = 20.sp,
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // Optional inline liquid-glass text composer (toggled by "Type" button)
            AnimatedVisibility(visible = typing, enter = fadeIn(), exit = fadeOut()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 8.dp)
                        .drawBackdrop(
                            backdrop = backdrop,
                            shape = { CircleShape },
                            effects = {
                                vibrancy()
                                blur(12.dp.toPx())
                                lens(refractionHeight = 10.dp.toPx(), refractionAmount = 18.dp.toPx(), depthEffect = true)
                            },
                            onDrawSurface = { drawRect(Color.White.copy(alpha = 0.14f)) },
                        )
                        .border(0.6.dp, Color.White.copy(alpha = 0.28f), CircleShape)
                        .padding(start = 16.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Box(modifier = Modifier.weight(1f)) {
                        if (draft.isEmpty()) {
                            Text("Message Kora...", color = Color.White.copy(alpha = 0.50f), fontSize = 14.5.sp)
                        }
                        BasicTextField(
                            value = draft,
                            onValueChange = { draft = it },
                            singleLine = true,
                            textStyle = TextStyle(color = Color.White, fontSize = 14.5.sp),
                            cursorBrush = SolidColor(Color.White),
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                    Box(
                        modifier = Modifier
                            .size(34.dp)
                            .clip(CircleShape)
                            .background(if (draft.isNotBlank()) Color.White else Color.White.copy(alpha = 0.18f))
                            .clickable(enabled = draft.isNotBlank()) {
                                val msg = draft.trim()
                                if (msg.isNotEmpty()) {
                                    onSendText(msg)
                                    draft = ""
                                }
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            KoraIcons.Up,
                            contentDescription = "Send",
                            tint = if (draft.isNotBlank()) Color(0xFF141416) else Color.White.copy(alpha = 0.45f),
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }
            }

            Spacer(Modifier.height(14.dp))

            // Iconic 2x3 Liquid Glass circular control grid
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 28.dp)
                    .padding(bottom = 34.dp),
                verticalArrangement = Arrangement.spacedBy(22.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    LiquidGlassCallButton(
                        backdrop = backdrop,
                        icon = if (speaker) KoraIcons.Sound else KoraIcons.Mute,
                        label = "Speaker",
                        active = speaker,
                        onClick = onToggleSpeaker,
                    )
                    LiquidGlassCallButton(
                        backdrop = backdrop,
                        icon = TranscriptIcon,
                        label = "Transcript",
                        active = showTranscript,
                        onClick = { showTranscript = !showTranscript },
                    )
                    LiquidGlassCallButton(
                        backdrop = backdrop,
                        icon = if (muted) KoraIcons.MicOff else KoraIcons.Mic,
                        label = "Mute",
                        active = muted,
                        onClick = onToggleMute,
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    LiquidGlassCallButton(
                        backdrop = backdrop,
                        icon = ScanIcon,
                        label = "Scan",
                        active = false,
                        onClick = { onSendText("Look at my screen right now and tell me briefly what you see.") },
                    )
                    LiquidGlassCallButton(
                        backdrop = backdrop,
                        icon = KoraIcons.HangUp,
                        label = "End",
                        active = false,
                        tintColor = Color(0xFFFF3B30).copy(alpha = 0.88f),
                        iconSize = 31.dp,
                        onClick = onEndCall,
                    )
                    LiquidGlassCallButton(
                        backdrop = backdrop,
                        icon = KoraIcons.Keyboard,
                        label = "Type",
                        active = typing,
                        onClick = { typing = !typing },
                    )
                }
            }
        }
    }
}

@Composable
private fun LiquidGlassCallButton(
    backdrop: Backdrop,
    icon: ImageVector,
    label: String,
    active: Boolean,
    tintColor: Color? = null,
    iconSize: androidx.compose.ui.unit.Dp = 28.dp,
    onClick: () -> Unit,
) {
    var pressed by remember { mutableStateOf(false) }
    var rawDrag by remember { mutableStateOf(Offset.Zero) }

    val maxPull = 96f
    // Instant finger-tracking during drag; crisp single-spring snap-back on release (zero double-lag).
    val dragSpec = if (pressed) {
        spring<Offset>(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = 1800f)
    } else {
        spring<Offset>(dampingRatio = 0.78f, stiffness = 420f)
    }
    val smoothDrag by animateOffsetAsState(
        targetValue = rawDrag,
        animationSpec = dragSpec,
        label = "glass-drag",
    )
    val pullX = (smoothDrag.x / maxPull).coerceIn(-1f, 1f)
    val pullY = (smoothDrag.y / maxPull).coerceIn(-1f, 1f)
    // True geometric pill/circle resize (keeps semicircular ends & crisp 0.9dp rim — never squished).
    val btnW = (76f + kotlin.math.abs(pullX) * 32f - kotlin.math.abs(pullY) * 8f).dp
    val btnH = (76f + kotlin.math.abs(pullY) * 32f - kotlin.math.abs(pullX) * 8f).dp

    val surfaceTint = when {
        tintColor != null -> tintColor
        active -> Color.White.copy(alpha = 0.92f)
        else -> Color.White.copy(alpha = 0.16f)
    }
    val rimBrush = if (active) {
        Brush.linearGradient(
            listOf(Color.White, Color.White.copy(alpha = 0.65f), Color.White.copy(alpha = 0.90f)),
        )
    } else {
        Brush.linearGradient(
            listOf(
                Color.White.copy(alpha = 0.55f),
                Color.White.copy(alpha = 0.12f),
                Color.White.copy(alpha = 0.30f),
            ),
        )
    }

    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Box(
            modifier = Modifier
                .size(76.dp)
                .pointerInput(Unit) {
                    detectTapGestures(
                        onPress = {
                            pressed = true
                            tryAwaitRelease()
                            pressed = false
                            rawDrag = Offset.Zero
                        },
                        onTap = { onClick() },
                    )
                }
                .pointerInput(Unit) {
                    detectDragGestures(
                        onDragStart = { pressed = true },
                        onDragEnd = {
                            pressed = false
                            rawDrag = Offset.Zero
                        },
                        onDragCancel = {
                            pressed = false
                            rawDrag = Offset.Zero
                        },
                        onDrag = { change, dragAmount ->
                            change.consume()
                            val nx = (rawDrag.x + dragAmount.x * 0.80f).coerceIn(-maxPull, maxPull)
                            val ny = (rawDrag.y + dragAmount.y * 0.80f).coerceIn(-maxPull, maxPull)
                            rawDrag = Offset(nx, ny)
                        },
                    )
                },
            contentAlignment = Alignment.Center,
        ) {
            Box(
                modifier = Modifier
                    .graphicsLayer {
                        translationX = smoothDrag.x * 0.22f
                        translationY = smoothDrag.y * 0.22f
                    }
                    .requiredSize(width = btnW, height = btnH)
                    .drawBackdrop(
                        backdrop = backdrop,
                        shape = { CircleShape },
                        effects = {
                            vibrancy()
                            blur(14.dp.toPx())
                            lens(
                                refractionHeight = 13.dp.toPx(),
                                refractionAmount = 24.dp.toPx(),
                                depthEffect = true,
                            )
                        },
                        onDrawSurface = { drawRect(surfaceTint) },
                    )
                    .border(width = 0.9.dp, brush = rimBrush, shape = CircleShape)
                    .clip(CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    icon,
                    contentDescription = label,
                    tint = if (active && tintColor == null) Color(0xFF141416) else Color.White,
                    modifier = Modifier.size(iconSize),
                )
            }
        }
        Text(
            text = label,
            color = Color.White.copy(alpha = 0.92f),
            fontSize = 12.5.sp,
            fontWeight = FontWeight.Normal,
        )
    }
}
