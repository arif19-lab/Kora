package com.example.kora.ui

import android.Manifest
import android.content.ClipboardManager
import android.content.ContentUris
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.util.Base64
import android.util.Size
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.outlined.AttachFile
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Eco
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.Photo
import androidx.compose.material.icons.outlined.PhotoCamera
import androidx.compose.material.icons.outlined.PhotoLibrary
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import kotlinx.coroutines.launch
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.example.kora.core.ExecutorProviderSettings
import com.example.kora.live.HomeChatSession
import com.example.kora.ui.theme.KoraUi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream

private enum class PlusSheetView { Main, Model, Thinking }

private val THINKING_LEVELS = listOf(
    "off" to "Off",
    "low" to "Low",
    "medium" to "Medium",
    "high" to "High",
)

internal fun thinkingEffortLabel(level: String): String =
    THINKING_LEVELS.firstOrNull { it.first == level.lowercase() }?.second ?: "Off"

internal fun readClipboardText(context: Context): String? {
    val clip = context.getSystemService(ClipboardManager::class.java)?.primaryClip ?: return null
    if (clip.itemCount == 0) return null
    return clip.getItemAt(0).coerceToText(context)?.toString()?.takeIf { it.isNotBlank() }
}

private fun hasPhotoAccess(context: Context): Boolean {
    return when {
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE -> {
            ContextCompat.checkSelfPermission(context, Manifest.permission.READ_MEDIA_IMAGES) == PackageManager.PERMISSION_GRANTED ||
                ContextCompat.checkSelfPermission(context, Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED) == PackageManager.PERMISSION_GRANTED
        }
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU -> {
            ContextCompat.checkSelfPermission(context, Manifest.permission.READ_MEDIA_IMAGES) == PackageManager.PERMISSION_GRANTED
        }
        else -> {
            ContextCompat.checkSelfPermission(context, Manifest.permission.READ_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED
        }
    }
}

private fun photoPermissions(): Array<String> = when {
    Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE ->
        arrayOf(Manifest.permission.READ_MEDIA_IMAGES, Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED)
    Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU ->
        arrayOf(Manifest.permission.READ_MEDIA_IMAGES)
    else ->
        arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE)
}

private data class RecentPhoto(val uri: Uri, val name: String)

private fun loadRecentPhotos(context: Context, limit: Int = 4): List<RecentPhoto> {
    val out = mutableListOf<RecentPhoto>()
    val projection = arrayOf(
        MediaStore.Images.Media._ID,
        MediaStore.Images.Media.DISPLAY_NAME,
    )
    runCatching {
        context.contentResolver.query(
            MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
            projection,
            null,
            null,
            "${MediaStore.Images.Media.DATE_ADDED} DESC",
        )?.use { cursor ->
            val idCol = cursor.getColumnIndexOrThrow(MediaStore.Images.Media._ID)
            val nameCol = cursor.getColumnIndexOrThrow(MediaStore.Images.Media.DISPLAY_NAME)
            while (cursor.moveToNext() && out.size < limit) {
                val id = cursor.getLong(idCol)
                val name = cursor.getString(nameCol).orEmpty().ifBlank { "photo_$id.jpg" }
                val uri = ContentUris.withAppendedId(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, id)
                out += RecentPhoto(uri, name)
            }
        }
    }
    return out
}

private fun loadThumbnailBitmap(context: Context, uri: Uri): ImageBitmap? = runCatching {
    val bmp = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        context.contentResolver.loadThumbnail(uri, Size(240, 240), null)
    } else {
        context.contentResolver.openInputStream(uri)?.use { stream ->
            val opts = BitmapFactory.Options().apply { inSampleSize = 4 }
            BitmapFactory.decodeStream(stream, null, opts)
        }
    }
    bmp?.asImageBitmap()
}.getOrNull()

private fun bitmapToAttachment(bitmap: Bitmap): HomeChatSession.ChatAttachment {
    val out = ByteArrayOutputStream()
    bitmap.compress(Bitmap.CompressFormat.JPEG, 82, out)
    val b64 = Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
    return HomeChatSession.ChatAttachment(
        name = "camera_${System.currentTimeMillis() % 10000}.jpg",
        isImage = true,
        mimeType = "image/jpeg",
        base64 = b64,
    )
}

