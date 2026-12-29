package com.example.kora.ui

import android.app.Activity
import android.app.ActivityManager
import android.content.Context
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.kora.core.KoraPermissionStatus
import com.example.kora.core.RecoveryManager
import com.example.kora.core.RecoveryState
import com.example.kora.core.ShellTransport
import com.example.kora.ui.components.GroupCard
import com.example.kora.ui.components.ListRow
import com.example.kora.ui.components.PageScaffold
import com.example.kora.ui.components.RowChevron
import com.example.kora.ui.theme.KoraIcons
import com.example.kora.ui.theme.KoraUi

private fun thinIcon(name: String, vararg paths: String): ImageVector =
    ImageVector.Builder(name, 22.dp, 22.dp, 24f, 24f).apply {
        paths.forEach {
            addPath(
                addPathNodes(it),
                stroke = SolidColor(Color.Black),
                strokeLineWidth = 1.7f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
            )
        }
    }.build()

private val EyeOffIcon = thinIcon(
    "eye-off",
    "M3 3 l18 18",
    "M10.6 10.6 a2 2 0 0 0 2.8 2.8",
    "M9.9 5.1 A10.5 10.5 0 0 1 12 5 c5 0 8.5 3.6 10 7 c-0.5 1.1 -1.2 2.2 -2.1 3.2",
    "M6.6 6.6 C4.4 8 2.8 9.9 2 12 c1.5 3.4 5 7 10 7 c1.8 0 3.4 -0.5 4.8 -1.2",
)
private val SunIcon = thinIcon(
    "sun",
    "M12 8 a4 4 0 1 0 0 8 a4 4 0 1 0 0 -8",
    "M12 2.5 v2 M12 19.5 v2 M2.5 12 h2 M19.5 12 h2 M5.3 5.3 l1.4 1.4 M17.3 17.3 l1.4 1.4 M5.3 18.7 l1.4 -1.4 M17.3 6.7 l1.4 -1.4",
)
private val WrenchIcon = thinIcon(
    "wrench",
    "M14.7 6.3 a4.5 4.5 0 0 0 -5.9 5.9 L4 17 l3 3 l4.8 -4.8 a4.5 4.5 0 0 0 5.9 -5.9 l-2.8 2.8 l-3 -3 z",
)
private val RefreshIcon = thinIcon(
    "refresh",
    "M20 11 a8 8 0 1 0 -2.3 5.7",
    "M20 5 v6 h-6",
)
private val InfoCircleIcon = thinIcon(
    "info",
    "M12 3 a9 9 0 1 0 0 18 a9 9 0 1 0 0 -18",
    "M12 11 v5 M12 8 h0.01",
)
private val BugIcon = thinIcon(
    "bug",
    "M8 9 a4 4 0 0 1 8 0 v5 a4 4 0 0 1 -8 0 z",
    "M9.5 5.2 l-1.5 -2 M14.5 5.2 l1.5 -2",
    "M4 11 h4 M16 11 h4 M4.5 15 l3.5 -1 M19.5 15 l-3.5 -1 M4.5 7 l3.5 1 M19.5 7 l-3.5 1",
)

