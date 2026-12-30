package com.example.kora.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Hub
import com.example.kora.core.ExecutorProviderSettings
import com.example.kora.ui.components.GroupCard
import com.example.kora.ui.components.GroupLabel
import com.example.kora.ui.components.ListRow
import com.example.kora.ui.components.PageScaffold
import com.example.kora.ui.components.RowChevron
import com.example.kora.ui.components.RowValue
import com.example.kora.ui.components.ValueTone
import com.example.kora.ui.theme.KoraIcons
import com.example.kora.ui.theme.KoraUi
import kotlinx.coroutines.launch

@Composable
fun ExecutorProviderRow(onClick: () -> Unit) {
    val ctx = LocalContext.current
    LaunchedEffect(Unit) { ExecutorProviderSettings.ensureLoaded(ctx) }
    val cfg by ExecutorProviderSettings.config.collectAsState()

    ListRow(
        icon = Icons.Rounded.Hub,
        title = "Provider",
        subtitle = "Executor: ${cfg.summary}",
        first = true,
        iconBg = androidx.compose.ui.graphics.Color(0xFF0EA5E9).copy(alpha = 0.16f),
        iconTint = androidx.compose.ui.graphics.Color(0xFF0EA5E9),
        onClick = onClick,
    ) {
        RowValue(
            when {
                !cfg.allowExecutor -> "Off"
                cfg.active -> "Custom"
                else -> "Gemini"
            },
            when {
                !cfg.allowExecutor -> ValueTone.Warn
                cfg.active -> ValueTone.Ok
                else -> ValueTone.Plain
            },
        )
        RowChevron()
    }
}