private fun uriToAttachment(context: Context, uri: Uri): HomeChatSession.ChatAttachment? {
    val cr = context.contentResolver
    val mime = cr.getType(uri).orEmpty().ifBlank { "application/octet-stream" }
    val name = runCatching {
        cr.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        }
    }.getOrNull().orEmpty().ifBlank { uri.lastPathSegment ?: "file" }

    return if (mime.startsWith("image/")) {
        val bytes = runCatching { cr.openInputStream(uri)?.use { it.readBytes() } }.getOrNull() ?: return null
        if (bytes.size > 6 * 1024 * 1024) return null
        val b64 = Base64.encodeToString(bytes, Base64.NO_WRAP)
        HomeChatSession.ChatAttachment(name = name, isImage = true, mimeType = mime, base64 = b64)
    } else {
        val isTextLike = mime.startsWith("text/") ||
            mime.contains("json") || mime.contains("xml") || mime.contains("csv") ||
            name.endsWith(".md", true) || name.endsWith(".txt", true) || name.endsWith(".kt", true) ||
            name.endsWith(".py", true) || name.endsWith(".js", true) || name.endsWith(".json", true)
        val snippet = if (isTextLike) {
            runCatching {
                cr.openInputStream(uri)?.bufferedReader()?.use { it.readText().take(8_000) }
            }.getOrNull()
        } else null
        HomeChatSession.ChatAttachment(name = name, isImage = false, mimeType = mime, textSnippet = snippet)
    }
}

