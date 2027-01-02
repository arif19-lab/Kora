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
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import kotlinx.coroutines.launch
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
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

private val CollapseMinimizeIcon = callIcon(
    "collapse-minimize",
    // Bottom-left arrow pointing up-right toward center
    "M5 19 L10.5 13.5",
    "M6.5 13.5 H10.5 V17.5",
    // Top-right arrow pointing down-left toward center
    "M19 5 L13.5 10.5",
    "M17.5 10.5 H13.5 V6.5",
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
    var showCallMenu by remember { mutableStateOf(false) }
    var showVoiceDialog by remember { mutableStateOf(false) }
    var showLiveModelDialog by remember { mutableStateOf(false) }
    val callScope = rememberCoroutineScope()
    val callCtx = androidx.compose.ui.platform.LocalContext.current
    val koraSettings = remember { com.example.kora.core.KoraSettings(callCtx) }
    var currentVoice by remember { mutableStateOf(koraSettings.config.value.voice) }
    var currentLiveModel by remember { mutableStateOf(koraSettings.config.value.model) }
    var liveFetchedModels by remember { mutableStateOf<List<com.example.kora.live.GeminiModelInfo>>(emptyList()) }
    var fetchingLiveModels by remember { mutableStateOf(false) }
    var liveModelsErr by remember { mutableStateOf<String?>(null) }
    var fetchedVoices by remember { mutableStateOf<List<com.example.kora.live.GeminiVoiceInfo>>(emptyList()) }
    var nextVoicePageToken by remember { mutableStateOf<String?>(null) }
    var fetchingVoices by remember { mutableStateOf(false) }
    var loadingMoreVoices by remember { mutableStateOf(false) }
    var loadingAllVoices by remember { mutableStateOf(false) }
    var voiceFetchErr by remember { mutableStateOf<String?>(null) }

    fun triggerFetchLiveModels() {
        showLiveModelDialog = true
        val key = koraSettings.config.value.apiKey.trim()
        if (key.isBlank()) {
            liveModelsErr = "Add a Gemini API key first."
            return
        }
        fetchingLiveModels = true
        liveModelsErr = null
        callScope.launch {
            val res = com.example.kora.live.GeminiModelFetcher.fetchModels(key)
            fetchingLiveModels = false
            res.onSuccess { liveFetchedModels = it }
                .onFailure { liveModelsErr = it.message ?: "Failed to load models" }
        }
    }

    fun triggerFetchVoices(loadMore: Boolean = false) {
        if (!loadMore) showVoiceDialog = true
        val key = koraSettings.config.value.apiKey.trim()
        if (key.isBlank()) {
            voiceFetchErr = null
            return
        }
        if (loadMore && (loadingMoreVoices || nextVoicePageToken == null)) return
        if (loadMore) loadingMoreVoices = true else fetchingVoices = true
        voiceFetchErr = null
        callScope.launch {
            val res = com.example.kora.live.GeminiModelFetcher.fetchVoicesPage(
                apiKey = key,
                pageToken = if (loadMore) nextVoicePageToken else null,
                pageSize = 60,
            )
            if (loadMore) loadingMoreVoices = false else fetchingVoices = false
            res.onSuccess { page ->
                val combined = if (loadMore) (fetchedVoices + page.voices).distinctBy { it.id } else page.voices
                fetchedVoices = combined
                nextVoicePageToken = page.nextPageToken
            }.onFailure {
                voiceFetchErr = it.message ?: "Failed to load voices"
            }
        }
    }

    fun triggerLoadAllVoicesForSearch() {
        val key = koraSettings.config.value.apiKey.trim()
        if (key.isBlank() || loadingAllVoices || nextVoicePageToken == null) return
        loadingAllVoices = true
        callScope.launch {
            var token = nextVoicePageToken
            val all = fetchedVoices.toMutableList()
            while (token != null) {
                val res = com.example.kora.live.GeminiModelFetcher.fetchVoicesPage(
                    apiKey = key,
                    pageToken = token,
                    pageSize = 200,
                )
                val page = res.getOrNull() ?: break
                all.addAll(page.voices)
                token = page.nextPageToken
                fetchedVoices = all.distinctBy { it.id }
                nextVoicePageToken = token
            }
            loadingAllVoices = false
        }
    }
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
    val ringDegState = remember { androidx.compose.runtime.mutableFloatStateOf(0f) }
    var ringSpeakingNow by remember { mutableStateOf(false) }
    val ringAlpha by animateFloatAsState(
        targetValue = if (active && ringSpeakingNow) 1f else 0f,
        animationSpec = tween(durationMillis = 320),
        label = "ringAlpha",
    )
    LaunchedEffect(active, speaking, muted) {
        if (!active) {
            ringSpeakingNow = false
            return@LaunchedEffect
        }
        var lastNs = 0L
        var holdSpinUntilMs = 0L
        while (true) {
            androidx.compose.runtime.withFrameNanos { ns ->
                if (lastNs == 0L) lastNs = ns
                val dtSec = ((ns - lastNs) / 1_000_000_000f).coerceIn(0f, 0.05f)
                lastNs = ns
                val nowMs = System.currentTimeMillis()
                val userTalking = !muted && com.example.kora.live.VoiceCallSession.userAudioLevel > 0.08f
                if (speaking || userTalking) {
                    holdSpinUntilMs = nowMs + 450L
                }
                val isSpinning = nowMs <= holdSpinUntilMs
                if (ringSpeakingNow != isSpinning) ringSpeakingNow = isSpinning
                if (isSpinning) {
                    ringDegState.floatValue = (ringDegState.floatValue + dtSec * 68f) % 360f
                }
            }
        }
    }

    var islandTimeSec by remember { androidx.compose.runtime.mutableFloatStateOf(0f) }
    var islandEnergy by remember { androidx.compose.runtime.mutableFloatStateOf(0.08f) }

    LaunchedEffect(active, speaking) {
        var lastNs = 0L
        while (true) {
            androidx.compose.runtime.withFrameNanos { ns ->
                if (lastNs == 0L) lastNs = ns
                val dt = ((ns - lastNs) / 1_000_000_000f).coerceIn(0.001f, 0.05f)
                lastNs = ns
                islandTimeSec += dt
                val userLvl = com.example.kora.live.VoiceCallSession.userAudioLevel
                val agentLvl = com.example.kora.live.VoiceCallSession.agentAudioLevel
                val liveLvl = maxOf(userLvl, agentLvl)
                val targetE = if (speaking || userLvl > 0.08f) (0.14f + liveLvl * 0.92f).coerceIn(0f, 1f) else 0.08f
                islandEnergy += (targetE - islandEnergy) * (dt * 12f).coerceIn(0f, 1f)
            }
        }
    }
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
        // Backdrop layer: wallpaper + subtle scrim + 3D volumetric audio-reactive aura (refracted by Liquid Glass circle & buttons)
        Box(
            modifier = Modifier
                .fillMaxSize()
                .layerBackdrop(backdrop)
                .background(bgBrush),
        ) {
            androidx.compose.foundation.Image(
                painter = androidx.compose.ui.res.painterResource(id = com.example.kora.R.drawable.call_screen_bg),
                contentDescription = null,
                contentScale = androidx.compose.ui.layout.ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.28f)),
            )
        }

        // EXACT ORIGINAL DYNAMIC ISLAND PILL (Positioned at top = 4.dp from absolute top edge, 100% matching KoraOrbOverlay!)
        AndroidView(
            factory = { ctx ->
                com.example.kora.overlay.KoraOrbOverlay.IslandPillView(ctx)
            },
            update = { view ->
                view.updateState(
                    timeSec = islandTimeSec,
                    smoothEnergy = islandEnergy,
                    dropProg = 1.0f,
                    islandProg = 1.0f,
                    dragOffsetX = 0f,
                    dragOffsetY = 0f,
                    tightWindow = true,
                )
            },
            modifier = Modifier
                .align(Alignment.TopCenter)
                .padding(top = 4.dp)
                .size(width = 116.dp, height = 40.dp),
        )

        // Foreground layout: header | weight(1f) clear stage or non-clipping transcript+logs | composer | 2x3 glass controls
        Column(
            modifier = Modifier
                .fillMaxSize()
                .navigationBarsPadding()
                .imePadding(),
        ) {
            // Top bar: Header Buttons + Title & Timer
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .statusBarsPadding()
                    .padding(horizontal = 16.dp, vertical = 4.dp),
            ) {
                // Top-Left: Liquid Glass minimize/collapse button
                LiquidGlassTopButton(
                    backdrop = backdrop,
                    icon = CollapseMinimizeIcon,
                    contentDescription = "Back to home",
                    baseSize = 48.dp,
                    iconSize = 24.dp,
                    modifier = Modifier.align(Alignment.CenterStart),
                    onClick = onCollapse,
                )

                // Top-Right: Liquid Glass 3-dot menu button
                Box(modifier = Modifier.align(Alignment.CenterEnd)) {
                    LiquidGlassTopButton(
                        backdrop = backdrop,
                        icon = KoraIcons.More,
                        contentDescription = "More options",
                        baseSize = 48.dp,
                        iconSize = 23.dp,
                        onClick = { showCallMenu = true },
                    )
                }

                // Center: Kora Title & Live Call Timer/Status (Cleanly positioned in original header position)
                Column(
                    modifier = Modifier.align(Alignment.Center),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(3.dp),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text(
                            text = "Kora",
                            color = Color.White,
                            fontSize = 21.sp,
                            fontWeight = FontWeight.SemiBold,
                            letterSpacing = 0.3.sp,
                            maxLines = 1,
                        )
                    }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        val dotColor = when {
                            callState == CallState.Error -> Color(0xFFFF6B63)
                            active -> Color(0xFF4ADE80)
                            else -> Color(0xFFFBBF24)
                        }
                        Box(
                            modifier = Modifier
                                .size(6.dp)
                                .clip(CircleShape)
                                .background(dotColor),
                        )
                        Text(
                            text = if (active) clock else statusText,
                            color = if (callState == CallState.Error) Color(0xFFFF6B63) else Color.White.copy(alpha = 0.72f),
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium,
                            letterSpacing = 0.3.sp,
                            maxLines = 1,
                        )
                    }
                }
            }

            if (showLiveModelDialog) {
                ModelPickerDialog(
                    selectedModel = currentLiveModel,
                    fetchedModels = liveFetchedModels,
                    isLoading = fetchingLiveModels,
                    error = liveModelsErr,
                    selectedBorder = Color(0xFF4ADE80),
                    onRetry = { triggerFetchLiveModels() },
                    onSelect = { picked ->
                        val cfg = koraSettings.config.value
                        koraSettings.save(cfg.apiKey, picked, cfg.voice, cfg.customPrompt)
                        currentLiveModel = picked
                        showLiveModelDialog = false
                        if (active || callState == CallState.Connecting) {
                            com.example.kora.live.VoiceCallSession.reconnect(callCtx, koraSettings.config.value)
                        }
                    },
                    onDismiss = { showLiveModelDialog = false },
                )
            }

            if (showVoiceDialog) {
                VoicePickerDialog(
                    apiKey = koraSettings.config.value.apiKey.trim(),
                    selectedVoice = currentVoice,
                    fetchedVoices = fetchedVoices,
                    hasMore = nextVoicePageToken != null,
                    isLoading = fetchingVoices,
                    isLoadingMore = loadingMoreVoices || loadingAllVoices,
                    error = voiceFetchErr,
                    selectedBorder = Color(0xFF4ADE80),
                    onRetry = { triggerFetchVoices(loadMore = false) },
                    onLoadMore = { triggerFetchVoices(loadMore = true) },
                    onLoadAllForSearch = { triggerLoadAllVoicesForSearch() },
                    onSelect = { picked ->
                        val cfg = koraSettings.config.value
                        koraSettings.save(cfg.apiKey, cfg.model, picked, cfg.customPrompt)
                        currentVoice = picked
                        showVoiceDialog = false
                        if (active || callState == CallState.Connecting) {
                            com.example.kora.live.VoiceCallSession.reconnect(callCtx, koraSettings.config.value)
                        }
                    },
                    onDismiss = { showVoiceDialog = false },
                )
            }

            // Properly bounded middle area — centered avatar matching screenshot proportion
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                contentAlignment = Alignment.Center,
            ) {
                if (!showTranscript) {
                    Box(
                        modifier = Modifier.size(238.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        // Entire circular glass medallion rotates ONLY while user or agent is speaking.
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .graphicsLayer {
                                    rotationZ = ringDegState.floatValue
                                    alpha = ringAlpha
                                }
                                .clip(CircleShape)
                                .drawBehind {
                                    // Soft rotating conic sheen inside the full circle background
                                    drawCircle(
                                        brush = Brush.sweepGradient(
                                            colors = listOf(
                                                Color(0xFFF0C97E).copy(alpha = 0.28f),
                                                Color.White.copy(alpha = 0.16f),
                                                Color(0xFF0A0A0E).copy(alpha = 0.18f),
                                                Color(0xFF38BDF8).copy(alpha = 0.22f),
                                                Color(0xFF0A0A0E).copy(alpha = 0.18f),
                                                Color(0xFFF0C97E).copy(alpha = 0.28f),
                                            ),
                                        ),
                                        radius = size.minDimension * 0.5f,
                                    )
                                    // Crisp outer rotating border ring
                                    val stroke = 2.4.dp.toPx()
                                    drawCircle(
                                        brush = Brush.sweepGradient(
                                            colors = listOf(
                                                Color.White.copy(alpha = 0.90f),
                                                Color(0xFFF0C97E).copy(alpha = 0.70f),
                                                Color.White.copy(alpha = 0.10f),
                                                Color(0xFF38BDF8).copy(alpha = 0.55f),
                                                Color.White.copy(alpha = 0.10f),
                                                Color.White.copy(alpha = 0.90f),
                                            ),
                                        ),
                                        radius = (size.minDimension - stroke) * 0.5f,
                                        style = Stroke(width = stroke, cap = StrokeCap.Round),
                                    )
                                },
                        )
                        Box(
                            modifier = Modifier
                                .size(226.dp)
                                .clip(CircleShape)
                                .drawBackdrop(
                                    backdrop = backdrop,
                                    shape = { CircleShape },
                                    effects = {
                                        vibrancy()
                                        blur(12.dp.toPx())
                                    },
                                    onDrawSurface = { drawRect(Color(0xFF1D1D21).copy(alpha = 0.42f)) },
                                )
                                .border(0.8.dp, Color.White.copy(alpha = 0.18f), CircleShape),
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
                                    .padding(start = 14.dp, end = 14.dp, top = 12.dp),
                            )
                        }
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
                            keyboardOptions = KeyboardOptions(imeAction = androidx.compose.ui.text.input.ImeAction.Send),
                            keyboardActions = KeyboardActions(
                                onSend = {
                                    val msg = draft.trim()
                                    if (msg.isNotEmpty()) {
                                        onSendText(msg)
                                        draft = ""
                                    }
                                },
                            ),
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

            // Bottom 2x3 Liquid Glass controls wrapped in one real Liquid Glass card
            val controlCardShape = RoundedCornerShape(38.dp)
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp)
                    .padding(bottom = 20.dp)
                    .drawBackdrop(
                        backdrop = backdrop,
                        shape = { controlCardShape },
                        effects = {
                            vibrancy()
                            blur(8.dp.toPx())
                            lens(refractionHeight = 14.dp.toPx(), refractionAmount = 22.dp.toPx(), depthEffect = true)
                        },
                        onDrawSurface = { drawRect(Color.White.copy(alpha = 0.10f)) },
                    )
                    .border(
                        0.9.dp,
                        Brush.linearGradient(
                            listOf(
                                Color.White.copy(alpha = 0.45f),
                                Color.White.copy(alpha = 0.10f),
                                Color.White.copy(alpha = 0.25f),
                            ),
                        ),
                        controlCardShape,
                    )
                    .clip(controlCardShape)
                    .padding(horizontal = 18.dp, vertical = 22.dp),
                verticalArrangement = Arrangement.spacedBy(20.dp),
            ) {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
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
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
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
                        tintColor = Color(0xFFEE2748).copy(alpha = 0.92f),
                        iconSize = 30.dp,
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
        // Real Liquid Glass 3-dot menu overlay (same window = true live wallpaper blur & lens refraction!)
        if (showCallMenu) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .pointerInput(Unit) { detectTapGestures { showCallMenu = false } },
            )
            val menuShape = RoundedCornerShape(26.dp)
            Column(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .statusBarsPadding()
                    .padding(top = 76.dp, end = 16.dp)
                    .size(width = 238.dp, height = androidx.compose.ui.unit.Dp.Unspecified)
                    .drawBackdrop(
                        backdrop = backdrop,
                        shape = { menuShape },
                        effects = {
                            vibrancy()
                            blur(8.dp.toPx())
                            lens(refractionHeight = 12.dp.toPx(), refractionAmount = 20.dp.toPx(), depthEffect = true)
                        },
                        onDrawSurface = { drawRect(Color.White.copy(alpha = 0.12f)) },
                    )
                    .border(
                        0.9.dp,
                        Brush.linearGradient(
                            listOf(
                                Color.White.copy(alpha = 0.50f),
                                Color.White.copy(alpha = 0.12f),
                                Color.White.copy(alpha = 0.28f),
                            ),
                        ),
                        menuShape,
                    )
                    .clip(menuShape)
                    .padding(vertical = 8.dp),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable {
                            showCallMenu = false
                            triggerFetchLiveModels()
                        }
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .size(40.dp)
                            .clip(CircleShape)
                            .background(Color.White.copy(alpha = 0.16f)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(KoraIcons.Spark, contentDescription = null, tint = Color.White, modifier = Modifier.size(20.dp))
                    }
                    Column {
                        Text("Switch model", color = Color.White, fontSize = 15.5.sp, fontWeight = FontWeight.Medium)
                        Text(
                            currentLiveModel.substringAfterLast('/'),
                            color = Color.White.copy(alpha = 0.78f),
                            fontSize = 11.5.sp,
                            maxLines = 1,
                            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                        )
                    }
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable {
                            showCallMenu = false
                            if (fetchedVoices.isEmpty()) triggerFetchVoices(loadMore = false)
                            else showVoiceDialog = true
                        }
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .size(40.dp)
                            .clip(CircleShape)
                            .background(Color.White.copy(alpha = 0.16f)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(KoraIcons.Sound, contentDescription = null, tint = Color.White, modifier = Modifier.size(20.dp))
                    }
                    Column {
                        Text("Change voice", color = Color.White, fontSize = 15.5.sp, fontWeight = FontWeight.Medium)
                        Text(currentVoice, color = Color.White.copy(alpha = 0.78f), fontSize = 11.5.sp)
                    }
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
    val idleTransition = rememberInfiniteTransition(label = "btn-idle-$label")
    val idleScale by idleTransition.animateFloat(
        initialValue = 1.0f,
        targetValue = 0.86f,
        animationSpec = infiniteRepeatable(
            animation = tween(
                durationMillis = 1650 + ((label.hashCode() and 0x3) * 240),
                easing = androidx.compose.animation.core.FastOutSlowInEasing,
            ),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "btn-idle-scale-$label",
    )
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
                        val s = if (pressed) 1.04f else idleScale
                        scaleX = s
                        scaleY = s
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

@Composable
private fun LiquidGlassTopButton(
    backdrop: Backdrop,
    icon: ImageVector,
    contentDescription: String,
    baseSize: androidx.compose.ui.unit.Dp = 54.dp,
    iconSize: androidx.compose.ui.unit.Dp = 26.dp,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    var pressed by remember { mutableStateOf(false) }
    var rawDrag by remember { mutableStateOf(Offset.Zero) }
    val maxPull = 72f
    val idleTransition = rememberInfiniteTransition(label = "top-btn-idle-$contentDescription")
    val idleScale by idleTransition.animateFloat(
        initialValue = 1.0f,
        targetValue = 0.86f,
        animationSpec = infiniteRepeatable(
            animation = tween(
                durationMillis = 1800 + ((contentDescription.hashCode() and 0x3) * 240),
                easing = androidx.compose.animation.core.FastOutSlowInEasing,
            ),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "top-btn-idle-scale-$contentDescription",
    )
    val dragSpec = if (pressed) {
        spring<Offset>(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = 1800f)
    } else {
        spring<Offset>(dampingRatio = 0.78f, stiffness = 420f)
    }
    val smoothDrag by animateOffsetAsState(targetValue = rawDrag, animationSpec = dragSpec, label = "top-glass-drag")
    val pullX = (smoothDrag.x / maxPull).coerceIn(-1f, 1f)
    val pullY = (smoothDrag.y / maxPull).coerceIn(-1f, 1f)
    val btnW = (baseSize.value + kotlin.math.abs(pullX) * 20f - kotlin.math.abs(pullY) * 6f).dp
    val btnH = (baseSize.value + kotlin.math.abs(pullY) * 20f - kotlin.math.abs(pullX) * 6f).dp
    val rimBrush = Brush.linearGradient(
        listOf(Color.White.copy(alpha = 0.55f), Color.White.copy(alpha = 0.12f), Color.White.copy(alpha = 0.30f)),
    )
    Box(
        modifier = modifier
            .size(baseSize)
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
                        lens(refractionHeight = 12.dp.toPx(), refractionAmount = 20.dp.toPx(), depthEffect = true)
                    },
                    onDrawSurface = { drawRect(Color.White.copy(alpha = 0.16f)) },
                )
                .border(width = 0.9.dp, brush = rimBrush, shape = CircleShape)
                .clip(CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Icon(icon, contentDescription = contentDescription, tint = Color.White, modifier = Modifier.size(iconSize))
        }
    }
}