@Composable
fun ProviderSettingsScreen(onBack: () -> Unit) {
    val ctx = LocalContext.current
    val c = KoraUi.colors
    val scope = rememberCoroutineScope()
    LaunchedEffect(Unit) { ExecutorProviderSettings.ensureLoaded(ctx) }
    val cfg by ExecutorProviderSettings.config.collectAsState()
    val lastRun by ExecutorProviderSettings.lastRun.collectAsState()
    val runHistory by ExecutorProviderSettings.runHistory.collectAsState()
    var showRunDetails by remember { mutableStateOf(false) }

    val providerKeys by ExecutorProviderSettings.providerKeys.collectAsState()
    val providerModels by ExecutorProviderSettings.providerModels.collectAsState()

    val initialName = cfg.name.ifBlank { ExecutorProviderSettings.presets.first().name }
    val initialPreset = ExecutorProviderSettings.presets.firstOrNull { it.name.equals(initialName, ignoreCase = true) }
        ?: ExecutorProviderSettings.presets.first()
    var name by remember(cfg.name, cfg.active) { mutableStateOf(initialName) }
    var baseUrl by remember(cfg.baseUrl, cfg.active) {
        mutableStateOf(cfg.baseUrl.ifBlank { initialPreset.baseUrl })
    }
    var apiKey by remember { mutableStateOf("") }
    var model by remember(cfg.model, cfg.active) {
        val saved = providerModels[initialName.trim().lowercase()].orEmpty()
        mutableStateOf(
            if (cfg.active && cfg.model.isNotBlank()) cfg.model
            else saved.ifBlank { cfg.model.ifBlank { initialPreset.defaultModel } },
        )
    }
    var fetchedModels by remember { mutableStateOf<List<ExecutorProviderSettings.ModelInfo>>(emptyList()) }
    var showModelPanel by remember { mutableStateOf(false) }
    var freeOnly by remember { mutableStateOf(false) }
    var modelSearch by remember { mutableStateOf("") }
    var fetching by remember { mutableStateOf(false) }
    var testingModel by remember { mutableStateOf(false) }
    var modelTestMsg by remember { mutableStateOf("") }
    var modelTestOk by remember { mutableStateOf<Boolean?>(null) }
    var statusMsg by remember { mutableStateOf("") }
    var statusErr by remember { mutableStateOf(false) }
    val savedKey = providerKeys[name.trim().lowercase()].orEmpty()
        .ifEmpty { if (name.equals(cfg.name, ignoreCase = true)) cfg.apiKey else "" }
    val maskedSavedKey = ExecutorProviderSettings.maskApiKey(savedKey)
    val effectiveApiKey = apiKey.trim().ifEmpty { savedKey }
    val isLocalServer = ExecutorProviderSettings.isSelfHostedUrl(baseUrl)

    val fieldColors = OutlinedTextFieldDefaults.colors(
        focusedBorderColor = c.accent,
        unfocusedBorderColor = c.hair,
        focusedLabelColor = c.accent,
        unfocusedLabelColor = c.ink2,
        focusedTextColor = c.ink,
        unfocusedTextColor = c.ink,
        cursorColor = c.accent,
    )

    val accentTint = if (c.isDark) androidx.compose.ui.graphics.Color(0xFF8AB4F8) else androidx.compose.ui.graphics.Color(0xFF2563EB)
    val okColor = if (c.isDark) androidx.compose.ui.graphics.Color(0xFF34D399) else androidx.compose.ui.graphics.Color(0xFF059669)
    val cardBg = if (c.isDark) androidx.compose.ui.graphics.Color(0xFF1C1C1E) else androidx.compose.ui.graphics.Color.White
    val pillBg = if (c.isDark) androidx.compose.ui.graphics.Color(0xFF2A2A2E) else androidx.compose.ui.graphics.Color(0xFFF3F4F6)
    val subtleBorder = if (c.isDark) androidx.compose.ui.graphics.Color.White.copy(alpha = 0.10f) else androidx.compose.ui.graphics.Color(0x18000000)

    PageScaffold(title = "Provider", onBack = onBack) {
        val heroBg = androidx.compose.ui.graphics.Brush.linearGradient(
            colors = if (c.isDark) {
                listOf(androidx.compose.ui.graphics.Color(0xFF1A2234), androidx.compose.ui.graphics.Color(0xFF17191E))
            } else {
                listOf(androidx.compose.ui.graphics.Color(0xFFF0F5FF), androidx.compose.ui.graphics.Color.White)
            },
        )
        val activeStatusText = when {
            !cfg.allowExecutor -> "Disabled"
            cfg.active -> "Custom"
            else -> "Gemini"
        }
        val activeStatusColor = when {
            !cfg.allowExecutor -> c.warn
            cfg.active -> okColor
            else -> accentTint
        }

        // 1. Modern Hero Status Card
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 6.dp)
                .background(heroBg, RoundedCornerShape(22.dp))
                .border(1.dp, subtleBorder, RoundedCornerShape(22.dp))
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    modifier = Modifier.weight(1f),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .background(accentTint.copy(alpha = if (c.isDark) 0.18f else 0.12f), RoundedCornerShape(12.dp))
                            .border(1.dp, accentTint.copy(alpha = 0.28f), RoundedCornerShape(12.dp))
                            .padding(10.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        androidx.compose.material3.Icon(
                            imageVector = Icons.Rounded.Hub,
                            contentDescription = null,
                            tint = accentTint,
                            modifier = Modifier.height(18.dp),
                        )
                    }
                    Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
                        Text(
                            text = "EXECUTOR ENGINE",
                            fontSize = 10.5.sp,
                            fontWeight = FontWeight.Bold,
                            letterSpacing = 0.8.sp,
                            color = accentTint,
                        )
                        Text(
                            text = if (cfg.active) cfg.name else "Gemini Default",
                            fontSize = 18.sp,
                            fontWeight = FontWeight.Bold,
                            color = c.ink,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                Row(
                    modifier = Modifier
                        .background(activeStatusColor.copy(alpha = 0.12f), androidx.compose.foundation.shape.CircleShape)
                        .border(1.dp, activeStatusColor.copy(alpha = 0.28f), androidx.compose.foundation.shape.CircleShape)
                        .padding(horizontal = 10.dp, vertical = 5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .height(6.dp)
                            .padding(horizontal = 3.dp)
                            .background(activeStatusColor, androidx.compose.foundation.shape.CircleShape),
                    )
                    Text(
                        text = activeStatusText,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = activeStatusColor,
                    )
                }
            }
            Text(
                text = "Live & Decision2 stay fixed on Gemini. Changes here apply only to the Executor model.",
                fontSize = 12.sp,
                color = c.ink2,
                lineHeight = 16.sp,
            )
            // Compact key/model chips
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .background(pillBg, RoundedCornerShape(10.dp))
                        .padding(horizontal = 10.dp, vertical = 7.dp),
                ) {
                    Text(
                        text = if (cfg.active) cfg.model else "Built-in Gemini",
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.Medium,
                        color = c.ink,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Box(
                    modifier = Modifier
                        .background(pillBg, RoundedCornerShape(10.dp))
                        .padding(horizontal = 10.dp, vertical = 7.dp),
                ) {
                    Text(
                        text = if (savedKey.isNotEmpty()) "Key saved" else "No key",
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.Medium,
                        color = if (savedKey.isNotEmpty()) okColor else c.ink3,
                    )
                }
            }
        }

        // 2. Modern Custom Provider Configuration Card
        GroupLabel("Custom provider")
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(cardBg, RoundedCornerShape(22.dp))
                .border(1.dp, subtleBorder, RoundedCornerShape(22.dp))
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    "Choose provider",
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = c.ink,
                )
                Text(
                    "${ExecutorProviderSettings.presets.size} presets",
                    fontSize = 10.5.sp,
                    fontWeight = FontWeight.Medium,
                    color = c.ink3,
                    modifier = Modifier
                        .background(pillBg, RoundedCornerShape(8.dp))
                        .padding(horizontal = 8.dp, vertical = 3.dp),
                )
            }
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                ExecutorProviderSettings.presets.forEach { preset ->
                    val isSel = name.equals(preset.name, ignoreCase = true)
                    val hasSavedKey = providerKeys[preset.name.lowercase()].orEmpty().isNotBlank()
                    Row(
                        modifier = Modifier
                            .background(
                                if (isSel) accentTint else pillBg,
                                RoundedCornerShape(11.dp),
                            )
                            .border(
                                1.dp,
                                if (isSel) accentTint else subtleBorder,
                                RoundedCornerShape(11.dp),
                            )
                            .clickable {
                                name = preset.name
                                if (preset.baseUrl.isNotEmpty()) baseUrl = preset.baseUrl
                                val rememberedModel = providerModels[preset.name.lowercase()].orEmpty()
                                    .ifEmpty { if (preset.name.equals(cfg.name, ignoreCase = true)) cfg.model else "" }
                                model = rememberedModel.ifEmpty { preset.defaultModel }
                                apiKey = ""
                                fetchedModels = emptyList()
                                modelTestMsg = ""
                                modelTestOk = null
                                statusMsg = ""
                            }
                            .padding(horizontal = 12.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        if (hasSavedKey) {
                            Box(
                                modifier = Modifier
                                    .width(6.dp)
                                    .height(6.dp)
                                    .background(
                                        if (isSel) androidx.compose.ui.graphics.Color.White else okColor,
                                        RoundedCornerShape(3.dp),
                                    ),
                            )
                        }
                        Text(
                            text = preset.name,
                            fontSize = 12.sp,
                            fontWeight = if (isSel) FontWeight.SemiBold else FontWeight.Medium,
                            color = if (isSel) androidx.compose.ui.graphics.Color.White else c.ink,
                        )
                    }
                }
            }

            // Connection section
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(pillBg.copy(alpha = 0.42f), RoundedCornerShape(16.dp))
                    .border(1.dp, subtleBorder, RoundedCornerShape(16.dp))
                    .padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(
                    "Connection",
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = c.ink3,
                )
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it.take(32) },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("Provider name") },
                    singleLine = true,
                    shape = RoundedCornerShape(12.dp),
                    colors = fieldColors,
                )
                OutlinedTextField(
                    value = baseUrl,
                    onValueChange = { baseUrl = it.trim() },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("Base URL (OpenAI compatible)") },
                    singleLine = true,
                    shape = RoundedCornerShape(12.dp),
                    colors = fieldColors,
                )
                OutlinedTextField(
                    value = apiKey,
                    onValueChange = { apiKey = it.trim() },
                    modifier = Modifier.fillMaxWidth(),
                    label = {
                        Text(
                            when {
                                isLocalServer && apiKey.isEmpty() && savedKey.isEmpty() -> "API Key (optional for local)"
                                savedKey.isNotEmpty() && apiKey.isEmpty() -> "API Key ($maskedSavedKey)"
                                else -> "API Key"
                            },
                        )
                    },
                    placeholder = if (savedKey.isNotEmpty()) {
                        { Text("Saved: $maskedSavedKey (leave blank to keep)", fontSize = 11.5.sp) }
                    } else null,
                    trailingIcon = if (savedKey.isNotEmpty() && apiKey.isEmpty()) {
                        {
                            Text(
                                text = "Saved",
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold,
                                color = okColor,
                                modifier = Modifier
                                    .padding(end = 8.dp)
                                    .background(okColor.copy(alpha = 0.14f), RoundedCornerShape(6.dp))
                                    .padding(horizontal = 6.dp, vertical = 3.dp),
                            )
                        }
                    } else null,
                    visualTransformation = PasswordVisualTransformation(),
                    singleLine = true,
                    shape = RoundedCornerShape(12.dp),
                    colors = fieldColors,
                )
            }

            // Model selection section
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(pillBg.copy(alpha = 0.42f), RoundedCornerShape(16.dp))
                    .border(1.dp, subtleBorder, RoundedCornerShape(16.dp))
                    .padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        "Executor model",
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = c.ink3,
                    )
                    if (modelTestOk != null) {
                        val tone = if (modelTestOk == true) okColor else c.bad
                        Text(
                            text = if (modelTestOk == true) "Verified" else "Test failed",
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold,
                            color = tone,
                            modifier = Modifier
                                .background(tone.copy(alpha = 0.14f), RoundedCornerShape(6.dp))
                                .padding(horizontal = 6.dp, vertical = 2.dp),
                        )
                    }
                }
                OutlinedTextField(
                    value = model,
                    onValueChange = {
                        model = it.trim()
                        modelTestMsg = ""
                        modelTestOk = null
                    },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("Model ID") },
                    singleLine = true,
                    shape = RoundedCornerShape(12.dp),
                    colors = fieldColors,
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OutlinedButton(
                        onClick = {
                            if (!fetching) {
                                fetching = true
                                statusMsg = "Fetching models..."
                                statusErr = false
                                scope.launch {
                                    val res = ExecutorProviderSettings.fetchModels(baseUrl, effectiveApiKey)
                                    fetching = false
                                    res.onSuccess { list ->
                                        fetchedModels = list
                                        val existingValid = model.isNotBlank() && list.any { it.id.equals(model, ignoreCase = true) }
                                        if (!existingValid) {
                                            statusMsg = "Testing top models..."
                                            val probe = ExecutorProviderSettings.pickWorkingBestModel(baseUrl, effectiveApiKey, list)
                                            probe.onSuccess { (best, ms) ->
                                                model = best.id
                                                val sec = String.format(java.util.Locale.US, "%.1fs", ms / 1000.0)
                                                statusMsg = "Auto picked ${best.id.substringAfterLast('/')} · $sec"
                                                statusErr = false
                                            }.onFailure {
                                                ExecutorProviderSettings.pickBestModel(list)?.let { best -> model = best.id }
                                                statusMsg = "Loaded ${list.size} models (auto-test failed)"
                                                statusErr = false
                                            }
                                        } else {
                                            statusMsg = "Loaded ${list.size} models"
                                            statusErr = false
                                        }
                                        showModelPanel = true
                                    }.onFailure { err ->
                                        statusMsg = err.message ?: "Failed to fetch models"
                                        statusErr = true
                                    }
                                }
                            }
                        },
                        enabled = !fetching && baseUrl.isNotBlank() && (effectiveApiKey.isNotBlank() || isLocalServer),
                        modifier = Modifier.weight(1f).height(42.dp),
                        shape = RoundedCornerShape(11.dp),
                        border = BorderStroke(1.dp, accentTint.copy(alpha = 0.4f)),
                    ) {
                        Text(
                            if (fetching) "Loading..." else "Fetch models",
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = accentTint,
                        )
                    }
                    if (fetchedModels.isNotEmpty()) {
                        OutlinedButton(
                            onClick = { showModelPanel = true },
                            modifier = Modifier.weight(1f).height(42.dp),
                            shape = RoundedCornerShape(11.dp),
                            border = BorderStroke(1.dp, subtleBorder),
                        ) {
                            Text(
                                "Browse (${fetchedModels.size})",
                                fontSize = 12.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = c.ink,
                            )
                        }
                    }
                }
                if (statusMsg.isNotEmpty()) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background((if (statusErr) c.bad else okColor).copy(alpha = 0.12f), RoundedCornerShape(9.dp))
                            .padding(horizontal = 10.dp, vertical = 6.dp),
                    ) {
                        Text(
                            statusMsg,
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.Medium,
                            color = if (statusErr) c.bad else okColor,
                        )
                    }
                }
                if (testingModel || modelTestMsg.isNotEmpty()) {
                    Text(
                        text = if (testingModel) "Testing '$model'..." else modelTestMsg,
                        fontSize = 11.5.sp,
                        fontWeight = if (modelTestOk == true) FontWeight.Medium else FontWeight.Normal,
                        color = when {
                            testingModel -> c.ink3
                            modelTestOk == true -> okColor
                            else -> c.bad
                        },
                    )
                }
            }

            val canSave = baseUrl.isNotBlank() && model.isNotBlank() && (effectiveApiKey.isNotBlank() || isLocalServer)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Button(
                    onClick = {
                        ExecutorProviderSettings.save(ctx, name, baseUrl, effectiveApiKey, model)
                        apiKey = ""
                        statusMsg = "Saved $name · $model"
                        statusErr = false
                    },
                    enabled = canSave,
                    modifier = Modifier.weight(1f).height(46.dp),
                    shape = RoundedCornerShape(13.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = androidx.compose.ui.graphics.Color.White,
                        contentColor = androidx.compose.ui.graphics.Color(0xFF111114),
                        disabledContainerColor = pillBg,
                        disabledContentColor = c.ink3,
                    ),
                ) {
                    Text("Save provider", fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                }
                if (cfg.active) {
                    OutlinedButton(
                        onClick = {
                            ExecutorProviderSettings.resetToDefault(ctx, currentProvider = name, currentModel = model)
                            apiKey = ""
                            statusMsg = "Switched back to Gemini default"
                            statusErr = false
                        },
                        modifier = Modifier.height(46.dp),
                        shape = RoundedCornerShape(13.dp),
                        colors = ButtonDefaults.outlinedButtonColors(
                            containerColor = okColor.copy(alpha = 0.12f),
                            contentColor = okColor,
                        ),
                        border = BorderStroke(1.dp, okColor.copy(alpha = 0.55f)),
                    ) {
                        Text("Use Gemini", color = okColor, fontWeight = FontWeight.SemiBold, fontSize = 12.5.sp)
                    }
                }
            }
        }

        // 3. Last Run History Card
        GroupLabel("Last executor status")
        GroupCard {
            val run = lastRun
            if (run == null) {
                ListRow(
                    icon = KoraIcons.Menu,
                    title = "No executor runs yet",
                    subtitle = "Last ${ExecutorProviderSettings.MAX_RUN_HISTORY} runs with full trace appear here",
                    first = true,
                    onClick = null,
                ) {
                    RowValue("Idle", ValueTone.Plain)
                }
            } else {
                val modelLabel = if (run.providersUsed.size > 1) {
                    "${run.providersUsed.size} models used"
                } else run.providerUsed
                ListRow(
                    icon = KoraIcons.Menu,
                    title = "$modelLabel · ${run.steps} step${if (run.steps == 1) "" else "s"}",
                    subtitle = "${run.goal}\nTap to view last ${runHistory.size} run${if (runHistory.size == 1) "" else "s"}",
                    first = true,
                    onClick = { showRunDetails = true },
                ) {
                    Row(
                        modifier = Modifier
                            .background((if (run.ok) okColor else c.warn).copy(alpha = 0.12f), RoundedCornerShape(8.dp))
                            .border(1.dp, (if (run.ok) okColor else c.warn).copy(alpha = 0.28f), RoundedCornerShape(8.dp))
                            .padding(horizontal = 8.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        RowValue(
                            if (run.ok) "OK" else "Failed",
                            if (run.ok) ValueTone.Ok else ValueTone.Warn,
                        )
                        RowChevron()
                    }
                }
            }
        }
        Spacer(Modifier.height(20.dp))
    }

    if (showModelPanel) {
        val query = modelSearch.trim()
        val displayed = fetchedModels.filter { info ->
            (!freeOnly || info.isFree) && (query.isEmpty() || info.id.contains(query, ignoreCase = true))
        }

        Dialog(
            onDismissRequest = { showModelPanel = false },
            properties = DialogProperties(usePlatformDefaultWidth = false),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(androidx.compose.ui.graphics.Color.Black.copy(alpha = 0.55f))
                    .clickable { showModelPanel = false },
                contentAlignment = Alignment.BottomCenter,
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .fillMaxHeight(0.6f)
                        .background(
                            c.surface,
                            RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
                        )
                        .border(
                            1.dp,
                            c.hair,
                            RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
                        )
                        .clickable(enabled = false) {}
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    // Drag handle
                    Box(
                        modifier = Modifier
                            .align(Alignment.CenterHorizontally)
                            .width(40.dp)
                            .height(4.dp)
                            .background(c.hair, RoundedCornerShape(2.dp)),
                    )

                    // Header row
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Select model",
                                fontSize = 18.sp,
                                fontWeight = FontWeight.Bold,
                                color = c.ink,
                            )
                            Text(
                                text = "${displayed.size} ${if (freeOnly) "free " else ""}models · tap to test live",
                                fontSize = 11.5.sp,
                                color = c.ink3,
                            )
                        }
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Box(
                                modifier = Modifier
                                    .background(
                                        if (freeOnly) accentTint else pillBg,
                                        RoundedCornerShape(10.dp),
                                    )
                                    .border(
                                        1.dp,
                                        if (freeOnly) accentTint else subtleBorder,
                                        RoundedCornerShape(10.dp),
                                    )
                                    .clickable { freeOnly = !freeOnly }
                                    .padding(horizontal = 12.dp, vertical = 7.dp),
                            ) {
                                Text(
                                    text = "Free",
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = if (freeOnly) androidx.compose.ui.graphics.Color.White else c.ink,
                                )
                            }
                            Box(
                                modifier = Modifier
                                    .background(pillBg, RoundedCornerShape(10.dp))
                                    .border(1.dp, subtleBorder, RoundedCornerShape(10.dp))
                                    .clickable { showModelPanel = false }
                                    .padding(horizontal = 12.dp, vertical = 7.dp),
                            ) {
                                Text(
                                    text = "Done",
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = accentTint,
                                )
                            }
                        }
                    }

                    // Compact search box
                    OutlinedTextField(
                        value = modelSearch,
                        onValueChange = { modelSearch = it },
                        modifier = Modifier.fillMaxWidth(),
                        placeholder = { Text("Search models (e.g. llama, qwen, gpt)...", fontSize = 12.sp, color = c.ink3) },
                        singleLine = true,
                        shape = RoundedCornerShape(12.dp),
                        colors = fieldColors,
                        trailingIcon = if (modelSearch.isNotEmpty()) {
                            {
                                Text(
                                    text = "✕",
                                    fontSize = 13.sp,
                                    color = c.ink3,
                                    modifier = Modifier
                                        .clickable { modelSearch = "" }
                                        .padding(horizontal = 10.dp, vertical = 6.dp),
                                )
                            }
                        } else null,
                    )

                    if (displayed.isEmpty()) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .weight(1f),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                when {
                                    query.isNotEmpty() -> "No models match \"$query\"."
                                    freeOnly -> "No free models found for this provider."
                                    else -> "No models available."
                                },
                                fontSize = 13.sp,
                                color = c.ink3,
                            )
                        }
                    } else {
                        LazyColumn(
                            modifier = Modifier
                                .fillMaxWidth()
                                .weight(1f),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            items(displayed) { info ->
                                val selected = model == info.id
                                val testActiveHere = selected && (testingModel || modelTestMsg.isNotEmpty())
                                val cardBorder = when {
                                    selected && modelTestOk == true -> okColor
                                    selected && modelTestOk == false -> c.bad
                                    selected -> accentTint
                                    else -> subtleBorder
                                }
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .background(
                                            if (selected) cardBorder.copy(alpha = 0.09f) else pillBg,
                                            RoundedCornerShape(14.dp),
                                        )
                                        .border(
                                            if (selected) 1.5.dp else 1.dp,
                                            cardBorder,
                                            RoundedCornerShape(14.dp),
                                        )
                                        .clickable {
                                            val picked = info.id
                                            model = picked
                                            testingModel = true
                                            modelTestOk = null
                                            modelTestMsg = ""
                                            scope.launch {
                                                val t0 = System.currentTimeMillis()
                                                val res = ExecutorProviderSettings.testModel(baseUrl, effectiveApiKey, picked)
                                                val sec = (System.currentTimeMillis() - t0) / 1000.0
                                                val secText = String.format(java.util.Locale.US, "%.1fs", sec)
                                                testingModel = false
                                                res.onSuccess { reply ->
                                                    modelTestOk = true
                                                    modelTestMsg = "Working -- replied -[ $reply > $secText ]"
                                                }.onFailure { err ->
                                                    modelTestOk = false
                                                    modelTestMsg = "✕ ${err.message ?: "Model test failed"} · $secText"
                                                }
                                            }
                                        }
                                        .padding(horizontal = 13.dp, vertical = 11.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Text(
                                            text = info.id,
                                            fontSize = 12.5.sp,
                                            color = if (selected) accentTint else c.ink,
                                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.weight(1f),
                                        )
                                        if (info.isFree) {
                                            Text(
                                                text = "FREE",
                                                fontSize = 9.5.sp,
                                                fontWeight = FontWeight.Bold,
                                                color = okColor,
                                                modifier = Modifier
                                                    .padding(start = 8.dp)
                                                    .background(okColor.copy(alpha = 0.14f), RoundedCornerShape(6.dp))
                                                    .padding(horizontal = 6.dp, vertical = 2.dp),
                                            )
                                        }
                                    }
                                    val badges = buildList {
                                        if (info.vision) add("Vision")
                                        if (info.reasoning) add("Reasoning")
                                        if (info.toolCall) add("Tools")
                                        info.contextLabel?.let { add("$it ctx") }
                                    }
                                    if (badges.isNotEmpty()) {
                                        Row(
                                            modifier = Modifier.horizontalScroll(rememberScrollState()),
                                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                                        ) {
                                            badges.forEach { badge ->
                                                val badgeColor = when (badge) {
                                                    "Vision" -> accentTint
                                                    "Reasoning" -> c.warn
                                                    "Tools" -> okColor
                                                    else -> c.ink3
                                                }
                                                Text(
                                                    text = badge,
                                                    fontSize = 9.5.sp,
                                                    fontWeight = FontWeight.SemiBold,
                                                    color = badgeColor,
                                                    modifier = Modifier
                                                        .background(badgeColor.copy(alpha = 0.13f), RoundedCornerShape(6.dp))
                                                        .padding(horizontal = 6.dp, vertical = 2.dp),
                                                )
                                            }
                                        }
                                    }
                                    if (testActiveHere) {
                                        val statusTone = when {
                                            testingModel -> c.ink2
                                            modelTestOk == true -> okColor
                                            else -> c.bad
                                        }
                                        Box(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .background(statusTone.copy(alpha = 0.12f), RoundedCornerShape(8.dp))
                                                .padding(horizontal = 9.dp, vertical = 6.dp),
                                        ) {
                                            Text(
                                                text = if (testingModel) "Testing model live..." else modelTestMsg,
                                                fontSize = 11.sp,
                                                fontWeight = FontWeight.Medium,
                                                color = statusTone,
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                    Spacer(Modifier.height(6.dp))
                }
            }
        }
    }

    if (showRunDetails) {
        val timeFmt = remember { java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.getDefault()) }
        AlertDialog(
            onDismissRequest = { showRunDetails = false },
            containerColor = c.surface,
            titleContentColor = c.ink,
            textContentColor = c.ink2,
            shape = RoundedCornerShape(18.dp),
            title = {
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text("Executor history", fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = c.ink)
                    Text(
                        "Showing last ${runHistory.size} of ${ExecutorProviderSettings.MAX_RUN_HISTORY} runs (older auto-removed)",
                        fontSize = 11.sp,
                        color = c.ink3,
                    )
                }
            },
            text = {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 440.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    items(runHistory) { run ->
                        val statusColor = if (run.ok) c.ok else c.warn
                        val durText = if (run.durationMs > 0L) {
                            "${"%.1f".format(run.durationMs / 1000.0)}s"
                        } else ""
                        val timeText = if (run.atMs > 0L) timeFmt.format(java.util.Date(run.atMs)) else ""
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(c.fill, RoundedCornerShape(12.dp))
                                .border(1.dp, statusColor.copy(alpha = 0.35f), RoundedCornerShape(12.dp))
                                .padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = if (run.ok) "OK" else "FAILED",
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = statusColor,
                                    modifier = Modifier
                                        .background(statusColor.copy(alpha = 0.14f), RoundedCornerShape(6.dp))
                                        .padding(horizontal = 7.dp, vertical = 2.dp),
                                )
                                Text(
                                    text = listOf(timeText, durText, "${run.steps} step${if (run.steps == 1) "" else "s"}")
                                        .filter { it.isNotEmpty() }
                                        .joinToString(" · "),
                                    fontSize = 10.sp,
                                    color = c.ink3,
                                )
                            }
                            Text(
                                text = run.goal.ifBlank { "Unnamed goal" },
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = c.ink,
                            )
                            val providers = run.providersUsed.ifEmpty { listOf(run.providerUsed) }
                            Row(
                                modifier = Modifier.horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(5.dp),
                            ) {
                                providers.forEach { p ->
                                    Text(
                                        text = p,
                                        fontSize = 9.sp,
                                        fontWeight = FontWeight.Medium,
                                        color = c.accent,
                                        modifier = Modifier
                                            .background(c.accent.copy(alpha = 0.12f), RoundedCornerShape(6.dp))
                                            .padding(horizontal = 6.dp, vertical = 2.dp),
                                    )
                                }
                            }
                            if (run.reason.isNotBlank()) {
                                Text(
                                    text = run.reason,
                                    fontSize = 11.sp,
                                    color = if (run.ok) c.ink2 else c.warn,
                                )
                            }
                            if (run.trace.isNotEmpty()) {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .background(c.surface, RoundedCornerShape(8.dp))
                                        .border(1.dp, c.hair, RoundedCornerShape(8.dp))
                                        .padding(horizontal = 8.dp, vertical = 6.dp),
                                    verticalArrangement = Arrangement.spacedBy(2.dp),
                                ) {
                                    run.trace.forEach { line ->
                                        Text(
                                            text = line,
                                            fontSize = 10.sp,
                                            color = c.ink2,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showRunDetails = false }) {
                    Text("Close", color = c.accent, fontWeight = FontWeight.SemiBold)
                }
            },
        )
    }
}
