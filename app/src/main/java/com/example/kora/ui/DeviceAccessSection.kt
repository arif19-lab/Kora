package com.example.kora.ui

import android.app.KeyguardManager
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.input.pointer.pointerInput
import kotlin.math.hypot
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.SecureFlagPolicy
import com.example.kora.core.DeviceAccessSettings
import com.example.kora.core.device.CredentialKind
import com.example.kora.core.device.DeviceCredential
import com.example.kora.device.CredentialUnlock
import com.example.kora.ui.components.GroupCard
import com.example.kora.ui.components.GroupLabel
import com.example.kora.ui.components.ListRow
import com.example.kora.ui.components.RowChevron
import com.example.kora.ui.components.RowValue
import com.example.kora.ui.components.SegmentedControl
import com.example.kora.ui.components.ValueTone
import com.example.kora.ui.theme.KoraIcons
import com.example.kora.ui.theme.KoraUi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * UI Component for Device Access & Lockscreen Credentials Settings.
 * Styled to match Kora's native Settings design system (GroupLabel, GroupCard, ListRow, KoraStyleSwitch).
 */
@Composable
fun DeviceAccessSection(settings: DeviceAccessSettings, localTasks: Boolean = false) {
    val config by settings.config.collectAsState()
    val scope = rememberCoroutineScope()
    val c = KoraUi.colors
    var editing by remember { mutableStateOf(false) }
    var confirmClear by remember { mutableStateOf(false) }
    var kind by remember { mutableStateOf(CredentialKind.Pin) }
    var value by remember { mutableStateOf("") }
    var repeat by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    var testRunning by remember { mutableStateOf(false) }
    var testStatus by remember { mutableStateOf("") }
    var testResult by remember { mutableStateOf<String?>(null) }
    var confirmDisableOff by remember { mutableStateOf(false) }
    val context = LocalContext.current

    fun change(action: () -> Unit, done: () -> Unit = {}) {
        if (busy) return
        busy = true
        failed = false
        scope.launch {
            try {
                withContext(Dispatchers.IO) { action() }
                done()
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (_: Exception) {
                failed = true
            } finally {
                busy = false
            }
        }
    }

    fun closeEditor() {
        value = ""
        repeat = ""
        editing = false
    }

    val deviceSecure = remember {
        runCatching { context.getSystemService(KeyguardManager::class.java)?.isDeviceSecure }.getOrNull() ?: true
    }
    val unsupported = deviceSecure && !CredentialUnlock.supported()
    val unlockEnabled = if (localTasks) config.localEnabled else config.enabled
    val missingRequiredCredential = unlockEnabled && deviceSecure && config.kind == null && !config.blocked && !unsupported

    GroupLabel(if (localTasks) "Lock screen" else "Remote access")
    GroupCard {
        val boxAlpha = if (c.isDark) 0.18f else 0.13f
        ListRow(
            icon = KoraIcons.Lock,
            title = if (localTasks) "Lock & unlock" else "Lock & unlock",
            first = true,
            iconTint = androidx.compose.ui.graphics.Color(0xFFF97316),
            iconBg = androidx.compose.ui.graphics.Color(0xFFF97316).copy(alpha = boxAlpha),
            onClick = {
                if (!busy) {
                    if (unlockEnabled) {
                        confirmDisableOff = true
                    } else {
                        change({ if (localTasks) settings.setLocalEnabled(true) else settings.setEnabled(true) })
                    }
                }
            },
        ) {
            KoraStyleSwitch(
                checked = unlockEnabled,
                onCheckedChange = { on ->
                    if (!busy) {
                        if (!on) {
                            confirmDisableOff = true
                        } else {
                            change({ if (localTasks) settings.setLocalEnabled(true) else settings.setEnabled(true) })
                        }
                    }
                },
            )
        }

        if (unlockEnabled) {
            val credentialValue = when {
                unsupported -> "N/A"
                config.blocked -> "Blocked"
                config.kind == CredentialKind.Pin -> "PIN"
                config.kind == CredentialKind.Password -> "Password"
                config.kind == CredentialKind.Pattern -> "Pattern"
                missingRequiredCredential -> "Set"
                else -> "None"
            }
            val credentialTone = when {
                unsupported || config.blocked || missingRequiredCredential || failed -> ValueTone.Warn
                config.kind != null -> ValueTone.Ok
                else -> ValueTone.Plain
            }

            ListRow(
                icon = KoraIcons.Keyboard,
                title = "Unlock credential",
                iconTint = androidx.compose.ui.graphics.Color(0xFF0EA5E9),
                iconBg = androidx.compose.ui.graphics.Color(0xFF0EA5E9).copy(alpha = boxAlpha),
                onClick = if (!unsupported && !busy) {
                    {
                        kind = config.kind ?: CredentialKind.Pin
                        editing = true
                    }
                } else {
                    null
                },
            ) {
                androidx.compose.foundation.layout.Row(
                    modifier = androidx.compose.ui.Modifier
                        .background(c.fill, RoundedCornerShape(8.dp))
                        .border(1.dp, c.hair, RoundedCornerShape(8.dp))
                        .padding(horizontal = 9.dp, vertical = 4.dp),
                    verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    RowValue(credentialValue, credentialTone)
                    if (!unsupported) RowChevron()
                }
            }

            if (config.kind != null && !unsupported) {
                ListRow(
                    icon = KoraIcons.Play,
                    title = "Test lock & unlock",
                    iconTint = androidx.compose.ui.graphics.Color(0xFF10B981),
                    iconBg = androidx.compose.ui.graphics.Color(0xFF10B981).copy(alpha = boxAlpha),
                    onClick = if (!busy && !testRunning) {
                        {
                            testRunning = true
                            testStatus = "Locking in 3 seconds..."
                            scope.launch {
                                try {
                                    kotlinx.coroutines.delay(3000)
                                    val service = com.example.kora.accessibility.KoraAccessibilityService.instance
                                    var locked = false
                                    if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.P && service != null) {
                                        locked = service.performGlobalAction(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_LOCK_SCREEN)
                                    }
                                    if (!locked) {
                                        com.example.kora.core.ShizukuHelper.runCommand("input keyevent 26")
                                    }
                                    kotlinx.coroutines.delay(2500)
                                    testStatus = "Unlocking device..."
                                    val startTime = System.currentTimeMillis()
                                    val deviceAccess = com.example.kora.KoraApp.instance.deviceAccess.access
                                    val res = withContext(Dispatchers.IO) { deviceAccess.unlockLocal() }
                                    val duration = System.currentTimeMillis() - startTime
                                    testResult = if (res.status == "unlocked") {
                                        val methodsText = if (res.activeMethods.isNotEmpty()) {
                                            "\n\nExact Execution Log:\n" + res.activeMethods.mapIndexed { i, line ->
                                                "${i + 1}. $line"
                                            }.joinToString("\n")
                                        } else ""
                                        "Success! Device unlocked in ${duration}ms.$methodsText"
                                    } else {
                                        val traceText = if (res.activeMethods.isNotEmpty()) {
                                            "\n\nExact Execution Log:\n" + res.activeMethods.mapIndexed { i, line ->
                                                "${i + 1}. $line"
                                            }.joinToString("\n")
                                        } else ""
                                        "Result: ${res.status}$traceText\nDiagnostics: ${res.keyguardDiagnostics.joinToString()}"
                                    }
                                } catch (_: Exception) {
                                    testResult = "Test failed with error."
                                } finally {
                                    testRunning = false
                                    testStatus = ""
                                }
                            }
                        }
                    } else null,
                ) {
                    if (testRunning) {
                        androidx.compose.material3.CircularProgressIndicator(
                            modifier = androidx.compose.ui.Modifier.size(16.dp),
                            strokeWidth = 2.dp,
                            color = c.accent,
                        )
                    } else {
                        androidx.compose.foundation.layout.Row(
                            verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            RowValue("Test", ValueTone.Link)
                            RowChevron()
                        }
                    }
                }

                ListRow(
                    icon = KoraIcons.Trash,
                    title = "Clear credential",
                    iconTint = androidx.compose.ui.graphics.Color(0xFFEF4444),
                    iconBg = androidx.compose.ui.graphics.Color(0xFFEF4444).copy(alpha = boxAlpha),
                    onClick = if (!busy && !testRunning) {
                        { confirmClear = true }
                    } else {
                        null
                    },
                ) {
                    androidx.compose.foundation.layout.Box(
                        modifier = androidx.compose.ui.Modifier
                            .background(c.bad.copy(alpha = 0.08f), RoundedCornerShape(8.dp))
                            .border(1.dp, c.bad.copy(alpha = 0.28f), RoundedCornerShape(8.dp))
                            .padding(horizontal = 10.dp, vertical = 4.dp),
                        contentAlignment = androidx.compose.ui.Alignment.Center,
                    ) {
                        Text(
                            text = "Clear",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = c.bad,
                        )
                    }
                }
            }
        }
    }

    if (confirmDisableOff) {
        LockUnlockDisableDialog(
            onConfirmDisable = {
                confirmDisableOff = false
                change(
                    action = {
                        if (localTasks) settings.setLocalEnabled(false) else settings.setEnabled(false)
                        settings.clearCredential()
                    },
                    done = {
                        closeEditor()
                        testResult = null
                        testRunning = false
                    },
                )
            },
            onDismiss = { confirmDisableOff = false },
        )
    }

    if (testResult != null) {
        AlertDialog(
            onDismissRequest = { testResult = null },
            containerColor = c.surface,
            titleContentColor = c.ink,
            textContentColor = c.ink2,
            shape = RoundedCornerShape(18.dp),
            title = {
                Text(
                    text = "Lock & Unlock Test Result",
                    fontSize = 17.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = c.ink,
                )
            },
            text = {
                Text(
                    text = testResult!!,
                    fontSize = 14.sp,
                    color = if (testResult!!.startsWith("Success")) c.ok else c.bad,
                )
            },
            confirmButton = {
                TextButton(onClick = { testResult = null }) {
                    Text("OK", fontWeight = FontWeight.SemiBold, color = c.accent)
                }
            },
        )
    }

    if (editing) {
        val keyboard = if (kind == CredentialKind.Pin) KeyboardType.NumberPassword else KeyboardType.Password
        val mismatch = repeat.isNotEmpty() && value != repeat
        val fieldColors = OutlinedTextFieldDefaults.colors(
            focusedBorderColor = c.accent,
            unfocusedBorderColor = c.hair,
            focusedLabelColor = c.accent,
            unfocusedLabelColor = c.ink2,
            focusedTextColor = c.ink,
            unfocusedTextColor = c.ink,
            cursorColor = c.accent,
        )

        AlertDialog(
            onDismissRequest = { if (!busy) closeEditor() },
            containerColor = c.surface,
            titleContentColor = c.ink,
            textContentColor = c.ink2,
            shape = RoundedCornerShape(18.dp),
            title = {
                Text(
                    text = "Unlock credential",
                    fontSize = 17.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = c.ink,
                )
            },
            text = {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    SegmentedControl(
                        options = listOf("PIN", "Password", "Pattern"),
                        selectedIndex = when (kind) {
                            CredentialKind.Pin -> 0
                            CredentialKind.Password -> 1
                            CredentialKind.Pattern -> 2
                        },
                        onSelect = { idx ->
                            if (!busy) {
                                kind = when (idx) {
                                    0 -> CredentialKind.Pin
                                    1 -> CredentialKind.Password
                                    else -> CredentialKind.Pattern
                                }
                                value = ""
                                repeat = ""
                            }
                        },
                    )

                    if (kind == CredentialKind.Pattern) {
                        val confirming = value.isNotEmpty() && repeat.isEmpty()
                        val confirmed = value.isNotEmpty() && value == repeat
                        Text(
                            text = when {
                                confirmed -> "Pattern confirmed (${value.length} dots). Tap Save."
                                mismatch -> "Patterns didn't match. Draw again."
                                confirming -> "Draw again to confirm"
                                else -> "Draw your unlock pattern (at least 4 dots)"
                            },
                            fontSize = 12.sp,
                            color = when {
                                confirmed -> c.ok
                                mismatch -> c.bad
                                else -> c.ink2
                            },
                        )
                        PatternInputGrid(
                            enabled = !busy,
                            accent = c.accent,
                            idleColor = c.ink3,
                            onPatternComplete = { drawn ->
                                if (drawn.length < 4) return@PatternInputGrid
                                if (value.isEmpty() || confirmed) {
                                    value = drawn
                                    repeat = ""
                                } else {
                                    repeat = drawn
                                }
                            },
                        )
                        if (value.isNotEmpty() || repeat.isNotEmpty()) {
                            TextButton(
                                onClick = {
                                    value = ""
                                    repeat = ""
                                },
                                enabled = !busy,
                            ) {
                                Text("Reset pattern", color = c.accent, fontSize = 12.sp)
                            }
                        }
                    } else {
                        OutlinedTextField(
                            value = value,
                            onValueChange = { if (!busy) value = it.take(64) },
                            modifier = Modifier.fillMaxWidth(),
                            enabled = !busy,
                            label = { Text(if (kind == CredentialKind.Pin) "Enter PIN" else "Enter Password") },
                            visualTransformation = PasswordVisualTransformation(),
                            keyboardOptions = KeyboardOptions(keyboardType = keyboard),
                            singleLine = true,
                            shape = RoundedCornerShape(12.dp),
                            colors = fieldColors,
                        )

                        OutlinedTextField(
                            value = repeat,
                            onValueChange = { if (!busy) repeat = it.take(64) },
                            modifier = Modifier.fillMaxWidth(),
                            enabled = !busy,
                            label = { Text("Confirm") },
                            isError = mismatch,
                            visualTransformation = PasswordVisualTransformation(),
                            keyboardOptions = KeyboardOptions(keyboardType = keyboard),
                            singleLine = true,
                            shape = RoundedCornerShape(12.dp),
                            colors = fieldColors,
                        )

                        Text(
                            text = if (kind == CredentialKind.Pin) {
                                "4–16 digit device PIN."
                            } else {
                                "4–64 character device password."
                            },
                            fontSize = 12.sp,
                            color = if (mismatch) c.bad else c.ink3,
                        )
                    }
                }
            },
            confirmButton = {
                val canSave = !busy && value == repeat && DeviceCredential.valid(kind, value.toCharArray())
                androidx.compose.material3.Button(
                    onClick = {
                        val k = kind
                        val v = value
                        change({ settings.setCredential(k, v) }, ::closeEditor)
                    },
                    enabled = canSave,
                    shape = RoundedCornerShape(10.dp),
                    colors = androidx.compose.material3.ButtonDefaults.buttonColors(
                        containerColor = c.accent,
                        contentColor = c.onAccent,
                        disabledContainerColor = c.fill,
                        disabledContentColor = c.ink3,
                    ),
                ) {
                    Text("Save", fontWeight = FontWeight.SemiBold)
                }
            },
            dismissButton = {
                androidx.compose.material3.OutlinedButton(
                    onClick = ::closeEditor,
                    enabled = !busy,
                    shape = RoundedCornerShape(10.dp),
                    border = androidx.compose.foundation.BorderStroke(1.dp, c.hair),
                ) {
                    Text("Cancel", color = c.ink2, fontWeight = FontWeight.Medium)
                }
            },
            properties = DialogProperties(securePolicy = SecureFlagPolicy.SecureOn),
        )
    }

    if (confirmClear) {
        CredentialClearDialog(
            onConfirmClear = {
                confirmClear = false
                change({ settings.clearCredential() })
            },
            onDismiss = { confirmClear = false },
        )
    }
}

