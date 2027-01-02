package com.example.kora.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.Psychology
import androidx.compose.material.icons.rounded.Public
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.Icon
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.foundation.Image
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.ui.graphics.vector.rememberVectorPainter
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.kora.core.ExecutorProviderSettings
import com.example.kora.mcp.KoraMcpServer
import com.example.kora.mcp.McpClientManager
import com.example.kora.ui.components.GroupCard
import com.example.kora.ui.components.GroupLabel
import com.example.kora.ui.components.ListRow
import com.example.kora.ui.components.PageScaffold
import com.example.kora.ui.components.RowChevron
import com.example.kora.ui.components.RowValue
import com.example.kora.ui.components.ValueTone
import com.example.kora.ui.theme.KoraIcons
import com.example.kora.ui.theme.KoraUi
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private fun categoryColor(cat: String): Color = when (cat) {
    "ai" -> Color(0xFF8B5CF6)
    "data" -> Color(0xFF0EA5E9)
    "dev" -> Color(0xFF10B981)
    "comm" -> Color(0xFFF59E0B)
    "prod" -> Color(0xFF3B82F6)
    "design" -> Color(0xFFEC4899)
    "cloud" -> Color(0xFF06B6D4)
    "web" -> Color(0xFF6366F1)
    "maps" -> Color(0xFF14B8A6)
    else -> Color(0xFF64748B)
}

@Composable
private fun McpLogoTile(
    id: String,
    name: String,
    category: String,
    logos: McpLogos,
    sizeDp: Int = 38,
) {
    val key = id.ifBlank { name.lowercase().replace(" ", "-") }
    val vec = logos.logo(key) ?: logos.logo(name.lowercase().replace(" ", "-"))
    val tileBg = logos.tile(key) ?: logos.tile(name.lowercase().replace(" ", "-"))
    val tint = categoryColor(category)
    Box(
        modifier = Modifier
            .size(sizeDp.dp)
            .clip(RoundedCornerShape((sizeDp * 0.27f).dp))
            .background(tileBg ?: tint.copy(alpha = 0.16f)),
        contentAlignment = Alignment.Center,
    ) {
        if (vec != null) {
            Image(
                painter = rememberVectorPainter(vec),
                contentDescription = name,
                modifier = Modifier.size((sizeDp * 0.56f).dp),
            )
        } else {
            val builtinIcon = when (key) {
                "filesystem" -> Icons.Rounded.Folder
                "memory" -> Icons.Rounded.Psychology
                "fetch" -> Icons.Rounded.Public
                "time" -> Icons.Rounded.Schedule
                else -> null
            }
            if (builtinIcon != null) {
                Icon(
                    imageVector = builtinIcon,
                    contentDescription = name,
                    tint = tint,
                    modifier = Modifier.size((sizeDp * 0.56f).dp),
                )
            } else {
                Text(
                    text = name.take(2).uppercase(),
                    color = tint,
                    fontSize = (sizeDp * 0.33f).sp,
                    fontWeight = FontWeight.Bold,
                )
            }
        }
    }
}

@Composable
fun McpSettingsRow(onClick: () -> Unit) {
    val ctx = LocalContext.current
    LaunchedEffect(Unit) {
        McpClientManager.ensureLoaded(ctx)
        KoraMcpServer.ensureLoaded(ctx)
    }
    val servers by McpClientManager.servers.collectAsState()
    val srv by KoraMcpServer.state.collectAsState()
    val enabledClients = servers.count { it.enabled && it.tools.isNotEmpty() }

    val badge = when {
        srv.running -> "Server :${srv.port}"
        enabledClients > 0 -> "$enabledClients connected"
        else -> "Off"
    }
    val tone = if (srv.running || enabledClients > 0) ValueTone.Ok else ValueTone.Plain

    val mcpBgAlpha = if (KoraUi.colors.isDark) 0.18f else 0.13f
    ListRow(
        icon = KoraIcons.Menu,
        title = "MCP Servers",
        subtitle = "Extra - Tools",
        iconTint = Color(0xFF8B5CF6),
        iconBg = Color(0xFF8B5CF6).copy(alpha = mcpBgAlpha),
        onClick = onClick,
    ) {
        RowValue(badge, tone)
        RowChevron()
    }
}

