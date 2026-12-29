package com.example.kora.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Psychology
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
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

/** Single compact Settings entry under "Personal memory" -> opens PersonalMemoryScreen. */
@Composable
fun PersonalMemorySection(onClick: () -> Unit) {
    val ctx = LocalContext.current
    val c = KoraUi.colors
    LaunchedEffect(Unit) {
        PersonalMemory.ensureLoaded(ctx)
        PersonalMemory.retryRestoreIfEmpty(ctx)
    }
    val entries by PersonalMemory.entries.collectAsState()
    val boxAlpha = if (c.isDark) 0.18f else 0.13f
    val accent = Color(0xFF06B6D4)

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        GroupLabel("Personal memory")
        GroupCard {
            ListRow(
                icon = Icons.Rounded.Psychology,
                title = "Memory",
                subtitle = "Auto-learned facts & preferences",
                first = true,
                iconTint = accent,
                iconBg = accent.copy(alpha = boxAlpha),
                onClick = onClick,
            ) {
                RowValue(
                    if (entries.isEmpty()) "Empty" else "${entries.size} saved",
                    if (entries.isEmpty()) ValueTone.Plain else ValueTone.Ok,
                )
                RowChevron()
            }
        }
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

    val boxAlpha = if (c.isDark) 0.18f else 0.13f
    val accent = Color(0xFF06B6D4)
    val list = entries.entries.toList()

    PageScaffold("Memory", onBack) {
        GroupLabel("Actions")
        GroupCard {
            ListRow(
                icon = Icons.Rounded.Add,
                title = "Add memory",
                subtitle = "Manually save a fact for Kora",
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
                    subtitle = "Forget all ${list.size} saved fact${if (list.size == 1) "" else "s"}",
                    iconTint = Color(0xFFEF4444),
                    iconBg = Color(0xFFEF4444).copy(alpha = boxAlpha),
                    onClick = { confirmClear = true },
                ) {}
            }
        }

        GroupLabel("Saved facts · ${list.size}")
        GroupCard {
            if (list.isEmpty()) {
                ListRow(
                    icon = Icons.Rounded.Psychology,
                    title = "No memories yet",
                    subtitle = "Talk to Kora — important facts are learned automatically",
                    first = true,
                    iconTint = accent,
                    iconBg = accent.copy(alpha = boxAlpha),
                    onClick = null,
                ) {}
            } else {
                list.forEachIndexed { idx, (k, v) ->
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
        AlertDialog(
            onDismissRequest = {
                addingNew = false
                editingKey = null
            },
            title = { Text(if (isEdit) "Edit memory" else "Add memory") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(
                        value = draftKey,
                        onValueChange = { if (!isEdit) draftKey = it },
                        enabled = !isEdit,
                        label = { Text("Key (e.g. user_name)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = draftVal,
                        onValueChange = { draftVal = it },
                        label = { Text("Value") },
                        maxLines = 4,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            },
            confirmButton = {
                TextButton(
                    enabled = draftKey.isNotBlank() && draftVal.isNotBlank(),
                    onClick = {
                        PersonalMemory.save(ctx, draftKey, draftVal)
                        addingNew = false
                        editingKey = null
                    },
                ) { Text("Save") }
            },
            dismissButton = {
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    if (isEdit) {
                        TextButton(
                            onClick = {
                                editingKey?.let { PersonalMemory.delete(ctx, it) }
                                editingKey = null
                            },
                        ) { Text("Delete", color = Color(0xFFEF4444)) }
                    }
                    TextButton(
                        onClick = {
                            addingNew = false
                            editingKey = null
                        },
                    ) { Text("Cancel") }
                }
            },
        )
    }

    if (confirmClear) {
        AlertDialog(
            onDismissRequest = { confirmClear = false },
            title = { Text("Clear all personal memory?") },
            text = { Text("Kora will forget all ${list.size} saved facts about you.") },
            confirmButton = {
                TextButton(onClick = {
                    PersonalMemory.clear(ctx)
                    confirmClear = false
                }) { Text("Clear", color = Color(0xFFEF4444)) }
            },
            dismissButton = {
                TextButton(onClick = { confirmClear = false }) { Text("Cancel") }
            },
        )
    }
}
