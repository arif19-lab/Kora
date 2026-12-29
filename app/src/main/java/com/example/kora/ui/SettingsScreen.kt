package com.example.kora.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import android.os.Build
import androidx.compose.ui.platform.LocalContext
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import kotlinx.coroutines.launch
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.kora.core.KoraConfig
import com.example.kora.core.KoraPermissionStatus
import com.example.kora.core.RecoveryState
import com.example.kora.core.ShellTransport
import com.example.kora.core.ShizukuStatus
import com.example.kora.core.WirelessAdbState
import com.example.kora.core.WirelessDebugStatus
import com.example.kora.ui.components.GroupCard
import com.example.kora.ui.components.GroupLabel
import com.example.kora.ui.components.ListRow
import com.example.kora.ui.components.PageScaffold
import com.example.kora.ui.components.RowChevron
import com.example.kora.ui.components.RowValue
import com.example.kora.ui.components.SegmentedControl
import com.example.kora.ui.components.ValueTone
import com.example.kora.ui.theme.KoraIcons
import com.example.kora.ui.theme.KoraUi

@Composable
fun SettingsScreen(
    config: KoraConfig,
    perms: KoraPermissionStatus,
    onOpenGeminiModel: () -> Unit,
    onOpenProvider: () -> Unit = {},
    onOpenMcp: () -> Unit = {},
    onOpenPersonalMemory: () -> Unit = {},
    onOpenPhoneControl: () -> Unit,
    onOpenAppAccess: () -> Unit,
    onOpenNotifications: () -> Unit,
    onOpenRecovery: () -> Unit,
    onClearChat: () -> Unit,
    onBack: () -> Unit,
) {
    PageScaffold("Settings", onBack) {
        GroupLabel("Assistant")
        GroupCard {
            val ctx = LocalContext.current
            val scope = androidx.compose.runtime.rememberCoroutineScope()
            var assistantHeld by remember { mutableStateOf(com.example.kora.assistant.AssistantRole.held(ctx)) }
            var boosting by remember { mutableStateOf(false) }
            var wakeOn by remember { mutableStateOf(com.example.kora.wakeword.WakeWordService.isEnabled(ctx)) }
            var splashOn by remember { mutableStateOf(com.example.kora.ui.KoraSplashPrefs.isEnabled(ctx)) }
            val isDark = KoraUi.colors.isDark
            val bgAlpha = if (isDark) 0.18f else 0.13f
            ListRow(
                icon = KoraIcons.Spark,
                title = "Model",
                subtitle = "${config.model} \u00B7 ${shortVoiceLabel(config.voice)}",
                first = true,
                iconTint = Color(0xFF3B82F6),
                iconBg = Color(0xFF3B82F6).copy(alpha = bgAlpha),
                onClick = onOpenGeminiModel,
            ) {
                RowValue(
                    if (config.isReady) "Ready" else "Key needed",
                    if (config.isReady) ValueTone.Plain else ValueTone.Warn,
                )
                RowChevron()
            }
            McpSettingsRow(onClick = onOpenMcp)
            ListRow(
                icon = KoraIcons.Mic,
                title = "Default assistant",
                subtitle = if (com.example.kora.assistant.AssistantRole.shellReady()) {
                    "Shizuku boost"
                } else {
                    "Power button"
                },
                iconTint = Color(0xFF06B6D4),
                iconBg = Color(0xFF06B6D4).copy(alpha = bgAlpha),
                onClick = {
                    if (com.example.kora.assistant.AssistantRole.shellReady() && !boosting) {
                        boosting = true
                        scope.launch {
                            com.example.kora.assistant.AssistantRole.boostByShell(ctx)
                            assistantHeld = com.example.kora.assistant.AssistantRole.held(ctx)
                            boosting = false
                        }
                    } else {
                        ctx.startActivity(com.example.kora.assistant.AssistantRole.settingsIntent(ctx))
                        assistantHeld = com.example.kora.assistant.AssistantRole.held(ctx)
                    }
                },
            ) {
                RowValue(
                    when {
                        boosting -> "Boosting..."
                        assistantHeld -> "Active"
                        else -> "Off"
                    },
                    if (assistantHeld) ValueTone.Plain else ValueTone.Warn,
                )
                RowChevron()
            }
            ListRow(
                icon = KoraIcons.Sound,
                title = "Wake word",
                subtitle = "Hey Kora",
                iconTint = Color(0xFFF59E0B),
                iconBg = Color(0xFFF59E0B).copy(alpha = bgAlpha),
                onClick = {
                    val next = !wakeOn
                    wakeOn = next
                    if (next && com.example.kora.assistant.AssistantRole.shellReady()) {
                        scope.launch {
                            com.example.kora.assistant.AssistantRole.boostByShell(ctx)
                            assistantHeld = com.example.kora.assistant.AssistantRole.held(ctx)
                        }
                    }
                    com.example.kora.wakeword.WakeWordService.setEnabled(ctx, next)
                },
            ) {
                MikaStyleSwitch(
                    checked = wakeOn,
                    onCheckedChange = { next ->
                        wakeOn = next
                        if (next && com.example.kora.assistant.AssistantRole.shellReady()) {
                            scope.launch {
                                com.example.kora.assistant.AssistantRole.boostByShell(ctx)
                                assistantHeld = com.example.kora.assistant.AssistantRole.held(ctx)
                            }
                        }
                        com.example.kora.wakeword.WakeWordService.setEnabled(ctx, next)
                    },
                )
            }
            ListRow(
                icon = KoraIcons.Play,
                title = "Splash video",
                subtitle = "Opening animation on app launch",
                iconTint = Color(0xFFEC4899),
                iconBg = Color(0xFFEC4899).copy(alpha = bgAlpha),
                onClick = {
                    val next = !splashOn
                    splashOn = next
                    KoraSplashPrefs.setEnabled(ctx, next)
                },
            ) {
                MikaStyleSwitch(
                    checked = splashOn,
                    onCheckedChange = { next ->
                        splashOn = next
                        KoraSplashPrefs.setEnabled(ctx, next)
                    },
                )
            }
        }

        val capDark = KoraUi.colors.isDark
        val capBgAlpha = if (capDark) 0.18f else 0.13f
        GroupLabel("Capabilities")
        GroupCard {
            ListRow(
                icon = KoraIcons.Phone,
                title = "Phone control",
                subtitle = "Accessibility & Shizuku",
                first = true,
                iconTint = Color(0xFF10B981),
                iconBg = Color(0xFF10B981).copy(alpha = capBgAlpha),
                onClick = onOpenPhoneControl,
            ) {
                val ready = perms.accessibilityRunning && perms.micAllowed
                RowValue(
                    if (ready) "Ready" else "Setup",
                    if (ready) ValueTone.Plain else ValueTone.Warn,
                )
                RowChevron()
            }
            ListRow(
                icon = KoraIcons.Shield,
                title = "App access",
                subtitle = "Per-app permissions",
                iconTint = Color(0xFF6366F1),
                iconBg = Color(0xFF6366F1).copy(alpha = capBgAlpha),
                onClick = onOpenAppAccess,
            ) {
                val blockedCount by com.example.kora.core.AppAccessStore.blocked.collectAsState()
                RowValue(
                    if (blockedCount.isEmpty()) "All allowed" else "${blockedCount.size} blocked",
                    if (blockedCount.isEmpty()) ValueTone.Plain else ValueTone.Warn,
                )
                RowChevron()
            }
            ListRow(
                icon = KoraIcons.Bell,
                title = "Notifications",
                subtitle = "48h inbox & auto-read",
                iconTint = Color(0xFFEF4444),
                iconBg = Color(0xFFEF4444).copy(alpha = capBgAlpha),
                onClick = onOpenNotifications,
            ) {
                val live = com.example.kora.notifications.KoraNoticeListener.current != null
                RowValue(
                    if (live) "Active" else "Setup",
                    if (live) ValueTone.Plain else ValueTone.Warn,
                )
                RowChevron()
            }
            ListRow(
                icon = KoraIcons.Gear,
                title = "Recovery",
                subtitle = "Auto-repair & health",
                iconTint = Color(0xFF14B8A6),
                iconBg = Color(0xFF14B8A6).copy(alpha = capBgAlpha),
                onClick = onOpenRecovery,
            ) { RowChevron() }
        }

        val koraApp = com.example.kora.KoraApp.instance
        DeviceAccessSection(koraApp.deviceAccess.settings, localTasks = true)
        PersonalMemorySection(onClick = onOpenPersonalMemory)
        AppMemorySection()

        Spacer(Modifier.height(24.dp))
    }
}

