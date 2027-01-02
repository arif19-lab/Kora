package com.example.kora.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.kora.core.AppMemory
import com.example.kora.ui.components.GroupCard
import com.example.kora.ui.components.GroupLabel
import com.example.kora.ui.components.ListRow
import com.example.kora.ui.components.PageScaffold
import com.example.kora.ui.components.RowChevron
import com.example.kora.ui.components.RowValue
import com.example.kora.ui.components.ValueTone
import com.example.kora.ui.theme.KoraIcons
import com.example.kora.ui.theme.KoraUi

/** Single compact Settings entry under "App memory" -> opens AppMemoryScreen. */
@Composable
fun AppMemorySection(onClick: () -> Unit, first: Boolean = false) {
    val c = KoraUi.colors
    LaunchedEffect(Unit) { AppMemory.ensureLoaded() }
    val apps by AppMemory.apps.collectAsState()
    val excluded by AppMemory.excluded.collectAsState()
    val totalCount = apps.size + excluded.size
    val memAlpha = if (c.isDark) 0.18f else 0.13f

    ListRow(
        icon = KoraIcons.Menu,
        title = "App memory",
        first = first,
        iconTint = Color(0xFFA855F7),
        iconBg = Color(0xFFA855F7).copy(alpha = memAlpha),
        onClick = onClick,
    ) {
        RowValue(
            if (totalCount > 0) "$totalCount learned" else "Empty",
            ValueTone.Plain,
        )
        RowChevron()
    }
}

/** Full-screen App Memory manager (UI graph, controls, paths, clear all, forget, exclude). */
@Composable
fun AppMemoryScreen(onBack: () -> Unit) {
    PageScaffold("App memory", onBack) {
        AppMemoryFullContent()
    }
}

@Composable
private fun AppMemoryFullContent() {
    val c = KoraUi.colors
    LaunchedEffect(Unit) { AppMemory.ensureLoaded() }
    val apps by AppMemory.apps.collectAsState()
    val excluded by AppMemory.excluded.collectAsState()
    var selected by remember { mutableStateOf<AppMemory.AppEntry?>(null) }
    var confirmClearAll by remember { mutableStateOf(false) }
    var expanded by remember { mutableStateOf(false) }
    val totalCount = apps.size + excluded.size
    val visibleApps = if (expanded) apps else apps.take(10)
    val visibleExcluded = if (expanded) excluded.sorted() else if (apps.isEmpty()) excluded.sorted().take(10) else emptyList()

    GroupLabel("Learned App UI Graph")
    val redBorder = Color(0xFFEF4444)

    if (totalCount > 0) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Box(
                modifier = Modifier
                    .border(1.dp, c.hair, RoundedCornerShape(10.dp))
                    .background(c.fill)
                    .padding(horizontal = 12.dp, vertical = 6.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = "Recorded = $totalCount",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = c.ink,
                )
            }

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
                if (totalCount > 10) {
                    val indigoBorder = Color(0xFF6366F1)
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
        Spacer(Modifier.height(6.dp))
    }

    GroupCard {
        val memAlpha = if (c.isDark) 0.18f else 0.13f
        if (apps.isEmpty() && excluded.isEmpty()) {
            ListRow(
                icon = KoraIcons.Menu,
                title = "Automatic UI graph",
                first = true,
                iconTint = Color(0xFFA855F7),
                iconBg = Color(0xFFA855F7).copy(alpha = memAlpha),
                onClick = null,
            ) {
                RowValue("Empty", ValueTone.Plain)
            }
        } else {
            visibleApps.forEachIndexed { idx, app ->
                ListRow(
                    icon = KoraIcons.Menu,
                    title = app.appName,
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

    Spacer(Modifier.height(24.dp))

    selected?.let { app ->
        AppMemoryViewDialog(
            app = app,
            onForget = {
                AppMemory.forgetApp(app.packageName)
                selected = null
            },
            onExclude = {
                AppMemory.setExcluded(app.packageName, true)
                selected = null
            },
            onDismiss = { selected = null },
        )
    }

    if (confirmClearAll) {
        AppMemoryClearDialog(
            totalCount = totalCount,
            onConfirmClear = {
                AppMemory.clearAll()
                confirmClearAll = false
            },
            onDismiss = { confirmClearAll = false },
        )
    }
}

@Composable
private fun AppMemoryViewDialog(
    app: AppMemory.AppEntry,
    onForget: () -> Unit,
    onExclude: () -> Unit,
    onDismiss: () -> Unit,
) {
    val c = KoraUi.colors
    val cardBg = if (c.isDark) Color(0xFF1C1C1E) else Color.White
    val purpleColor = Color(0xFFA855F7)

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = onDismiss,
                ),
            contentAlignment = Alignment.BottomCenter,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp))
                    .background(cardBg)
                    .border(
                        0.6.dp,
                        c.hair,
                        RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
                    )
                    .clickable(enabled = false) {}
                    .padding(horizontal = 20.dp, vertical = 22.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                // Header
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        modifier = Modifier.weight(1f),
                    ) {
                        Box(
                            modifier = Modifier
                                .size(38.dp)
                                .clip(RoundedCornerShape(11.dp))
                                .background(purpleColor.copy(alpha = if (c.isDark) 0.18f else 0.13f)),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                KoraIcons.Menu,
                                contentDescription = null,
                                tint = purpleColor,
                                modifier = Modifier.size(20.dp),
                            )
                        }
                        Column {
                            Text(
                                text = app.appName,
                                fontSize = 17.sp,
                                fontWeight = FontWeight.Bold,
                                color = c.ink,
                            )
                            Text(
                                text = app.packageName,
                                fontSize = 12.sp,
                                color = c.ink2,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }

                    Box(
                        modifier = Modifier
                            .size(32.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(c.fill)
                            .clickable { onDismiss() },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            KoraIcons.Close,
                            contentDescription = "Close",
                            tint = c.ink2,
                            modifier = Modifier.size(16.dp),
                        )
                    }
                }

                HorizontalDivider(color = c.hair)

                // Content (Clean, open list format without heavy boxes)
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 340.dp)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    if (app.paths.isNotEmpty()) {
                        Text(
                            text = "Navigation Paths",
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = c.accent,
                        )
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            app.paths.forEach { p ->
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(vertical = 2.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text(
                                        text = "${p.from} → [${p.action}] → ${p.to}",
                                        fontSize = 12.5.sp,
                                        fontWeight = FontWeight.Medium,
                                        color = c.ink,
                                        modifier = Modifier.weight(1f),
                                    )
                                    Text(
                                        text = "×${p.count}",
                                        fontSize = 12.sp,
                                        color = c.ink2,
                                        fontWeight = FontWeight.SemiBold,
                                    )
                                }
                            }
                        }
                    }

                    Text(
                        text = "Controls & Confidence",
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = c.accent,
                    )
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        app.actions.forEach { a ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 2.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                val label = if (a.zone.isNotEmpty()) "${a.label} · ${a.zone}" else a.label
                                Text(
                                    text = label,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Medium,
                                    color = c.ink,
                                    modifier = Modifier.weight(1f),
                                )
                                val meta = if (a.count > 0) "×${a.count} · ${a.confidence}%" else "seen"
                                Text(
                                    text = meta,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = c.accent,
                                )
                            }
                        }
                    }
                }

                HorizontalDivider(color = c.hair)

                // Action Buttons
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    OutlinedButton(
                        onClick = onExclude,
                        modifier = Modifier
                            .weight(1f)
                            .height(44.dp),
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(1.dp, Color(0xFFF59E0B).copy(alpha = 0.5f)),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = Color(0xFFF59E0B)),
                    ) {
                        Text("Exclude", fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold, color = Color(0xFFF59E0B))
                    }

                    Button(
                        onClick = onForget,
                        modifier = Modifier
                            .weight(1f)
                            .height(44.dp),
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = Color(0xFFEF4444),
                            contentColor = Color.White,
                        ),
                    ) {
                        Text("Forget", fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold, color = Color.White)
                    }
                }
            }
        }
    }
}