/**
 * Exact Kora "+" bottom sheet matching the live screenshot:
 * - Pure dark #0A0A0B sheet, #171719 RoundedCornerShape(22.dp) cards
 * - Card 1: Camera, Photos, Files, Clipboard + 4 recent photo thumbnails w/ circle badge + "More" tile
 * - Card 2: Switch model (live provider list), Thinking level, Device files
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun HomePlusSheet(
    onDismiss: () -> Unit,
    onAddAttachments: (List<HomeChatSession.ChatAttachment>) -> Unit,
    onPasteText: (String) -> Unit,
    onOpenProviderSettings: () -> Unit,
) {
    val ctx = LocalContext.current
    LaunchedEffect(Unit) { ExecutorProviderSettings.ensureLoaded(ctx) }

    val c = KoraUi.colors
    val sheetBg = if (c.isDark) Color(0xFF303030) else Color(0xFFF3F4F6)
    val cardBg = if (c.isDark) Color(0xFF414141) else Color.White
    val moreTileBg = if (c.isDark) Color(0xFF505050) else Color(0xFFEAECEF)
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var view by remember { mutableStateOf(PlusSheetView.Main) }

    val cfg by ExecutorProviderSettings.config.collectAsState()
    val providerKeys by ExecutorProviderSettings.providerKeys.collectAsState()
    val effort by ExecutorProviderSettings.reasoningEffort.collectAsState()

    val hasActiveProvider = cfg.active && cfg.model.isNotBlank()
    val activeModelLabel = if (hasActiveProvider) {
        cfg.model.substringAfterLast('/').removeSuffix(":free")
    } else {
        "Gemini"
    }

    val targetProviderName = cfg.name.ifBlank { ExecutorProviderSettings.presets.first().name }
    val targetPreset = ExecutorProviderSettings.presets.firstOrNull { it.name.equals(targetProviderName, ignoreCase = true) }
    val targetBaseUrl = cfg.baseUrl.ifBlank { targetPreset?.baseUrl.orEmpty() }
    val targetApiKey = cfg.apiKey.ifBlank { providerKeys[targetProviderName.trim().lowercase()].orEmpty() }
    val canFetchTarget = targetBaseUrl.isNotBlank() &&
        (targetApiKey.isNotBlank() || ExecutorProviderSettings.isSelfHostedUrl(targetBaseUrl))

    var fetchedModels by remember(targetBaseUrl) { mutableStateOf<List<ExecutorProviderSettings.ModelInfo>>(emptyList()) }
    var fetchingModels by remember { mutableStateOf(false) }
    var fetchErr by remember { mutableStateOf("") }
    var modelSearch by remember { mutableStateOf("") }
    var freeOnly by remember { mutableStateOf(false) }
    var probingAuto by remember { mutableStateOf(false) }
    val sheetScope = rememberCoroutineScope()

    // Photo permission + recent photos strip (shows Android All/Limited dialog on first open).
    var permTick by remember { mutableIntStateOf(0) }
    val photoGranted = remember(permTick) { hasPhotoAccess(ctx) }
    var askedPhotoPerm by remember { mutableStateOf(false) }
    val permLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        permTick += 1
    }
    LaunchedEffect(Unit) {
        if (!hasPhotoAccess(ctx) && !askedPhotoPerm) {
            askedPhotoPerm = true
            runCatching { permLauncher.launch(photoPermissions()) }
        }
    }
    val recentPhotos by produceState(initialValue = emptyList<RecentPhoto>(), photoGranted, permTick) {
        value = if (photoGranted) withContext(Dispatchers.IO) { loadRecentPhotos(ctx, 4) } else emptyList()
    }
    var selectedRecentUris by remember { mutableStateOf<List<Uri>>(emptyList()) }

    LaunchedEffect(view, targetBaseUrl, targetApiKey) {
        if (view == PlusSheetView.Model && canFetchTarget && fetchedModels.isEmpty() && !fetchingModels) {
            fetchingModels = true
            fetchErr = ""
            val res = ExecutorProviderSettings.fetchModels(targetBaseUrl, targetApiKey)
            fetchingModels = false
            res.onSuccess { list -> fetchedModels = list }
                .onFailure { e -> fetchErr = e.message ?: "Failed to load models" }
        }
    }

    val cameraLauncher = rememberLauncherForActivityResult(ActivityResultContracts.TakePicturePreview()) { bmp ->
        if (bmp != null) {
            onAddAttachments(listOf(bitmapToAttachment(bmp)))
            onDismiss()
        }
    }
    val albumLauncher = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(6)) { uris ->
        if (uris.isNotEmpty()) {
            val items = uris.mapNotNull { uriToAttachment(ctx, it) }
            if (items.isNotEmpty()) onAddAttachments(items)
            onDismiss()
        }
    }
    val filesLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty()) {
            val items = uris.mapNotNull { uriToAttachment(ctx, it) }
            if (items.isNotEmpty()) onAddAttachments(items)
            onDismiss()
        }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = sheetBg,
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
        scrimColor = Color.Black.copy(alpha = 0.35f),
        dragHandle = {
            Box(Modifier.fillMaxWidth().height(24.dp), contentAlignment = Alignment.Center) {
                Box(Modifier.size(width = 36.dp, height = 4.dp).background(c.ink3.copy(alpha = 0.4f), CircleShape))
            }
        },
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .animateContentSize(tween(180))
                .padding(horizontal = 12.dp, vertical = 4.dp),
        ) {
            when (view) {
                PlusSheetView.Main -> {
                    Column(modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState())) {
                        // Card 1: exact Kora 4-button row + recent photos thumbnail strip + "More" tile
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(22.dp))
                                .background(cardBg),
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 6.dp, vertical = 10.dp),
                            ) {
                                PlusQuickButton(Icons.Outlined.PhotoCamera, "Camera") {
                                    runCatching { cameraLauncher.launch(null) }
                                }
                                PlusQuickButton(Icons.Outlined.Photo, "Photos") {
                                    runCatching {
                                        albumLauncher.launch(
                                            PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly),
                                        )
                                    }
                                }
                                PlusQuickButton(Icons.Outlined.AttachFile, "Files", iconRotation = 45f) {
                                    runCatching { filesLauncher.launch(arrayOf("*/*")) }
                                }
                                PlusQuickButton(Icons.Outlined.ContentCopy, "Clipboard") {
                                    readClipboardText(ctx)?.let(onPasteText)
                                    onDismiss()
                                }
                            }
                            if (photoGranted && recentPhotos.isNotEmpty()) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(start = 12.dp, end = 12.dp, bottom = 14.dp),
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    recentPhotos.forEach { photo ->
                                        val order = selectedRecentUris.indexOf(photo.uri).let { if (it >= 0) it + 1 else 0 }
                                        RecentThumbCell(
                                            photo = photo,
                                            order = order,
                                            modifier = Modifier.weight(1f),
                                            onClick = {
                                                val att = uriToAttachment(ctx, photo.uri)
                                                if (att != null) {
                                                    selectedRecentUris = if (order > 0) {
                                                        selectedRecentUris - photo.uri
                                                    } else {
                                                        onAddAttachments(listOf(att))
                                                        selectedRecentUris + photo.uri
                                                    }
                                                }
                                            },
                                        )
                                    }
                                    // Fill remaining slots if fewer than 4 photos exist
                                    repeat((4 - recentPhotos.size).coerceAtLeast(0)) {
                                        Spacer(Modifier.weight(1f))
                                    }
                                    Box(
                                        modifier = Modifier
                                            .weight(1f)
                                            .aspectRatio(1f)
                                            .clip(RoundedCornerShape(10.dp))
                                            .background(moreTileBg)
                                            .clickable(role = Role.Button) {
                                                runCatching {
                                                    albumLauncher.launch(
                                                        PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly),
                                                    )
                                                }
                                            },
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Column(
                                            horizontalAlignment = Alignment.CenterHorizontally,
                                            verticalArrangement = Arrangement.spacedBy(4.dp),
                                        ) {
                                            Icon(Icons.Outlined.PhotoLibrary, null, tint = c.ink2, modifier = Modifier.size(20.dp))
                                            Text("More", color = c.ink2, fontSize = 11.5.sp, maxLines = 1)
                                        }
                                    }
                                }
                            }
                        }

                        Spacer(Modifier.height(12.dp))

                        // Card 2: Switch model, Thinking level, Device files (exact Kora list card)
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(22.dp))
                                .background(cardBg),
                        ) {
                            val trailingText = if (c.isDark) Color(0xFFD1D1D6) else c.ink2
                            PlusListRow(
                                icon = Icons.Outlined.AutoAwesome,
                                title = "Switch model",
                                first = true,
                                onClick = { view = PlusSheetView.Model },
                                trailing = {
                                    Text(
                                        text = activeModelLabel,
                                        color = trailingText,
                                        fontSize = 12.5.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.widthIn(max = 160.dp),
                                    )
                                    Icon(Icons.Rounded.ChevronRight, null, tint = trailingText, modifier = Modifier.size(18.dp))
                                },
                            )
                            PlusListRow(
                                icon = Icons.Outlined.Eco,
                                title = "Thinking level",
                                first = false,
                                onClick = { view = PlusSheetView.Thinking },
                                trailing = {
                                    Text(
                                        text = thinkingEffortLabel(effort),
                                        color = trailingText,
                                        fontSize = 12.5.sp,
                                        maxLines = 1,
                                    )
                                    Icon(Icons.Rounded.ChevronRight, null, tint = trailingText, modifier = Modifier.size(18.dp))
                                },
                            )
                            PlusListRow(
                                icon = Icons.Outlined.Folder,
                                title = "Device files",
                                first = false,
                                onClick = { runCatching { filesLauncher.launch(arrayOf("*/*")) } },
                                trailing = {
                                    Icon(Icons.Rounded.ChevronRight, null, tint = trailingText, modifier = Modifier.size(18.dp))
                                },
                            )
                        }
                    }
                }

                PlusSheetView.Model -> {
                    PlusSheetHeader(
                        title = if (canFetchTarget) "$targetProviderName models" else "Switch model",
                        onBack = { view = PlusSheetView.Main },
                        trailing = {
                            Text(
                                text = "Providers",
                                color = c.accent,
                                fontSize = 12.5.sp,
                                fontWeight = FontWeight.Medium,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(8.dp))
                                    .clickable {
                                        onDismiss()
                                        onOpenProviderSettings()
                                    }
                                    .padding(horizontal = 8.dp, vertical = 4.dp),
                            )
                        },
                    )

                    if (canFetchTarget) {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Row(
                                modifier = Modifier
                                    .weight(1f)
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(cardBg)
                                    .padding(horizontal = 10.dp, vertical = 9.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Icon(Icons.Rounded.Search, null, tint = c.ink3, modifier = Modifier.size(16.dp))
                                Box(modifier = Modifier.weight(1f)) {
                                    if (modelSearch.isEmpty()) {
                                        Text("Search models…", color = c.ink3, fontSize = 13.sp, maxLines = 1)
                                    }
                                    BasicTextField(
                                        value = modelSearch,
                                        onValueChange = { modelSearch = it },
                                        singleLine = true,
                                        textStyle = TextStyle(color = c.ink, fontSize = 13.sp),
                                        cursorBrush = SolidColor(c.accent),
                                        modifier = Modifier.fillMaxWidth(),
                                    )
                                }
                            }
                            if (fetchedModels.any { it.isFree }) {
                                Box(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(12.dp))
                                        .background(if (freeOnly) Color(0xFF22C55E).copy(alpha = 0.16f) else cardBg)
                                        .border(
                                            BorderStroke(0.8.dp, if (freeOnly) Color(0xFF22C55E) else Color.Transparent),
                                            RoundedCornerShape(12.dp),
                                        )
                                        .clickable { freeOnly = !freeOnly }
                                        .padding(horizontal = 12.dp, vertical = 9.dp),
                                ) {
                                    Text(
                                        text = "Free",
                                        color = if (freeOnly) Color(0xFF22C55E) else c.ink2,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.SemiBold,
                                    )
                                }
                            }
                        }
                    }

                    val filtered = fetchedModels.filter { m ->
                        (!freeOnly || m.isFree) &&
                            (modelSearch.isBlank() || m.id.contains(modelSearch.trim(), ignoreCase = true))
                    }
                    val autoBest = remember(fetchedModels) { ExecutorProviderSettings.pickBestModel(fetchedModels) }

                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 380.dp)
                            .clip(RoundedCornerShape(22.dp))
                            .background(cardBg),
                    ) {
                        item(key = "__gemini_default__") {
                            PlusListRow(
                                icon = Icons.Outlined.AutoAwesome,
                                title = "Gemini (Default)",
                                first = true,
                                onClick = {
                                    ExecutorProviderSettings.resetToDefault(ctx, currentProvider = cfg.name, currentModel = cfg.model)
                                    onDismiss()
                                },
                                trailing = {
                                    if (!cfg.active) {
                                        Icon(Icons.Rounded.Check, null, tint = Color(0xFF22C55E), modifier = Modifier.size(18.dp))
                                    }
                                },
                            )
                        }

                        if (autoBest != null) {
                            item(key = "__auto_best__") {
                                val isAutoSelected = cfg.active && cfg.model.equals(autoBest.id, ignoreCase = true)
                                PlusListRow(
                                    icon = Icons.Outlined.AutoAwesome,
                                    title = if (probingAuto) "Testing top models…" else "Auto best (verified)",
                                    subtitle = if (probingAuto) {
                                        "Checking which model actually responds"
                                    } else {
                                        "Probes top free/capable models and picks the first working one"
                                    },
                                    first = false,
                                    onClick = {
                                        if (!probingAuto && canFetchTarget) {
                                            probingAuto = true
                                            fetchErr = ""
                                            sheetScope.launch {
                                                val res = ExecutorProviderSettings.pickWorkingBestModel(
                                                    targetBaseUrl, targetApiKey, fetchedModels,
                                                )
                                                probingAuto = false
                                                res.onSuccess { (best, _) ->
                                                    ExecutorProviderSettings.save(ctx, targetProviderName, targetBaseUrl, targetApiKey, best.id)
                                                    onDismiss()
                                                }.onFailure { err ->
                                                    fetchErr = err.message ?: "No working model found"
                                                }
                                            }
                                        }
                                    },
                                    trailing = {
                                        if (probingAuto) {
                                            CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp, color = c.accent)
                                        } else if (isAutoSelected) {
                                            Icon(Icons.Rounded.Check, null, tint = Color(0xFF22C55E), modifier = Modifier.size(18.dp))
                                        }
                                    },
                                )
                            }
                        }

                        if (fetchingModels) {
                            item(key = "__loading__") {
                                Row(
                                    modifier = Modifier.fillMaxWidth().padding(16.dp),
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp, color = c.accent)
                                    Text("Loading $targetProviderName models…", color = c.ink3, fontSize = 12.5.sp)
                                }
                            }
                        } else if (fetchErr.isNotBlank() && filtered.isEmpty()) {
                            item(key = "__err__") {
                                Text(
                                    text = fetchErr,
                                    color = c.warn,
                                    fontSize = 12.sp,
                                    modifier = Modifier.padding(16.dp),
                                )
                            }
                        } else if (filtered.isEmpty() && canFetchTarget && cfg.model.isNotBlank()) {
                            item(key = "__saved_only__") {
                                PlusListRow(
                                    icon = Icons.Outlined.AutoAwesome,
                                    title = cfg.model.substringAfterLast('/').removeSuffix(":free"),
                                    subtitle = cfg.model,
                                    first = false,
                                    onClick = {
                                        ExecutorProviderSettings.save(ctx, targetProviderName, targetBaseUrl, targetApiKey, cfg.model)
                                        onDismiss()
                                    },
                                    trailing = {
                                        if (cfg.active) {
                                            Icon(Icons.Rounded.Check, null, tint = Color(0xFF22C55E), modifier = Modifier.size(18.dp))
                                        }
                                    },
                                )
                            }
                        }

                        items(filtered, key = { it.id }) { m ->
                            val isSelected = cfg.active && cfg.model.equals(m.id, ignoreCase = true)
                            val tags = buildList {
                                if (m.isFree) add("Free")
                                if (m.vision) add("Vision")
                                if (m.reasoning) add("Reason")
                                if (m.toolCall) add("Tools")
                                m.contextLabel?.let { add(it) }
                            }.joinToString(" · ")
                            PlusListRow(
                                icon = Icons.Outlined.AutoAwesome,
                                title = m.id.substringAfterLast('/').removeSuffix(":free"),
                                subtitle = tags.ifBlank { m.id },
                                first = false,
                                onClick = {
                                    ExecutorProviderSettings.save(ctx, targetProviderName, targetBaseUrl, targetApiKey, m.id)
                                    onDismiss()
                                },
                                trailing = {
                                    if (isSelected) {
                                        Icon(Icons.Rounded.Check, null, tint = Color(0xFF22C55E), modifier = Modifier.size(18.dp))
                                    }
                                },
                            )
                        }
                    }
                }

                PlusSheetView.Thinking -> {
                    PlusSheetHeader("Thinking level", onBack = { view = PlusSheetView.Main })
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(22.dp))
                            .background(cardBg),
                    ) {
                        THINKING_LEVELS.forEachIndexed { i, (value, label) ->
                            val selected = effort.equals(value, ignoreCase = true)
                            PlusListRow(
                                icon = Icons.Outlined.Eco,
                                title = label,
                                first = i == 0,
                                onClick = {
                                    ExecutorProviderSettings.setReasoningEffort(ctx, value)
                                    onDismiss()
                                },
                                trailing = {
                                    if (selected) {
                                        Icon(Icons.Rounded.Check, null, tint = Color(0xFF22C55E), modifier = Modifier.size(18.dp))
                                    }
                                },
                            )
                        }
                    }
                }
            }
            Spacer(Modifier.height(18.dp))
        }
    }
}

