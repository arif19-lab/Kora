package com.example.kora.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.kora.core.AppMemory
import com.example.kora.ui.components.GroupCard
import com.example.kora.ui.components.GroupLabel
import com.example.kora.ui.components.ListRow
import com.example.kora.ui.components.RowChevron
import com.example.kora.ui.components.RowValue
import com.example.kora.ui.components.ValueTone
import com.example.kora.ui.theme.KoraIcons
import com.example.kora.ui.theme.KoraUi

@Composable
fun AppMemorySection() {
    val c = KoraUi.colors
    LaunchedEffect(Unit) { AppMemory.ensureLoaded() }
    val apps by AppMemory.apps.collectAsState()
    val excluded by AppMemory.excluded.collectAsState()
    var selected by remember { mutableStateOf<AppMemory.AppEntry?>(null) }
    var confirmClearAll by remember { mutableStateOf(false) }
    var expanded by remember { mutableStateOf(false) }
    val totalCount = apps.size + excluded.size
    val visibleApps = if (expanded) apps else apps.take(1)
    val visibleExcluded = if (expanded) excluded.sorted() else if (apps.isEmpty()) excluded.sorted().take(1) else emptyList()

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        GroupLabel("App memory")
        val purpleBorder = Color(0xFFA855F7)
        val indigoBorder = Color(0xFF6366F1)
        val redBorder = Color(0xFFEF4444)

        if (totalCount > 0) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                // Far left: plain app count text (no box, no color)
                Text(
                    text = "$totalCount app${if (totalCount == 1) "" else "s"}",
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.Medium,
                    color = c.ink2,
                    modifier = Modifier.padding(start = 2.dp),
                )

                // Right: slightly larger Clear all + All/Hide buttons with thicker, softer borders
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (apps.isNotEmpty()) {
                        Box(
                            modifier = Modifier
                                .border(1.5.dp, redBorder.copy(alpha = 0.40f), RoundedCornerShape(10.dp))
                                .clickable { confirmClearAll = true }
                                .padding(horizontal = 14.dp, vertical = 7.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = "Clear all",
                                fontSize = 12.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = redBorder,
                            )
                        }
                    }
                    if (totalCount > 1) {
                        Box(
                            modifier = Modifier
                                .border(1.5.dp, indigoBorder.copy(alpha = 0.40f), RoundedCornerShape(10.dp))
                                .clickable { expanded = !expanded }
                                .padding(horizontal = 14.dp, vertical = 7.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = if (expanded) "Hide \u25BE" else "All \u25B8",
                                fontSize = 12.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = indigoBorder,
                            )
                        }
                    }
                }
            }
        }

        GroupCard {
            val memAlpha = if (c.isDark) 0.18f else 0.13f
            if (apps.isEmpty() && excluded.isEmpty()) {
                ListRow(
                    icon = KoraIcons.Menu,
                    title = "Automatic UI graph",
                    subtitle = "Learns app controls, zones, and navigation paths automatically",
                    first = true,
                    iconTint = Color(0xFFA855F7),
                    iconBg = Color(0xFFA855F7).copy(alpha = memAlpha),
                    onClick = null,
                ) {
                    RowValue("Empty", ValueTone.Plain)
                }
            } else {
                visibleApps.forEachIndexed { idx, app ->
                    val pathPart = if (app.paths.isNotEmpty()) " · ${app.paths.size} path${if (app.paths.size == 1) "" else "s"}" else ""
                    ListRow(
                        icon = KoraIcons.Menu,
                        title = app.appName,
                        subtitle = "${app.actions.size} control${if (app.actions.size == 1) "" else "s"}$pathPart · ${app.packageName}",
                        first = idx == 0,
                        iconTint = Color(0xFFA855F7),
                        iconBg = Color(0xFFA855F7).copy(alpha = memAlpha),
                        onClick = { selected = app },
                    ) {
                        Row(
                            modifier = Modifier
                                .background(
                                    c.ink.copy(alpha = if (c.isDark) 0.08f else 0.045f),
                                    RoundedCornerShape(9.dp),
                                )
                                .border(1.dp, c.hair, RoundedCornerShape(9.dp))
                                .padding(horizontal = 10.dp, vertical = 5.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            RowValue("View", ValueTone.Link)
                            RowChevron()
                        }
                    }
                }
                visibleExcluded.forEachIndexed { idx, pkg ->
                    ListRow(
                        icon = KoraIcons.Menu,
                        title = pkg.substringAfterLast('.').replaceFirstChar { it.uppercaseChar() },
                        subtitle = "Excluded from learning · $pkg",
                        first = visibleApps.isEmpty() && idx == 0,
                        iconTint = Color(0xFFF59E0B),
                        iconBg = Color(0xFFF59E0B).copy(alpha = memAlpha),
                        onClick = { AppMemory.setExcluded(pkg, false) },
                    ) {
                        RowValue("Enable", ValueTone.Warn)
                    }
                }
            }
        }
    }

    selected?.let { app ->
        AlertDialog(
            onDismissRequest = { selected = null },
            containerColor = c.surface,
            titleContentColor = c.ink,
            textContentColor = c.ink2,
            shape = RoundedCornerShape(18.dp),
            title = {
                Text(app.appName, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = c.ink)
            },
            text = {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(app.packageName, fontSize = 12.sp, color = c.ink3)
                    if (app.paths.isNotEmpty()) {
                        Text("Navigation paths", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = c.accent)
                        app.paths.forEach { p ->
                            Text(
                                "${p.from} → [${p.action}] → ${p.to} (×${p.count})",
                                fontSize = 12.sp,
                                color = c.ink,
                            )
                        }
                    }
                    Text("Controls & confidence", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = c.accent)
                    app.actions.forEach { a ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            val title = if (a.zone.isNotEmpty()) "${a.label} · ${a.zone}" else a.label
                            Text(title, fontSize = 13.sp, color = c.ink, modifier = Modifier.weight(1f))
                            val meta = if (a.count > 0) "×${a.count} · ${a.confidence}%" else "seen"
                            Text(meta, fontSize = 12.sp, color = c.ink3)
                        }
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        AppMemory.forgetApp(app.packageName)
                        selected = null
                    },
                    shape = RoundedCornerShape(10.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = c.bad, contentColor = Color.White),
                ) {
                    Text("Forget", fontWeight = FontWeight.SemiBold)
                }
            },
            dismissButton = {
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    TextButton(
                        onClick = {
                            AppMemory.setExcluded(app.packageName, true)
                            selected = null
                        },
                    ) {
                        Text("Exclude", color = c.warn, fontWeight = FontWeight.SemiBold)
                    }
                    TextButton(onClick = { selected = null }) {
                        Text("Close", color = c.accent, fontWeight = FontWeight.SemiBold)
                    }
                }
            },
        )
    }

    if (confirmClearAll) {
        AlertDialog(
            onDismissRequest = { confirmClearAll = false },
            containerColor = c.surface,
            titleContentColor = c.ink,
            textContentColor = c.ink2,
            shape = RoundedCornerShape(18.dp),
            title = { Text("Clear all app memory?", fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = c.ink) },
            text = { Text("Kora will re-learn app controls and paths automatically on future tasks.", fontSize = 13.sp, color = c.ink2) },
            confirmButton = {
                Button(
                    onClick = {
                        AppMemory.clearAll()
                        confirmClearAll = false
                    },
                    shape = RoundedCornerShape(10.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = c.bad, contentColor = Color.White),
                ) {
                    Text("Clear", fontWeight = FontWeight.SemiBold)
                }
            },
            dismissButton = {
                OutlinedButton(
                    onClick = { confirmClearAll = false },
                    shape = RoundedCornerShape(10.dp),
                    border = BorderStroke(1.dp, c.hair),
                ) {
                    Text("Cancel", color = c.ink2, fontWeight = FontWeight.Medium)
                }
            },
        )
    }
}