@Composable
fun McpSettingsScreen(onBack: () -> Unit) {
    val ctx = LocalContext.current
    val c = KoraUi.colors
    val scope = rememberCoroutineScope()
    LaunchedEffect(Unit) {
        McpClientManager.ensureLoaded(ctx)
        KoraMcpServer.ensureLoaded(ctx)
    }
    val servers by McpClientManager.servers.collectAsState()
    val catalog by McpClientManager.catalog.collectAsState()
    val logos = remember(ctx) { McpLogos.load(ctx) }
    val srv by KoraMcpServer.state.collectAsState()
    val logs by KoraMcpServer.logs.collectAsState()

    var tab by remember { mutableStateOf(0) } // 0 = MCP Servers (Client), 1 = Connect computer (Server)
    var managingServerId by remember { mutableStateOf<String?>(null) }
    var connectingPreset by remember { mutableStateOf<McpClientManager.CatalogPreset?>(null) }
    var showCustomDialog by remember { mutableStateOf(false) }
    var editingServerId by remember { mutableStateOf<String?>(null) }
    var showAdvanced by remember { mutableStateOf(false) }
    var confirmRotate by remember { mutableStateOf(false) }
    var catalogQuery by remember { mutableStateOf("") }
    var selectedCategory by remember { mutableStateOf("all") }
    var busyServerId by remember { mutableStateOf<String?>(null) }
    var portDraft by remember(srv.port) { mutableStateOf(srv.port.toString()) }

    val accent = if (c.isDark) Color(0xFF8AB4F8) else Color(0xFF2563EB)
    val okColor = if (c.isDark) Color(0xFF34D399) else Color(0xFF059669)
    val cardBg = if (c.isDark) Color(0xFF1C1C1E) else Color.White
    val pillBg = if (c.isDark) Color(0xFF2A2A2E) else Color(0xFFF3F4F6)
    val fieldColors = OutlinedTextFieldDefaults.colors(
        focusedBorderColor = accent,
        unfocusedBorderColor = c.hair,
        focusedLabelColor = accent,
        unfocusedLabelColor = c.ink2,
        focusedTextColor = c.ink,
        unfocusedTextColor = c.ink,
        cursorColor = accent,
    )

    fun copyText(label: String, text: String) {
        val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText(label, text))
        Toast.makeText(ctx, "$label copied", Toast.LENGTH_SHORT).show()
    }

    fun openUrl(url: String) {
        runCatching {
            ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }.onFailure { Toast.makeText(ctx, "Could not open link", Toast.LENGTH_SHORT).show() }
    }

    // --- SUB-PAGE 1: KORA GUIDED CONNECT SCREEN (exact auth mode: None / API Key / OAuth Sign-in) ---
    val presetTarget = connectingPreset
    if (presetTarget != null) {
        var apiKeyInput by remember(presetTarget.url) { mutableStateOf("") }
        var showManualToken by remember(presetTarget.url) { mutableStateOf(false) }
        var connecting by remember(presetTarget.url) { mutableStateOf(false) }
        var errMsg by remember(presetTarget.url) { mutableStateOf("") }
        val authMode = presetTarget.auth
        val authLabel = when (authMode) {
            "builtin" -> "Built-in · No download needed"
            "oauth" -> "OAuth sign-in"
            "fields" -> "API Key"
            else -> "No key required"
        }

        PageScaffold(title = presetTarget.name, onBack = { connectingPreset = null }) {
            GroupCard {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    McpLogoTile(
                        id = presetTarget.id,
                        name = presetTarget.name,
                        category = presetTarget.coarseCategory,
                        logos = logos,
                        sizeDp = 44,
                    )
                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(presetTarget.name, fontSize = 16.sp, fontWeight = FontWeight.Bold, color = c.ink)
                        Text(
                            "${McpClientManager.categoryLabels[presetTarget.coarseCategory] ?: "Service"} · $authLabel",
                            fontSize = 12.sp,
                            color = c.ink3,
                        )
                    }
                }
            }

            Spacer(Modifier.height(12.dp))
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(18.dp))
                    .background(cardBg)
                    .border(1.dp, c.hair, RoundedCornerShape(18.dp))
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (presetTarget.description.isNotBlank()) {
                    Text(presetTarget.description, fontSize = 13.sp, color = c.ink2)
                }
                Text("Endpoint", fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = c.ink3)
                Box(
                    modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(pillBg).padding(10.dp),
                ) {
                    Text(presetTarget.url, fontSize = 11.5.sp, fontFamily = FontFamily.Monospace, color = c.ink)
                }
                if (presetTarget.officialSource.isNotBlank()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(accent.copy(alpha = 0.10f))
                            .clickable { openUrl(presetTarget.officialSource) }
                            .padding(horizontal = 12.dp, vertical = 9.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("Official setup & docs", fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold, color = accent)
                        Text("Open ↗", fontSize = 12.sp, color = accent, fontWeight = FontWeight.Bold)
                    }
                }

                when (authMode) {
                    "builtin" -> {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .background(okColor.copy(alpha = 0.12f))
                                .padding(horizontal = 12.dp, vertical = 9.dp),
                        ) {
                            Text("Native Android tool — works offline with 0 MB download", fontSize = 12.sp, fontWeight = FontWeight.Medium, color = okColor)
                        }
                    }
                    "none" -> {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .background(okColor.copy(alpha = 0.12f))
                                .padding(horizontal = 12.dp, vertical = 9.dp),
                        ) {
                            Text("No API key required — connect directly", fontSize = 12.sp, fontWeight = FontWeight.Medium, color = okColor)
                        }
                    }
                    "oauth" -> {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .background(accent.copy(alpha = 0.12f))
                                .padding(horizontal = 12.dp, vertical = 9.dp),
                        ) {
                            Text("Sign in with your browser to connect via OAuth 2.1", fontSize = 12.sp, fontWeight = FontWeight.Medium, color = accent)
                        }
                        if (showManualToken) {
                            OutlinedTextField(
                                value = apiKeyInput,
                                onValueChange = { apiKeyInput = it.trim() },
                                label = { Text("Manual Bearer Token") },
                                visualTransformation = PasswordVisualTransformation(),
                                singleLine = true,
                                shape = RoundedCornerShape(12.dp),
                                colors = fieldColors,
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                    }
                    else -> {
                        OutlinedTextField(
                            value = apiKeyInput,
                            onValueChange = { apiKeyInput = it.trim() },
                            label = { Text("API Key / Token") },
                            visualTransformation = PasswordVisualTransformation(),
                            singleLine = true,
                            shape = RoundedCornerShape(12.dp),
                            colors = fieldColors,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
                if (errMsg.isNotEmpty()) {
                    Text(errMsg, fontSize = 12.sp, color = c.bad)
                }
            }

            Spacer(Modifier.height(12.dp))
            Button(
                onClick = {
                    if (!connecting) {
                        connecting = true
                        errMsg = ""
                        scope.launch {
                            val tokenToUse = if (authMode == "oauth" && apiKeyInput.isBlank()) {
                                val oauthRes = com.example.kora.mcp.McpOAuthFlow.authorize(ctx, presetTarget.url)
                                oauthRes.getOrElse { err ->
                                    connecting = false
                                    errMsg = err.message ?: "OAuth sign-in failed"
                                    return@launch
                                }
                            } else apiKeyInput

                            val saved = McpClientManager.addOrUpdate(
                                ctx,
                                McpClientManager.ServerConfig(
                                    name = presetTarget.name,
                                    url = presetTarget.url,
                                    apiKey = tokenToUse,
                                ),
                            )
                            val res = McpClientManager.refreshServer(ctx, saved.id)
                            connecting = false
                            res.onSuccess { tools ->
                                Toast.makeText(ctx, "Connected (${tools.size} tools)", Toast.LENGTH_SHORT).show()
                                connectingPreset = null
                                managingServerId = saved.id
                            }.onFailure { err ->
                                errMsg = err.message ?: "Connection failed"
                            }
                        }
                    }
                },
                enabled = !connecting,
                modifier = Modifier.fillMaxWidth().height(48.dp),
                shape = RoundedCornerShape(14.dp),
                border = if (c.isDark) null else BorderStroke(1.dp, c.hair),
                colors = ButtonDefaults.buttonColors(
                    containerColor = Color.White,
                    contentColor = Color(0xFF111114),
                    disabledContainerColor = Color.White.copy(alpha = 0.55f),
                    disabledContentColor = Color(0xFF111114).copy(alpha = 0.6f),
                ),
            ) {
                val btnText = when {
                    connecting && authMode == "oauth" && apiKeyInput.isBlank() -> "Waiting for browser sign-in..."
                    connecting -> "Connecting..."
                    authMode == "oauth" && apiKeyInput.isBlank() -> "Sign in & connect"
                    else -> "Connect & discover tools"
                }
                Text(btnText, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
            }
            if (authMode == "oauth" && !connecting) {
                TextButton(
                    onClick = { showManualToken = !showManualToken },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        if (showManualToken) "Use browser sign-in instead" else "Or paste a token manually",
                        fontSize = 12.sp,
                        color = c.ink3,
                    )
                }
            }
        }
        return
    }

    // --- SUB-PAGE 2: KORA MANAGE SERVER SCREEN ---
    val managed = managingServerId?.let { id -> servers.firstOrNull { it.id == id } }
    if (managed != null) {
        val isBusy = busyServerId == managed.id
        PageScaffold(title = managed.name, onBack = { managingServerId = null }) {
            GroupCard {
                ListRow(
                    icon = KoraIcons.Spark,
                    title = when {
                        isBusy -> "Testing connection..."
                        managed.lastError.isNotEmpty() -> "Connection failed"
                        managed.tools.isNotEmpty() -> "Connected · ${managed.tools.size} tools"
                        else -> "Not connected yet"
                    },
                    subtitle = managed.lastError.ifEmpty { managed.url },
                    first = true,
                    onClick = null,
                ) {
                    KoraStyleSwitch(
                        checked = managed.enabled,
                        onCheckedChange = { McpClientManager.setEnabled(ctx, managed.id, it) },
                    )
                }
            }

            Spacer(Modifier.height(12.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Button(
                    onClick = {
                        if (!isBusy) {
                            busyServerId = managed.id
                            scope.launch {
                                val res = McpClientManager.refreshServer(ctx, managed.id)
                                busyServerId = null
                                res.onSuccess {
                                    Toast.makeText(ctx, "Connected: ${it.size} tools", Toast.LENGTH_SHORT).show()
                                }.onFailure { err ->
                                    Toast.makeText(ctx, err.message ?: "Failed", Toast.LENGTH_SHORT).show()
                                }
                            }
                        }
                    },
                    enabled = !isBusy,
                    modifier = Modifier.weight(1f).height(44.dp),
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = accent, contentColor = Color.White),
                ) {
                    Text(if (isBusy) "Testing..." else "Refresh tools", fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                }
                OutlinedButton(
                    onClick = {
                        editingServerId = managed.id
                        showCustomDialog = true
                    },
                    modifier = Modifier.height(44.dp),
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(1.2.dp, accent.copy(alpha = 0.75f)),
                    colors = ButtonDefaults.outlinedButtonColors(
                        containerColor = Color.Transparent,
                        contentColor = accent,
                    ),
                ) {
                    Text("Edit", color = accent, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                }
            }

            GroupLabel("Discovered tools (${managed.tools.size})")
            GroupCard {
                if (managed.tools.isEmpty()) {
                    ListRow(
                        icon = KoraIcons.Menu,
                        title = "No tools discovered",
                        subtitle = "Tap Refresh tools to run initialize & tools/list",
                        first = true,
                        onClick = null,
                    )
                } else {
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        managed.tools.forEach { tool ->
                            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(tool.name, fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold, color = c.ink)
                                if (tool.description.isNotBlank()) {
                                    Text(tool.description, fontSize = 11.5.sp, color = c.ink2, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                }
                            }
                        }
                    }
                }
            }

            Spacer(Modifier.height(12.dp))
            var confirmDeleteServer by remember(managed.id) { mutableStateOf(false) }
            OutlinedButton(
                onClick = { confirmDeleteServer = true },
                modifier = Modifier.fillMaxWidth().height(44.dp),
                shape = RoundedCornerShape(12.dp),
                border = BorderStroke(1.dp, c.bad.copy(alpha = 0.45f)),
            ) {
                Text("Delete server", color = c.bad, fontWeight = FontWeight.SemiBold)
            }
            if (confirmDeleteServer) {
                AlertDialog(
                    onDismissRequest = { confirmDeleteServer = false },
                    title = { Text("Delete ${managed.name}?") },
                    text = { Text("This will remove ${managed.name} and its saved settings from Kora.") },
                    confirmButton = {
                        TextButton(
                            onClick = {
                                McpClientManager.remove(ctx, managed.id)
                                confirmDeleteServer = false
                                managingServerId = null
                            },
                        ) { Text("Delete", color = c.bad) }
                    },
                    dismissButton = {
                        TextButton(onClick = { confirmDeleteServer = false }) { Text("Cancel") }
                    },
                )
            }
        }
        return
    }

    // --- MAIN PAGE: MCP SERVERS (CLIENT + INLINE DIRECTORY) | CONNECT COMPUTER (SERVER) ---
    PageScaffold(title = "MCP Servers", onBack = onBack) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(14.dp))
                .background(pillBg)
                .border(1.dp, c.hair, RoundedCornerShape(14.dp))
                .padding(4.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            listOf("MCP Servers", "Connect computer").forEachIndexed { idx, label ->
                val active = tab == idx
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(10.dp))
                        .background(if (active) cardBg else Color.Transparent)
                        .clickable { tab = idx }
                        .padding(vertical = 10.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = label,
                        fontSize = 13.sp,
                        fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
                        color = if (active) c.ink else c.ink3,
                    )
                }
            }
        }

        if (tab == 0) {
            // 1. Added section (shows ONLY already-added servers; clicking opens Manage)
            if (servers.isNotEmpty()) {
                GroupLabel("Added · ${servers.size}")
                GroupCard {
                    servers.forEachIndexed { idx, server ->
                        val isBusy = busyServerId == server.id
                        val statusText = when {
                            isBusy -> "Testing..."
                            server.lastError.isNotEmpty() -> server.lastError
                            !server.enabled -> "Off"
                            server.tools.isNotEmpty() -> "Connected · ${server.tools.size} tools"
                            else -> "Tap to manage"
                        }
                        val statusColor = when {
                            server.lastError.isNotEmpty() -> c.bad
                            !server.enabled -> c.ink3
                            server.tools.isNotEmpty() -> okColor
                            else -> c.ink3
                        }
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { managingServerId = server.id }
                                .padding(horizontal = 14.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            val matchPreset = catalog.firstOrNull {
                                it.url.trim().trimEnd('/').equals(server.url.trim().trimEnd('/'), ignoreCase = true)
                            }
                            McpLogoTile(
                                id = matchPreset?.id.orEmpty(),
                                name = server.name,
                                category = matchPreset?.coarseCategory ?: "prod",
                                logos = logos,
                                sizeDp = 38,
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text(server.name, fontSize = 14.5.sp, fontWeight = FontWeight.SemiBold, color = c.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(statusText, fontSize = 11.5.sp, color = statusColor, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                            KoraStyleSwitch(
                                checked = server.enabled,
                                onCheckedChange = { on -> McpClientManager.setEnabled(ctx, server.id, on) },
                            )
                        }
                        if (idx < servers.lastIndex) {
                            Box(Modifier.fillMaxWidth().padding(start = 64.dp).height(0.5.dp).background(c.hair))
                        }
                    }
                }
            }

            // 2. Inline Service directory (exact Kora McpCatalogScreen layout)
            val addedByUrl = servers.associateBy { it.url.trim().trimEnd('/').lowercase() }
            val q = catalogQuery.trim()
            val availableCats = McpClientManager.categoryOrder.filter { cat ->
                cat == "all" || catalog.any { it.coarseCategory == cat }
            }
            val filtered = catalog.filter { item ->
                (selectedCategory == "all" || item.coarseCategory == selectedCategory) &&
                    (q.isEmpty() || item.name.contains(q, ignoreCase = true) ||
                        item.description.contains(q, ignoreCase = true) ||
                        item.category.contains(q, ignoreCase = true))
            }

            GroupLabel("Service directory · ${filtered.size}")
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(46.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(pillBg)
                    .border(1.dp, c.hair, RoundedCornerShape(14.dp))
                    .padding(horizontal = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(
                    imageVector = Icons.Rounded.Search,
                    contentDescription = null,
                    tint = c.ink3,
                    modifier = Modifier.size(19.dp),
                )
                Box(modifier = Modifier.weight(1f)) {
                    if (catalogQuery.isEmpty()) {
                        Text(
                            text = "Search GitHub, Exa, Tavily, Supabase...",
                            fontSize = 13.5.sp,
                            color = c.ink3,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    BasicTextField(
                        value = catalogQuery,
                        onValueChange = { catalogQuery = it },
                        singleLine = true,
                        textStyle = TextStyle(color = c.ink, fontSize = 13.5.sp),
                        cursorBrush = SolidColor(accent),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                if (catalogQuery.isNotEmpty()) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = "Clear",
                        tint = c.ink3,
                        modifier = Modifier
                            .size(18.dp)
                            .clickable { catalogQuery = "" },
                    )
                }
            }
            Spacer(Modifier.height(10.dp))

            // Horizontal category filter chips (All, AI, Data, Dev, Comm, Productivity, Design, Cloud, Web, Maps)
            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(7.dp),
            ) {
                availableCats.forEach { cat ->
                    val sel = selectedCategory == cat
                    val chipColor = if (cat == "all") accent else categoryColor(cat)
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(10.dp))
                            .background(if (sel) chipColor else pillBg)
                            .border(1.dp, if (sel) chipColor else c.hair, RoundedCornerShape(10.dp))
                            .clickable { selectedCategory = cat }
                            .padding(horizontal = 12.dp, vertical = 7.dp),
                    ) {
                        Text(
                            text = McpClientManager.categoryLabels[cat] ?: cat,
                            fontSize = 12.sp,
                            fontWeight = if (sel) FontWeight.SemiBold else FontWeight.Medium,
                            color = if (sel) Color.White else c.ink,
                        )
                    }
                }
            }
            Spacer(Modifier.height(12.dp))

            // Custom MCP server entry (always visible at top )
            GroupCard {
                ListRow(
                    icon = KoraIcons.Spark,
                    title = "Custom MCP server",
                    subtitle = "Any HTTP / SSE MCP endpoint",
                    first = true,
                    onClick = {
                        editingServerId = null
                        showCustomDialog = true
                    },
                ) {
                    RowChevron()
                }
            }
            Spacer(Modifier.height(12.dp))

            // Full directory list shown inline (clicking already-added opens Manage directly!)
            GroupCard {
                if (filtered.isEmpty()) {
                    ListRow(
                        icon = KoraIcons.Menu,
                        title = "No matching services",
                        subtitle = "Try another keyword or switch category",
                        first = true,
                        onClick = null,
                    )
                } else {
                    filtered.forEachIndexed { idx, item ->
                        val existing = addedByUrl[item.url.trim().trimEnd('/').lowercase()]
                        val tint = categoryColor(item.coarseCategory)
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    if (existing != null) managingServerId = existing.id
                                    else connectingPreset = item
                                }
                                .padding(horizontal = 14.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            McpLogoTile(
                                id = item.id,
                                name = item.name,
                                category = item.coarseCategory,
                                logos = logos,
                                sizeDp = 38,
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text(item.name, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = c.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(
                                    item.description.ifBlank { item.url },
                                    fontSize = 11.5.sp,
                                    color = c.ink3,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            if (existing != null) {
                                Text(
                                    text = "Added",
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = okColor,
                                    modifier = Modifier
                                        .background(okColor.copy(alpha = 0.14f), RoundedCornerShape(7.dp))
                                        .padding(horizontal = 7.dp, vertical = 3.dp),
                                )
                            } else {
                                val authBadge = when (item.auth) {
                                    "builtin" -> "Built-in" to okColor
                                    "none" -> "Free" to okColor
                                    "oauth" -> "Sign in" to accent
                                    else -> "API key" to c.ink3
                                }
                                Text(
                                    text = authBadge.first,
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = authBadge.second,
                                    modifier = Modifier
                                        .background(authBadge.second.copy(alpha = 0.13f), RoundedCornerShape(6.dp))
                                        .padding(horizontal = 6.dp, vertical = 3.dp),
                                )
                            }
                        }
                        if (idx < filtered.lastIndex) {
                            Box(Modifier.fillMaxWidth().padding(start = 64.dp).height(0.5.dp).background(c.hair))
                        }
                    }
                }
            }
        } else {
            // --- KORA CONNECT COMPUTER (INBOUND MCP SERVER) ---
            Spacer(Modifier.height(14.dp))
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                val statusColor = if (srv.running) okColor else c.ink3
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(20.dp))
                        .background(cardBg)
                        .border(1.dp, if (srv.running) okColor.copy(alpha = 0.35f) else c.hair, RoundedCornerShape(20.dp))
                        .padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Box(Modifier.size(10.dp).clip(CircleShape).background(statusColor))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = if (srv.running) "Listening on :${srv.port}" else "Server stopped",
                            fontSize = 15.5.sp,
                            fontWeight = FontWeight.Bold,
                            color = c.ink,
                        )
                        Text(
                            text = "${srv.requestCount} requests · ${if (srv.localOnly) "USB / localhost" else "LAN / Tailscale"}",
                            fontSize = 11.5.sp,
                            color = c.ink3,
                        )
                    }
                    KoraStyleSwitch(
                        checked = srv.running,
                        onCheckedChange = { on -> if (on) KoraMcpServer.start(ctx) else KoraMcpServer.stop(ctx) },
                    )
                }
                if (srv.lastError.isNotEmpty()) {
                    Text(srv.lastError, fontSize = 12.sp, color = c.bad)
                }

                Row(
                    modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(pillBg).padding(4.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    listOf("USB (ADB)" to true, "Network (Wi-Fi)" to false).forEach { (label, isLocal) ->
                        val active = srv.localOnly == isLocal
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(9.dp))
                                .background(if (active) cardBg else Color.Transparent)
                                .clickable { KoraMcpServer.updateConfig(ctx, srv.port, isLocal) }
                                .padding(vertical = 9.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(label, fontSize = 12.5.sp, fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium, color = if (active) c.ink else c.ink3)
                        }
                    }
                }

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(18.dp))
                        .background(cardBg)
                        .border(1.dp, c.hair, RoundedCornerShape(18.dp))
                        .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    if (srv.localOnly) {
                        val adbCmd = "adb forward tcp:${srv.port} tcp:${srv.port}"
                        Text("1. Forward port over USB:", fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold, color = c.ink)
                        Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(pillBg).padding(10.dp)) {
                            Text(adbCmd, fontSize = 12.sp, fontFamily = FontFamily.Monospace, color = c.ink)
                        }
                        OutlinedButton(
                            onClick = { copyText("ADB command", adbCmd) },
                            modifier = Modifier.fillMaxWidth().height(40.dp),
                            shape = RoundedCornerShape(10.dp),
                            border = BorderStroke(1.dp, c.hair),
                        ) {
                            Text("Copy ADB command", fontSize = 12.sp, color = c.ink, fontWeight = FontWeight.SemiBold)
                        }
                    }
                    Text("Paste into Claude / Cursor / Antigravity MCP config:", fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold, color = c.ink)
                    Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(pillBg).padding(10.dp)) {
                        Text(KoraMcpServer.endpointUrl(), fontSize = 12.sp, fontFamily = FontFamily.Monospace, color = c.ink2)
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = { copyText("MCP JSON", KoraMcpServer.configSnippet()) },
                            modifier = Modifier.weight(1f).height(42.dp),
                            shape = RoundedCornerShape(11.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = accent, contentColor = Color.White),
                        ) {
                            Text("Copy MCP JSON", fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold)
                        }
                        OutlinedButton(
                            onClick = { copyText("Endpoint URL", KoraMcpServer.endpointUrl()) },
                            modifier = Modifier.height(42.dp),
                            shape = RoundedCornerShape(11.dp),
                            border = BorderStroke(1.dp, c.hair),
                        ) {
                            Text("Copy URL", fontSize = 12.sp, color = c.ink, fontWeight = FontWeight.SemiBold)
                        }
                    }
                }

                // Permanent setup guide (Tailscale) so the URL never changes after restarts / Wi-Fi switches.
                val tailscaleIp = remember(srv.running, srv.localOnly, srv.port) { KoraMcpServer.tailscaleIpAddress() }
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(18.dp))
                        .background(cardBg)
                        .border(1.dp, if (tailscaleIp != null) okColor.copy(alpha = 0.35f) else c.hair, RoundedCornerShape(18.dp))
                        .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            "Permanent setup guide",
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Bold,
                            color = c.ink,
                        )
                        Text(
                            text = if (tailscaleIp != null) "Tailscale active" else "One-time setup",
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = if (tailscaleIp != null) okColor else c.ink3,
                        )
                    }
                    listOf(
                        "1. Install Tailscale on phone and PC, sign in with the same account, and turn Connect ON.",
                        "2. Keep mode on Network (Wi-Fi) and do not rotate the Bearer token after pairing.",
                        "3. Set battery optimization to Unrestricted for both Tailscale and Kora.",
                        "4. Paste the MCP JSON into Claude, Cursor, or Antigravity config and reload MCP servers.",
                    ).forEach { step ->
                        Text(step, fontSize = 11.5.sp, color = c.ink2, lineHeight = 16.sp)
                    }
                    if (tailscaleIp != null && !srv.localOnly) {
                        val tsUrl = KoraMcpServer.endpointUrl(tailscaleIp)
                        Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(pillBg).padding(10.dp)) {
                            Text(tsUrl, fontSize = 12.sp, fontFamily = FontFamily.Monospace, color = okColor)
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(
                                onClick = { copyText("Tailscale MCP JSON", KoraMcpServer.configSnippet(tailscaleIp)) },
                                modifier = Modifier.weight(1f).height(40.dp),
                                shape = RoundedCornerShape(10.dp),
                                colors = ButtonDefaults.buttonColors(containerColor = accent, contentColor = Color.White),
                            ) {
                                Text("Copy Tailscale JSON", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                            }
                            OutlinedButton(
                                onClick = { copyText("Tailscale URL", tsUrl) },
                                modifier = Modifier.height(40.dp),
                                shape = RoundedCornerShape(10.dp),
                                border = BorderStroke(1.dp, c.hair),
                            ) {
                                Text("Copy URL", fontSize = 12.sp, color = c.ink, fontWeight = FontWeight.SemiBold)
                            }
                        }
                    }
                }

                GroupCard {
                    ListRow(
                        icon = KoraIcons.Gear,
                        title = "Advanced",
                        subtitle = "Port, Bearer token & task log (${logs.size})",
                        first = true,
                        onClick = { showAdvanced = !showAdvanced },
                    ) {
                        RowValue(if (showAdvanced) "Hide" else "Show", ValueTone.Plain)
                    }
                }

                if (showAdvanced) {
                    GroupCard {
                        Column(
                            modifier = Modifier.fillMaxWidth().padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                OutlinedTextField(
                                    value = portDraft,
                                    onValueChange = { portDraft = it.filter { ch -> ch.isDigit() }.take(5) },
                                    modifier = Modifier.weight(1f),
                                    label = { Text("Port") },
                                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                    singleLine = true,
                                    shape = RoundedCornerShape(12.dp),
                                    colors = fieldColors,
                                )
                                Button(
                                    onClick = {
                                        val p = portDraft.toIntOrNull() ?: 8765
                                        KoraMcpServer.updateConfig(ctx, p, srv.localOnly)
                                        Toast.makeText(ctx, "Port saved: $p", Toast.LENGTH_SHORT).show()
                                    },
                                    shape = RoundedCornerShape(12.dp),
                                    colors = ButtonDefaults.buttonColors(containerColor = accent, contentColor = Color.White),
                                    modifier = Modifier.height(48.dp),
                                ) { Text("Apply", fontWeight = FontWeight.SemiBold) }
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text("Bearer token", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = c.ink2)
                                    Text(ExecutorProviderSettings.maskApiKey(srv.token), fontSize = 12.sp, color = c.ink3)
                                }
                                Row {
                                    TextButton(onClick = { copyText("Bearer token", srv.token) }) {
                                        Text("Copy", color = accent, fontWeight = FontWeight.SemiBold)
                                    }
                                    TextButton(onClick = { confirmRotate = true }) {
                                        Text("Rotate", color = c.warn, fontWeight = FontWeight.SemiBold)
                                    }
                                }
                            }
                            if (logs.isNotEmpty()) {
                                val fmt = remember { SimpleDateFormat("HH:mm:ss", Locale.getDefault()) }
                                Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                                    Text("Recent calls", fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold, color = c.ink3)
                                    logs.take(10).forEach { log ->
                                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                            Text(
                                                "${log.method}: ${log.detail}",
                                                fontSize = 12.sp,
                                                color = if (log.ok) c.ink else c.bad,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                                modifier = Modifier.weight(1f),
                                            )
                                            Text(fmt.format(Date(log.tsMs)), fontSize = 11.sp, color = c.ink3)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
        Spacer(Modifier.height(16.dp))
    }

    if (confirmRotate) {
        AlertDialog(
            onDismissRequest = { confirmRotate = false },
            containerColor = c.surface,
            shape = RoundedCornerShape(18.dp),
            title = { Text("Rotate bearer token?", color = c.ink, fontSize = 16.sp, fontWeight = FontWeight.Bold) },
            text = { Text("Existing MCP clients will need the new token to reconnect.", color = c.ink2, fontSize = 13.5.sp) },
            confirmButton = {
                TextButton(onClick = {
                    KoraMcpServer.rotateToken(ctx)
                    confirmRotate = false
                    Toast.makeText(ctx, "Token rotated", Toast.LENGTH_SHORT).show()
                }) { Text("Rotate", color = c.warn, fontWeight = FontWeight.SemiBold) }
            },
            dismissButton = {
                TextButton(onClick = { confirmRotate = false }) { Text("Cancel", color = c.ink3) }
            },
        )
    }

    if (showCustomDialog) {
        val existing = editingServerId?.let { id -> servers.firstOrNull { it.id == id } }
        var newName by remember(editingServerId) { mutableStateOf(existing?.name.orEmpty()) }
        var newUrl by remember(editingServerId) { mutableStateOf(existing?.url.orEmpty()) }
        var newKey by remember(editingServerId) { mutableStateOf("") }

        AlertDialog(
            onDismissRequest = { showCustomDialog = false },
            containerColor = c.surface,
            shape = RoundedCornerShape(20.dp),
            title = { Text(if (existing != null) "Edit MCP server" else "Custom MCP server", color = c.ink, fontSize = 17.sp, fontWeight = FontWeight.Bold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(
                        value = newName,
                        onValueChange = { newName = it.take(32) },
                        label = { Text("Name") },
                        singleLine = true,
                        shape = RoundedCornerShape(12.dp),
                        colors = fieldColors,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = newUrl,
                        onValueChange = { newUrl = it.trim() },
                        label = { Text("MCP Server URL") },
                        singleLine = true,
                        shape = RoundedCornerShape(12.dp),
                        colors = fieldColors,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = newKey,
                        onValueChange = { newKey = it.trim() },
                        label = {
                            Text(
                                if (existing != null && existing.apiKey.isNotBlank() && newKey.isEmpty()) {
                                    "API Key (${ExecutorProviderSettings.maskApiKey(existing.apiKey)})"
                                } else {
                                    "API Key / Bearer Token (optional)"
                                },
                            )
                        },
                        visualTransformation = PasswordVisualTransformation(),
                        singleLine = true,
                        shape = RoundedCornerShape(12.dp),
                        colors = fieldColors,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            },
            confirmButton = {
                TextButton(
                    enabled = newName.isNotBlank() && newUrl.isNotBlank(),
                    onClick = {
                        val effectiveKey = newKey.ifBlank { existing?.apiKey.orEmpty() }
                        val saved = McpClientManager.addOrUpdate(
                            ctx,
                            existing?.copy(name = newName, url = newUrl, apiKey = effectiveKey)
                                ?: McpClientManager.ServerConfig(name = newName, url = newUrl, apiKey = effectiveKey),
                        )
                        showCustomDialog = false
                        editingServerId = null
                        busyServerId = saved.id
                        scope.launch {
                            val res = McpClientManager.refreshServer(ctx, saved.id)
                            busyServerId = null
                            res.onSuccess {
                                Toast.makeText(ctx, "Connected (${it.size} tools)", Toast.LENGTH_SHORT).show()
                                managingServerId = saved.id
                            }.onFailure { err ->
                                Toast.makeText(ctx, err.message ?: "Saved (refresh failed)", Toast.LENGTH_SHORT).show()
                            }
                        }
                    },
                ) { Text("Save & Connect", color = accent, fontWeight = FontWeight.SemiBold) }
            },
            dismissButton = {
                TextButton(onClick = { showCustomDialog = false }) { Text("Cancel", color = c.ink3) }
            },
        )
    }
}
