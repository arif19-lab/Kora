package com.example.kora.ui

import android.content.Intent
import android.provider.Settings
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Text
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.kora.core.AppAccessStore
import com.example.kora.core.ShizukuHelper
import com.example.kora.notifications.KoraNoticeInbox
import com.example.kora.notifications.KoraNoticeListener
import com.example.kora.notifications.KoraProactiveNotifier
import com.example.kora.notifications.SavedNotice
import com.example.kora.ui.components.GroupCard
import com.example.kora.ui.components.ListRow
import com.example.kora.ui.components.PageScaffold
import com.example.kora.ui.components.RowValue
import com.example.kora.ui.components.ValueTone
import com.example.kora.ui.theme.KoraIcons
import com.example.kora.ui.theme.KoraUi
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun NotificationsScreen(
    onOpenFreeTtsApps: () -> Unit,
    onBack: () -> Unit,
) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val c = KoraUi.colors

    var listenerActive by remember { mutableStateOf(KoraNoticeListener.current != null) }
    var enabling by remember { mutableStateOf(false) }
    var proactiveOn by remember { mutableStateOf(KoraProactiveNotifier.isEnabled(ctx)) }
    var speakAlertsOn by remember { mutableStateOf(KoraProactiveNotifier.isSpeakEnabled(ctx)) }
    var aiSummaryOn by remember { mutableStateOf(KoraProactiveNotifier.isAiSummaryEnabled(ctx)) }
    var showOngoing by remember { mutableStateOf(true) }
    var inboxExpanded by remember { mutableStateOf(false) }
    val speakApps by KoraProactiveNotifier.speakApps.collectAsState()
    val blockedApps by AppAccessStore.blocked.collectAsState()
    val allowedSpeakApps = remember(speakApps, blockedApps) { speakApps.filter { it !in blockedApps } }
    var query by remember { mutableStateOf("") }
    var notices by remember { mutableStateOf<List<SavedNotice>>(emptyList()) }
    val fmt = remember { SimpleDateFormat("MMM d, HH:mm", Locale.US) }

    fun refresh() {
        listenerActive = KoraNoticeListener.current != null
        notices = KoraNoticeInbox.listAll(ctx)
    }

    LaunchedEffect(Unit) {
        refresh()
        KoraProactiveNotifier.loadSpeakApps(ctx)
    }

    val activeKeys = remember(notices, listenerActive) {
        KoraNoticeListener.activeOrNull()?.map { it.key }?.toSet().orEmpty()
    }
    val filtered = remember(notices, query, showOngoing) {
        val q = query.trim().lowercase()
        notices.filter { n ->
            (showOngoing || !n.ongoing) && (
                q.isEmpty() ||
                    n.pkg.lowercase().contains(q) ||
                    n.title.lowercase().contains(q) ||
                    n.text.lowercase().contains(q) ||
                    n.messages.any { it.lowercase().contains(q) }
                )
        }
    }
    val visibleInbox = if (inboxExpanded) filtered else filtered.take(3)

    PageScaffold("Notifications (48h)", onBack) {
        GroupCard {
            ListRow(
                icon = KoraIcons.Bell,
                title = "Notification listener",
                first = true,
                onClick = {
                    if (!listenerActive && !enabling) {
                        enabling = true
                        scope.launch {
                            val res = ShizukuHelper.runCommand(
                                "cmd notification allow_listener ${ctx.packageName}/${ctx.packageName}.notifications.KoraNoticeListener",
                            )
                            if (res.isFailure) {
                                runCatching {
                                    ctx.startActivity(
                                        Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)
                                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                                    )
                                }
                            }
                            kotlinx.coroutines.delay(500L)
                            refresh()
                            enabling = false
                        }
                    } else {
                        refresh()
                    }
                },
            ) {
                RowValue(
                    when {
                        enabling -> "Enabling..."
                        listenerActive -> "Active"
                        else -> "Enable"
                    },
                    if (listenerActive) ValueTone.Plain else ValueTone.Warn,
                )
            }
            ListRow(
                icon = KoraIcons.Spark,
                title = "Proactive urgent alerts",
                onClick = {
                    val next = !proactiveOn
                    proactiveOn = next
                    KoraProactiveNotifier.setEnabled(ctx, next)
                },
            ) {
                KoraStyleSwitch(
                    checked = proactiveOn,
                    onCheckedChange = { next ->
                        proactiveOn = next
                        KoraProactiveNotifier.setEnabled(ctx, next)
                    },
                )
            }
            if (proactiveOn) {
                ListRow(
                    icon = KoraIcons.Mic,
                    title = "Speak urgent alerts",
                    onClick = {
                        val next = !speakAlertsOn
                        speakAlertsOn = next
                        KoraProactiveNotifier.setSpeakEnabled(ctx, next)
                    },
                ) {
                    KoraStyleSwitch(
                        checked = speakAlertsOn,
                        onCheckedChange = { next ->
                            speakAlertsOn = next
                            KoraProactiveNotifier.setSpeakEnabled(ctx, next)
                        },
                    )
                }
            }
            ListRow(
                icon = KoraIcons.Gear,
                title = "Show ongoing notifications",
                onClick = { showOngoing = !showOngoing },
            ) {
                KoraStyleSwitch(
                    checked = showOngoing,
                    onCheckedChange = { showOngoing = it },
                )
            }
            ListRow(
                icon = KoraIcons.Chat,
                title = "Message summary",
                onClick = {
                    val next = !aiSummaryOn
                    aiSummaryOn = next
                    KoraProactiveNotifier.setAiSummaryEnabled(ctx, next)
                },
            ) {
                KoraStyleSwitch(
                    checked = aiSummaryOn,
                    onCheckedChange = { next ->
                        aiSummaryOn = next
                        KoraProactiveNotifier.setAiSummaryEnabled(ctx, next)
                    },
                )
            }
            ListRow(
                icon = KoraIcons.Sound,
                title = "Auto-read apps",
                onClick = onOpenFreeTtsApps,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    RowValue(
                        if (allowedSpeakApps.isEmpty()) "Off" else "${allowedSpeakApps.size} on",
                        if (allowedSpeakApps.isEmpty()) ValueTone.Plain else ValueTone.Link,
                    )
                    Box(
                        modifier = Modifier
                            .size(28.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .background(c.surface)
                            .border(0.5.dp, c.hair, RoundedCornerShape(8.dp)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = "\u00BB",
                            color = c.ink2,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                }
            }
        }

        Spacer(Modifier.height(14.dp))

        GroupCard {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(12.dp),
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(c.bg)
                        .border(0.5.dp, c.hair, RoundedCornerShape(12.dp))
                        .padding(horizontal = 14.dp, vertical = 11.dp),
                ) {
                    if (query.isEmpty()) {
                        Text("Search saved messages", color = c.ink3, fontSize = 13.5.sp)
                    }
                    BasicTextField(
                        value = query,
                        onValueChange = { query = it },
                        singleLine = true,
                        textStyle = TextStyle(color = c.ink, fontSize = 13.5.sp),
                        cursorBrush = SolidColor(c.accent),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }

                Spacer(Modifier.height(10.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    ActionPill(label = "Refresh", textColor = c.accent, onClick = { refresh() })
                    if (notices.isNotEmpty()) {
                        var confirmClearInbox by remember { mutableStateOf(false) }
                        ActionPill(
                            label = "Clear history",
                            textColor = c.warn,
                            onClick = { confirmClearInbox = true },
                        )
                        if (confirmClearInbox) {
                            androidx.compose.material3.AlertDialog(
                                onDismissRequest = { confirmClearInbox = false },
                                title = { Text("Clear notification history?") },
                                text = { Text("All saved notification history will be removed.") },
                                confirmButton = {
                                    androidx.compose.material3.TextButton(
                                        onClick = {
                                            KoraNoticeInbox.clearAll(ctx)
                                            refresh()
                                            confirmClearInbox = false
                                        },
                                    ) { Text("Clear", color = c.bad) }
                                },
                                dismissButton = {
                                    androidx.compose.material3.TextButton(
                                        onClick = { confirmClearInbox = false },
                                    ) { Text("Cancel") }
                                },
                            )
                        }
                    }
                    ActionPill(
                        label = if (inboxExpanded) "Hide \u25BE" else "All \u25B8",
                        textColor = c.ink,
                        modifier = Modifier.weight(1f),
                        onClick = { inboxExpanded = !inboxExpanded },
                    )
                }

                Spacer(Modifier.height(10.dp))

                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 2.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = if (inboxExpanded) "Saved Inbox (All)" else "Saved Inbox (Latest)",
                        color = c.ink2,
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        text = "${filtered.size} saved (48h)",
                        color = c.ink3,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                    )
                }

                Spacer(Modifier.height(6.dp))
                Box(modifier = Modifier.fillMaxWidth().height(0.5.dp).background(c.hair))

                if (visibleInbox.isEmpty()) {
                    Text(
                        text = if (query.isNotBlank()) "No matches for \"${query.trim()}\"" else "No saved notifications yet.",
                        color = c.ink3,
                        fontSize = 12.5.sp,
                        modifier = Modifier.padding(horizontal = 2.dp, vertical = 14.dp),
                    )
                } else {
                    visibleInbox.forEachIndexed { idx, n ->
                        val isLive = n.key in activeKeys
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 2.dp, vertical = 10.dp),
                            verticalArrangement = Arrangement.spacedBy(3.dp),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = n.title.ifBlank { n.pkg.substringAfterLast('.') },
                                    color = c.ink,
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f),
                                )
                                Text(
                                    text = "${if (isLive) "Live · " else ""}${fmt.format(Date(n.timeMs))}",
                                    color = if (isLive) c.accent else c.ink3,
                                    fontSize = 11.sp,
                                    modifier = Modifier.padding(start = 8.dp),
                                )
                            }
                            if (n.text.isNotBlank()) {
                                Text(
                                    text = n.text,
                                    color = c.ink2,
                                    fontSize = 12.5.sp,
                                    lineHeight = 17.sp,
                                    maxLines = 4,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            Text(
                                text = n.pkg,
                                color = c.ink3,
                                fontSize = 10.5.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        if (idx < visibleInbox.lastIndex) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(0.5.dp)
                                    .background(c.hair),
                            )
                        }
                    }
                }
            }
        }
        Spacer(Modifier.height(24.dp))
    }
}

@Composable
private fun ActionPill(
    label: String,
    textColor: androidx.compose.ui.graphics.Color,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val c = KoraUi.colors
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(10.dp))
            .background(c.bg)
            .border(0.5.dp, c.hair, RoundedCornerShape(10.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 7.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(text = label, color = textColor, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
    }
}
