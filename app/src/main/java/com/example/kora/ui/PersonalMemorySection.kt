package com.example.kora.ui

import androidx.compose.foundation.BorderStroke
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Psychology
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.kora.core.PersonalMemory
import com.example.kora.ui.components.GroupCard
import com.example.kora.ui.components.GroupLabel
import com.example.kora.ui.components.ListRow
import com.example.kora.ui.components.PageScaffold
import com.example.kora.ui.components.RowChevron
import com.example.kora.ui.components.RowValue
import com.example.kora.ui.components.ValueTone
import com.example.kora.ui.theme.KoraIcons
import com.example.kora.ui.theme.KoraUi

/** Single compact Settings entry for "Personal memory" -> opens PersonalMemoryScreen. */
@Composable
fun PersonalMemorySection(onClick: () -> Unit, first: Boolean = true) {
    val ctx = LocalContext.current
    val c = KoraUi.colors
    LaunchedEffect(Unit) {
        PersonalMemory.ensureLoaded(ctx)
        PersonalMemory.retryRestoreIfEmpty(ctx)
    }
    val entries by PersonalMemory.entries.collectAsState()
    val boxAlpha = if (c.isDark) 0.18f else 0.13f
    val accent = Color(0xFF06B6D4)

    ListRow(
        icon = Icons.Rounded.Psychology,
        title = "Personal memory",
        first = first,
        iconTint = accent,
        iconBg = accent.copy(alpha = boxAlpha),
        onClick = onClick,
    ) {
        RowValue(
            if (entries.isEmpty()) "Empty" else "${entries.size} saved",
            ValueTone.Plain,
        )
        RowChevron()
    }
}

