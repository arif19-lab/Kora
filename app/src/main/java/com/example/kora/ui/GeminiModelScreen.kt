package com.example.kora.ui

import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Key
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.kora.core.KoraConfig
import com.example.kora.live.GeminiModelFetcher
import com.example.kora.live.GeminiModelInfo
import com.example.kora.live.GeminiVoiceInfo
import com.example.kora.live.VoicePreviewPlayer
import com.example.kora.ui.components.GroupLabel
import com.example.kora.ui.components.PageScaffold
import com.example.kora.ui.theme.KoraIcons
import com.example.kora.ui.theme.KoraUi
import kotlinx.coroutines.launch

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun GeminiModelScreen(
    config: KoraConfig,
    onSave: (apiKey: String, model: String, voice: String, customPrompt: String) -> Unit,
    onOpenProvider: () -> Unit = {},
    onBack: () -> Unit,
) {
    val c = KoraUi.colors
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    LaunchedEffect(Unit) { com.example.kora.core.ExecutorProviderSettings.ensureLoaded(ctx) }
    val execCfg by com.example.kora.core.ExecutorProviderSettings.config.collectAsState()

    var apiKey by remember(config.apiKey) { mutableStateOf(config.apiKey) }
    var model by remember(config.model) { mutableStateOf(config.model) }
    var voice by remember(config.voice) { mutableStateOf(config.voice) }
    var customPrompt by remember(config.customPrompt) { mutableStateOf(config.customPrompt) }

    var showKeyDialog by remember { mutableStateOf(false) }
    var showModelsDialog by remember { mutableStateOf(false) }
    var showVoicesDialog by remember { mutableStateOf(false) }

    var isFetchingModels by remember { mutableStateOf(false) }
    var fetchedModels by remember { mutableStateOf<List<GeminiModelInfo>>(emptyList()) }
    var fetchError by remember { mutableStateOf<String?>(null) }

    var isFetchingVoices by remember { mutableStateOf(false) }
    var isLoadingMoreVoices by remember { mutableStateOf(false) }
    var fetchedVoices by remember { mutableStateOf<List<GeminiVoiceInfo>>(emptyList()) }
    var nextVoicePageToken by remember { mutableStateOf<String?>(null) }
    var voiceFetchError by remember { mutableStateOf<String?>(null) }

    val selectedBorder = if (c.isDark) Color(0xFF8AB4F8) else Color(0xFF2E517A)
    val cardBg = if (c.isDark) Color(0xFF1C1C1E) else Color.White
    val pillBg = if (c.isDark) Color(0xFF2A2A2E) else Color(0xFFF3F4F6)
    val softShadow = if (c.isDark) Color.Transparent else Color(0x14000000)

    fun saveNow(
        newKey: String = apiKey,
        newModel: String = model,
        newVoice: String = voice,
        newPrompt: String = customPrompt,
    ) {
        apiKey = newKey
        model = newModel
        voice = newVoice
        customPrompt = newPrompt
        onSave(newKey, newModel, newVoice, newPrompt)
    }

    fun triggerFetchModels() {
        showModelsDialog = true
        if (apiKey.isBlank()) {
            fetchError = "Add your API key first to fetch live models."
            return
        }
        isFetchingModels = true
        fetchError = null
        scope.launch {
            val res = GeminiModelFetcher.fetchModels(apiKey)
            isFetchingModels = false
            res.onSuccess { list ->
                fetchedModels = list
                if (list.isEmpty()) fetchError = "No Gemini models returned."
            }.onFailure { err ->
                fetchError = err.message ?: "Failed to fetch models"
            }
        }
    }

    fun triggerFetchVoices(loadMore: Boolean = false) {
        if (!loadMore) showVoicesDialog = true
        if (apiKey.isBlank()) {
            voiceFetchError = null
            return
        }
        if (loadMore) {
            if (nextVoicePageToken.isNullOrBlank() || isLoadingMoreVoices) return
            isLoadingMoreVoices = true
        } else {
            if (fetchedVoices.isNotEmpty() && voiceFetchError == null) return
            isFetchingVoices = true
        }
        voiceFetchError = null
        scope.launch {
            val res = GeminiModelFetcher.fetchVoicesPage(
                apiKey = apiKey,
                pageToken = if (loadMore) nextVoicePageToken else null,
                pageSize = 60,
            )
            isFetchingVoices = false
            isLoadingMoreVoices = false
            res.onSuccess { page ->
                if (loadMore) {
                    val existing = fetchedVoices.map { it.id.lowercase() }.toSet()
                    fetchedVoices = fetchedVoices + page.voices.filterNot { it.id.lowercase() in existing }
                } else if (page.voices.isNotEmpty()) {
                    fetchedVoices = page.voices
                }
                nextVoicePageToken = page.nextPageToken
            }.onFailure { err ->
                voiceFetchError = err.message ?: "Using built-in voices"
            }
        }
    }

    fun triggerLoadAllVoicesForSearch() {
        if (apiKey.isBlank() || nextVoicePageToken.isNullOrBlank() || isFetchingVoices || isLoadingMoreVoices) return
        isLoadingMoreVoices = true
        voiceFetchError = null
        scope.launch {
            try {
                var token = nextVoicePageToken
                var pages = 0
                while (!token.isNullOrBlank() && pages < 25) {
                    pages++
                    val res = GeminiModelFetcher.fetchVoicesPage(
                        apiKey = apiKey,
                        pageToken = token,
                        pageSize = 200,
                    )
                    val page = res.getOrElse { err ->
                        voiceFetchError = err.message ?: "Failed to load remaining voices"
                        break
                    }
                    if (page.voices.isNotEmpty()) {
                        val existing = fetchedVoices.map { it.id.lowercase() }.toSet()
                        val fresh = page.voices.filterNot { it.id.lowercase() in existing }
                        if (fresh.isNotEmpty()) fetchedVoices = fetchedVoices + fresh
                    }
                    val next = page.nextPageToken?.takeIf { it.isNotBlank() && it != token }
                    nextVoicePageToken = next
                    token = next
                }
            } finally {
                isLoadingMoreVoices = false
            }
        }
    }

    val displayVoice = remember(voice, fetchedVoices) {
        shortVoiceLabel(voice, fetchedVoices)
    }

    PageScaffold("Provider", onBack) {
        val keySet = apiKey.isNotBlank()
        val accentTint = if (c.isDark) Color(0xFF8AB4F8) else Color(0xFF2563EB)
        val okColor = if (c.isDark) Color(0xFF34D399) else Color(0xFF059669)
        val heroGradient = androidx.compose.ui.graphics.Brush.linearGradient(
            colors = if (c.isDark) {
                listOf(Color(0xFF1A2234), Color(0xFF17191E))
            } else {
                listOf(Color(0xFFF0F5FF), Color.White)
            },
        )
        val subtleBorder = if (c.isDark) Color.White.copy(alpha = 0.10f) else Color(0x18000000)

        val execProviderKeys by com.example.kora.core.ExecutorProviderSettings.providerKeys.collectAsState()
        val geminiExecModel by com.example.kora.core.ExecutorProviderSettings.geminiExecutorModel.collectAsState()
        var showExecModelsDialog by remember { mutableStateOf(false) }
        var execFetchedModels by remember(execCfg.baseUrl) { mutableStateOf<List<com.example.kora.core.ExecutorProviderSettings.ModelInfo>>(emptyList()) }
        var loadingExecModels by remember { mutableStateOf(false) }
        var probingExecAuto by remember { mutableStateOf(false) }
        var execModelsErr by remember { mutableStateOf("") }
        var execModelsSearch by remember { mutableStateOf("") }
        var execFreeOnly by remember { mutableStateOf(false) }

        val execTargetName = execCfg.name.ifBlank { "Gemini" }
        val execTargetBaseUrl = if (execCfg.active && execCfg.baseUrl.isNotBlank()) {
            execCfg.baseUrl
        } else {
            "https://generativelanguage.googleapis.com/v1beta/openai"
        }
        val execTargetApiKey = if (execCfg.active) {
            execCfg.apiKey.ifBlank { execProviderKeys[execTargetName.trim().lowercase()].orEmpty() }
        } else {
            config.apiKey.trim()
        }

        // 1. Hero Provider Card
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 6.dp)
                .shadow(
                    elevation = if (c.isDark) 0.dp else 12.dp,
                    shape = RoundedCornerShape(24.dp),
                    ambientColor = softShadow,
                    spotColor = softShadow,
                )
                .clip(RoundedCornerShape(24.dp))
                .background(heroGradient)
                .border(1.dp, subtleBorder, RoundedCornerShape(24.dp))
                .padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Row(
                    modifier = Modifier.weight(1f),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .size(46.dp)
                            .clip(RoundedCornerShape(14.dp))
                            .background(accentTint.copy(alpha = if (c.isDark) 0.18f else 0.12f))
                            .border(1.dp, accentTint.copy(alpha = 0.28f), RoundedCornerShape(14.dp)),
                        contentAlignment = Alignment.Center,
                    ) {
                        WaveEmblemIcon(
                            color = accentTint,
                            modifier = Modifier.size(22.dp),
                        )
                    }
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            text = if (execCfg.active) "LIVE & EXECUTOR" else "GEMINI LIVE",
                            color = accentTint,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            letterSpacing = 0.8.sp,
                        )
                        Text(
                            text = if (execCfg.active) {
                                "Voice, vision & ${execCfg.name} tasks"
                            } else {
                                "Realtime voice, vision & tasks"
                            },
                            color = c.ink2,
                            fontSize = 12.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }

                // Match the Switch model button's exact corner radius & glassy surface
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(13.dp))
                        .background(cardBg)
                        .border(1.dp, Color.White, RoundedCornerShape(13.dp))
                        .clickable { showKeyDialog = true }
                        .padding(horizontal = 11.dp, vertical = 7.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .size(6.dp)
                            .clip(CircleShape)
                            .background(if (keySet) okColor else c.warn),
                    )
                    Text(
                        text = if (keySet) "Gemini key" else "Add key",
                        color = if (keySet) c.ink else c.warn,
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        softWrap = false,
                    )
                    if (keySet) {
                        Icon(
                            imageVector = androidx.compose.material.icons.Icons.Rounded.Key,
                            contentDescription = "Change Gemini key",
                            tint = c.ink2,
                            modifier = Modifier.size(13.dp),
                        )
                    }
                }
            }

            val execShortModel = if (execCfg.active && execCfg.model.isNotBlank()) {
                execCfg.model.substringAfterLast('/').removeSuffix(":free")
            } else {
                geminiExecModel.removePrefix("gemini-")
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.Top,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(
                        text = "Active model",
                        color = c.ink3,
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.Medium,
                    )
                    Text(
                        text = model.substringAfterLast('/'),
                        color = c.ink,
                        fontSize = 19.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = (-0.4).sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Box(
                    modifier = Modifier
                        .padding(top = 4.dp)
                        .width(1.dp)
                        .height(34.dp)
                        .background(if (c.isDark) Color.White.copy(alpha = 0.24f) else Color.Black.copy(alpha = 0.20f)),
                )
                Column(
                    modifier = Modifier.weight(1f),
                    horizontalAlignment = Alignment.End,
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(
                        text = "Executor model",
                        color = c.ink3,
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.Medium,
                    )
                    Text(
                        text = execShortModel,
                        color = if (execCfg.active) accentTint else c.ink,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.SemiBold,
                        letterSpacing = (-0.2).sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            // Balanced 2-button action row: Left = Live Switch model, Right = Executor Switch model
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .height(42.dp)
                        .clip(RoundedCornerShape(13.dp))
                        .background(cardBg)
                        .border(1.dp, subtleBorder, RoundedCornerShape(13.dp))
                        .clickable { triggerFetchModels() },
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
                ) {
                    if (isFetchingModels) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(14.dp),
                            strokeWidth = 1.8.dp,
                            color = c.ink,
                        )
                    } else {
                        Icon(
                            KoraIcons.Spark,
                            contentDescription = null,
                            tint = c.ink,
                            modifier = Modifier.size(14.dp),
                        )
                    }
                    Text(
                        text = if (isFetchingModels) "Fetching..." else "Switch model",
                        color = c.ink,
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                    )
                }

                Box(
                    modifier = Modifier
                        .width(1.dp)
                        .height(26.dp)
                        .background(if (c.isDark) Color.White.copy(alpha = 0.24f) else Color.Black.copy(alpha = 0.20f)),
                )

                Row(
                    modifier = Modifier
                        .weight(1f)
                        .height(42.dp)
                        .clip(RoundedCornerShape(13.dp))
                        .background(cardBg)
                        .border(1.dp, subtleBorder, RoundedCornerShape(13.dp))
                        .clickable {
                            showExecModelsDialog = true
                            if (execFetchedModels.isEmpty() && !loadingExecModels) {
                                loadingExecModels = true
                                execModelsErr = ""
                                scope.launch {
                                    val res = com.example.kora.core.ExecutorProviderSettings.fetchModels(
                                        execTargetBaseUrl,
                                        execTargetApiKey,
                                    )
                                    loadingExecModels = false
                                    res.onSuccess { list ->
                                        execFetchedModels = list.sortedBy { it.id }
                                    }.onFailure { err ->
                                        execModelsErr = err.message ?: "Failed to load models"
                                    }
                                }
                            }
                        },
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
                ) {
                    if (loadingExecModels) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(14.dp),
                            strokeWidth = 1.8.dp,
                            color = c.ink,
                        )
                    } else {
                        Icon(
                            KoraIcons.Spark,
                            contentDescription = null,
                            tint = c.ink,
                            modifier = Modifier.size(14.dp),
                        )
                    }
                    Text(
                        text = if (loadingExecModels) "Fetching..." else "Switch model",
                        color = c.ink,
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                    )
                }
            }
        }

        // Default Gemini executor model selector (2 quick chips + live Google "More" picker)
        var showAllGeminiExecDialog by remember { mutableStateOf(false) }
        var showBrainInfoDialog by remember { mutableStateOf<String?>(null) } // "executor" | "decision2"
        var allGeminiExecModels by remember { mutableStateOf<List<com.example.kora.core.ExecutorProviderSettings.ModelInfo>>(emptyList()) }
        var loadingGeminiExec by remember { mutableStateOf(false) }
        var geminiExecErr by remember { mutableStateOf("") }
        var geminiExecSearch by remember { mutableStateOf("") }
        val quickGeminiModels = remember(geminiExecModel) {
            (listOf(geminiExecModel) + com.example.kora.core.ExecutorProviderSettings.geminiExecutorQuickModels)
                .filter { it.isNotBlank() }
                .distinct()
                .take(2)
        }
        GroupLabel("Default Gemini executor")
        com.example.kora.ui.components.GroupCard {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = "Runs first on Gemini; falls back only if the selected model fails.",
                    color = c.ink3,
                    fontSize = 11.5.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    quickGeminiModels.forEach { opt ->
                        val selected = geminiExecModel == opt
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(10.dp))
                                .background(if (selected) Color.White else pillBg)
                                .border(
                                    androidx.compose.foundation.BorderStroke(
                                        if (selected) 1.dp else 0.8.dp,
                                        if (selected) Color.White else c.hair,
                                    ),
                                    RoundedCornerShape(10.dp),
                                )
                                .clickable {
                                    com.example.kora.core.ExecutorProviderSettings.setGeminiExecutorModel(ctx, opt)
                                }
                                .padding(horizontal = 8.dp, vertical = 8.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = opt.removePrefix("gemini-"),
                                color = if (selected) Color(0xFF111114) else c.ink2,
                                fontSize = 11.5.sp,
                                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                    Box(
                        modifier = Modifier
                            .weight(0.75f)
                            .clip(RoundedCornerShape(10.dp))
                            .background(pillBg)
                            .border(
                                androidx.compose.foundation.BorderStroke(0.8.dp, c.accent.copy(alpha = 0.45f)),
                                RoundedCornerShape(10.dp),
                            )
                            .clickable {
                                showAllGeminiExecDialog = true
                                if (allGeminiExecModels.isEmpty() && !loadingGeminiExec) {
                                    loadingGeminiExec = true
                                    geminiExecErr = ""
                                    scope.launch {
                                        val res = com.example.kora.core.ExecutorProviderSettings.fetchModels(
                                            "https://generativelanguage.googleapis.com/v1beta/openai",
                                            config.apiKey.trim(),
                                        )
                                        loadingGeminiExec = false
                                        res.onSuccess { list ->
                                            allGeminiExecModels = list.sortedBy { it.id }
                                        }.onFailure { err ->
                                            geminiExecErr = err.message ?: "Failed to load Google models"
                                        }
                                    }
                                }
                            }
                            .padding(horizontal = 8.dp, vertical = 8.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = "More…",
                            color = c.accent,
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
            com.example.kora.ui.components.ListRow(
                icon = KoraIcons.Spark,
                title = "Executor model",
                iconBg = Color(0xFF8B5CF6).copy(alpha = 0.16f),
                iconTint = Color(0xFF8B5CF6),
                onClick = { showBrainInfoDialog = "executor" },
            ) {
                KoraStyleSwitch(
                    checked = execCfg.allowExecutor,
                    onCheckedChange = { com.example.kora.core.ExecutorProviderSettings.setAllowExecutor(ctx, it) },
                )
            }
            com.example.kora.ui.components.ListRow(
                icon = KoraIcons.Shield,
                title = "Decision2 model",
                iconBg = Color(0xFFF59E0B).copy(alpha = 0.16f),
                iconTint = Color(0xFFF59E0B),
                onClick = { showBrainInfoDialog = "decision2" },
            ) {
                KoraStyleSwitch(
                    checked = execCfg.allowDecision2,
                    onCheckedChange = { com.example.kora.core.ExecutorProviderSettings.setAllowDecision2(ctx, it) },
                )
            }
        }
        if (showBrainInfoDialog != null) {
            val isExec = showBrainInfoDialog == "executor"
            val enabledNow = if (isExec) execCfg.allowExecutor else execCfg.allowDecision2
            val activeModelLabel = if (isExec) {
                if (execCfg.active && execCfg.model.isNotBlank()) "${execCfg.name} / ${execCfg.model.substringAfterLast('/')}"
                else "Gemini / $geminiExecModel"
            } else {
                com.example.kora.accessibility.Decision2Client.MODEL
            }
            val details = if (isExec) {
                listOf(
                    "Runs multi-step device goals and Home Chat tool calls.",
                    "Uses your selected Provider model first, then falls back cleanly to Gemini if needed.",
                    "Streams live thinking and reports full step traces back to the Live voice brain.",
                )
            } else {
                listOf(
                    "Fast Yes/No and probability judge running alongside automation.",
                    "Filters urgent notifications and verifies whether goals are genuinely completed.",
                    "Helps locate screen elements and detect stuck or loading screens quickly.",
                )
            }
            androidx.compose.material3.AlertDialog(
                onDismissRequest = { showBrainInfoDialog = null },
                containerColor = cardBg,
                title = {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            text = if (isExec) "Executor model" else "Decision2 model",
                            color = c.ink,
                            fontSize = 16.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Text(
                            text = if (enabledNow) "Enabled" else "Off",
                            color = if (enabledNow) okColor else c.warn,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .background((if (enabledNow) okColor else c.warn).copy(alpha = 0.14f))
                                .padding(horizontal = 8.dp, vertical = 3.dp),
                        )
                    }
                },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .background(pillBg)
                                .padding(horizontal = 10.dp, vertical = 8.dp),
                            verticalArrangement = Arrangement.spacedBy(2.dp),
                        ) {
                            Text("Active engine", color = c.ink3, fontSize = 10.5.sp, fontWeight = FontWeight.Medium)
                            Text(activeModelLabel, color = c.ink, fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold)
                        }
                        details.forEach { line ->
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text("•", color = c.accent, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                                Text(line, color = c.ink2, fontSize = 12.5.sp, lineHeight = 17.sp)
                            }
                        }
                    }
                },
                confirmButton = {
                    androidx.compose.material3.TextButton(onClick = { showBrainInfoDialog = null }) {
                        Text("Close", color = c.accent)
                    }
                },
            )
        }
        if (showAllGeminiExecDialog) {
            androidx.compose.material3.AlertDialog(
                onDismissRequest = { showAllGeminiExecDialog = false },
                containerColor = cardBg,
                title = { Text("All Google models", color = c.ink, fontSize = 16.sp, fontWeight = FontWeight.SemiBold) },
                text = {
                    Column(
                        modifier = Modifier.fillMaxWidth().heightIn(max = 380.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        androidx.compose.foundation.text.BasicTextField(
                            value = geminiExecSearch,
                            onValueChange = { geminiExecSearch = it },
                            singleLine = true,
                            textStyle = TextStyle(color = c.ink, fontSize = 13.sp),
                            cursorBrush = SolidColor(c.accent),
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .background(pillBg)
                                .padding(horizontal = 10.dp, vertical = 8.dp),
                            decorationBox = { inner ->
                                if (geminiExecSearch.isEmpty()) Text("Search Google models…", color = c.ink3, fontSize = 13.sp)
                                inner()
                            },
                        )
                        when {
                            loadingGeminiExec -> Row(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.padding(vertical = 12.dp),
                            ) {
                                CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp, color = c.accent)
                                Text("Loading models from Google…", color = c.ink3, fontSize = 12.5.sp)
                            }
                            geminiExecErr.isNotBlank() -> Text(geminiExecErr, color = c.warn, fontSize = 12.sp)
                            else -> {
                                val filtered = allGeminiExecModels.filter { m ->
                                    geminiExecSearch.isBlank() || m.id.contains(geminiExecSearch.trim(), ignoreCase = true)
                                }
                                Column(
                                    modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                                    verticalArrangement = Arrangement.spacedBy(4.dp),
                                ) {
                                    filtered.forEach { m ->
                                        val cleanId = m.id.removePrefix("models/")
                                        val selected = geminiExecModel == cleanId
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .clip(RoundedCornerShape(10.dp))
                                                .background(if (selected) accentTint.copy(alpha = 0.14f) else Color.Transparent)
                                                .clickable {
                                                    com.example.kora.core.ExecutorProviderSettings.setGeminiExecutorModel(ctx, cleanId)
                                                    showAllGeminiExecDialog = false
                                                }
                                                .padding(horizontal = 10.dp, vertical = 9.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                        ) {
                                            Text(
                                                text = cleanId,
                                                color = if (selected) accentTint else c.ink,
                                                fontSize = 12.5.sp,
                                                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                                modifier = Modifier.weight(1f),
                                            )
                                            if (selected) {
                                                Text("Selected", color = accentTint, fontSize = 10.5.sp, fontWeight = FontWeight.Bold)
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                },
                confirmButton = {
                    androidx.compose.material3.TextButton(onClick = { showAllGeminiExecDialog = false }) {
                        Text("Close", color = c.accent)
                    }
                },
            )
        }
        if (showExecModelsDialog) {
            val execAutoBest = remember(execFetchedModels) {
                com.example.kora.core.ExecutorProviderSettings.pickBestModel(execFetchedModels)
            }
            androidx.compose.material3.AlertDialog(
                onDismissRequest = { showExecModelsDialog = false },
                containerColor = cardBg,
                title = {
                    Text(
                        text = "${if (execCfg.active) execTargetName else "Gemini"} models",
                        color = c.ink,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                },
                text = {
                    Column(
                        modifier = Modifier.fillMaxWidth().heightIn(max = 400.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            androidx.compose.foundation.text.BasicTextField(
                                value = execModelsSearch,
                                onValueChange = { execModelsSearch = it },
                                singleLine = true,
                                textStyle = TextStyle(color = c.ink, fontSize = 13.sp),
                                cursorBrush = SolidColor(c.accent),
                                modifier = Modifier
                                    .weight(1f)
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(pillBg)
                                    .padding(horizontal = 10.dp, vertical = 8.dp),
                                decorationBox = { inner ->
                                    if (execModelsSearch.isEmpty()) Text("Search models…", color = c.ink3, fontSize = 13.sp)
                                    inner()
                                },
                            )
                            if (execFetchedModels.any { it.isFree }) {
                                Text(
                                    text = "Free",
                                    color = if (execFreeOnly) okColor else c.ink2,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(if (execFreeOnly) okColor.copy(alpha = 0.16f) else pillBg)
                                        .clickable { execFreeOnly = !execFreeOnly }
                                        .padding(horizontal = 10.dp, vertical = 8.dp),
                                )
                            }
                        }
                        when {
                            loadingExecModels -> Row(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.padding(vertical = 12.dp),
                            ) {
                                CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp, color = c.accent)
                                Text("Loading models…", color = c.ink3, fontSize = 12.5.sp)
                            }
                            execModelsErr.isNotBlank() -> Text(execModelsErr, color = c.warn, fontSize = 12.sp)
                            else -> {
                                val filtered = execFetchedModels.filter { m ->
                                    (!execFreeOnly || m.isFree) &&
                                        (execModelsSearch.isBlank() || m.id.contains(execModelsSearch.trim(), ignoreCase = true))
                                }
                                Column(
                                    modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                                    verticalArrangement = Arrangement.spacedBy(4.dp),
                                ) {
                                    if (execAutoBest != null) {
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .clip(RoundedCornerShape(10.dp))
                                                .background(accentTint.copy(alpha = 0.12f))
                                                .clickable {
                                                    if (!probingExecAuto) {
                                                        probingExecAuto = true
                                                        execModelsErr = ""
                                                        scope.launch {
                                                            val res = com.example.kora.core.ExecutorProviderSettings.pickWorkingBestModel(
                                                                execTargetBaseUrl, execTargetApiKey, execFetchedModels,
                                                            )
                                                            probingExecAuto = false
                                                            res.onSuccess { (best, _) ->
                                                                val cleanId = best.id.removePrefix("models/")
                                                                if (execCfg.active) {
                                                                    com.example.kora.core.ExecutorProviderSettings.save(
                                                                        ctx, execTargetName, execTargetBaseUrl, execTargetApiKey, cleanId,
                                                                    )
                                                                } else {
                                                                    com.example.kora.core.ExecutorProviderSettings.setGeminiExecutorModel(ctx, cleanId)
                                                                }
                                                                showExecModelsDialog = false
                                                            }.onFailure { err ->
                                                                execModelsErr = err.message ?: "No working model found"
                                                            }
                                                        }
                                                    }
                                                }
                                                .padding(horizontal = 10.dp, vertical = 9.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                        ) {
                                            Text(
                                                text = if (probingExecAuto) "Testing top models…" else "Auto best (verified)",
                                                color = accentTint,
                                                fontSize = 12.5.sp,
                                                fontWeight = FontWeight.SemiBold,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                                modifier = Modifier.weight(1f),
                                            )
                                            if (probingExecAuto) {
                                                CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 1.8.dp, color = accentTint)
                                            }
                                        }
                                    }
                                    filtered.forEach { m ->
                                        val cleanId = m.id.removePrefix("models/")
                                        val currentId = if (execCfg.active) execCfg.model else geminiExecModel
                                        val selected = currentId == cleanId
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .clip(RoundedCornerShape(10.dp))
                                                .background(if (selected) okColor.copy(alpha = 0.14f) else Color.Transparent)
                                                .clickable {
                                                    if (execCfg.active) {
                                                        com.example.kora.core.ExecutorProviderSettings.save(
                                                            ctx, execTargetName, execTargetBaseUrl, execTargetApiKey, cleanId,
                                                        )
                                                    } else {
                                                        com.example.kora.core.ExecutorProviderSettings.setGeminiExecutorModel(ctx, cleanId)
                                                    }
                                                    showExecModelsDialog = false
                                                }
                                                .padding(horizontal = 10.dp, vertical = 9.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                        ) {
                                            Text(
                                                text = cleanId,
                                                color = if (selected) okColor else c.ink,
                                                fontSize = 12.5.sp,
                                                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                                modifier = Modifier.weight(1f),
                                            )
                                            if (selected) {
                                                Text("Active", color = okColor, fontSize = 10.5.sp, fontWeight = FontWeight.Bold)
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                },
                confirmButton = {
                    androidx.compose.material3.TextButton(onClick = { showExecModelsDialog = false }) {
                        Text("Close", color = c.accent)
                    }
                },
            )
        }

        // Executor Provider entry moved inside Model screen
        GroupLabel("Executor provider")
        com.example.kora.ui.components.GroupCard {
            ExecutorProviderRow(onClick = onOpenProvider)
        }

        // 2. Modern 2-Column Bento Voice Tiles
        GroupLabel("Voice")
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Column(
                modifier = Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(18.dp))
                    .background(cardBg)
                    .border(1.2.dp, accentTint.copy(alpha = 0.45f), RoundedCornerShape(18.dp))
                    .clickable { triggerFetchVoices() }
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        modifier = Modifier
                            .size(30.dp)
                            .clip(RoundedCornerShape(9.dp))
                            .background(accentTint.copy(alpha = 0.14f)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(KoraIcons.Mic, contentDescription = null, tint = accentTint, modifier = Modifier.size(15.dp))
                    }
                    Text(
                        text = "Active",
                        color = accentTint,
                        fontSize = 10.5.sp,
                        fontWeight = FontWeight.Bold,
                    )
                }
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = displayVoice,
                        color = c.ink,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = "Tap to change",
                        color = c.ink3,
                        fontSize = 11.sp,
                        maxLines = 1,
                    )
                }
            }

            Column(
                modifier = Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(18.dp))
                    .background(cardBg)
                    .border(1.dp, subtleBorder, RoundedCornerShape(18.dp))
                    .clickable { triggerFetchVoices() }
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        modifier = Modifier
                            .size(30.dp)
                            .clip(RoundedCornerShape(9.dp))
                            .background(pillBg),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(KoraIcons.Sound, contentDescription = null, tint = c.ink2, modifier = Modifier.size(15.dp))
                    }
                    Icon(KoraIcons.Chevron, contentDescription = null, tint = c.ink3, modifier = Modifier.size(14.dp))
                }
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = "Library",
                        color = c.ink,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                    )
                    Text(
                        text = if (fetchedVoices.isNotEmpty()) "${fetchedVoices.size} voices" else "Browse & preview",
                        color = c.ink3,
                        fontSize = 11.sp,
                        maxLines = 1,
                    )
                }
            }
        }

        // 3. System Instructions Card
        GroupLabel("Instructions")
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(20.dp))
                .background(cardBg)
                .border(1.dp, subtleBorder, RoundedCornerShape(20.dp))
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(1.dp),
                ) {
                    Text(
                        text = "System rules",
                        color = c.ink,
                        fontSize = 14.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = "Applied to every reply",
                        color = c.ink3,
                        fontSize = 11.5.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (customPrompt.isNotEmpty()) {
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .background(pillBg)
                                .padding(horizontal = 8.dp, vertical = 3.dp),
                        ) {
                            Text(
                                text = "${customPrompt.length}",
                                color = c.ink2,
                                fontSize = 10.5.sp,
                                fontWeight = FontWeight.Medium,
                            )
                        }
                    }
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .background(accentTint.copy(alpha = 0.12f))
                            .padding(horizontal = 9.dp, vertical = 3.dp),
                    ) {
                        Text(
                            text = "Mandatory",
                            color = accentTint,
                            fontSize = 10.5.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                }
            }
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(pillBg)
                    .border(0.5.dp, c.hair, RoundedCornerShape(14.dp))
                    .padding(horizontal = 13.dp, vertical = 12.dp),
            ) {
                if (customPrompt.isEmpty()) {
                    Text(
                        text = "Anything written here is strictly obeyed on every reply.",
                        color = c.ink3,
                        fontSize = 13.5.sp,
                        lineHeight = 19.sp,
                    )
                }
                BasicTextField(
                    value = customPrompt,
                    onValueChange = { customPrompt = it },
                    minLines = 3,
                    maxLines = 6,
                    textStyle = TextStyle(color = c.ink, fontSize = 13.5.sp, lineHeight = 20.sp),
                    cursorBrush = SolidColor(selectedBorder),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }

        Spacer(Modifier.height(18.dp))

        // Full-width modern primary Save CTA
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(50.dp)
                .shadow(
                    elevation = if (c.isDark) 0.dp else 8.dp,
                    shape = RoundedCornerShape(16.dp),
                    ambientColor = softShadow,
                    spotColor = softShadow,
                )
                .clip(RoundedCornerShape(16.dp))
                .background(if (c.isDark) Color(0xFFE5E7EB) else Color(0xFF111827))
                .clickable {
                    saveNow()
                    onBack()
                },
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = "Save changes",
                color = if (c.isDark) Color(0xFF0E0E10) else Color.White,
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold,
            )
        }
        Spacer(Modifier.height(24.dp))
    }

    if (showKeyDialog) {
        ApiKeyDialog(
            initialKey = apiKey,
            selectedBorder = selectedBorder,
            onDismiss = { showKeyDialog = false },
            onSave = {
                apiKey = it.trim()
                showKeyDialog = false
            },
        )
    }

    if (showModelsDialog) {
        ModelPickerDialog(
            selectedModel = model,
            fetchedModels = fetchedModels,
            isLoading = isFetchingModels,
            error = fetchError,
            selectedBorder = selectedBorder,
            onRetry = { triggerFetchModels() },
            onSelect = {
                model = it
                showModelsDialog = false
            },
            onDismiss = { showModelsDialog = false },
        )
    }

    if (showVoicesDialog) {
        VoicePickerDialog(
            apiKey = apiKey,
            selectedVoice = voice,
            fetchedVoices = fetchedVoices,
            hasMore = !nextVoicePageToken.isNullOrBlank(),
            isLoading = isFetchingVoices,
            isLoadingMore = isLoadingMoreVoices,
            error = voiceFetchError,
            selectedBorder = selectedBorder,
            onRetry = { triggerFetchVoices(loadMore = false) },
            onLoadMore = { triggerFetchVoices(loadMore = true) },
            onLoadAllForSearch = { triggerLoadAllVoicesForSearch() },
            onSelect = {
                voice = it
                showVoicesDialog = false
            },
            onDismiss = { showVoicesDialog = false },
        )
    }
}

