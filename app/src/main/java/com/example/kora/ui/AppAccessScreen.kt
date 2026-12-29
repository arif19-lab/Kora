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
import androidx.compose.material3.CircularProgressIndicator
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
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.kora.core.AppAccessStore
import com.example.kora.ui.components.GroupCard
import com.example.kora.ui.components.PageScaffold
import com.example.kora.ui.theme.KoraUi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private data class AppAccessRowItem(
    val packageName: String,
    val label: String,
    val icon: Bitmap?,
)

@Composable
fun AppAccessScreen(
    onBack: () -> Unit,
) {
    val ctx = LocalContext.current
    val c = KoraUi.colors
    val blocked by AppAccessStore.blocked.collectAsState()
    var apps by remember { mutableStateOf<List<AppAccessRowItem>>(emptyList()) }
    var loaded by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }

    LaunchedEffect(Unit) {
        val list = withContext(Dispatchers.IO) {
            val pm = ctx.packageManager
            val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
            pm.queryIntentActivities(intent, 0)
                .mapNotNull { info ->
                    val pkg = info.activityInfo.packageName
                    if (pkg == ctx.packageName) return@mapNotNull null
                    val label = info.loadLabel(pm).toString().trim().ifBlank { pkg }
                    val bmp = runCatching { drawableToBitmap(info.loadIcon(pm), 96) }.getOrNull()
                    AppAccessRowItem(pkg, label, bmp)
                }
                .distinctBy { it.packageName }
                .sortedBy { it.label.lowercase() }
        }
        apps = list
        loaded = true
    }

    val filtered = remember(apps, query) {
        val q = query.trim()
        if (q.isEmpty()) apps
        else apps.filter {
            it.label.contains(q, ignoreCase = true) ||
                it.packageName.contains(q, ignoreCase = true)
        }
    }
    val allowedCount = remember(apps, blocked) {
        apps.count { it.packageName !in blocked }
    }
    val blockedCount = remember(apps, blocked) {
        apps.count { it.packageName in blocked }
    }

    PageScaffold("App Access", onBack) {
        Text(
            text = "Choose which apps Kora can open, close, read notifications from, and inspect in the background via Shizuku.",
            color = c.ink3,
            fontSize = 12.5.sp,
            lineHeight = 17.sp,
            modifier = Modifier.padding(horizontal = 4.dp, vertical = 4.dp),
        )

        Spacer(Modifier.height(10.dp))

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(14.dp))
                .background(c.surface)
                .border(0.5.dp, c.hair, RoundedCornerShape(14.dp))
                .padding(horizontal = 14.dp, vertical = 12.dp),
        ) {
            if (query.isEmpty()) {
                Text("Search app name or package", color = c.ink3, fontSize = 13.5.sp)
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
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 4.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = if (loaded) "$allowedCount allowed · $blockedCount blocked" else "Loading apps...",
                color = c.ink2,
                fontSize = 12.5.sp,
                fontWeight = FontWeight.Medium,
            )
            if (loaded && apps.isNotEmpty()) {
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(
                        text = "Allow all",
                        color = c.accent,
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.clickable { AppAccessStore.allowAll() },
                    )
                    Text(
                        text = "Block all",
                        color = c.warn,
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.clickable { AppAccessStore.blockAll(apps.map { it.packageName }) },
                    )
                }
            }
        }

        Spacer(Modifier.height(8.dp))

        if (!loaded) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 36.dp),
                contentAlignment = Alignment.Center,
            ) {
                CircularProgressIndicator(modifier = Modifier.size(22.dp), strokeWidth = 2.dp, color = c.accent)
            }
        } else if (filtered.isEmpty()) {
            Text(
                text = "No apps found for \"${query.trim()}\"",
                color = c.ink3,
                fontSize = 13.sp,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 30.dp),
            )
        } else {
            GroupCard {
                filtered.forEachIndexed { idx, app ->
                    val allowed = app.packageName !in blocked
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { AppAccessStore.setAllowed(app.packageName, !allowed) }
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        if (app.icon != null) {
                            Image(
                                bitmap = app.icon.asImageBitmap(),
                                contentDescription = app.label,
                                modifier = Modifier
                                    .size(34.dp)
                                    .clip(RoundedCornerShape(9.dp)),
                            )
                        } else {
                            Box(
                                modifier = Modifier
                                    .size(34.dp)
                                    .clip(RoundedCornerShape(9.dp))
                                    .background(c.hair),
                            )
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = app.label,
                                color = if (allowed) c.ink else c.ink3,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Medium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = app.packageName,
                                color = c.ink3,
                                fontSize = 11.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        KoraStyleSwitch(
                            checked = allowed,
                            onCheckedChange = { AppAccessStore.setAllowed(app.packageName, it) },
                        )
                    }
                    if (idx < filtered.lastIndex) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(start = 60.dp)
                                .height(0.5.dp)
                                .background(c.hair),
                        )
                    }
                }
            }
        }
        Spacer(Modifier.height(24.dp))
    }
}

private fun drawableToBitmap(drawable: Drawable, sizePx: Int): Bitmap {
    val bmp = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bmp)
    drawable.setBounds(0, 0, sizePx, sizePx)
    drawable.draw(canvas)
    return bmp
}