@Composable
private fun AppMemoryClearDialog(
    totalCount: Int,
    onConfirmClear: () -> Unit,
    onDismiss: () -> Unit,
) {
    val c = KoraUi.colors
    val cardBg = if (c.isDark) Color(0xFF1C1C1E) else Color.White
    val redColor = Color(0xFFEF4444)

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .clip(RoundedCornerShape(24.dp))
                .background(cardBg)
                .border(0.6.dp, c.hair, RoundedCornerShape(24.dp))
                .padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(38.dp)
                        .clip(RoundedCornerShape(11.dp))
                        .background(redColor.copy(alpha = if (c.isDark) 0.18f else 0.13f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        KoraIcons.Trash,
                        contentDescription = null,
                        tint = redColor,
                        modifier = Modifier.size(20.dp),
                    )
                }
                Column {
                    Text(
                        text = "Clear all app memory?",
                        fontSize = 17.sp,
                        fontWeight = FontWeight.Bold,
                        color = c.ink,
                    )
                    Text(
                        text = "Forget learned UI graphs for $totalCount app${if (totalCount == 1) "" else "s"}",
                        fontSize = 12.5.sp,
                        color = c.ink2,
                    )
                }
            }

            HorizontalDivider(color = c.hair)

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                OutlinedButton(
                    onClick = onDismiss,
                    modifier = Modifier
                        .weight(1f)
                        .height(44.dp),
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(1.dp, c.hair),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = c.ink),
                ) {
                    Text("Cancel", fontSize = 13.5.sp, fontWeight = FontWeight.Medium, color = c.ink)
                }

                Button(
                    onClick = onConfirmClear,
                    modifier = Modifier
                        .weight(1f)
                        .height(44.dp),
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = redColor,
                        contentColor = Color.White,
                    ),
                ) {
                    Text("Clear All", fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold, color = Color.White)
                }
            }
        }
    }
}