@Composable
private fun RecentThumbCell(
    photo: RecentPhoto,
    order: Int,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val ctx = LocalContext.current
    val thumb by produceState<ImageBitmap?>(null, photo.uri) {
        value = withContext(Dispatchers.IO) { loadThumbnailBitmap(ctx, photo.uri) }
    }
    Box(
        modifier = modifier
            .aspectRatio(1f)
            .clip(RoundedCornerShape(10.dp))
            .background(Color(0xFF242428))
            .clickable(role = Role.Button, onClick = onClick),
    ) {
        thumb?.let { bmp ->
            Image(
                bitmap = bmp,
                contentDescription = photo.name,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        }
        // Top-right circular selection badge (exact Kora style)
        Box(
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(5.dp)
                .size(22.dp)
                .clip(CircleShape)
                .background(if (order > 0) Color(0xFF22C55E) else Color.Black.copy(alpha = 0.25f))
                .border(BorderStroke(1.8.dp, Color.White), CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            if (order > 0) {
                Text(
                    text = order.toString(),
                    color = Color.White,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                )
            }
        }
    }
}

@Composable
private fun RowScope.PlusQuickButton(
    icon: ImageVector,
    label: String,
    iconRotation: Float = 0f,
    onClick: () -> Unit,
) {
    val c = KoraUi.colors
    val iconColor = if (c.isDark) Color.White else c.ink
    val labelColor = if (c.isDark) Color(0xFFECECEF) else c.ink
    val badgeBg = if (c.isDark) Color(0xFF525255) else Color(0xFFEAECEF)
    Column(
        modifier = Modifier
            .weight(1f)
            .clip(RoundedCornerShape(12.dp))
            .clickable(role = Role.Button, onClick = onClick)
            .padding(vertical = 10.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Box(
            modifier = Modifier
                .size(44.dp)
                .clip(CircleShape)
                .background(badgeBg),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                icon,
                contentDescription = label,
                tint = iconColor,
                modifier = Modifier
                    .size(22.dp)
                    .then(if (iconRotation != 0f) Modifier.graphicsLayer { rotationZ = iconRotation } else Modifier),
            )
        }
        Text(
            text = label,
            color = labelColor,
            fontSize = 12.5.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun PlusListRow(
    icon: ImageVector,
    title: String,
    subtitle: String? = null,
    first: Boolean = false,
    onClick: () -> Unit,
    trailing: (@Composable RowScope.() -> Unit)? = null,
) {
    val c = KoraUi.colors
    val titleColor = if (c.isDark) Color.White else c.ink
    val subColor = if (c.isDark) Color(0xFFD1D1D6) else c.ink2
    val dividerColor = if (c.isDark) Color.White.copy(alpha = 0.12f) else c.hair
    val badgeBg = if (c.isDark) Color(0xFF525255) else Color(0xFFEAECEF)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 58.dp)
            .then(
                if (first) Modifier else Modifier.drawBehind {
                    drawLine(dividerColor, Offset(64.dp.toPx(), 0f), Offset(size.width, 0f), strokeWidth = 0.6.dp.toPx())
                },
            )
            .clickable(role = Role.Button, onClick = onClick)
            .padding(start = 14.dp, end = 14.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(
            modifier = Modifier
                .size(38.dp)
                .clip(CircleShape)
                .background(badgeBg),
            contentAlignment = Alignment.Center,
        ) {
            Icon(icon, null, modifier = Modifier.size(19.dp), tint = titleColor)
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(title, color = titleColor, fontSize = 15.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (!subtitle.isNullOrBlank()) {
                Text(subtitle, color = subColor, fontSize = 11.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        trailing?.invoke(this)
    }
}

@Composable
private fun PlusSheetHeader(
    title: String,
    onBack: () -> Unit,
    trailing: (@Composable RowScope.() -> Unit)? = null,
) {
    val c = KoraUi.colors
    val titleColor = if (c.isDark) Color(0xFFE5E5EA) else c.ink2
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 4.dp, end = 6.dp, top = 4.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Box(
            modifier = Modifier
                .size(32.dp)
                .clip(CircleShape)
                .clickable(role = Role.Button, onClick = onBack),
            contentAlignment = Alignment.Center,
        ) {
            Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back", tint = if (c.isDark) Color.White else c.ink, modifier = Modifier.size(18.dp))
        }
        Text(
            text = title,
            color = titleColor,
            fontSize = 13.5.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        trailing?.invoke(this)
    }
}