/** Exact clone of Mika's "Recovery & repair" screen with matching cards, titles, icons, switches, and live logs. */
@Composable
fun RecoveryScreen(
    perms: KoraPermissionStatus,
    recovery: RecoveryState,
    shizukuActive: Boolean = false,
    onToggleAutoA11y: (Boolean) -> Unit,
    onToggleBattery: (Boolean) -> Unit,
    onToggleBoot: (Boolean) -> Unit,
    onRepairNow: () -> Unit,
    onFixBattery: () -> Unit,
    onOpenAppInfo: () -> Unit,
    onBack: () -> Unit,
) {
    val c = KoraUi.colors
    val context = LocalContext.current
    var showHelp by remember { mutableStateOf(false) }
    var showSelfCheck by remember { mutableStateOf(false) }

    val usingShizuku = recovery.shellTransport == ShellTransport.Shizuku ||
        (recovery.shellTransport == ShellTransport.Auto && shizukuActive)
    val warnTint = if (c.isDark) Color(0xFFE07A73) else Color(0xFFD14B43)
    val shizukuNote =
        "Wireless debugging isn\u2019t used while Shizuku is selected. Kora reconnects through Shizuku once Shizuku is running."

    PageScaffold("Recovery & repair", onBack) {
        Spacer(Modifier.height(6.dp))

        // Card 1: Hide from Recents
        GroupCard {
            ListRow(
                icon = EyeOffIcon,
                title = "Hide from Recents",
                subtitle = "Don\u2019t show Kora in the system\u2019s recent apps list.",
                first = true,
            ) {
                MikaStyleSwitch(
                    checked = recovery.hideFromRecents,
                    onCheckedChange = { enabled ->
                        RecoveryManager.setHideFromRecents(context, enabled)
                        applyExcludeFromRecents(context, enabled)
                    },
                )
            }
        }

        Spacer(Modifier.height(14.dp))

        // Card 2: Exact Mika 5-row recovery card
        GroupCard {
            ListRow(
                icon = KoraIcons.Hand,
                title = "Turn on accessibility for me",
                subtitle = when {
                    !recovery.canWriteSecure ->
                        "Auto-repair permission (WRITE_SECURE_SETTINGS) isn\u2019t granted yet."
                    recovery.autoRepairAccessibility && recovery.lastRepairedAt != null ->
                        "The accessibility service was restarted automatically at ${recovery.lastRepairedAt}."
                    else -> null
                },
                subtitleColor = if (!recovery.canWriteSecure) warnTint else c.ink2,
                first = true,
            ) {
                MikaStyleSwitch(
                    checked = recovery.autoRepairAccessibility,
                    onCheckedChange = onToggleAutoA11y,
                )
            }
            ListRow(
                icon = SunIcon,
                title = "Unrestricted battery",
                subtitle = if (recovery.batteryWhitelist && !perms.batteryUnrestricted) {
                    "Battery optimization is still restricting Kora in the background."
                } else {
                    null
                },
                subtitleColor = warnTint,
                onClick = onFixBattery,
            ) {
                MikaStyleSwitch(
                    checked = recovery.batteryWhitelist,
                    onCheckedChange = onToggleBattery,
                )
            }
            ListRow(
                icon = WrenchIcon,
                title = "Restore after restart",
                subtitle = if (usingShizuku) shizukuNote else null,
                subtitleColor = warnTint,
            ) {
                MikaStyleSwitch(
                    checked = recovery.restoreAfterReboot,
                    onCheckedChange = onToggleBoot,
                )
            }
            ListRow(
                icon = RefreshIcon,
                title = "Turn on Wireless debugging automatically",
                subtitle = if (usingShizuku) shizukuNote else null,
                subtitleColor = warnTint,
            ) {
                MikaStyleSwitch(
                    checked = recovery.autoWirelessDebugging,
                    onCheckedChange = { RecoveryManager.setAutoWirelessDebugging(context, it) },
                )
            }
            ListRow(
                icon = InfoCircleIcon,
                title = "What do these do?",
                onClick = { showHelp = true },
            ) {
                RowChevron()
            }
        }

        Spacer(Modifier.height(14.dp))

        // Card 3: Compatibility self-check
        GroupCard {
            ListRow(
                icon = BugIcon,
                title = "Compatibility self-check",
                first = true,
                onClick = { showSelfCheck = true },
            ) {
                RowChevron()
            }
        }

        Spacer(Modifier.height(24.dp))
    }

    if (showHelp) {
        RecoveryHelpDialog(onDismiss = { showHelp = false })
    }
    if (showSelfCheck) {
        SelfCheckDialog(
            perms = perms,
            recovery = recovery,
            onRepairNow = {
                onRepairNow()
                showSelfCheck = false
            },
            onOpenAppInfo = {
                onOpenAppInfo()
                showSelfCheck = false
            },
            onDismiss = { showSelfCheck = false },
        )
    }
}

private fun applyExcludeFromRecents(context: Context, exclude: Boolean) {
    val activity = context as? Activity ?: return
    val am = activity.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager ?: return
    runCatching {
        am.appTasks.forEach { it.setExcludeFromRecents(exclude) }
    }
}