/** Turns long voice IDs like "en-us-sola" into clean short labels like "Sola" for UI display. */
internal fun shortVoiceLabel(voiceId: String, fetched: List<GeminiVoiceInfo> = emptyList()): String {
    val clean = voiceId.trim()
    if (clean.isEmpty()) return KoraConfig.DEFAULT_VOICE
    fetched.firstOrNull { it.id.equals(clean, ignoreCase = true) || it.displayName.equals(clean, ignoreCase = true) }
        ?.displayName
        ?.takeIf { it.isNotBlank() }
        ?.let { return it }
    val stripped = clean.replace(Regex("^[a-z]{2}-[a-z]{2}-", RegexOption.IGNORE_CASE), "")
    return stripped
        .split('-', '_')
        .filter { it.isNotBlank() }
        .joinToString(" ") { part -> part.replaceFirstChar { it.uppercase() } }
        .ifBlank { clean }
}

@Composable
private fun WaveEmblemIcon(color: Color, modifier: Modifier = Modifier) {
    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        val stroke = w * 0.11f
        val cy = h / 2f
        val heights = floatArrayOf(0.28f, 0.56f, 0.84f, 0.56f, 0.28f)
        val step = w / (heights.size + 1)
        heights.forEachIndexed { idx, frac ->
            val x = step * (idx + 1)
            val half = (h * frac) / 2f
            drawLine(
                color = color,
                start = Offset(x, cy - half),
                end = Offset(x, cy + half),
                strokeWidth = stroke,
                cap = StrokeCap.Round,
            )
        }
    }
}

