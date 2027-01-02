package com.example.kora.ui

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.Drawable
import androidx.compose.foundation.Image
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
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.kora.core.AppAccessStore
import com.example.kora.notifications.KoraNoticeInbox
import com.example.kora.notifications.KoraProactiveNotifier
import androidx.compose.runtime.rememberCoroutineScope
import com.example.kora.ui.components.GroupCard
import com.example.kora.ui.components.ListRow
import com.example.kora.ui.components.PageScaffold
import com.example.kora.ui.components.RowValue
import com.example.kora.ui.components.ValueTone
import com.example.kora.ui.theme.KoraIcons
import com.example.kora.ui.theme.KoraUi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private data class FreeTtsAppItem(
    val packageName: String,
    val label: String,
    val icon: Bitmap?,
)

@Composable
fun FreeTtsAppsScreen(
    onBack: () -> Unit,
) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val c = KoraUi.colors
    val speakApps by KoraProactiveNotifier.speakApps.collectAsState()
    val blockedApps by AppAccessStore.blocked.collectAsState()
    var appQuery by remember { mutableStateOf("") }
    var allApps by remember { mutableStateOf<List<FreeTtsAppItem>>(emptyList()) }
    var loaded by remember { mutableStateOf(false) }
    var showClearConfirm by remember { mutableStateOf(false) }

    val allowedSpeakApps = remember(speakApps, blockedApps) {
        speakApps.filter { it !in blockedApps }
    }

    LaunchedEffect(Unit) {
        KoraProactiveNotifier.loadSpeakApps(ctx)
        allApps = withContext(Dispatchers.IO) {
            val pm = ctx.packageManager
            fun bitmapOf(d: Drawable?): Bitmap? = runCatching {
                if (d == null) return@runCatching null
                Bitmap.createBitmap(80, 80, Bitmap.Config.ARGB_8888).also { b ->
                    val canvas = Canvas(b)
                    d.setBounds(0, 0, 80, 80)
                    d.draw(canvas)
                }
            }.getOrNull()
            val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
            val launchable = pm.queryIntentActivities(intent, 0)
                .mapNotNull { info ->
                    val pkg = info.activityInfo.packageName
                    if (pkg == ctx.packageName) return@mapNotNull null
                    val label = info.loadLabel(pm).toString().trim().ifBlank { pkg }
                    FreeTtsAppItem(pkg, label, bitmapOf(runCatching { info.loadIcon(pm) }.getOrNull()))
                }
                .distinctBy { it.packageName }
            val extras = (KoraNoticeInbox.listAll(ctx).map { it.pkg } + KoraProactiveNotifier.loadSpeakApps(ctx))
                .filter { pkg ->
                    pkg.isNotBlank() &&
                        pkg != ctx.packageName &&
                        pkg != "android" &&
                        launchable.none { a -> a.packageName == pkg }
                }
                .distinct()
                .map { pkg ->
                    val appInfo = runCatching { pm.getApplicationInfo(pkg, 0) }.getOrNull()
                    val label = appInfo?.let { runCatching { pm.getApplicationLabel(it).toString().trim() }.getOrNull() }
                        ?.takeIf { it.isNotEmpty() } ?: pkg.substringAfterLast('.')
                    val icon = runCatching { bitmapOf(pm.getApplicationIcon(pkg)) }.getOrNull()
                    FreeTtsAppItem(pkg, label, icon)
                }
            (launchable + extras).distinctBy { it.packageName }.sortedBy { it.label.lowercase() }
        }
        loaded = true
    }

    val matchingApps = remember(allApps, appQuery) {
        val aq = appQuery.trim()
        if (aq.isEmpty()) allApps
        else allApps.filter {
            it.label.contains(aq, ignoreCase = true) ||
                it.packageName.contains(aq, ignoreCase = true)
        }
    }

    PageScaffold("Auto-read apps", onBack) {
        // --- THIS PHONE / SYSTEM TEXT TO SPEECH CARD (MATCHING MIKA SCREENSHOTS) ---
        com.example.kora.ui.components.SystemTtsCard()
        Spacer(Modifier.height(14.dp))

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(14.dp))
                .background(c.surface)
                .border(0.5.dp, c.hair, RoundedCornerShape(14.dp))
                .padding(horizontal = 14.dp, vertical = 12.dp),
        ) {
            if (appQuery.isEmpty()) {
                Text("Search installed apps", color = c.ink3, fontSize = 13.5.sp)
            }
            BasicTextField(
                value = appQuery,
                onValueChange = { appQuery = it },
                singleLine = true,
                textStyle = TextStyle(color = c.ink, fontSize = 13.5.sp),
                cursorBrush = SolidColor(c.accent),
                modifier = Modifier.fillMaxWidth(),
            )
        }

        Spacer(Modifier.height(10.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TtsActionBox(
                    label = "Allow all",
                    textColor = c.accent,
                    onClick = {
                        KoraProactiveNotifier.allowAllSpeakApps(
                            ctx,
                            allApps.filter { it.packageName !in blockedApps }.map { it.packageName },
                        )
                    },
                )
                if (speakApps.isNotEmpty()) {
                    TtsActionBox(
                        label = "Clear all",
                        textColor = c.warn,
                        onClick = { showClearConfirm = true },
                    )
                }
            }
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(10.dp))
                    .background(c.surface)
                    .border(0.5.dp, c.hair, RoundedCornerShape(10.dp))
                    .padding(horizontal = 10.dp, vertical = 6.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = if (loaded) "${allowedSpeakApps.size} / ${allApps.size} on" else "...",
                    color = c.ink2,
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                )
            }
        }

        Spacer(Modifier.height(10.dp))

        if (!loaded) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 36.dp),
                contentAlignment = Alignment.Center,
            ) {
                CircularProgressIndicator(modifier = Modifier.size(22.dp), strokeWidth = 2.dp, color = c.accent)
            }
        } else if (matchingApps.isEmpty()) {
            Text(
                text = "No apps found for \"${appQuery.trim()}\"",
                color = c.ink3,
                fontSize = 13.sp,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 4.dp, vertical = 24.dp),
            )
        } else {
            GroupCard {
                matchingApps.forEachIndexed { idx, app ->
                    val isBlocked = app.packageName in blockedApps
                    val on = !isBlocked && app.packageName in speakApps
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable(enabled = !isBlocked) {
                                KoraProactiveNotifier.setSpeakApp(ctx, app.packageName, !on)
                            }
                            .padding(horizontal = 14.dp, vertical = 9.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        if (app.icon != null) {
                            Image(
                                bitmap = app.icon.asImageBitmap(),
                                contentDescription = app.label,
                                modifier = Modifier.size(30.dp).clip(RoundedCornerShape(8.dp)),
                            )
                        } else {
                            Box(modifier = Modifier.size(30.dp).clip(RoundedCornerShape(8.dp)).background(c.hair))
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = app.label,
                                color = if (isBlocked) c.ink3 else c.ink,
                                fontSize = 13.5.sp,
                                fontWeight = FontWeight.Medium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = if (isBlocked) "${app.packageName} · Blocked in App access" else app.packageName,
                                color = if (isBlocked) c.warn else c.ink3,
                                fontSize = 10.5.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        KoraStyleSwitch(
                            checked = on,
                            onCheckedChange = { next ->
                                if (!isBlocked) KoraProactiveNotifier.setSpeakApp(ctx, app.packageName, next)
                            },
                        )
                    }
                    if (idx < matchingApps.lastIndex) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(start = 54.dp)
                                .height(0.5.dp)
                                .background(c.hair),
                        )
                    }
                }
            }
        }
        Spacer(Modifier.height(24.dp))
    }

    if (showClearConfirm) {
        AlertDialog(
            onDismissRequest = { showClearConfirm = false },
            containerColor = c.surface,
            titleContentColor = c.ink,
            textContentColor = c.ink2,
            title = {
                Text(
                    text = "Clear all auto-read apps?",
                    fontSize = 17.sp,
                    fontWeight = FontWeight.SemiBold,
                )
            },
            text = {
                Text(
                    text = "Kora will stop reading notifications aloud for all ${allowedSpeakApps.size} selected apps. Normal phone notifications will keep working as usual.",
                    fontSize = 13.5.sp,
                    lineHeight = 19.sp,
                )
            },
            dismissButton = {
                TextButton(onClick = { showClearConfirm = false }) {
                    Text("Cancel", color = c.ink2, fontWeight = FontWeight.Medium)
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        KoraProactiveNotifier.clearSpeakApps(ctx)
                        showClearConfirm = false
                    },
                ) {
                    Text("Clear all", color = c.warn, fontWeight = FontWeight.SemiBold)
                }
            },
        )
    }
}

@Composable
private fun TtsActionBox(
    label: String,
    textColor: Color,
    onClick: () -> Unit,
) {
    val c = KoraUi.colors
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(10.dp))
            .background(c.surface)
            .border(0.5.dp, c.hair, RoundedCornerShape(10.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 6.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(text = label, color = textColor, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold)
    }
}