@Composable
internal fun MikaStyleSwitch(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    val c = KoraUi.colors
    val trackColor by animateColorAsState(
        targetValue = if (checked) c.ink else c.neutralSoft,
        animationSpec = tween(160),
        label = "mika-switch-track",
    )
    val thumbColor = if (checked && c.isDark) c.surface else Color.White
    val offsetX by animateDpAsState(
        targetValue = if (checked) 22.dp else 3.dp,
        animationSpec = spring(dampingRatio = 0.85f, stiffness = 500f),
        label = "mika-switch-thumb",
    )
    Box(
        modifier = Modifier
            .width(50.dp)
            .height(30.dp)
            .clip(CircleShape)
            .background(trackColor)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
            ) { onCheckedChange(!checked) },
        contentAlignment = Alignment.CenterStart,
    ) {
        Box(
            modifier = Modifier
                .offset(x = offsetX)
                .size(24.dp)
                .clip(CircleShape)
                .background(thumbColor),
        )
    }
}

@Composable
private fun RecoveryHelpDialog(onDismiss: () -> Unit) {
    val c = KoraUi.colors
    val cardBg = if (c.isDark) Color(0xFF1C1C1E) else Color.White
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp)
                .clip(RoundedCornerShape(24.dp))
                .background(cardBg)
                .padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("What do these do?", color = c.ink, fontSize = 16.5.sp, fontWeight = FontWeight.SemiBold)
                Icon(KoraIcons.Close, contentDescription = "Close", tint = c.ink3, modifier = Modifier.size(20.dp).clickable { onDismiss() })
            }
            Text("Hide from Recents keeps Kora hidden in the system app switcher.", color = c.ink2, fontSize = 13.5.sp, lineHeight = 19.sp)
            Text("Turn on accessibility for me restarts Kora's Accessibility Service automatically when Android stops it.", color = c.ink2, fontSize = 13.5.sp, lineHeight = 19.sp)
            Text("Unrestricted battery prevents OEM standby from killing Kora.", color = c.ink2, fontSize = 13.5.sp, lineHeight = 19.sp)
            Text("Restore after restart reconnects Screen Control after a reboot or update.", color = c.ink2, fontSize = 13.5.sp, lineHeight = 19.sp)
            Text("Turn on Wireless debugging automatically enables adb_wifi when not using Shizuku.", color = c.ink2, fontSize = 13.5.sp, lineHeight = 19.sp)
        }
    }
}

@Composable
private fun SelfCheckDialog(
    perms: KoraPermissionStatus,
    recovery: RecoveryState,
    onRepairNow: () -> Unit,
    onOpenAppInfo: () -> Unit,
    onDismiss: () -> Unit,
) {
    val c = KoraUi.colors
    val cardBg = if (c.isDark) Color(0xFF1C1C1E) else Color.White
    val pillBg = if (c.isDark) Color(0xFF2A2A2E) else Color(0xFFF3F4F6)
    val warnTint = if (c.isDark) Color(0xFFE07A73) else Color(0xFFD14B43)

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp)
                .clip(RoundedCornerShape(24.dp))
                .background(cardBg)
                .padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("Compatibility self-check", color = c.ink, fontSize = 16.5.sp, fontWeight = FontWeight.SemiBold)
                Icon(KoraIcons.Close, contentDescription = "Close", tint = c.ink3, modifier = Modifier.size(20.dp).clickable { onDismiss() })
            }
            @Composable
            fun checkRow(label: String, ok: Boolean, status: String) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(label, color = c.ink2, fontSize = 13.5.sp)
                    Text(status, color = if (ok) c.ink else warnTint, fontSize = 13.5.sp, fontWeight = FontWeight.Medium)
                }
            }
            checkRow("Accessibility", perms.accessibilityRunning, if (perms.accessibilityRunning) "Running" else "Off")
            checkRow("WRITE_SECURE_SETTINGS", recovery.canWriteSecure, if (recovery.canWriteSecure) "Granted" else "Missing")
            checkRow("Battery optimization", perms.batteryUnrestricted, if (perms.batteryUnrestricted) "Unrestricted" else "Restricted")
            checkRow("Restricted settings", !perms.restrictedSettingsBlocked, if (!perms.restrictedSettingsBlocked) "Allowed" else "Blocked")
            Spacer(Modifier.height(4.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(12.dp))
                        .background(pillBg)
                        .clickable { onRepairNow() }
                        .padding(vertical = 10.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text("Repair now", color = c.ink, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                }
                if (perms.restrictedSettingsBlocked) {
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(12.dp))
                            .background(pillBg)
                            .clickable { onOpenAppInfo() }
                            .padding(vertical = 10.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text("App Info", color = c.ink, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }
    }
}