/** Exact clone of Mika's Phone control screen with live Accessibility, Shizuku, Wireless TLS pairing, Pair again & Unpair. */
@Composable
fun RestrictedSettingsGuideCard(
    onOpenAccessibility: () -> Unit,
) {
    val ctx = LocalContext.current
    val c = KoraUi.colors
    val warnColor = Color(0xFFF59E0B)
    GroupCard {
        Column(
            modifier = Modifier.fillMaxWidth().padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(32.dp)
                        .clip(RoundedCornerShape(9.dp))
                        .background(warnColor.copy(alpha = if (c.isDark) 0.18f else 0.13f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(KoraIcons.Lock, null, tint = warnColor, modifier = Modifier.size(18.dp))
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        "Allow restricted settings",
                        fontSize = 14.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = c.ink,
                    )
                    Text(
                        "Android blocks sideloaded apps until allowed in App info.",
                        fontSize = 12.sp,
                        color = c.ink2,
                    )
                }
            }
            Text(
                "1. Open Accessibility and tap Kora once to unlock the menu.\n2. Open App info → ⋮ → Allow restricted settings.\n3. Return to Accessibility and turn Kora ON.",
                fontSize = 12.sp,
                lineHeight = 17.sp,
                color = c.ink2,
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                androidx.compose.material3.OutlinedButton(
                    onClick = onOpenAccessibility,
                    modifier = Modifier.weight(1f).height(40.dp),
                    shape = RoundedCornerShape(10.dp),
                ) {
                    Text("1. Accessibility", fontSize = 12.5.sp, maxLines = 1)
                }
                androidx.compose.material3.Button(
                    onClick = {
                        val intent = android.content.Intent(
                            android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                            android.net.Uri.fromParts("package", ctx.packageName, null),
                        )
                        ctx.startActivity(intent)
                    },
                    modifier = Modifier.weight(1f).height(40.dp),
                    shape = RoundedCornerShape(10.dp),
                ) {
                    Text("2. App info", fontSize = 12.5.sp, maxLines = 1)
                }
            }
        }
    }
}

