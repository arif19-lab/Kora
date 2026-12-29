package com.example.kora.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.kora.core.KoraPermissionStatus
import com.example.kora.core.WirelessAdbState
import com.example.kora.ui.components.GroupCard
import com.example.kora.ui.components.GroupLabel
import com.example.kora.ui.components.ListRow
import com.example.kora.ui.components.PageScaffold
import com.example.kora.ui.components.RowValue
import com.example.kora.ui.components.ValueTone
import com.example.kora.ui.theme.KoraIcons
import com.example.kora.ui.theme.KoraUi

/** Mika-style guided Phone control setup & pairing wizard: 1) Accessibility -> 2) Wireless pairing -> 3) Done. */
@Composable
fun PairingWizardScreen(
    perms: KoraPermissionStatus,
    wirelessAdb: WirelessAdbState,
    onOpenAccessibility: () -> Unit,
    onStartPairing: () -> Unit,
    onDone: () -> Unit,
) {
    val c = KoraUi.colors
    val step1Done = perms.accessibilityRunning
    val step2Done = wirelessAdb == WirelessAdbState.Ready
    val allDone = step1Done && step2Done

    PageScaffold("Phone control setup", onDone) {
        GroupLabel("Setup steps")
        GroupCard {
            ListRow(
                icon = KoraIcons.Hand,
                title = "1. Accessibility service",
                subtitle = if (step1Done) "Connected and running" else "Required for reading and controlling the screen",
                first = true,
                onClick = if (!step1Done) onOpenAccessibility else null,
            ) {
                RowValue(
                    if (step1Done) "Done" else "Open",
                    if (step1Done) ValueTone.Ok else ValueTone.Link,
                )
            }
            ListRow(
                icon = KoraIcons.Link,
                title = "2. Wireless debugging",
                subtitle = when (wirelessAdb) {
                    WirelessAdbState.Ready -> "Paired and connected"
                    WirelessAdbState.Connecting -> "Connecting to Wireless debugging..."
                    WirelessAdbState.WaitingForCode -> "Enter the 6-digit code in the notification bar"
                    is WirelessAdbState.Failed -> wirelessAdb.reason
                    WirelessAdbState.NotPaired -> "Pair once for automatic recovery without a PC"
                },
                onClick = if (step1Done && !step2Done) onStartPairing else null,
            ) {
                RowValue(
                    when {
                        step2Done -> "Done"
                        wirelessAdb == WirelessAdbState.Connecting -> "Connecting"
                        wirelessAdb == WirelessAdbState.WaitingForCode -> "Waiting"
                        else -> "Pair"
                    },
                    when {
                        step2Done -> ValueTone.Ok
                        wirelessAdb == WirelessAdbState.Connecting || wirelessAdb == WirelessAdbState.WaitingForCode -> ValueTone.Link
                        else -> ValueTone.Warn
                    },
                )
            }
        }

        if (!step1Done && perms.restrictedSettingsBlocked) {
            Spacer(Modifier.height(14.dp))
            RestrictedSettingsGuideCard(onOpenAccessibility = onOpenAccessibility)
        }

        Spacer(Modifier.height(20.dp))

        if (allDone) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .background(c.ok.copy(alpha = 0.14f))
                    .padding(16.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(28.dp)
                        .clip(CircleShape)
                        .background(c.ok),
                    contentAlignment = Alignment.Center,
                ) {
                    Text("✓", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                }
                Column {
                    Text("All set", color = c.ink, fontSize = 15.5.sp, fontWeight = FontWeight.SemiBold)
                    Text(
                        "Accessibility and Wireless debugging are ready.",
                        color = c.ink2,
                        fontSize = 12.5.sp,
                    )
                }
            }
        }

        Spacer(Modifier.height(18.dp))

        val ctaText = when {
            allDone -> "Done"
            !step1Done -> "Enable Accessibility"
            wirelessAdb == WirelessAdbState.WaitingForCode -> "Open Developer options again"
            wirelessAdb == WirelessAdbState.Connecting -> "Connecting..."
            else -> "Start Wireless pairing"
        }
        val ctaAction: () -> Unit = when {
            allDone -> onDone
            !step1Done -> onOpenAccessibility
            else -> onStartPairing
        }
        Button(
            onClick = ctaAction,
            enabled = wirelessAdb != WirelessAdbState.Connecting,
            modifier = Modifier
                .fillMaxWidth()
                .height(50.dp),
            shape = RoundedCornerShape(14.dp),
            colors = ButtonDefaults.buttonColors(containerColor = if (allDone) c.ok else c.accent),
        ) {
            Text(ctaText, color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 15.5.sp)
        }

        Spacer(Modifier.height(12.dp))
        Text(
            text = "Step 2 opens Developer options and shows a notification where you type the 6-digit pairing code.",
            color = c.ink3,
            fontSize = 12.5.sp,
            modifier = Modifier.padding(horizontal = 8.dp),
        )
    }
}
