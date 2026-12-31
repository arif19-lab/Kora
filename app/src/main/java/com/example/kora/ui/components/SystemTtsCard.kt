package com.example.kora.ui.components

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.kora.notifications.SystemTtsDiscovery
import com.example.kora.notifications.SystemTtsEngineInfo
import com.example.kora.notifications.SystemTtsSpeaker
import com.example.kora.notifications.SystemTtsVoiceInfo
import com.example.kora.ui.theme.KoraIcons
import com.example.kora.ui.theme.KoraUi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun SystemTtsCard(
    modifier: Modifier = Modifier,
) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val c = KoraUi.colors

    val prefs = remember { ctx.getSharedPreferences("kora_tts_prefs", Context.MODE_PRIVATE) }
    var selectedEnginePkg by remember { mutableStateOf(prefs.getString("selected_engine_pkg", "").orEmpty()) }
    var selectedVoiceName by remember { mutableStateOf(prefs.getString("selected_voice_name", "").orEmpty()) }
    var speechSpeed by remember { mutableStateOf(prefs.getString("speech_speed", "1.0") ?: "1.0") }

    var engines by remember { mutableStateOf<List<SystemTtsEngineInfo>>(emptyList()) }
    var voices by remember { mutableStateOf<List<SystemTtsVoiceInfo>>(emptyList()) }
    var selectedVoice by remember { mutableStateOf<SystemTtsVoiceInfo?>(null) }

    var isListening by remember { mutableStateOf(false) }
    var showEngineSheet by remember { mutableStateOf(false) }
    var showVoiceSheet by remember { mutableStateOf(false) }
    var showSpeedDialog by remember { mutableStateOf(false) }
    var voiceQuery by remember { mutableStateOf("") }

    LaunchedEffect(Unit) {
        val discoveredEngines = withContext(Dispatchers.IO) { SystemTtsDiscovery.engines(ctx) }
        engines = discoveredEngines

        val activePkg = selectedEnginePkg.ifEmpty { discoveredEngines.firstOrNull { it.isDefault }?.packageName.orEmpty() }
        val discoveredVoices = withContext(Dispatchers.IO) {
            SystemTtsDiscovery.voices(ctx, activePkg, null)
        }
        voices = discoveredVoices
        val targetVoiceName = selectedVoiceName.ifEmpty { "en-gb-x-gbc-local" }
        selectedVoice = discoveredVoices.firstOrNull { it.name.equals(targetVoiceName, ignoreCase = true) }
            ?: discoveredVoices.firstOrNull { it.name.contains("en-gb", ignoreCase = true) }
            ?: discoveredVoices.firstOrNull()
    }

    LaunchedEffect(selectedEnginePkg) {
        val discoveredVoices = withContext(Dispatchers.IO) {
            SystemTtsDiscovery.voices(ctx, selectedEnginePkg, null)
        }
        voices = discoveredVoices
        val targetVoiceName = selectedVoiceName.ifEmpty { "en-gb-x-gbc-local" }
        selectedVoice = discoveredVoices.firstOrNull { it.name.equals(targetVoiceName, ignoreCase = true) }
            ?: discoveredVoices.firstOrNull { it.name.contains("en-gb", ignoreCase = true) }
            ?: discoveredVoices.firstOrNull()
    }

    GroupCard {
        // --- HEADER ROW (System text-to-speech with Radio & Listen button - Matching Screenshot 1) ---
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.weight(1f),
            ) {
                // Custom 20.dp White Radio Dot matching ListRow icon alignment below
                Box(
                    modifier = Modifier
                        .size(20.dp)
                        .clip(CircleShape)
                        .border(2.dp, Color.White, CircleShape)
                        .padding(4.dp)
                        .clip(CircleShape)
                        .background(Color.White),
                )
                Spacer(Modifier.width(16.dp))
                Column {
                    Text(
                        text = "System text-to-speech",
                        color = c.ink,
                        fontSize = 15.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                    )
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = "Offline · Free",
                        color = c.ink3,
                        fontSize = 12.5.sp,
                    )
                }
            }

            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(20.dp))
                    .background(c.surface)
                    .border(0.5.dp, c.hair, RoundedCornerShape(20.dp))
                    .clickable {
                        if (!isListening) {
                            isListening = true
                            scope.launch {
                                val sampleText = "Hi, I'm Kora. This is a voice test."
                                com.example.kora.notifications.SystemTtsSpeaker.speak(
                                    context = ctx,
                                    text = sampleText,
                                    enginePackage = selectedEnginePkg,
                                    voiceName = selectedVoiceName,
                                    speedRate = speechSpeed.toFloatOrNull() ?: 1.0f,
                                )
                                delay(2200L)
                                isListening = false
                            }
                        }
                    }
                    .padding(horizontal = 16.dp, vertical = 7.dp),
            ) {
                if (isListening) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(16.dp),
                        strokeWidth = 2.dp,
                        color = c.accent,
                    )
                } else {
                    Text(
                        text = "Listen",
                        color = c.ink,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium,
                    )
                }
            }
        }

        // --- SUB-ROW 1: TTS Engine (Matching Screenshot 1 & 2) ---
        val currentEngineObj = engines.firstOrNull { it.packageName == selectedEnginePkg }
        val engineDisplayValue = when {
            selectedEnginePkg.isEmpty() -> "System default"
            currentEngineObj != null -> currentEngineObj.label
            else -> "System default"
        }
        ListRow(
            icon = KoraIcons.Gear,
            title = "TTS engine",
            onClick = { showEngineSheet = true },
        ) {
            RowValue(
                text = engineDisplayValue,
                tone = ValueTone.Plain,
            )
            RowChevron()
        }

        // --- SUB-ROW 2: Voice (Matching Screenshot 1 & 3) ---
        ListRow(
            icon = KoraIcons.Mic,
            title = "Voice",
            onClick = { showVoiceSheet = true },
        ) {
            RowValue(
                text = selectedVoice?.displayName ?: "Default",
                tone = ValueTone.Plain,
            )
            RowChevron()
        }

        // --- SUB-ROW 3: Speed (Matching Screenshot 1 & 4) ---
        ListRow(
            icon = KoraIcons.Sound,
            title = "Speed",
            onClick = { showSpeedDialog = true },
        ) {
            RowValue(
                text = speechSpeed,
                tone = ValueTone.Plain,
            )
            RowChevron()
        }
    }

    // --- TTS ENGINE BOTTOM SHEET PANEL (MATCHING USER SCREENSHOT 2) ---
    if (showEngineSheet) {
        Dialog(
            onDismissRequest = { showEngineSheet = false },
            properties = DialogProperties(usePlatformDefaultWidth = false),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .clickable { showEngineSheet = false },
                contentAlignment = Alignment.BottomCenter,
            ) {
                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable(enabled = false) {},
                    color = if (c.isDark) Color(0xFF1C1C1E) else Color(0xFFF2F2F7),
                    shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 20.dp, vertical = 14.dp),
                    ) {
                        // Drag Handle
                        Box(
                            modifier = Modifier
                                .align(Alignment.CenterHorizontally)
                                .width(38.dp)
                                .height(5.dp)
                                .clip(CircleShape)
                                .background(Color(0xFF636366)),
                        )
                        Spacer(Modifier.height(18.dp))

                        // Small Grey Header Title: TTS engine
                        Text(
                            text = "TTS engine",
                            color = c.ink3,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Medium,
                        )
                        Spacer(Modifier.height(18.dp))

                        // Option 1: System default
                        val isSysDefSelected = selectedEnginePkg.isEmpty()
                        Text(
                            text = "System default",
                            color = c.ink,
                            fontSize = 14.5.sp,
                            fontWeight = if (isSysDefSelected) FontWeight.SemiBold else FontWeight.Normal,
                            maxLines = 1,
                            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    selectedEnginePkg = ""
                                    prefs.edit().putString("selected_engine_pkg", "").apply()
                                    com.example.kora.notifications.SystemTtsSpeaker.speak(
                                        context = ctx,
                                        text = "",
                                        enginePackage = "",
                                        voiceName = selectedVoiceName,
                                        speedRate = speechSpeed.toFloatOrNull() ?: 1.0f,
                                    )
                                    showEngineSheet = false
                                }
                                .padding(vertical = 12.dp),
                        )

                        Spacer(Modifier.height(8.dp))

                        // Option 2 & others: Speech Recognition and Synthesis from Google
                        engines.forEach { eng ->
                            val isSelected = selectedEnginePkg == eng.packageName
                            Text(
                                text = eng.label,
                                color = c.ink,
                                fontSize = 14.5.sp,
                                fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                                maxLines = 1,
                                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        selectedEnginePkg = eng.packageName
                                        prefs.edit().putString("selected_engine_pkg", eng.packageName).apply()
                                        com.example.kora.notifications.SystemTtsSpeaker.speak(
                                            context = ctx,
                                            text = "",
                                            enginePackage = eng.packageName,
                                            voiceName = selectedVoiceName,
                                            speedRate = speechSpeed.toFloatOrNull() ?: 1.0f,
                                        )
                                        showEngineSheet = false
                                    }
                                    .padding(vertical = 12.dp),
                            )
                        }

                        Spacer(Modifier.height(16.dp))
                    }
                }
            }
        }
    }

    // --- VOICE PICKER FULL SCREEN DIALOG (MATCHING USER SCREENSHOT 3) ---
    if (showVoiceSheet) {
        Dialog(
            onDismissRequest = { showVoiceSheet = false },
            properties = DialogProperties(usePlatformDefaultWidth = false),
        ) {
            val filteredVoices = remember(voices, voiceQuery) {
                if (voiceQuery.isBlank()) voices
                else voices.filter { it.displayName.contains(voiceQuery, ignoreCase = true) || it.name.contains(voiceQuery, ignoreCase = true) }
            }

            Surface(
                modifier = Modifier.fillMaxSize(),
                color = c.bg,
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                ) {
                    // Top Bar: Back Icon + "Voice" Title
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(
                            modifier = Modifier
                                .size(36.dp)
                                .clickable { showVoiceSheet = false },
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = KoraIcons.Back,
                                contentDescription = "Back",
                                tint = c.ink,
                                modifier = Modifier.size(20.dp),
                            )
                        }
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = "Voice",
                            color = c.ink,
                            fontSize = 20.sp,
                            fontWeight = FontWeight.Bold,
                        )
                    }

                    Spacer(Modifier.height(8.dp))

                    // Search Pill: Clean Text Only (No Icon)
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(if (c.isDark) Color(0xFF1C1C1E) else Color(0xFFF2F2F7))
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                    ) {
                        if (voiceQuery.isEmpty()) {
                            Text("Search", color = c.ink3, fontSize = 14.sp)
                        }
                        BasicTextField(
                            value = voiceQuery,
                            onValueChange = { voiceQuery = it },
                            singleLine = true,
                            textStyle = TextStyle(color = c.ink, fontSize = 14.sp),
                            cursorBrush = SolidColor(c.accent),
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }

                    Spacer(Modifier.height(16.dp))

                    Text(
                        text = "Default",
                        color = c.ink2,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier.padding(start = 4.dp, bottom = 8.dp),
                    )

                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f),
                    ) {
                        item {
                            val isDefaultSelected = selectedVoiceName.isBlank()
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        selectedVoiceName = ""
                                        prefs.edit().putString("selected_voice_name", "").apply()
                                        selectedVoice = voices.firstOrNull { it.name.contains("en-gb", ignoreCase = true) } ?: voices.firstOrNull()
                                        com.example.kora.notifications.SystemTtsSpeaker.speak(
                                            context = ctx,
                                            text = "",
                                            enginePackage = selectedEnginePkg,
                                            voiceName = "",
                                            speedRate = speechSpeed.toFloatOrNull() ?: 1.0f,
                                        )
                                        showVoiceSheet = false
                                    }
                                    .padding(vertical = 14.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = "System default",
                                    color = c.ink,
                                    fontSize = 15.sp,
                                    fontWeight = FontWeight.Medium,
                                )
                                if (isDefaultSelected) {
                                    Text("✓", color = c.accent, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                                }
                            }
                            HorizontalDivider(color = c.hair, thickness = 0.5.dp)
                        }

                        items(filteredVoices) { v ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        selectedVoiceName = v.name
                                        prefs.edit().putString("selected_voice_name", v.name).apply()
                                        selectedVoice = v
                                        com.example.kora.notifications.SystemTtsSpeaker.speak(
                                            context = ctx,
                                            text = "",
                                            enginePackage = selectedEnginePkg,
                                            voiceName = v.name,
                                            speedRate = speechSpeed.toFloatOrNull() ?: 1.0f,
                                        )
                                        showVoiceSheet = false
                                    }
                                    .padding(vertical = 14.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Row(
                                    modifier = Modifier
                                        .weight(1f)
                                        .padding(end = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text(
                                        text = v.displayName,
                                        color = c.ink,
                                        fontSize = 15.sp,
                                        fontWeight = FontWeight.Normal,
                                    )
                                    if (selectedVoiceName == v.name || (selectedVoiceName.isBlank() && selectedVoice?.name == v.name)) {
                                        Spacer(Modifier.width(8.dp))
                                        Text("✓", color = c.accent, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                                    }
                                }
                                Icon(
                                    imageVector = KoraIcons.Sound,
                                    contentDescription = "Audition voice",
                                    tint = c.accent,
                                    modifier = Modifier
                                        .size(20.dp)
                                        .clickable {
                                            selectedVoiceName = v.name
                                            prefs.edit().putString("selected_voice_name", v.name).apply()
                                            com.example.kora.notifications.SystemTtsSpeaker.speak(
                                                context = ctx,
                                                text = "Hi, I'm Kora.",
                                                enginePackage = selectedEnginePkg,
                                                voiceName = v.name,
                                                speedRate = speechSpeed.toFloatOrNull() ?: 1.0f,
                                            )
                                        },
                                )
                            }
                            HorizontalDivider(color = c.hair, thickness = 0.5.dp)
                        }
                    }
                }
            }
        }
    }

    // --- SPEED DIALOG (GLASSY BUTTONS 13DP & STEPPER PRESETS) ---
    if (showSpeedDialog) {
        var currentSpeedVal by remember { mutableFloatStateOf(speechSpeed.toFloatOrNull() ?: 1.0f) }
        val presets = listOf(0.5f, 0.8f, 1.0f, 1.2f, 1.5f, 2.0f)

        AlertDialog(
            onDismissRequest = { showSpeedDialog = false },
            title = {
                Text("Speed", color = c.ink, fontSize = 19.sp, fontWeight = FontWeight.Bold)
            },
            text = {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    // Big Speed Display
                    Text(
                        text = "%.1fx".format(currentSpeedVal),
                        color = c.accent,
                        fontSize = 28.sp,
                        fontWeight = FontWeight.Bold,
                    )

                    Spacer(Modifier.height(14.dp))

                    // Glassy Stepper Box (- and +)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(13.dp))
                            .background(c.bg)
                            .border(0.5.dp, c.hair, RoundedCornerShape(13.dp))
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        // Minus Button
                        Box(
                            modifier = Modifier
                                .size(36.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .background(if (c.isDark) Color(0xFF2C2C2E) else Color(0xFFE5E5EA))
                                .clickable {
                                    currentSpeedVal = (currentSpeedVal - 0.1f).coerceIn(0.5f, 3.0f)
                                },
                            contentAlignment = Alignment.Center,
                        ) {
                            Text("-", color = c.ink, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                        }

                        Text(
                            text = "%.1f".format(currentSpeedVal),
                            color = c.ink,
                            fontSize = 17.sp,
                            fontWeight = FontWeight.SemiBold,
                        )

                        // Plus Button
                        Box(
                            modifier = Modifier
                                .size(36.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .background(if (c.isDark) Color(0xFF2C2C2E) else Color(0xFFE5E5EA))
                                .clickable {
                                    currentSpeedVal = (currentSpeedVal + 0.1f).coerceIn(0.5f, 3.0f)
                                },
                            contentAlignment = Alignment.Center,
                        ) {
                            Text("+", color = c.ink, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                        }
                    }

                    Spacer(Modifier.height(14.dp))

                    // Preset Chips
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        presets.forEach { p ->
                            val selected = kotlin.math.abs(currentSpeedVal - p) < 0.05f
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .height(32.dp)
                                    .clip(RoundedCornerShape(9.dp))
                                    .background(if (selected) c.accent else (if (c.isDark) Color(0xFF2C2C2E) else Color(0xFFE5E5EA)))
                                    .clickable { currentSpeedVal = p },
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    text = "%.1fx".format(p),
                                    color = if (selected) Color.White else c.ink2,
                                    fontSize = 12.sp,
                                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                                )
                            }
                        }
                    }
                }
            },
            dismissButton = {
                Box(
                    modifier = Modifier
                        .fillMaxWidth(0.48f)
                        .height(42.dp)
                        .clip(RoundedCornerShape(13.dp))
                        .background(if (c.isDark) Color(0xFF2C2C2E) else Color(0xFFE5E5EA))
                        .border(0.5.dp, c.hair, RoundedCornerShape(13.dp))
                        .clickable { showSpeedDialog = false },
                    contentAlignment = Alignment.Center,
                ) {
                    Text("Cancel", color = c.ink, fontSize = 14.5.sp, fontWeight = FontWeight.Medium)
                }
            },
            confirmButton = {
                Box(
                    modifier = Modifier
                        .fillMaxWidth(0.48f)
                        .height(42.dp)
                        .clip(RoundedCornerShape(13.dp))
                        .background(c.accent)
                        .clickable {
                            speechSpeed = "%.1f".format(currentSpeedVal)
                            prefs.edit().putString("speech_speed", speechSpeed).apply()
                            com.example.kora.notifications.SystemTtsSpeaker.speak(
                                context = ctx,
                                text = "",
                                enginePackage = selectedEnginePkg,
                                voiceName = selectedVoiceName,
                                speedRate = currentSpeedVal,
                            )
                            showSpeedDialog = false
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    Text("Done", color = Color.White, fontSize = 14.5.sp, fontWeight = FontWeight.Bold)
                }
            },
            containerColor = c.surface,
            shape = RoundedCornerShape(22.dp),
        )
    }
}