@Composable
private fun PatternInputGrid(
    enabled: Boolean,
    accent: Color,
    idleColor: Color,
    onPatternComplete: (String) -> Unit,
) {
    val selected = remember { mutableStateListOf<Int>() }
    var dragPos by remember { mutableStateOf<Offset?>(null) }

    fun hitDot(pos: Offset, width: Float, height: Float): Int? {
        val side = minOf(width, height)
        val cell = side / 3f
        val left = (width - side) / 2f
        val top = (height - side) / 2f
        val radius = cell * 0.36f
        for (idx in 0..8) {
            val cx = left + ((idx % 3) + 0.5f) * cell
            val cy = top + ((idx / 3) + 0.5f) * cell
            if (hypot(pos.x - cx, pos.y - cy) <= radius) return idx
        }
        return null
    }

    Canvas(
        modifier = Modifier
            .fillMaxWidth()
            .aspectRatio(1f)
            .pointerInput(enabled) {
                if (!enabled) return@pointerInput
                detectDragGestures(
                    onDragStart = { start ->
                        selected.clear()
                        dragPos = start
                        hitDot(start, size.width.toFloat(), size.height.toFloat())?.let { selected.add(it) }
                    },
                    onDrag = { change, _ ->
                        change.consume()
                        val pos = change.position
                        dragPos = pos
                        hitDot(pos, size.width.toFloat(), size.height.toFloat())?.let { dot ->
                            if (dot !in selected) selected.add(dot)
                        }
                    },
                    onDragEnd = {
                        val drawn = selected.joinToString("")
                        dragPos = null
                        selected.clear()
                        onPatternComplete(drawn)
                    },
                    onDragCancel = {
                        dragPos = null
                        selected.clear()
                    },
                )
            },
    ) {
        val side = minOf(size.width, size.height)
        val cell = side / 3f
        val left = (size.width - side) / 2f
        val top = (size.height - side) / 2f
        fun centerOf(idx: Int) = Offset(
            left + ((idx % 3) + 0.5f) * cell,
            top + ((idx / 3) + 0.5f) * cell,
        )

        for (i in 1 until selected.size) {
            drawLine(
                color = accent.copy(alpha = 0.7f),
                start = centerOf(selected[i - 1]),
                end = centerOf(selected[i]),
                strokeWidth = 10f,
                cap = StrokeCap.Round,
            )
        }
        val activeDrag = dragPos
        if (selected.isNotEmpty() && activeDrag != null) {
            drawLine(
                color = accent.copy(alpha = 0.4f),
                start = centerOf(selected.last()),
                end = activeDrag,
                strokeWidth = 8f,
                cap = StrokeCap.Round,
            )
        }
        for (idx in 0..8) {
            val center = centerOf(idx)
            val active = idx in selected
            if (active) {
                drawCircle(color = accent.copy(alpha = 0.22f), radius = cell * 0.28f, center = center)
            }
            drawCircle(
                color = if (active) accent else idleColor.copy(alpha = 0.55f),
                radius = if (active) 14f else 10f,
                center = center,
            )
        }
    }
}

@Composable
private fun LockUnlockDisableDialog(
    onConfirmDisable: () -> Unit,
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
                        KoraIcons.Lock,
                        contentDescription = null,
                        tint = redColor,
                        modifier = Modifier.size(20.dp),
                    )
                }
                Column {
                    Text(
                        text = "Turn off lock & unlock?",
                        fontSize = 17.sp,
                        fontWeight = FontWeight.Bold,
                        color = c.ink,
                    )
                    Text(
                        text = "All saved credentials will be cleared",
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
                    onClick = onConfirmDisable,
                    modifier = Modifier
                        .weight(1f)
                        .height(44.dp),
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = redColor,
                        contentColor = Color.White,
                    ),
                ) {
                    Text("Turn Off", fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold, color = Color.White)
                }
            }
        }
    }
}

@Composable
private fun CredentialClearDialog(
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
                        text = "Clear credential?",
                        fontSize = 17.sp,
                        fontWeight = FontWeight.Bold,
                        color = c.ink,
                    )
                    Text(
                        text = "Remove saved PIN or password from Kora",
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
                    Text("Clear", fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold, color = Color.White)
                }
            }
        }
    }
}