@Composable
private fun ApiKeyDialog(
    initialKey: String,
    selectedBorder: Color,
    onDismiss: () -> Unit,
    onSave: (String) -> Unit,
) {
    val c = KoraUi.colors
    val context = LocalContext.current
    var draft by remember(initialKey) { mutableStateOf(initialKey) }
    var visible by remember { mutableStateOf(false) }
    val cardBg = if (c.isDark) Color(0xFF1C1C1E) else Color.White
    val pillBg = if (c.isDark) Color(0xFF2A2A2E) else Color(0xFFF3F4F6)

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp)
                .clip(RoundedCornerShape(24.dp))
                .background(cardBg)
                .border(0.5.dp, c.hair, RoundedCornerShape(24.dp))
                .padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text("Gemini API Key", color = c.ink, fontSize = 16.5.sp, fontWeight = FontWeight.SemiBold)
                Icon(
                    KoraIcons.Close,
                    contentDescription = "Close",
                    tint = c.ink3,
                    modifier = Modifier
                        .size(20.dp)
                        .clickable { onDismiss() },
                )
            }
            Text(
                text = "Paste your key from Google AI Studio to enable Gemini Live.",
                color = c.ink2,
                fontSize = 13.sp,
                lineHeight = 18.sp,
            )
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(pillBg)
                    .padding(horizontal = 12.dp, vertical = 12.dp),
            ) {
                if (draft.isEmpty()) {
                    Text("AIza...", color = c.ink3, fontSize = 14.sp)
                }
                BasicTextField(
                    value = draft,
                    onValueChange = { draft = it },
                    singleLine = true,
                    visualTransformation = if (visible) VisualTransformation.None else PasswordVisualTransformation(),
                    textStyle = TextStyle(color = c.ink, fontSize = 14.sp),
                    cursorBrush = SolidColor(selectedBorder),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "Paste",
                        color = c.ink,
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier
                            .clip(RoundedCornerShape(12.dp))
                            .background(pillBg)
                            .clickable {
                                val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                                val clip = cm?.primaryClip?.getItemAt(0)?.text?.toString()?.trim().orEmpty()
                                if (clip.isNotEmpty()) draft = clip
                            }
                            .padding(horizontal = 12.dp, vertical = 7.dp),
                    )
                    Text(
                        text = if (visible) "Hide" else "Show",
                        color = c.ink2,
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier
                            .clip(RoundedCornerShape(12.dp))
                            .background(pillBg)
                            .clickable { visible = !visible }
                            .padding(horizontal = 12.dp, vertical = 7.dp),
                    )
                }
                Text(
                    text = "Save",
                    color = if (c.isDark) Color(0xFF0E0E10) else Color.White,
                    fontSize = 13.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier
                        .clip(RoundedCornerShape(12.dp))
                        .background(if (c.isDark) Color(0xFFE5E7EB) else Color(0xFF1C1C1E))
                        .clickable { onSave(draft) }
                        .padding(horizontal = 20.dp, vertical = 8.dp),
                )
            }
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(0.6.dp)
                    .background(if (c.isDark) Color.White.copy(alpha = 0.08f) else Color.Black.copy(alpha = 0.08f)),
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .background(c.accent.copy(alpha = if (c.isDark) 0.12f else 0.08f))
                    .border(
                        androidx.compose.foundation.BorderStroke(0.6.dp, c.accent.copy(alpha = 0.28f)),
                        RoundedCornerShape(10.dp),
                    )
                    .clickable {
                        runCatching {
                            val intent = android.content.Intent(
                                android.content.Intent.ACTION_VIEW,
                                android.net.Uri.parse("https://aistudio.google.com/apikey"),
                            )
                            context.startActivity(intent)
                        }
                    }
                    .padding(horizontal = 12.dp, vertical = 9.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                    Text(
                        text = "Need a Gemini API key?",
                        color = c.ink,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        text = "aistudio.google.com/apikey",
                        color = c.accent,
                        fontSize = 11.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Text(
                    text = "Get key →",
                    color = c.accent,
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.Bold,
                )
            }
        }
    }
}