/** Full-screen Personal Memory manager (add, edit, delete, clear all). */
@Composable
fun PersonalMemoryScreen(onBack: () -> Unit) {
    val ctx = LocalContext.current
    val c = KoraUi.colors
    LaunchedEffect(Unit) {
        PersonalMemory.ensureLoaded(ctx)
        PersonalMemory.retryRestoreIfEmpty(ctx)
    }
    val entries by PersonalMemory.entries.collectAsState()
    var editingKey by remember { mutableStateOf<String?>(null) }
    var addingNew by remember { mutableStateOf(false) }
    var draftKey by remember { mutableStateOf("") }
    var draftVal by remember { mutableStateOf("") }
    var confirmClear by remember { mutableStateOf(false) }
    var confirmDeleteKey by remember { mutableStateOf<String?>(null) }

    val boxAlpha = if (c.isDark) 0.18f else 0.13f
    val accent = Color(0xFF06B6D4)
    val list = entries.entries.toList()
    var expandedFacts by remember { mutableStateOf(false) }
    val visibleList = if (expandedFacts) list else list.take(5)

    PageScaffold("Memory", onBack) {
        GroupLabel("Actions")
        GroupCard {
            ListRow(
                icon = Icons.Rounded.Add,
                title = "Add memory",
                first = true,
                iconTint = Color(0xFF10B981),
                iconBg = Color(0xFF10B981).copy(alpha = boxAlpha),
                onClick = {
                    draftKey = ""
                    draftVal = ""
                    addingNew = true
                },
            ) { RowChevron() }
            if (list.isNotEmpty()) {
                ListRow(
                    icon = KoraIcons.Trash,
                    title = "Clear all memory",
                    iconTint = Color(0xFFEF4444),
                    iconBg = Color(0xFFEF4444).copy(alpha = boxAlpha),
                    onClick = { confirmClear = true },
                ) {
                    RowValue("${list.size} saved", ValueTone.Warn)
                    RowChevron()
                }
            }
        }

        GroupLabel("Saved facts")
        val indigoBorder = Color(0xFF6366F1)

        if (list.isNotEmpty()) {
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
                        text = "Saved = ${list.size}",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = c.ink,
                    )
                }

                if (list.size > 5) {
                    Box(
                        modifier = Modifier
                            .border(1.5.dp, indigoBorder.copy(alpha = 0.40f), RoundedCornerShape(10.dp))
                            .clickable { expandedFacts = !expandedFacts }
                            .padding(horizontal = 14.dp, vertical = 7.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = if (expandedFacts) "Hide \u25BE" else "All \u25B8",
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = indigoBorder,
                        )
                    }
                }
            }
            Spacer(Modifier.height(6.dp))
        }

        GroupCard {
            if (list.isEmpty()) {
                ListRow(
                    icon = Icons.Rounded.Psychology,
                    title = "No memories yet",
                    first = true,
                    iconTint = accent,
                    iconBg = accent.copy(alpha = boxAlpha),
                    onClick = null,
                ) {}
            } else {
                visibleList.forEachIndexed { idx, (k, v) ->
                    ListRow(
                        icon = Icons.Rounded.Psychology,
                        title = k.replace('_', ' ').replaceFirstChar { it.uppercaseChar() },
                        subtitle = v,
                        first = idx == 0,
                        iconTint = accent,
                        iconBg = accent.copy(alpha = boxAlpha),
                        onClick = {
                            draftKey = k
                            draftVal = v
                            editingKey = k
                        },
                    ) {
                        RowValue("Edit", ValueTone.Plain)
                        RowChevron()
                    }
                }
            }
        }

        Spacer(Modifier.height(24.dp))
    }

    if (addingNew || editingKey != null) {
        val isEdit = editingKey != null
        PersonalMemoryEditorDialog(
            isEdit = isEdit,
            draftKey = draftKey,
            draftVal = draftVal,
            onKeyChange = { if (!isEdit) draftKey = it },
            onValChange = { draftVal = it },
            onSave = {
                PersonalMemory.save(ctx, draftKey, draftVal)
                addingNew = false
                editingKey = null
            },
            onDelete = if (isEdit) {
                {
                    confirmDeleteKey = editingKey
                }
            } else null,
            onDismiss = {
                addingNew = false
                editingKey = null
            },
        )
    }

    confirmDeleteKey?.let { targetKey ->
        PersonalMemoryDeleteDialog(
            keyToDelete = targetKey,
            onConfirmDelete = {
                PersonalMemory.delete(ctx, targetKey)
                confirmDeleteKey = null
                editingKey = null
            },
            onDismiss = { confirmDeleteKey = null },
        )
    }

    if (confirmClear) {
        PersonalMemoryClearDialog(
            factCount = list.size,
            onConfirmClear = {
                PersonalMemory.clear(ctx)
                confirmClear = false
            },
            onDismiss = { confirmClear = false },
        )
    }
}

