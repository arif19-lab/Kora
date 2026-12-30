package com.example.kora.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.launch
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.rounded.Reply
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.runtime.DisposableEffect
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.kora.ui.theme.KoraIcons
import java.time.LocalTime
import com.example.kora.core.KoraConfig
import com.example.kora.core.KoraPermissionStatus
import com.example.kora.live.TranscriptEntry
import com.example.kora.ui.components.GroupCard
import com.example.kora.ui.components.ListRow
import com.example.kora.ui.components.RowChevron
import com.example.kora.ui.components.RowValue
import com.example.kora.ui.components.ValueTone
import com.example.kora.ui.theme.KoraUi
import com.example.kora.ui.theme.LocalKoraColors
import kotlinx.coroutines.launch

@OptIn(ExperimentalLayoutApi::class, ExperimentalFoundationApi::class)
@Composable
fun HomeScreen(
    config: KoraConfig,
    perms: KoraPermissionStatus,
    transcript: List<TranscriptEntry>,
    chatBusy: Boolean = false,
    liveThinking: String = "",
    liveReply: String = "",
    sessions: List<com.example.kora.live.HomeChatSession.SavedChat> = emptyList(),
    activeSessionId: String? = null,
    onOpenSession: (String) -> Unit = {},
    onDeleteSession: (String) -> Unit = {},
    onStartCall: () -> Unit,
    onNewChat: () -> Unit,
    onSendText: (String) -> Unit,
    onSendTextWithAttachments: (String, List<com.example.kora.live.HomeChatSession.ChatAttachment>) -> Unit = { msg, _ -> onSendText(msg) },
    onOpenSettings: () -> Unit,
    onOpenPhoneControl: () -> Unit,
) {
    val chatColors = KoraUi.colors.forChat()
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    var drawerOpen by remember { mutableStateOf(false) }
    var menuExpanded by remember { mutableStateOf(false) }
    var showPlusSheet by remember { mutableStateOf(false) }
    var pendingAttachments by remember { mutableStateOf<List<com.example.kora.live.HomeChatSession.ChatAttachment>>(emptyList()) }
    var draft by remember { mutableStateOf("") }
    val homeCtx = androidx.compose.ui.platform.LocalContext.current
    val ttsRef = remember { mutableStateOf<android.speech.tts.TextToSpeech?>(null) }
    DisposableEffect(Unit) {
        onDispose { ttsRef.value?.shutdown() }
    }

    val drawerWidth = 304.dp
    val drawerWidthPx = with(density) { drawerWidth.toPx() }
    val drawerAnim = remember { Animatable(0f) }
    val progress = drawerAnim.value

    suspend fun settleDrawer(open: Boolean, velocityPx: Float = 0f) {
        drawerOpen = open
        val target = if (open) 1f else 0f
        val normVel = (velocityPx / drawerWidthPx).coerceIn(-6f, 6f)
        drawerAnim.animateTo(
            targetValue = target,
            animationSpec = tween(durationMillis = 240, easing = FastOutSlowInEasing),
            initialVelocity = normVel,
        )
    }

    LaunchedEffect(drawerOpen) {
        val target = if (drawerOpen) 1f else 0f
        if (drawerAnim.targetValue != target) {
            drawerAnim.animateTo(target, tween(durationMillis = 240, easing = FastOutSlowInEasing))
        }
    }

    val dragState = rememberDraggableState { delta ->
        val next = (drawerAnim.value + delta / drawerWidthPx).coerceIn(0f, 1f)
        scope.launch { drawerAnim.snapTo(next) }
    }

    CompositionLocalProvider(LocalKoraColors provides chatColors) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(if (chatColors.isDark) Color(0xFF0A0A0C) else Color(0xFFF2F2F4))
                .draggable(
                    state = dragState,
                    orientation = Orientation.Horizontal,
                    onDragStopped = { velocity ->
                        val open = when {
                            velocity > 350f -> true
                            velocity < -350f -> false
                            else -> drawerAnim.value >= 0.4f
                        }
                        scope.launch { settleDrawer(open, velocity) }
                    },
                ),
        ) {
            // Slide-under sidebar panel
            if (progress > 0.005f) {
                Box(
                    modifier = Modifier
                        .width(drawerWidth)
                        .fillMaxHeight()
                        .graphicsLayer {
                            translationX = -drawerWidthPx * 0.12f * (1f - progress)
                            alpha = 0.4f + 0.6f * progress
                        },
                ) {
                    KoraDrawer(
                        config = config,
                        perms = perms,
                        transcript = transcript,
                        sessions = sessions,
                        activeSessionId = activeSessionId,
                        onOpenSession = { id ->
                            onOpenSession(id)
                            drawerOpen = false
                        },
                        onDeleteSession = onDeleteSession,
                        onNewChat = {
                            onNewChat()
                            drawerOpen = false
                        },
                        onStartCall = {
                            drawerOpen = false
                            onStartCall()
                        },
                        onOpenPhoneControl = {
                            drawerOpen = false
                            onOpenPhoneControl()
                        },
                        onOpenSettings = {
                            drawerOpen = false
                            onOpenSettings()
                        },
                    )
                }
            }

            // Exact Kora transform: translationX + scaleY only (0.96), 32dp corner radius, 16dp shadow, 1dp dark edge
            val cardShape = RoundedCornerShape((32f * progress).dp)
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        translationX = drawerWidthPx * progress
                        scaleY = 1f - 0.04f * progress
                        shape = cardShape
                        clip = progress > 0f
                        shadowElevation = 16.dp.toPx() * progress
                        ambientShadowColor = Color.Black
                        spotShadowColor = Color.Black.copy(alpha = 0.18f)
                    }
                    .background(chatColors.bg)
                    .drawWithContent {
                        drawContent()
                        if (chatColors.isDark && progress > 0f) {
                            val rx = 32.dp.toPx() * progress
                            val ry = rx / (1f - 0.04f * progress)
                            drawRoundRect(
                                color = Color(0x14FFFFFF).copy(alpha = 0.08f * progress),
                                cornerRadius = CornerRadius(rx, ry),
                                style = Stroke(1.dp.toPx()),
                            )
                        }
                    },
            ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .then(
                        when {
                            showPlusSheet -> Modifier.blur(10.dp)
                            menuExpanded -> Modifier.blur(4.dp)
                            else -> Modifier
                        },
                    ),
            ) {
                // Exact Kora 3-pill floating glass header: [Menu + New]  [Kora]  [Handset + Horizontal More]
                val glassBg = if (chatColors.isDark) Color(0xFF1A1A1D) else Color(0xFFFFFFFF)
                val glassEdge = if (chatColors.isDark) Color(0x18FFFFFF) else Color(0x12000000)
                val topBoxShape = RoundedCornerShape(16.dp)

                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 10.dp, vertical = 10.dp),
                ) {
                    Row(
                        modifier = Modifier
                            .align(Alignment.CenterStart)
                            .height(46.dp)
                            .clip(topBoxShape)
                            .background(glassBg)
                            .border(BorderStroke(0.5.dp, glassEdge), topBoxShape)
                            .padding(horizontal = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        IconButton(onClick = { drawerOpen = true }, modifier = Modifier.size(44.dp)) {
                            Icon(KoraIcons.Menu, contentDescription = "Menu", tint = chatColors.ink, modifier = Modifier.size(22.dp))
                        }
                        IconButton(onClick = onNewChat, modifier = Modifier.size(44.dp)) {
                            Icon(KoraIcons.New, contentDescription = "New chat", tint = chatColors.ink, modifier = Modifier.size(20.dp))
                        }
                    }

                    Box(
                        modifier = Modifier
                            .align(Alignment.Center)
                            .height(46.dp)
                            .clip(topBoxShape)
                            .background(glassBg)
                            .border(BorderStroke(0.5.dp, glassEdge), topBoxShape)
                            .clickable(onClick = onOpenSettings)
                            .padding(horizontal = 22.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = "Kora",
                            color = chatColors.ink,
                            fontSize = 17.sp,
                            fontWeight = FontWeight.Medium,
                        )
                    }

                    Box(modifier = Modifier.align(Alignment.CenterEnd)) {
                        Row(
                            modifier = Modifier
                                .height(46.dp)
                                .clip(topBoxShape)
                                .background(glassBg)
                                .border(BorderStroke(0.5.dp, glassEdge), topBoxShape)
                                .padding(horizontal = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            IconButton(onClick = onStartCall, modifier = Modifier.size(44.dp)) {
                                Icon(KoraIcons.Handset, contentDescription = "Call mode", tint = chatColors.ink, modifier = Modifier.size(20.dp))
                            }
                            IconButton(onClick = { menuExpanded = true }, modifier = Modifier.size(44.dp)) {
                                Icon(KoraIcons.More, contentDescription = "More", tint = chatColors.ink, modifier = Modifier.size(21.dp))
                            }
                        }
                        DropdownMenu(
                            expanded = menuExpanded,
                            onDismissRequest = { menuExpanded = false },
                            offset = androidx.compose.ui.unit.DpOffset(x = 0.dp, y = 10.dp),
                            shape = RoundedCornerShape(26.dp),
                            border = null,
                            shadowElevation = 12.dp,
                            containerColor = if (chatColors.isDark) Color(0xFF303030) else Color.White,
                            modifier = Modifier.width(226.dp),
                        ) {
                            @Composable
                            fun MenuRow(
                                label: String,
                                icon: androidx.compose.ui.graphics.vector.ImageVector,
                                iconTint: Color = if (chatColors.isDark) Color.White else Color(0xFF1A1A1D),
                                textColor: Color = if (chatColors.isDark) Color.White else Color(0xFF1A1A1D),
                                badgeBg: Color = if (chatColors.isDark) Color(0xFF414141) else Color(0xFFF1F2F4),
                                onClick: () -> Unit,
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable(onClick = onClick)
                                        .padding(horizontal = 16.dp, vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(40.dp)
                                            .clip(CircleShape)
                                            .background(badgeBg),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Icon(icon, contentDescription = null, tint = iconTint, modifier = Modifier.size(20.dp))
                                    }
                                    Text(
                                        text = label,
                                        color = textColor,
                                        fontSize = 15.5.sp,
                                        fontWeight = FontWeight.Medium,
                                        maxLines = 1,
                                    )
                                }
                            }

                            Spacer(Modifier.height(6.dp))
                            MenuRow(
                                label = "Phone Control",
                                icon = KoraIcons.Phone,
                                onClick = {
                                    menuExpanded = false
                                    onOpenPhoneControl()
                                },
                            )
                            MenuRow(
                                label = "Settings",
                                icon = KoraIcons.Gear,
                                onClick = {
                                    menuExpanded = false
                                    onOpenSettings()
                                },
                            )
                            MenuRow(
                                label = "Clear chat",
                                icon = KoraIcons.Trash,
                                iconTint = chatColors.bad,
                                textColor = chatColors.bad,
                                badgeBg = if (chatColors.isDark) Color(0xFF3B2A2A) else Color(0xFFFEECEC),
                                onClick = {
                                    menuExpanded = false
                                    onNewChat()
                                },
                            )
                            Spacer(Modifier.height(6.dp))
                        }
                    }
                }

                // Body: exact Kora centered greeting + value line + single linked pill
                if (transcript.isEmpty()) {
                    val greeting = remember {
                        when (LocalTime.now().hour) {
                            in 5..11 -> "Good morning"
                            in 12..17 -> "Good afternoon"
                            in 18..22 -> "Good evening"
                            else -> "Hello"
                        }
                    }
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                            .padding(horizontal = 24.dp),
                        verticalArrangement = Arrangement.Center,
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Box(
                            modifier = Modifier
                                .size(92.dp)
                                .clip(CircleShape)
                                .background(
                                    Brush.radialGradient(
                                        listOf(
                                            chatColors.accent.copy(alpha = 0.28f),
                                            chatColors.accent.copy(alpha = 0.05f),
                                            Color.Transparent,
                                        ),
                                    ),
                                ),
                            contentAlignment = Alignment.Center,
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(46.dp)
                                    .clip(CircleShape)
                                    .background(chatColors.accent.copy(alpha = 0.16f))
                                    .border(BorderStroke(1.dp, chatColors.accent.copy(alpha = 0.45f)), CircleShape),
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(
                                    KoraIcons.Mic,
                                    contentDescription = null,
                                    tint = chatColors.accent,
                                    modifier = Modifier.size(22.dp),
                                )
                            }
                        }
                        Spacer(Modifier.height(18.dp))
                        Text(
                            text = greeting,
                            color = chatColors.ink,
                            fontSize = 26.sp,
                            fontWeight = FontWeight.Bold,
                            textAlign = TextAlign.Center,
                        )
                        Text(
                            text = if (!config.isReady) "Add your Gemini API key in Settings"
                            else if (!perms.accessibilityRunning) "Turn on Screen Control to control apps"
                            else "Your hands-free phone agent",
                            color = chatColors.ink3,
                            fontSize = 14.sp,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.padding(top = 6.dp),
                        )
                        Spacer(Modifier.height(18.dp))
                        val primaryHint = if (!config.isReady) "Open Settings" else "Open Calculator"
                        val primaryAction = if (!config.isReady) onOpenSettings else ({ onSendText("Open Calculator") })
                        Row(
                            modifier = Modifier
                                .widthIn(max = 320.dp)
                                .heightIn(min = 40.dp)
                                .clip(RoundedCornerShape(20.dp))
                                .background(chatColors.fill)
                                .clickable(onClick = primaryAction)
                                .padding(start = 14.dp, end = 10.dp, top = 8.dp, bottom = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = primaryHint,
                                color = chatColors.ink,
                                fontSize = 13.sp,
                            )
                            Spacer(Modifier.width(4.dp))
                            Icon(
                                Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                                contentDescription = null,
                                tint = chatColors.ink3,
                                modifier = Modifier.size(16.dp),
                            )
                        }
                    }
                } else {
                    val scrollState = rememberScrollState()
                    val lastEntry = transcript.lastOrNull()
                    var didInitialScroll by remember(activeSessionId) { mutableStateOf(false) }
                    LaunchedEffect(scrollState.maxValue, transcript.size, chatBusy, liveThinking.length, liveReply.length, activeSessionId) {
                        if (!didInitialScroll && scrollState.maxValue > 0) {
                            scrollState.scrollTo(scrollState.maxValue)
                            didInitialScroll = true
                            return@LaunchedEffect
                        }
                        val nearBottom = scrollState.maxValue == 0 || scrollState.value >= scrollState.maxValue - 360
                        if (lastEntry?.role == "user" || chatBusy || nearBottom) {
                            scrollState.animateScrollTo(scrollState.maxValue)
                        }
                    }
                    // Use non-lazy Column inside SelectionContainer to avoid Compose's LazyColumn SelectionManager crash.
                    SelectionContainer(modifier = Modifier.weight(1f).fillMaxWidth()) {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .verticalScroll(scrollState)
                            .padding(horizontal = 16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Spacer(Modifier.height(8.dp))
                        // Group consecutive tool steps with the following agent reply's thinking
                        // so each turn shows at most one clean collapsible activity row.
                        var idx = 0
                        while (idx < transcript.size) {
                            val entry = transcript[idx]
                            val isUser = entry.role == "user"
                            if (isUser) {
                                Column(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalAlignment = Alignment.End,
                                    verticalArrangement = Arrangement.spacedBy(5.dp),
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(16.dp, 16.dp, 6.dp, 16.dp))
                                            .background(chatColors.userBubble)
                                            .padding(horizontal = 14.dp, vertical = 10.dp),
                                    ) {
                                        Text(
                                            text = entry.text,
                                            color = chatColors.ink,
                                            fontSize = 15.sp,
                                        )
                                    }
                                    val actionBg = if (chatColors.isDark) Color(0xFF1A1A1D) else Color(0xFFF3F4F6)
                                    val actionShape = RoundedCornerShape(8.dp)
                                    Row(
                                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        val actions = listOf<Triple<String, androidx.compose.ui.graphics.vector.ImageVector, () -> Unit>>(
                                            Triple("Copy", Icons.Rounded.ContentCopy) {
                                                val cb = homeCtx.getSystemService(android.content.ClipboardManager::class.java)
                                                cb?.setPrimaryClip(android.content.ClipData.newPlainText("Kora chat", entry.text))
                                                android.widget.Toast.makeText(homeCtx, "Copied", android.widget.Toast.LENGTH_SHORT).show()
                                            },
                                            Triple("Read aloud", Icons.AutoMirrored.Rounded.VolumeUp) {
                                                val textToRead = entry.text
                                                val existing = ttsRef.value
                                                if (existing != null) {
                                                    existing.speak(textToRead, android.speech.tts.TextToSpeech.QUEUE_FLUSH, null, "kora_read")
                                                } else {
                                                    var created: android.speech.tts.TextToSpeech? = null
                                                    created = android.speech.tts.TextToSpeech(homeCtx.applicationContext) { status ->
                                                        if (status == android.speech.tts.TextToSpeech.SUCCESS) {
                                                            created?.speak(textToRead, android.speech.tts.TextToSpeech.QUEUE_FLUSH, null, "kora_read")
                                                        }
                                                    }
                                                    ttsRef.value = created
                                                }
                                            },
                                            Triple("Quote", Icons.AutoMirrored.Rounded.Reply) {
                                                val snippet = entry.text.lineSequence().firstOrNull()?.take(100).orEmpty()
                                                draft = "> $snippet\n$draft"
                                            },
                                        )
                                        actions.forEach { (desc, icon, onClick) ->
                                            Box(
                                                modifier = Modifier
                                                    .size(28.dp)
                                                    .clip(actionShape)
                                                    .background(actionBg)
                                                    .border(BorderStroke(0.6.dp, glassEdge), actionShape)
                                                    .clickable(onClick = onClick),
                                                contentAlignment = Alignment.Center,
                                            ) {
                                                Icon(
                                                    imageVector = icon,
                                                    contentDescription = desc,
                                                    tint = chatColors.ink2,
                                                    modifier = Modifier.size(14.dp),
                                                )
                                            }
                                        }
                                    }
                                }
                                idx += 1
                                continue
                            }

                            // Collect consecutive tool entries for this turn.
                            val toolEntries = mutableListOf<TranscriptEntry>()
                            while (idx < transcript.size && transcript[idx].role == "tool") {
                                toolEntries += transcript[idx]
                                idx += 1
                            }
                            val agentEntry = if (idx < transcript.size && transcript[idx].role == "agent") {
                                transcript[idx].also { idx += 1 }
                            } else null

                            val hasAnyThinking = toolEntries.any { it.thinking.isNotBlank() } || (agentEntry?.thinking?.isNotBlank() == true)
                            val groupKey = (toolEntries.firstOrNull()?.ts ?: agentEntry?.ts ?: 0L)
                            var showDetails by remember(groupKey) { mutableStateOf(false) }

                            Column(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalAlignment = Alignment.Start,
                                verticalArrangement = Arrangement.spacedBy(5.dp),
                            ) {
                                if (toolEntries.isNotEmpty() || hasAnyThinking) {
                                    val toolSuffix = when (toolEntries.size) {
                                        0 -> ""
                                        1 -> " (1 tool)"
                                        else -> " (${toolEntries.size} tools)"
                                    }
                                    val headerLabel = "Worked$toolSuffix " + if (showDetails) "<<" else ">>"
                                    Column(
                                        modifier = Modifier
                                            .widthIn(max = 310.dp)
                                            .clip(RoundedCornerShape(12.dp))
                                            .background(chatColors.fill)
                                            .border(BorderStroke(0.5.dp, glassEdge), RoundedCornerShape(12.dp))
                                            .clickable { showDetails = !showDetails }
                                            .padding(horizontal = 10.dp, vertical = 6.dp),
                                        verticalArrangement = Arrangement.spacedBy(5.dp),
                                    ) {
                                        Text(
                                            text = headerLabel,
                                            color = chatColors.ink3,
                                            fontSize = 11.5.sp,
                                            fontWeight = FontWeight.Medium,
                                        )
                                        if (showDetails) {
                                            val cardBg = if (chatColors.isDark) Color(0xFF141417) else Color(0xFFFFFFFF)
                                            val quoteBar = chatColors.ink3.copy(alpha = 0.35f)
                                            val okTint = Color(0xFF22C55E)
                                            val failTint = Color(0xFFEF4444)
                                            toolEntries.forEachIndexed { stepIdx, t ->
                                                if (t.thinking.isNotBlank()) {
                                                    Row(
                                                        modifier = Modifier
                                                            .fillMaxWidth()
                                                            .height(androidx.compose.foundation.layout.IntrinsicSize.Min),
                                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                                    ) {
                                                        Box(
                                                            modifier = Modifier
                                                                .width(2.dp)
                                                                .fillMaxHeight()
                                                                .background(quoteBar, RoundedCornerShape(2.dp)),
                                                        )
                                                        Text(
                                                            text = t.thinking,
                                                            color = chatColors.ink3,
                                                            fontSize = 11.sp,
                                                            lineHeight = 15.sp,
                                                        )
                                                    }
                                                }
                                                val parts = t.text.split(" · ").map { it.trim() }
                                                val toolTitle = parts.firstOrNull().orEmpty().ifBlank { t.text }
                                                val statusRaw = parts.getOrNull(1).orEmpty().lowercase()
                                                val isOk = statusRaw == "ok"
                                                val isFail = statusRaw == "fail"
                                                val modelMeta = parts.drop(2).joinToString(" · ")
                                                Column(
                                                    modifier = Modifier
                                                        .fillMaxWidth()
                                                        .clip(RoundedCornerShape(8.dp))
                                                        .background(cardBg)
                                                        .border(BorderStroke(0.5.dp, glassEdge), RoundedCornerShape(8.dp))
                                                        .padding(horizontal = 8.dp, vertical = 6.dp),
                                                    verticalArrangement = Arrangement.spacedBy(3.dp),
                                                ) {
                                                    Row(
                                                        modifier = Modifier.fillMaxWidth(),
                                                        verticalAlignment = Alignment.CenterVertically,
                                                        horizontalArrangement = Arrangement.SpaceBetween,
                                                    ) {
                                                        Text(
                                                            text = "${stepIdx + 1}. $toolTitle",
                                                            color = chatColors.ink,
                                                            fontSize = 11.5.sp,
                                                            fontWeight = FontWeight.SemiBold,
                                                            fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace,
                                                            modifier = Modifier.weight(1f).padding(end = 6.dp),
                                                        )
                                                        if (isOk || isFail) {
                                                            val badgeColor = if (isOk) okTint else failTint
                                                            Text(
                                                                text = if (isOk) "OK" else "FAIL",
                                                                color = badgeColor,
                                                                fontSize = 9.5.sp,
                                                                fontWeight = FontWeight.Bold,
                                                                modifier = Modifier
                                                                    .background(badgeColor.copy(alpha = 0.14f), RoundedCornerShape(5.dp))
                                                                    .padding(horizontal = 5.dp, vertical = 1.dp),
                                                            )
                                                        }
                                                    }
                                                    if (modelMeta.isNotBlank()) {
                                                        Text(
                                                            text = modelMeta,
                                                            color = chatColors.ink3,
                                                            fontSize = 10.sp,
                                                            maxLines = 1,
                                                        )
                                                    }
                                                }
                                            }
                                            if (agentEntry != null && agentEntry.thinking.isNotBlank()) {
                                                if (toolEntries.isNotEmpty()) {
                                                    Box(
                                                        modifier = Modifier
                                                            .fillMaxWidth()
                                                            .height(0.5.dp)
                                                            .background(glassEdge),
                                                    )
                                                }
                                                Text(
                                                    text = "Reasoning",
                                                    color = chatColors.ink3,
                                                    fontSize = 10.sp,
                                                    fontWeight = FontWeight.SemiBold,
                                                )
                                                Row(
                                                    modifier = Modifier
                                                        .fillMaxWidth()
                                                        .height(androidx.compose.foundation.layout.IntrinsicSize.Min),
                                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                                ) {
                                                    Box(
                                                        modifier = Modifier
                                                            .width(2.dp)
                                                            .fillMaxHeight()
                                                            .background(quoteBar, RoundedCornerShape(2.dp)),
                                                    )
                                                    Text(
                                                        text = agentEntry.thinking,
                                                        color = chatColors.ink2,
                                                        fontSize = 11.sp,
                                                        lineHeight = 15.sp,
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }
                                if (agentEntry != null) {
                                    Box(
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(16.dp, 16.dp, 16.dp, 6.dp))
                                            .background(chatColors.answer)
                                            .padding(horizontal = 14.dp, vertical = 10.dp),
                                    ) {
                                        Text(
                                            text = agentEntry.text,
                                            color = chatColors.ink,
                                            fontSize = 15.sp,
                                        )
                                    }
                                    val actionBg = if (chatColors.isDark) Color(0xFF1A1A1D) else Color(0xFFF3F4F6)
                                    val actionShape = RoundedCornerShape(8.dp)
                                    Row(
                                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        val actions = listOf<Triple<String, androidx.compose.ui.graphics.vector.ImageVector, () -> Unit>>(
                                            Triple("Copy", Icons.Rounded.ContentCopy) {
                                                val cb = homeCtx.getSystemService(android.content.ClipboardManager::class.java)
                                                cb?.setPrimaryClip(android.content.ClipData.newPlainText("Kora chat", agentEntry.text))
                                                android.widget.Toast.makeText(homeCtx, "Copied", android.widget.Toast.LENGTH_SHORT).show()
                                            },
                                            Triple("Read aloud", Icons.AutoMirrored.Rounded.VolumeUp) {
                                                val textToRead = agentEntry.text
                                                val existing = ttsRef.value
                                                if (existing != null) {
                                                    existing.speak(textToRead, android.speech.tts.TextToSpeech.QUEUE_FLUSH, null, "kora_read")
                                                } else {
                                                    var created: android.speech.tts.TextToSpeech? = null
                                                    created = android.speech.tts.TextToSpeech(homeCtx.applicationContext) { status ->
                                                        if (status == android.speech.tts.TextToSpeech.SUCCESS) {
                                                            created?.speak(textToRead, android.speech.tts.TextToSpeech.QUEUE_FLUSH, null, "kora_read")
                                                        }
                                                    }
                                                    ttsRef.value = created
                                                }
                                            },
                                            Triple("Quote", Icons.AutoMirrored.Rounded.Reply) {
                                                val snippet = agentEntry.text.lineSequence().firstOrNull()?.take(100).orEmpty()
                                                draft = "> $snippet\n$draft"
                                            },
                                        )
                                        actions.forEach { (desc, icon, onClick) ->
                                            Box(
                                                modifier = Modifier
                                                    .size(28.dp)
                                                    .clip(actionShape)
                                                    .background(actionBg)
                                                    .border(BorderStroke(0.6.dp, glassEdge), actionShape)
                                                    .clickable(onClick = onClick),
                                                contentAlignment = Alignment.Center,
                                            ) {
                                                Icon(
                                                    imageVector = icon,
                                                    contentDescription = desc,
                                                    tint = chatColors.ink2,
                                                    modifier = Modifier.size(14.dp),
                                                )
                                            }
                                        }
                                        if (agentEntry.model.isNotBlank()) {
                                            Box(
                                                modifier = Modifier
                                                    .clip(actionShape)
                                                    .background(actionBg)
                                                    .border(BorderStroke(0.6.dp, glassEdge), actionShape)
                                                    .padding(horizontal = 8.dp, vertical = 4.dp),
                                            ) {
                                                Text(
                                                    text = agentEntry.model,
                                                    color = chatColors.ink3,
                                                    fontSize = 10.5.sp,
                                                    fontWeight = FontWeight.Medium,
                                                    maxLines = 1,
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                        if (chatBusy) {
                            Column(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalAlignment = Alignment.Start,
                                verticalArrangement = Arrangement.spacedBy(5.dp),
                            ) {
                                if (liveThinking.isNotBlank()) {
                                    Column(
                                        modifier = Modifier
                                            .widthIn(max = 310.dp)
                                            .clip(RoundedCornerShape(12.dp))
                                            .background(chatColors.fill)
                                            .border(BorderStroke(0.5.dp, glassEdge), RoundedCornerShape(12.dp))
                                            .padding(horizontal = 10.dp, vertical = 6.dp),
                                        verticalArrangement = Arrangement.spacedBy(4.dp),
                                    ) {
                                        Text(
                                            text = "▾ Thinking…",
                                            color = chatColors.ink3,
                                            fontSize = 11.5.sp,
                                            fontWeight = FontWeight.Medium,
                                        )
                                        Text(
                                            text = liveThinking,
                                            color = chatColors.ink2,
                                            fontSize = 11.5.sp,
                                            lineHeight = 15.sp,
                                        )
                                    }
                                }
                                if (liveReply.isNotBlank()) {
                                    Box(
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(16.dp, 16.dp, 16.dp, 6.dp))
                                            .background(chatColors.answer)
                                            .padding(horizontal = 14.dp, vertical = 10.dp),
                                    ) {
                                        Text(
                                            text = liveReply,
                                            color = chatColors.ink,
                                            fontSize = 15.sp,
                                        )
                                    }
                                } else if (liveThinking.isBlank()) {
                                    Box(
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(16.dp, 16.dp, 16.dp, 6.dp))
                                            .background(chatColors.fill)
                                            .padding(horizontal = 14.dp, vertical = 10.dp),
                                    ) {
                                        Text(
                                            text = "Thinking…",
                                            color = chatColors.ink3,
                                            fontSize = 13.sp,
                                            fontWeight = FontWeight.Medium,
                                        )
                                    }
                                }
                            }
                        }
                        Spacer(Modifier.height(8.dp))
                    }
                    }
                }

                // Preview strip OUTSIDE above the chat input box in its own bordered container (max 80% screen width).
                if (pendingAttachments.isNotEmpty()) {
                    val previewBarShape = RoundedCornerShape(18.dp)
                    val maxPreviewWidth = (androidx.compose.ui.platform.LocalConfiguration.current.screenWidthDp * 0.8f).dp
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 10.dp)
                            .padding(top = 6.dp),
                        contentAlignment = Alignment.CenterStart,
                    ) {
                        Row(
                            modifier = Modifier
                                .widthIn(max = maxPreviewWidth)
                                .clip(previewBarShape)
                                .background(glassBg)
                                .border(BorderStroke(0.6.dp, glassEdge), previewBarShape)
                                .horizontalScroll(rememberScrollState())
                                .padding(horizontal = 8.dp, vertical = 8.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            pendingAttachments.forEachIndexed { attIdx, att ->
                                if (att.isImage && !att.base64.isNullOrBlank()) {
                                    val previewBmp = remember(att.base64) {
                                        runCatching {
                                            val bytes = android.util.Base64.decode(att.base64, android.util.Base64.DEFAULT)
                                            val opts = android.graphics.BitmapFactory.Options().apply { inSampleSize = 4 }
                                            android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)?.asImageBitmap()
                                        }.getOrNull()
                                    }
                                    Box(
                                        modifier = Modifier
                                            .size(64.dp)
                                            .clip(RoundedCornerShape(12.dp))
                                            .background(chatColors.fill)
                                            .border(BorderStroke(0.6.dp, glassEdge), RoundedCornerShape(12.dp)),
                                    ) {
                                        previewBmp?.let { bmp ->
                                            Image(
                                                bitmap = bmp,
                                                contentDescription = att.name,
                                                contentScale = androidx.compose.ui.layout.ContentScale.Crop,
                                                modifier = Modifier.fillMaxSize(),
                                            )
                                        }
                                        Box(
                                            modifier = Modifier
                                                .align(Alignment.TopEnd)
                                                .padding(3.dp)
                                                .size(18.dp)
                                                .clip(CircleShape)
                                                .background(Color.Black.copy(alpha = 0.65f))
                                                .clickable {
                                                    pendingAttachments = pendingAttachments.filterIndexed { i, _ -> i != attIdx }
                                                },
                                            contentAlignment = Alignment.Center,
                                        ) {
                                            Text("×", color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                                        }
                                    }
                                } else {
                                    Row(
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(12.dp))
                                            .background(chatColors.fill)
                                            .border(BorderStroke(0.5.dp, glassEdge), RoundedCornerShape(12.dp))
                                            .padding(horizontal = 10.dp, vertical = 8.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    ) {
                                        Text(
                                            text = att.name.take(18),
                                            color = chatColors.ink2,
                                            fontSize = 11.5.sp,
                                            maxLines = 1,
                                        )
                                        Text(
                                            text = "×",
                                            color = chatColors.ink3,
                                            fontSize = 13.sp,
                                            fontWeight = FontWeight.Bold,
                                            modifier = Modifier.clickable {
                                                pendingAttachments = pendingAttachments.filterIndexed { i, _ -> i != attIdx }
                                            },
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                // Exact Kora 2-row composer: Row 1 text input, Row 2 [+] ... [Mic] [Send ↑]
                val composerShape = RoundedCornerShape(24.dp)
                val canSend = draft.isNotBlank() || pendingAttachments.isNotEmpty()
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 10.dp, vertical = 8.dp)
                        .clip(composerShape)
                        .background(glassBg)
                        .border(BorderStroke(0.5.dp, glassEdge), composerShape)
                        .padding(6.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 14.dp, end = 8.dp, top = 6.dp, bottom = 4.dp),
                    ) {
                        if (draft.isEmpty()) {
                            Text("Message Kora...", color = chatColors.ink3, fontSize = 15.5.sp, maxLines = 1)
                        }
                        BasicTextField(
                            value = draft,
                            onValueChange = { draft = it },
                            textStyle = TextStyle(color = chatColors.ink, fontSize = 15.5.sp),
                            cursorBrush = SolidColor(chatColors.accent),
                            maxLines = 5,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(
                            modifier = Modifier
                                .size(40.dp)
                                .clip(CircleShape)
                                .clickable { showPlusSheet = true },
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = KoraIcons.Plus,
                                contentDescription = "Attach",
                                tint = chatColors.ink,
                                modifier = Modifier.size(20.dp),
                            )
                        }
                        Spacer(Modifier.weight(1f))
                        Box(
                            modifier = Modifier
                                .size(40.dp)
                                .clip(CircleShape)
                                .clickable(onClick = onStartCall),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = KoraIcons.Mic,
                                contentDescription = "Voice call",
                                tint = chatColors.ink,
                                modifier = Modifier.size(22.dp),
                            )
                        }
                        Spacer(Modifier.width(2.dp))
                        Box(
                            modifier = Modifier
                                .size(40.dp)
                                .clip(CircleShape)
                                .background(if (canSend) Color.White else chatColors.fill)
                                .clickable(enabled = canSend) {
                                    val msgToSend = draft
                                    val attsToSend = pendingAttachments
                                    draft = ""
                                    pendingAttachments = emptyList()
                                    if (attsToSend.isNotEmpty()) {
                                        onSendTextWithAttachments(msgToSend, attsToSend)
                                    } else {
                                        onSendText(msgToSend)
                                    }
                                },
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = KoraIcons.Up,
                                contentDescription = "Send",
                                tint = if (canSend) Color(0xFF111114) else chatColors.ink3,
                                modifier = Modifier.size(20.dp),
                            )
                        }
                    }
                }
                if (showPlusSheet) {
                    HomePlusSheet(
                        onDismiss = { showPlusSheet = false },
                        onAddAttachments = { items ->
                            pendingAttachments = (pendingAttachments + items).take(6)
                        },
                        onPasteText = { clip ->
                            draft = if (draft.isBlank()) clip else "$draft $clip"
                        },
                        onOpenProviderSettings = onOpenSettings,
                    )
                }
            }
            // Tap scrim on shifted main card to close sidebar
            if (progress > 0.01f) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color.Black.copy(alpha = 0.14f * progress))
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                        ) { drawerOpen = false },
                )
            }
            }
        }
    }
}
