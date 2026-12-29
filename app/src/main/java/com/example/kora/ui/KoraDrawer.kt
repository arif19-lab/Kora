package com.example.kora.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import android.os.Build
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Archive
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Checklist
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.PushPin
import androidx.compose.material.icons.rounded.Unarchive
import androidx.compose.ui.draw.blur
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.toSize
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.kora.core.KoraConfig
import com.example.kora.core.KoraPermissionStatus
import com.example.kora.live.HomeChatSession
import com.example.kora.live.TranscriptEntry
import com.example.kora.ui.avatar.MikoMeshAvatar
import com.example.kora.ui.theme.KoraIcons
import com.example.kora.ui.theme.KoraUi

private val ShortcutShape = RoundedCornerShape(14.dp)

/** Exact Mika-style sidebar drawer: Logo header, 3 shortcut cards, search, clean Recents with long-press menu (Pin/Archive/Rename/Delete), footer Settings + live dot. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun KoraDrawer(
    config: KoraConfig,
    perms: KoraPermissionStatus,
    transcript: List<TranscriptEntry>,
    sessions: List<HomeChatSession.SavedChat> = emptyList(),
    activeSessionId: String? = null,
    onOpenSession: (String) -> Unit = {},
    onDeleteSession: (String) -> Unit = {},
    onNewChat: () -> Unit,
    onStartCall: () -> Unit,
    onOpenPhoneControl: () -> Unit,
    onOpenSettings: () -> Unit,
) {
    val c = KoraUi.colors
    val ready = config.isReady && perms.accessibilityRunning && perms.micAllowed

    var menuSession by remember { mutableStateOf<HomeChatSession.SavedChat?>(null) }
    var menuBounds by remember { mutableStateOf(Rect.Zero) }
    var selecting by remember { mutableStateOf(false) }
    var selectedIds by remember { mutableStateOf<Set<String>>(emptySet()) }
    var deleteSession by remember { mutableStateOf<HomeChatSession.SavedChat?>(null) }
    var renameSession by remember { mutableStateOf<HomeChatSession.SavedChat?>(null) }
    var renameDraft by remember { mutableStateOf("") }
    var searchQuery by remember { mutableStateOf("") }
    var showArchived by remember { mutableStateOf(false) }
    val haptic = LocalHapticFeedback.current
    val blurModifier = if (menuSession != null && Build.VERSION.SDK_INT >= 31) Modifier.blur(14.dp) else Modifier

    Box(
        modifier = Modifier
            .width(304.dp)
            .fillMaxHeight()
            .background(c.bg),
    ) {
        Column(modifier = Modifier.fillMaxHeight().then(blurModifier)) {
            // Header: Small live MeshAvatar + Kora + boxed New chat button
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 18.dp, end = 16.dp, top = 14.dp, bottom = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(34.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .border(1.5.dp, c.accent, RoundedCornerShape(10.dp)),
                    contentAlignment = Alignment.Center,
                ) {
                    MikoMeshAvatar(
                        speaking = false,
                        audioLevel = 0f,
                        modifier = Modifier.size(34.dp),
                    )
                }
                Text(
                    text = "Kora",
                    color = c.ink,
                    fontSize = 17.sp,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier.weight(1f),
                )
                if (selecting) {
                    Text(
                        text = "Cancel",
                        color = c.ink2,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .clickable {
                                selecting = false
                                selectedIds = emptySet()
                            }
                            .padding(horizontal = 8.dp, vertical = 6.dp),
                    )
                } else {
                    Box(
                        modifier = Modifier
                            .size(36.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(c.fill)
                            .border(1.dp, c.hair, RoundedCornerShape(10.dp))
                            .clickable(onClick = onNewChat),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(KoraIcons.New, contentDescription = "New chat", tint = c.ink, modifier = Modifier.size(18.dp))
                    }
                }
            }

            // Exact Mika 3 equal-width shortcut cards (70dp tall, 14dp radius, icon top-left, label bottom-left)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                DrawerShortcutCard(
                    icon = KoraIcons.Handset,
                    label = "Call",
                    onClick = onStartCall,
                    modifier = Modifier.weight(1f),
                )
                DrawerShortcutCard(
                    icon = KoraIcons.Hand,
                    label = "Control",
                    onClick = onOpenPhoneControl,
                    modifier = Modifier.weight(1f),
                )
                DrawerShortcutCard(
                    icon = KoraIcons.Spark,
                    label = "Model",
                    onClick = onOpenSettings,
                    modifier = Modifier.weight(1f),
                )
            }

            val archivedCount = sessions.count { it.archived }
            val visibleSessions = sessions.filter { s ->
                (if (showArchived) s.archived else !s.archived) &&
                    (searchQuery.isBlank() || s.title.contains(searchQuery.trim(), ignoreCase = true) ||
                        s.messages.any { it.text.contains(searchQuery.trim(), ignoreCase = true) })
            }

            if (sessions.isNotEmpty() && !showArchived) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 6.dp)
                        .height(40.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(c.fill)
                        .border(0.5.dp, c.hair, RoundedCornerShape(12.dp))
                        .padding(horizontal = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Box(modifier = Modifier.weight(1f)) {
                        if (searchQuery.isEmpty()) {
                            Text("Search chats...", color = c.ink3, fontSize = 13.sp, maxLines = 1)
                        }
                        BasicTextField(
                            value = searchQuery,
                            onValueChange = { searchQuery = it },
                            singleLine = true,
                            textStyle = TextStyle(color = c.ink, fontSize = 13.sp),
                            cursorBrush = SolidColor(c.accent),
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                    if (searchQuery.isNotEmpty()) {
                        Text(
                            text = "×",
                            color = c.ink3,
                            fontSize = 16.sp,
                            modifier = Modifier.clickable { searchQuery = "" }.padding(horizontal = 4.dp),
                        )
                    }
                }
            }

            // Recents header (+ Archived toggle just like Mika)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 20.dp, end = 16.dp, top = 12.dp, bottom = 6.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = if (showArchived) "Archived" else "Recent",
                    color = c.ink3,
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.Medium,
                )
                if (showArchived || archivedCount > 0) {
                    Text(
                        text = if (showArchived) "Back" else "Archived ($archivedCount)",
                        color = c.accent,
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .clickable { showArchived = !showArchived }
                            .padding(horizontal = 6.dp, vertical = 2.dp),
                    )
                }
            }

            val timeFmt = remember { java.text.SimpleDateFormat("HH:mm", java.util.Locale.getDefault()) }
            if (visibleSessions.isEmpty()) {
                Text(
                    text = when {
                        showArchived -> "No archived chats"
                        searchQuery.isNotBlank() -> "No matching chats"
                        else -> "No conversations yet"
                    },
                    color = c.ink3,
                    fontSize = 13.5.sp,
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp),
                )
                Spacer(Modifier.weight(1f))
            } else {
                LazyColumn(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    items(visibleSessions, key = { it.id }) { session ->
                        val isActive = session.id == activeSessionId
                        val isSelected = session.id in selectedIds
                        val rowBounds = remember { mutableStateOf(Rect.Zero) }
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .onGloballyPositioned { rowBounds.value = Rect(it.positionInWindow(), it.size.toSize()) }
                                .clip(RoundedCornerShape(12.dp))
                                .background(if (isActive && !selecting) c.fill else androidx.compose.ui.graphics.Color.Transparent)
                                .combinedClickable(
                                    onClick = {
                                        if (selecting) {
                                            selectedIds = if (isSelected) selectedIds - session.id else selectedIds + session.id
                                        } else {
                                            onOpenSession(session.id)
                                        }
                                    },
                                    onLongClick = {
                                        if (!selecting) {
                                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                            menuBounds = rowBounds.value
                                            menuSession = session
                                        }
                                    },
                                )
                                .padding(horizontal = 12.dp, vertical = 11.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            if (selecting) {
                                Box(
                                    modifier = Modifier
                                        .size(20.dp)
                                        .clip(CircleShape)
                                        .background(if (isSelected) c.accent else androidx.compose.ui.graphics.Color.Transparent)
                                        .border(1.5.dp, if (isSelected) c.accent else c.hair, CircleShape),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    if (isSelected) {
                                        Icon(Icons.Rounded.Check, null, tint = c.onAccent, modifier = Modifier.size(13.dp))
                                    }
                                }
                            }
                            if (session.pinned) {
                                Icon(
                                    imageVector = Icons.Rounded.PushPin,
                                    contentDescription = "Pinned",
                                    tint = c.ink3,
                                    modifier = Modifier.size(13.dp),
                                )
                            }
                            Text(
                                text = session.title,
                                color = c.ink,
                                fontSize = 14.sp,
                                fontWeight = if (isActive) FontWeight.SemiBold else FontWeight.Normal,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            Text(
                                text = timeFmt.format(java.util.Date(session.updatedAtMs)),
                                color = c.ink3,
                                fontSize = 11.sp,
                                maxLines = 1,
                                softWrap = false,
                            )
                        }
                    }
                }
            }

            // Exact Mika lifted-card floating context menu on long press
            menuSession?.let { target ->
                val timeLabel = timeFmt.format(java.util.Date(target.updatedAtMs))
                Dialog(
                    onDismissRequest = { menuSession = null },
                    properties = DialogProperties(usePlatformDefaultWidth = false),
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxHeight()
                            .fillMaxWidth()
                            .background(androidx.compose.ui.graphics.Color.Black.copy(alpha = 0.28f))
                            .clickable { menuSession = null },
                    ) {
                        Layout(
                            content = {
                                // Lifted row card
                                Row(
                                    modifier = Modifier
                                        .graphicsLayer { scaleX = 1.03f; scaleY = 1.03f }
                                        .shadow(10.dp, RoundedCornerShape(12.dp))
                                        .clip(RoundedCornerShape(12.dp))
                                        .background(c.surface)
                                        .border(0.5.dp, c.hair, RoundedCornerShape(12.dp))
                                        .padding(horizontal = 12.dp, vertical = 11.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(7.dp),
                                ) {
                                    if (target.pinned) {
                                        Icon(Icons.Rounded.PushPin, null, tint = c.ink3, modifier = Modifier.size(13.dp))
                                    }
                                    Text(
                                        text = target.title,
                                        color = c.ink,
                                        fontSize = 14.sp,
                                        fontWeight = FontWeight.Medium,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f),
                                    )
                                    Text(text = timeLabel, color = c.ink3, fontSize = 11.sp, maxLines = 1)
                                }
                                // Floating 220dp Mika MenuCard (exact Mika order & icons: Select / Pin / Archive / Rename / Delete)
                                Column(
                                    modifier = Modifier
                                        .width(220.dp)
                                        .shadow(12.dp, RoundedCornerShape(16.dp))
                                        .clip(RoundedCornerShape(16.dp))
                                        .background(c.surface)
                                        .border(0.5.dp, c.hair, RoundedCornerShape(16.dp)),
                                ) {
                                    DrawerMenuRow("Select", Icons.Rounded.Checklist, c.ink) {
                                        selecting = true
                                        selectedIds = setOf(target.id)
                                        menuSession = null
                                    }
                                    Box(Modifier.fillMaxWidth().height(0.5.dp).background(c.hair))
                                    if (!target.archived) {
                                        DrawerMenuRow(if (target.pinned) "Unpin" else "Pin", Icons.Rounded.PushPin, c.ink) {
                                            HomeChatSession.togglePin(target.id)
                                            menuSession = null
                                        }
                                        Box(Modifier.fillMaxWidth().height(0.5.dp).background(c.hair))
                                    }
                                    DrawerMenuRow(
                                        if (target.archived) "Unarchive" else "Archive",
                                        if (target.archived) Icons.Rounded.Unarchive else Icons.Rounded.Archive,
                                        c.ink,
                                    ) {
                                        HomeChatSession.toggleArchive(target.id)
                                        menuSession = null
                                    }
                                    Box(Modifier.fillMaxWidth().height(0.5.dp).background(c.hair))
                                    DrawerMenuRow("Rename", Icons.Rounded.Edit, c.ink) {
                                        renameDraft = target.title
                                        renameSession = target
                                        menuSession = null
                                    }
                                    Box(Modifier.fillMaxWidth().height(0.5.dp).background(c.hair))
                                    DrawerMenuRow("Delete", Icons.Rounded.DeleteOutline, c.bad) {
                                        deleteSession = target
                                        menuSession = null
                                    }
                                }
                            },
                            modifier = Modifier.fillMaxHeight().fillMaxWidth(),
                        ) { measurables, constraints ->
                            val w = constraints.maxWidth
                            val h = constraints.maxHeight
                            val rowW = menuBounds.width.toInt().coerceIn(180, w)
                            val lifted = measurables[0].measure(Constraints(minWidth = rowW, maxWidth = rowW))
                            val menuW = 220.dp.roundToPx().coerceAtMost(w)
                            val menu = measurables[1].measure(Constraints(minWidth = menuW, maxWidth = menuW))
                            val gap = 8.dp.roundToPx()
                            val safeTop = 48.dp.roundToPx()
                            val safeBottom = h - 48.dp.roundToPx()
                            val rowY = menuBounds.top.toInt().coerceIn(safeTop, (safeBottom - lifted.height).coerceAtLeast(safeTop))
                            val menuY = if (rowY + lifted.height + gap + menu.height <= safeBottom) {
                                rowY + lifted.height + gap
                            } else {
                                (rowY - gap - menu.height).coerceAtLeast(safeTop)
                            }
                            val x = menuBounds.left.toInt().coerceIn(12.dp.roundToPx(), (w - rowW).coerceAtLeast(0))
                            val menuX = x.coerceIn(12.dp.roundToPx(), (w - menuW - 12.dp.roundToPx()).coerceAtLeast(0))
                            layout(w, h) {
                                lifted.place(x, rowY)
                                menu.place(menuX, menuY)
                            }
                        }
                    }
                }
            }

            deleteSession?.let { target ->
                AlertDialog(
                    onDismissRequest = { deleteSession = null },
                    containerColor = c.surface,
                    shape = RoundedCornerShape(18.dp),
                    title = { Text("Delete chat?", color = c.ink, fontSize = 16.sp, fontWeight = FontWeight.SemiBold) },
                    text = {
                        Text(
                            "Delete \"${target.title}\"? This can't be undone.",
                            color = c.ink2,
                            fontSize = 14.sp,
                        )
                    },
                    confirmButton = {
                        TextButton(onClick = {
                            onDeleteSession(target.id)
                            deleteSession = null
                        }) {
                            Text("Delete", color = c.bad, fontWeight = FontWeight.SemiBold)
                        }
                    },
                    dismissButton = {
                        TextButton(onClick = { deleteSession = null }) {
                            Text("Cancel", color = c.ink3)
                        }
                    },
                )
            }

            renameSession?.let { target ->
                AlertDialog(
                    onDismissRequest = { renameSession = null },
                    containerColor = c.surface,
                    shape = RoundedCornerShape(18.dp),
                    title = { Text("Rename chat", color = c.ink, fontSize = 16.sp, fontWeight = FontWeight.SemiBold) },
                    text = {
                        OutlinedTextField(
                            value = renameDraft,
                            onValueChange = { renameDraft = it.take(60) },
                            singleLine = true,
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.fillMaxWidth(),
                        )
                    },
                    confirmButton = {
                        TextButton(onClick = {
                            HomeChatSession.renameSession(target.id, renameDraft)
                            renameSession = null
                        }) {
                            Text("Save", color = c.accent, fontWeight = FontWeight.SemiBold)
                        }
                    },
                    dismissButton = {
                        TextButton(onClick = { renameSession = null }) {
                            Text("Cancel", color = c.ink3)
                        }
                    },
                )
            }

            // Footer: Crisp high-contrast floating multi-select bar (Select all / Archive / Delete)
            if (selecting) {
                val allIds = visibleSessions.map { it.id }.toSet()
                val allSelected = allIds.isNotEmpty() && allIds.all { it in selectedIds }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 10.dp)
                        .shadow(10.dp, RoundedCornerShape(16.dp))
                        .clip(RoundedCornerShape(16.dp))
                        .background(c.surface)
                        .border(1.dp, c.hair, RoundedCornerShape(16.dp))
                        .padding(horizontal = 10.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(10.dp))
                            .background(c.accent.copy(alpha = 0.16f))
                            .border(1.dp, c.accent.copy(alpha = 0.45f), RoundedCornerShape(10.dp))
                            .clickable { selectedIds = if (allSelected) emptySet() else allIds }
                            .padding(vertical = 9.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = if (allSelected) "None" else "Select all",
                            color = c.accent,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                        )
                    }
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(10.dp))
                            .background(c.fill)
                            .border(1.dp, c.hair, RoundedCornerShape(10.dp))
                            .clickable(enabled = selectedIds.isNotEmpty()) {
                                HomeChatSession.archiveSessions(selectedIds, archive = !showArchived)
                                selecting = false
                                selectedIds = emptySet()
                            }
                            .padding(vertical = 9.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = if (showArchived) "Restore" else "Archive",
                            color = if (selectedIds.isNotEmpty()) c.ink else c.ink3,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                        )
                    }
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(10.dp))
                            .background(if (selectedIds.isNotEmpty()) c.bad.copy(alpha = 0.18f) else c.fill)
                            .border(1.dp, if (selectedIds.isNotEmpty()) c.bad.copy(alpha = 0.50f) else c.hair, RoundedCornerShape(10.dp))
                            .clickable(enabled = selectedIds.isNotEmpty()) {
                                HomeChatSession.deleteSessions(selectedIds)
                                selecting = false
                                selectedIds = emptySet()
                            }
                            .padding(vertical = 9.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = "Delete${if (selectedIds.isNotEmpty()) " (${selectedIds.size})" else ""}",
                            color = if (selectedIds.isNotEmpty()) c.bad else c.ink3,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                        )
                    }
                }
            } else {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    modifier = Modifier
                        .height(46.dp)
                        .clip(ShortcutShape)
                        .clickable(onClick = onOpenSettings)
                        .padding(horizontal = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .size(32.dp)
                            .clip(CircleShape)
                            .background(c.fill),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(KoraIcons.Gear, contentDescription = null, tint = c.ink, modifier = Modifier.size(18.dp))
                    }
                    Text(text = "Settings", color = c.ink, fontSize = 15.5.sp)
                }

                Row(
                    modifier = Modifier
                        .height(46.dp)
                        .padding(horizontal = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .size(6.dp)
                            .background(if (ready) c.ok else c.warn, CircleShape),
                    )
                    Text(
                        text = if (ready) "Ready" else "Setup needed",
                        color = if (ready) c.ink3 else c.warn,
                        fontSize = 12.sp,
                    )
                }
            }
            }
        }
    }
}

@Composable
private fun DrawerShortcutCard(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val c = KoraUi.colors
    Column(
        modifier = modifier
            .height(70.dp)
            .clip(ShortcutShape)
            .background(c.fill)
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 11.dp),
        verticalArrangement = Arrangement.SpaceBetween,
    ) {
        Icon(icon, contentDescription = null, tint = c.ink, modifier = Modifier.size(21.dp))
        Text(text = label, color = c.ink, fontSize = 12.sp, maxLines = 1)
    }
}

@Composable
private fun DrawerMenuRow(
    label: String,
    icon: ImageVector,
    color: androidx.compose.ui.graphics.Color,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            color = color,
            fontSize = 15.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = color,
            modifier = Modifier.padding(start = 12.dp).size(19.dp),
        )
    }
}