@Composable
private fun PersonalMemoryEditorDialog(
    isEdit: Boolean,
    draftKey: String,
    draftVal: String,
    onKeyChange: (String) -> Unit,
    onValChange: (String) -> Unit,
    onSave: () -> Unit,
    onDelete: (() -> Unit)?,
    onDismiss: () -> Unit,
) {
    val c = KoraUi.colors
    val cardBg = if (c.isDark) Color(0xFF1C1C1E) else Color.White
    val themeColor = if (isEdit) Color(0xFF06B6D4) else Color(0xFF10B981)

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
            // Header
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .size(38.dp)
                            .clip(RoundedCornerShape(11.dp))
                            .background(themeColor.copy(alpha = if (c.isDark) 0.18f else 0.13f)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            if (isEdit) Icons.Rounded.Psychology else Icons.Rounded.Add,
                            contentDescription = null,
                            tint = themeColor,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                    Column {
                        Text(
                            text = if (isEdit) "Edit memory" else "Add memory",
                            fontSize = 17.sp,
                            fontWeight = FontWeight.Bold,
                            color = c.ink,
                        )
                        Text(
                            text = if (isEdit) "Update saved preference" else "Save a new fact for Kora",
                            fontSize = 12.5.sp,
                            color = c.ink2,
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

            // TextFields
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        text = "Topic / Key",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = c.ink2,
                    )
                    OutlinedTextField(
                        value = draftKey,
                        onValueChange = onKeyChange,
                        enabled = !isEdit,
                        placeholder = { Text("e.g. user_name or favorite_music", fontSize = 13.sp, color = c.ink3) },
                        singleLine = true,
                        shape = RoundedCornerShape(12.dp),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = c.accent,
                            unfocusedBorderColor = c.hair,
                            disabledBorderColor = c.hair.copy(alpha = 0.5f),
                            disabledTextColor = c.ink2,
                            focusedContainerColor = c.fill,
                            unfocusedContainerColor = c.fill,
                        ),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }

                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        text = "Fact / Value",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = c.ink2,
                    )
                    OutlinedTextField(
                        value = draftVal,
                        onValueChange = onValChange,
                        placeholder = { Text("e.g. Prefers dark mode and jazz music", fontSize = 13.sp, color = c.ink3) },
                        minLines = 2,
                        maxLines = 4,
                        shape = RoundedCornerShape(12.dp),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = c.accent,
                            unfocusedBorderColor = c.hair,
                            focusedContainerColor = c.fill,
                            unfocusedContainerColor = c.fill,
                        ),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }

            // Action Buttons Row
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (isEdit) {
                    if (onDelete != null) {
                        OutlinedButton(
                            onClick = onDelete,
                            modifier = Modifier
                                .weight(1f)
                                .height(44.dp),
                            shape = RoundedCornerShape(12.dp),
                            border = BorderStroke(1.dp, Color(0xFFEF4444).copy(alpha = 0.5f)),
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = Color(0xFFEF4444)),
                        ) {
                            Text("Delete", fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold, color = Color(0xFFEF4444))
                        }
                    }

                    val canSave = draftKey.isNotBlank() && draftVal.isNotBlank()
                    Button(
                        onClick = onSave,
                        enabled = canSave,
                        modifier = Modifier
                            .weight(1f)
                            .height(44.dp),
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = c.accent,
                            contentColor = Color.White,
                            disabledContainerColor = c.accent.copy(alpha = 0.4f),
                            disabledContentColor = Color.White.copy(alpha = 0.6f),
                        ),
                    ) {
                        Text("Update", fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold, color = Color.White)
                    }
                } else {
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

                    val canSave = draftKey.isNotBlank() && draftVal.isNotBlank()
                    Button(
                        onClick = onSave,
                        enabled = canSave,
                        modifier = Modifier
                            .weight(1f)
                            .height(44.dp),
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = c.accent,
                            contentColor = Color.White,
                            disabledContainerColor = c.accent.copy(alpha = 0.4f),
                            disabledContentColor = Color.White.copy(alpha = 0.6f),
                        ),
                    ) {
                        Text("Save", fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold, color = Color.White)
                    }
                }
            }
        }
    }
}

@Composable
private fun PersonalMemoryClearDialog(
    factCount: Int,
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
                        text = "Clear all memory?",
                        fontSize = 17.sp,
                        fontWeight = FontWeight.Bold,
                        color = c.ink,
                    )
                    Text(
                        text = "Forget all $factCount saved facts about you",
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
                    Text("Cancel", fontSize = 13.sp, fontWeight = FontWeight.Medium)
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
                    Text("Clear All", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }
}

@Composable
private fun PersonalMemoryDeleteDialog(
    keyToDelete: String,
    onConfirmDelete: () -> Unit,
    onDismiss: () -> Unit,
) {
    val c = KoraUi.colors
    val cardBg = if (c.isDark) Color(0xFF1C1C1E) else Color.White
    val redColor = Color(0xFFEF4444)
    val displayKey = keyToDelete.replace('_', ' ').replaceFirstChar { it.uppercaseChar() }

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
                        text = "Delete memory?",
                        fontSize = 17.sp,
                        fontWeight = FontWeight.Bold,
                        color = c.ink,
                    )
                    Text(
                        text = "Forget saved fact: \"$displayKey\"",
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
                    onClick = onConfirmDelete,
                    modifier = Modifier
                        .weight(1f)
                        .height(44.dp),
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = redColor,
                        contentColor = Color.White,
                    ),
                ) {
                    Text("Delete", fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold, color = Color.White)
                }
            }
        }
    }
}