@Composable
internal fun ModelPickerDialog(
    selectedModel: String,
    fetchedModels: List<GeminiModelInfo>,
    isLoading: Boolean,
    error: String?,
    selectedBorder: Color,
    onRetry: () -> Unit,
    onSelect: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val c = KoraUi.colors
    var liveOnly by remember { mutableStateOf(true) }
    val cardBg = if (c.isDark) Color(0xFF1C1C1E) else Color.White
    val pillBg = if (c.isDark) Color(0xFF2A2A2E) else Color(0xFFF3F4F6)

    val fallbackModels = remember {
        KoraConfig.AVAILABLE_MODELS.map {
            GeminiModelInfo(
                id = it,
                displayName = it,
                description = "Default Gemini Live model",
                supportsLive = true,
            )
        }
    }
    val baseList = if (fetchedModels.isNotEmpty()) fetchedModels else fallbackModels
    val shownList = if (liveOnly) baseList.filter { it.supportsLive }.ifEmpty { baseList } else baseList

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .clip(RoundedCornerShape(24.dp))
                .background(cardBg)
                .border(0.5.dp, c.hair, RoundedCornerShape(24.dp))
                .padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text("Select Model", color = c.ink, fontSize = 16.5.sp, fontWeight = FontWeight.SemiBold)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = if (liveOnly) "Live only" else "All Gemini",
                        color = c.ink2,
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(pillBg)
                            .clickable { liveOnly = !liveOnly }
                            .padding(horizontal = 10.dp, vertical = 5.dp),
                    )
                    Icon(
                        KoraIcons.Close,
                        contentDescription = "Close",
                        tint = c.ink3,
                        modifier = Modifier
                            .size(20.dp)
                            .clickable { onDismiss() },
                    )
                }
            }

            if (isLoading) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 24.dp),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp, color = selectedBorder)
                    Spacer(Modifier.width(10.dp))
                    Text("Fetching latest models...", color = c.ink2, fontSize = 13.5.sp)
                }
            } else {
                if (error != null) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(pillBg)
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(error, color = c.warn, fontSize = 12.sp, modifier = Modifier.weight(1f))
                        Text(
                            "Retry",
                            color = c.ink,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier
                                .padding(start = 10.dp)
                                .clickable { onRetry() },
                        )
                    }
                }
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 360.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    items(shownList, key = { it.id }) { info ->
                        val active = info.id == selectedModel
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(16.dp))
                                .background(if (active) pillBg else Color.Transparent)
                                .border(
                                    width = if (active) 1.4.dp else 0.5.dp,
                                    color = if (active) selectedBorder else c.hair,
                                    shape = RoundedCornerShape(16.dp),
                                )
                                .clickable { onSelect(info.id) }
                                .padding(horizontal = 14.dp, vertical = 11.dp),
                            verticalArrangement = Arrangement.spacedBy(2.dp),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = info.id,
                                    color = c.ink,
                                    fontSize = 13.5.sp,
                                    fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f),
                                )
                                if (info.supportsLive) {
                                    Text(
                                        text = "LIVE",
                                        color = selectedBorder,
                                        fontSize = 10.5.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        modifier = Modifier.padding(start = 8.dp),
                                    )
                                }
                            }
                            if (info.displayName != info.id && info.displayName.isNotBlank()) {
                                Text(
                                    text = info.displayName,
                                    color = c.ink3,
                                    fontSize = 11.5.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun VoicePickerDialog(
    apiKey: String,
    selectedVoice: String,
    fetchedVoices: List<GeminiVoiceInfo>,
    hasMore: Boolean,
    isLoading: Boolean,
    isLoadingMore: Boolean,
    error: String?,
    selectedBorder: Color,
    onRetry: () -> Unit,
    onLoadMore: () -> Unit,
    onLoadAllForSearch: () -> Unit,
    onSelect: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val c = KoraUi.colors
    val scope = rememberCoroutineScope()
    var query by remember { mutableStateOf("") }
    var playingId by remember { mutableStateOf<String?>(null) }
    var loadingPreviewId by remember { mutableStateOf<String?>(null) }
    var previewError by remember { mutableStateOf<String?>(null) }
    val cardBg = if (c.isDark) Color(0xFF1C1C1E) else Color.White
    val pillBg = if (c.isDark) Color(0xFF2A2A2E) else Color(0xFFF3F4F6)

    DisposableEffect(Unit) {
        onDispose { VoicePreviewPlayer.stop() }
    }

    LaunchedEffect(query.isNotBlank(), hasMore, isLoading) {
        if (query.isNotBlank() && hasMore && !isLoading) {
            onLoadAllForSearch()
        }
    }

    val fallbackVoices = remember {
        KoraConfig.AVAILABLE_VOICES.map {
            GeminiVoiceInfo(id = it, displayName = it, isCore = true)
        }
    }
    val sourceList = if (fetchedVoices.isNotEmpty()) fetchedVoices else fallbackVoices
    val filtered = remember(sourceList, query) {
        val q = query.trim()
        if (q.isEmpty()) sourceList
        else sourceList.filter {
            it.displayName.contains(q, ignoreCase = true) ||
                it.id.contains(q, ignoreCase = true) ||
                it.gender.contains(q, ignoreCase = true) ||
                it.languageCode.contains(q, ignoreCase = true)
        }
    }
    val rows = remember(filtered) { filtered.chunked(2) }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .clickable(onClick = onDismiss),
            contentAlignment = Alignment.BottomCenter,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .fillMaxHeight(0.70f)
                    .clip(RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp))
                    .background(cardBg)
                    .border(
                        width = 0.5.dp,
                        color = c.hair,
                        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
                    )
                    .clickable(enabled = false) {}
                    .navigationBarsPadding()
                    .padding(horizontal = 18.dp, vertical = 14.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                // Subtle top handle
                Box(
                    modifier = Modifier.fillMaxWidth(),
                    contentAlignment = Alignment.Center,
                ) {
                    Box(
                        modifier = Modifier
                            .width(38.dp)
                            .height(4.dp)
                            .clip(CircleShape)
                            .background(c.ink3.copy(alpha = 0.35f)),
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column {
                        Text("Gemini Live Voices", color = c.ink, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
                        Text(
                            text = if (fetchedVoices.isNotEmpty()) {
                                "${fetchedVoices.size}${if (hasMore) "+" else ""} live voices from Google AI Studio"
                            } else {
                                "${fallbackVoices.size} featured prebuilt voices"
                            },
                            color = c.ink3,
                            fontSize = 12.sp,
                        )
                    }
                    Icon(
                        KoraIcons.Close,
                        contentDescription = "Close",
                        tint = c.ink3,
                        modifier = Modifier
                            .size(22.dp)
                            .clickable { onDismiss() },
                    )
                }

                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(pillBg)
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                ) {
                    if (query.isEmpty()) {
                        Text("Search voice name or language", color = c.ink3, fontSize = 13.5.sp)
                    }
                    BasicTextField(
                        value = query,
                        onValueChange = { query = it },
                        singleLine = true,
                        textStyle = TextStyle(color = c.ink, fontSize = 13.5.sp),
                        cursorBrush = SolidColor(selectedBorder),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }

                if (isLoading) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 8.dp),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 1.8.dp, color = selectedBorder)
                        Spacer(Modifier.width(8.dp))
                        Text("Fetching latest voices...", color = c.ink2, fontSize = 12.5.sp)
                    }
                } else if (isLoadingMore && query.isNotBlank()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 4.dp),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        CircularProgressIndicator(modifier = Modifier.size(13.dp), strokeWidth = 1.6.dp, color = selectedBorder)
                        Spacer(Modifier.width(8.dp))
                        Text("Searching all voices... (${fetchedVoices.size} loaded)", color = c.ink2, fontSize = 12.sp)
                    }
                } else if (previewError != null) {
                    Text(
                        text = previewError.orEmpty(),
                        color = c.warn,
                        fontSize = 11.5.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(pillBg)
                            .padding(horizontal = 10.dp, vertical = 7.dp),
                    )
                } else if (error != null) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(pillBg)
                            .padding(horizontal = 10.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(error, color = c.ink3, fontSize = 11.5.sp, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(
                            "Retry",
                            color = c.ink,
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier
                                .padding(start = 8.dp)
                                .clickable { onRetry() },
                        )
                    }
                }

                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (filtered.isEmpty() && !isLoading && !isLoadingMore && query.isNotBlank()) {
                        item {
                            Text(
                                text = "No voices found for \"${query.trim()}\"",
                                color = c.ink3,
                                fontSize = 13.sp,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 24.dp),
                                textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                            )
                        }
                    }
                    items(rows) { pair ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            pair.forEach { info ->
                                val value = if (info.isCore) info.displayName else info.id
                                val active = value.equals(selectedVoice, ignoreCase = true) ||
                                    info.id.equals(selectedVoice, ignoreCase = true) ||
                                    info.displayName.equals(selectedVoice, ignoreCase = true)
                                Row(
                                    modifier = Modifier
                                        .weight(1f)
                                        .heightIn(min = 58.dp)
                                        .clip(RoundedCornerShape(14.dp))
                                        .background(if (active) pillBg else Color.Transparent)
                                        .border(
                                            width = if (active) 1.4.dp else 0.5.dp,
                                            color = if (active) {
                                                if (c.isDark) Color.White.copy(alpha = 0.6f) else selectedBorder
                                            } else {
                                                c.hair
                                            },
                                            shape = RoundedCornerShape(14.dp),
                                        )
                                        .clickable { onSelect(value) }
                                        .padding(start = 12.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                ) {
                                    Column(
                                        modifier = Modifier.weight(1f),
                                        verticalArrangement = Arrangement.Center,
                                    ) {
                                        Text(
                                            text = info.displayName,
                                            color = if (active) c.ink else c.ink2,
                                            fontSize = 13.5.sp,
                                            fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
                                            maxLines = 2,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                        val meta = listOf(info.languageCode, info.gender)
                                            .filter { it.isNotBlank() }
                                            .joinToString(" · ")
                                        if (meta.isNotEmpty()) {
                                            Text(
                                                text = meta,
                                                color = c.ink3,
                                                fontSize = 10.sp,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                        }
                                    }

                                    Spacer(Modifier.width(6.dp))

                                    val isThisPlaying = playingId == value
                                    val isThisLoading = loadingPreviewId == value
                                    Box(
                                        modifier = Modifier
                                            .size(30.dp)
                                            .clip(CircleShape)
                                            .background(if (isThisPlaying) selectedBorder.copy(alpha = 0.2f) else pillBg)
                                            .clickable {
                                                previewError = null
                                                if (isThisPlaying || isThisLoading) {
                                                    VoicePreviewPlayer.stop()
                                                    playingId = null
                                                    loadingPreviewId = null
                                                } else {
                                                    loadingPreviewId = value
                                                    playingId = null
                                                    scope.launch {
                                                        val res = VoicePreviewPlayer.preview(
                                                            apiKey = apiKey,
                                                            voiceId = value,
                                                            displayName = info.displayName,
                                                            onStarted = {
                                                                if (loadingPreviewId == value) loadingPreviewId = null
                                                                playingId = value
                                                            },
                                                            onFinished = {
                                                                if (playingId == value) playingId = null
                                                            },
                                                        )
                                                        if (loadingPreviewId == value) loadingPreviewId = null
                                                        res.onFailure { err ->
                                                            playingId = null
                                                            previewError = err.message ?: "Preview failed"
                                                        }
                                                    }
                                                }
                                            },
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        if (isThisLoading) {
                                            CircularProgressIndicator(
                                                modifier = Modifier.size(13.dp),
                                                strokeWidth = 1.6.dp,
                                                color = c.ink,
                                            )
                                        } else {
                                            Icon(
                                                if (isThisPlaying) KoraIcons.Close else KoraIcons.Sound,
                                                contentDescription = if (isThisPlaying) "Stop" else "Preview voice",
                                                tint = if (isThisPlaying) selectedBorder else c.ink2,
                                                modifier = Modifier.size(14.dp),
                                            )
                                        }
                                    }
                                }
                            }
                            if (pair.size == 1) {
                                Spacer(Modifier.weight(1f))
                            }
                        }
                    }

                    if (hasMore && query.isBlank()) {
                        item {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(top = 6.dp, bottom = 12.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                Row(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(12.dp))
                                        .background(pillBg)
                                        .border(0.5.dp, c.hair, RoundedCornerShape(12.dp))
                                        .clickable(enabled = !isLoadingMore) { onLoadMore() }
                                        .padding(horizontal = 22.dp, vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    if (isLoadingMore) {
                                        CircularProgressIndicator(
                                            modifier = Modifier.size(13.dp),
                                            strokeWidth = 1.6.dp,
                                            color = c.ink,
                                        )
                                    }
                                    Text(
                                        text = if (isLoadingMore) "Loading..." else "Load more voices",
                                        color = c.ink,
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.Medium,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