@Composable
fun PhoneControlScreen(
    perms: KoraPermissionStatus,
    shizuku: ShizukuStatus,
    wireless: WirelessDebugStatus,
    wirelessAdb: WirelessAdbState,
    recovery: RecoveryState,
    onSelectTransport: (ShellTransport) -> Unit,
    onShizukuAction: () -> Unit,
    onPairAgain: () -> Unit,
    onUnpair: () -> Unit,
    onGrantAll: () -> Unit,
    onFixAccessibility: () -> Unit,
    onOpenRecovery: () -> Unit,
    onBack: () -> Unit,
) {
    val transport = recovery.shellTransport
    val anyShellReady = shizuku.shellBound || wirelessAdb == WirelessAdbState.Ready
    val phoneStatusText = when {
        shizuku.connecting || wirelessAdb == WirelessAdbState.Connecting -> "Connecting..."
        wirelessAdb == WirelessAdbState.WaitingForCode -> "Pairing..."
        !perms.accessibilityRunning -> "Setup needed"
        transport == ShellTransport.Shizuku -> if (shizuku.shellBound) "Ready" else if (shizuku.ready) "Connecting..." else "Shizuku needed"
        transport == ShellTransport.Wireless -> if (wirelessAdb == WirelessAdbState.Ready) "Ready" else wirelessAdb.label
        else -> if (anyShellReady) "Ready" else "Not paired"
    }
    val phoneStatusTone = when (phoneStatusText) {
        "Ready" -> ValueTone.Plain
        "Connecting...", "Pairing..." -> ValueTone.Link
        else -> ValueTone.Warn
    }
    val allPermissionsGranted = perms.overlayAllowed && perms.micAllowed && perms.notificationsAllowed && perms.batteryUnrestricted

    PageScaffold("Phone control", onBack) {
        GroupLabel("Status")
        GroupCard {
            ListRow(
                icon = KoraIcons.Hand,
                title = "Accessibility service",
                first = true,
            ) {
                RowValue(
                    when {
                        perms.accessibilityRunning -> "On"
                        perms.accessibilityEnabled -> "Restart"
                        else -> "Off"
                    },
                    if (perms.accessibilityRunning) ValueTone.Plain else ValueTone.Bad,
                )
            }
            ListRow(
                icon = KoraIcons.Link,
                title = "Phone control",
            ) {
                RowValue(phoneStatusText, phoneStatusTone)
            }
            ListRow(
                icon = KoraIcons.Shield,
                title = "Shizuku",
            ) {
                RowValue(
                    when {
                        shizuku.shellBound -> "Ready"
                        shizuku.connecting -> "Connecting..."
                        shizuku.running -> "Running"
                        shizuku.installed -> "Off"
                        else -> "Missing"
                    },
                    if (shizuku.shellBound) ValueTone.Plain else ValueTone.Warn,
                )
            }
            ListRow(
                icon = KoraIcons.Phone,
                title = "System version",
            ) {
                RowValue("Android ${Build.VERSION.RELEASE}", ValueTone.Plain)
            }
        }

        GroupLabel("Shell transport")
        GroupCard(
            note = when (transport) {
                ShellTransport.Auto -> "Auto uses Shizuku UserService when ready, then falls back to Accessibility + WRITE_SECURE_SETTINGS."
                ShellTransport.Wireless -> "${wireless.summary}. Tap Pairing below to open Developer options."
                ShellTransport.Shizuku -> "Uses Shizuku UserService exclusively to grant permissions and auto-repair Accessibility."
            },
        ) {
            Box(modifier = Modifier.fillMaxWidth().padding(12.dp)) {
                SegmentedControl(
                    options = ShellTransport.entries.map { it.label },
                    selectedIndex = transport.ordinal,
                    onSelect = { onSelectTransport(ShellTransport.entries[it]) },
                )
            }
        }

        GroupLabel("Shizuku")
        GroupCard(
            note = "Kora never starts Shizuku itself. If your device only offers Wireless debugging to start Shizuku, enable it only while starting Shizuku.",
        ) {
            val permNeeded = shizuku.running && !shizuku.permissionGranted
            ListRow(
                icon = KoraIcons.Shield,
                title = when {
                    permNeeded -> "Grant Shizuku permission"
                    shizuku.installed -> "Open Shizuku"
                    else -> "Shizuku not installed"
                },
                subtitle = if (permNeeded) "Tap to allow Kora in Shizuku" else null,
                titleColor = if (permNeeded) KoraUi.colors.bad else null,
                first = true,
                onClick = if (shizuku.installed || shizuku.running) onShizukuAction else null,
            ) { if (shizuku.installed || shizuku.running) RowChevron() }
        }

        GroupLabel("Phone data")
        GroupCard(
            note = "Grants Overlay FX, Microphone, Notifications, Battery whitelist, and auto-repair permissions in one place.",
        ) {
            ListRow(
                icon = KoraIcons.Shield,
                title = "Grant all at once",
                first = true,
                onClick = onGrantAll,
            ) {
                RowValue(
                    if (allPermissionsGranted) "All granted" else "Grant",
                    if (allPermissionsGranted) ValueTone.Plain else ValueTone.Link,
                )
            }
        }

        GroupLabel("Pairing")
        val pairedOrReady = wirelessAdb == WirelessAdbState.Ready || wirelessAdb == WirelessAdbState.Connecting || wirelessAdb == WirelessAdbState.WaitingForCode
        GroupCard(
            note = when (wirelessAdb) {
                is WirelessAdbState.Failed -> "Failed: ${wirelessAdb.reason}"
                WirelessAdbState.WaitingForCode -> "Check notification bar and enter the 6-digit pairing code."
                else -> "${wireless.summary}. Keep USB debugging on; after a restart Kora reconnects by itself."
            },
        ) {
            ListRow(
                icon = KoraIcons.Link,
                title = "Pair again",
                first = true,
                onClick = onPairAgain,
            ) { RowChevron() }
            ListRow(
                icon = KoraIcons.Close,
                title = "Unpair",
                titleColor = if (pairedOrReady) KoraUi.colors.bad else KoraUi.colors.ink3,
                onClick = if (pairedOrReady) onUnpair else null,
            )
            ListRow(
                icon = KoraIcons.Gear,
                title = "Recovery & Repair",
                onClick = onOpenRecovery,
            ) { RowChevron() }
        }
        Spacer(Modifier.height(24.dp))
    }
}
