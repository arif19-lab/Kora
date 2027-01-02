package com.example.kora

import android.Manifest
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.LaunchedEffect
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import kotlinx.coroutines.launch
import androidx.compose.ui.Modifier
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.example.kora.core.Permissions
import com.example.kora.core.RecoveryManager
import com.example.kora.core.ShizukuHelper
import com.example.kora.core.WirelessAdbManager
import com.example.kora.core.WirelessDebuggingHelper
import com.example.kora.live.VoiceCallSession
import com.example.kora.ui.AppAccessScreen
import com.example.kora.ui.FreeTtsAppsScreen
import com.example.kora.ui.GeminiModelScreen
import com.example.kora.ui.NotificationsScreen
import com.example.kora.ui.HomeScreen
import com.example.kora.ui.KoraSplash
import com.example.kora.ui.PairingWizardScreen
import com.example.kora.ui.PhoneControlScreen
import com.example.kora.ui.RecoveryScreen
import com.example.kora.ui.SettingsScreen
import com.example.kora.ui.VoiceCallScreen
import com.example.kora.ui.theme.KoraTheme

private enum class KoraRoute { Home, Call, Settings, PhoneControl, AppAccess, Notifications, FreeTtsApps, PairingWizard, Recovery, GeminiModel, Provider, Mcp, PersonalMemory, AppMemory }

class MainActivity : ComponentActivity() {
    private val wakeTrigger = kotlinx.coroutines.flow.MutableStateFlow(0L)

    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (intent.getBooleanExtra(EXTRA_OPEN_VOICE_CALL, false)) {
            wakeTrigger.value = System.currentTimeMillis()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val settings = (application as KoraApp).settings
        if (intent?.getBooleanExtra(EXTRA_OPEN_VOICE_CALL, false) == true) {
            wakeTrigger.value = System.currentTimeMillis()
        }

        com.example.kora.live.HomeChatSession.ensureLoaded(this@MainActivity)
        setContent {
            val isDark = isSystemInDarkTheme()
            var showSplash by rememberSaveable {
                mutableStateOf(
                    savedInstanceState == null &&
                        com.example.kora.ui.KoraSplashPrefs.isEnabled(this@MainActivity) &&
                        intent?.getBooleanExtra(EXTRA_OPEN_VOICE_CALL, false) != true &&
                        intent?.getBooleanExtra(EXTRA_INSTANT_WAKE, false) != true,
                )
            }
            val lightBars = !isDark && !showSplash
            LaunchedEffect(lightBars) {
                enableEdgeToEdge(
                    statusBarStyle = if (lightBars) SystemBarStyle.light(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT)
                    else SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
                    navigationBarStyle = if (lightBars) SystemBarStyle.light(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT)
                    else SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
                )
            }
            KoraTheme(darkTheme = isDark) {
                val config by settings.config.collectAsState()
                val callState by VoiceCallSession.state.collectAsState()
                val statusText by VoiceCallSession.statusText.collectAsState()
                val transcript by VoiceCallSession.transcript.collectAsState()
                LaunchedEffect(Unit) {
                    com.example.kora.mcp.McpClientManager.ensureLoaded(this@MainActivity)
                    com.example.kora.mcp.KoraMcpServer.ensureLoaded(this@MainActivity)
                }
                val homeMessages by com.example.kora.live.HomeChatSession.messages.collectAsState()
                val homeChatBusy by com.example.kora.live.HomeChatSession.busy.collectAsState()
                val homeLiveThinking by com.example.kora.live.HomeChatSession.liveThinking.collectAsState()
                val homeLiveReply by com.example.kora.live.HomeChatSession.liveReply.collectAsState()
                val homeSessions by com.example.kora.live.HomeChatSession.sessions.collectAsState()
                val activeHomeSessionId by com.example.kora.live.HomeChatSession.activeSessionId.collectAsState()
                val combinedTranscript = remember(transcript, homeMessages) {
                    (homeMessages + transcript).sortedBy { it.ts }
                }
                val muted by VoiceCallSession.muted.collectAsState()
                val speaker by VoiceCallSession.speaker.collectAsState()

                var route by remember { mutableStateOf(KoraRoute.Home) }
                val wakeTick by wakeTrigger.collectAsState()
                val autoEndTick by VoiceCallSession.autoEndTick.collectAsState()
                LaunchedEffect(autoEndTick) {
                    if (autoEndTick > 0L && route == KoraRoute.Call) {
                        route = KoraRoute.Home
                    }
                }
                LaunchedEffect(wakeTick) {
                    if (wakeTick > 0L) {
                        route = KoraRoute.Call
                        if (intent?.getBooleanExtra(EXTRA_INSTANT_WAKE, false) == true) {
                            VoiceCallSession.start(this@MainActivity, config)
                        }
                    }
                }
                BackHandler(enabled = route != KoraRoute.Home) {
                    route = when (route) {
                        KoraRoute.Provider -> KoraRoute.GeminiModel
                        KoraRoute.PhoneControl, KoraRoute.AppAccess, KoraRoute.Notifications, KoraRoute.Recovery, KoraRoute.GeminiModel, KoraRoute.Mcp, KoraRoute.PersonalMemory, KoraRoute.AppMemory -> KoraRoute.Settings
                        KoraRoute.PairingWizard -> KoraRoute.PhoneControl
                        KoraRoute.FreeTtsApps -> KoraRoute.Notifications
                        KoraRoute.Settings, KoraRoute.Call -> KoraRoute.Home
                        KoraRoute.Home -> KoraRoute.Home
                    }
                }
                var perms by remember { mutableStateOf(Permissions.check(this)) }
                LaunchedEffect(perms.micAllowed) {
                    if (perms.micAllowed) {
                        com.example.kora.wakeword.WakeWordService.ensureRunning(this@MainActivity)
                    }
                }
                val recoveryState by RecoveryManager.state.collectAsState()
                val shizukuStatus by ShizukuHelper.status.collectAsState()
                LaunchedEffect(shizukuStatus.shellBound, shizukuStatus.ready) {
                    if (shizukuStatus.shellBound || shizukuStatus.ready) {
                        com.example.kora.core.PersonalMemory.retryRestoreIfEmpty(this@MainActivity)
                    }
                }
                val wirelessStatus by WirelessDebuggingHelper.status.collectAsState()
                val wirelessAdbState by WirelessAdbManager.state.collectAsState()
                val scope = rememberCoroutineScope()
                val a11yConnected by com.example.kora.accessibility.KoraAccessibilityService.connected.collectAsState()
                LaunchedEffect(a11yConnected) {
                    perms = Permissions.check(this@MainActivity)
                }
                LaunchedEffect(recoveryState.hideFromRecents) {
                    val am = getSystemService(android.app.ActivityManager::class.java)
                    runCatching { am?.appTasks?.forEach { it.setExcludeFromRecents(recoveryState.hideFromRecents) } }
                }

                val lifecycleOwner = LocalLifecycleOwner.current
                DisposableEffect(lifecycleOwner) {
                    val observer = LifecycleEventObserver { _, event ->
                        if (event == Lifecycle.Event.ON_RESUME) {
                            perms = Permissions.check(this@MainActivity)
                            RecoveryManager.refresh(this@MainActivity)
                            ShizukuHelper.autoBindIfReady()
                            WirelessDebuggingHelper.refresh(this@MainActivity)
                        }
                    }
                    lifecycleOwner.lifecycle.addObserver(observer)
                    onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
                }

                val permLauncher = rememberLauncherForActivityResult(
                    ActivityResultContracts.RequestMultiplePermissions(),
                ) {
                    perms = Permissions.check(this)
                }

                fun requestAudioAndNotifications() {
                    val needed = buildList {
                        add(Manifest.permission.RECORD_AUDIO)
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                            add(Manifest.permission.POST_NOTIFICATIONS)
                        }
                    }
                    permLauncher.launch(needed.toTypedArray())
                }

                fun startCallFlow() {
                    when {
                        !config.isReady -> route = KoraRoute.GeminiModel
                        !perms.micAllowed -> requestAudioAndNotifications()
                        else -> {
                            VoiceCallSession.start(this@MainActivity, config)
                            route = KoraRoute.Call
                        }
                    }
                }

                val isCallRoute = route == KoraRoute.Call
                Box(modifier = Modifier.fillMaxSize()) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(
                            if (isCallRoute) androidx.compose.ui.graphics.Color(0xFF232325)
                            else com.example.kora.ui.theme.KoraUi.colors.forChat().bg,
                        )
                        .then(if (isCallRoute) Modifier else Modifier.safeDrawingPadding()),
                ) {
                    val callActive = callState == com.example.kora.live.CallState.Live ||
                        callState == com.example.kora.live.CallState.Connecting
                    if (route != KoraRoute.Call && callActive) {
                        com.example.kora.ui.components.ActiveCallBar(
                            statusText = statusText,
                            onClick = { route = KoraRoute.Call },
                        )
                    }
                    Box(modifier = Modifier.weight(1f).fillMaxSize()) {
                    when (route) {
                        KoraRoute.Home -> HomeScreen(
                            config = config,
                            perms = perms,
                            transcript = combinedTranscript,
                            chatBusy = homeChatBusy,
                            liveThinking = homeLiveThinking,
                            liveReply = homeLiveReply,
                            sessions = homeSessions,
                            activeSessionId = activeHomeSessionId,
                            onOpenSession = { id -> com.example.kora.live.HomeChatSession.openSession(id) },
                            onDeleteSession = { id -> com.example.kora.live.HomeChatSession.deleteSession(id) },
                            onStartCall = ::startCallFlow,
                            onNewChat = {
                                VoiceCallSession.stop(this@MainActivity)
                                com.example.kora.live.HomeChatSession.startNewChat()
                            },
                            onSendTextWithAttachments = { msg, atts ->
                                val hasCustom = com.example.kora.core.ExecutorProviderSettings.activeConfig(this@MainActivity) != null
                                when {
                                    callState == com.example.kora.live.CallState.Live ||
                                        callState == com.example.kora.live.CallState.Connecting -> if (msg.isNotBlank()) VoiceCallSession.sendText(msg)
                                    hasCustom || config.isReady -> com.example.kora.live.HomeChatSession.send(this@MainActivity, msg, atts)
                                    else -> route = KoraRoute.GeminiModel
                                }
                            },
                            onSendText = { msg ->
                                val hasCustom = com.example.kora.core.ExecutorProviderSettings.activeConfig(this@MainActivity) != null
                                when {
                                    callState == com.example.kora.live.CallState.Live ||
                                        callState == com.example.kora.live.CallState.Connecting -> VoiceCallSession.sendText(msg)
                                    hasCustom || config.isReady -> com.example.kora.live.HomeChatSession.send(this@MainActivity, msg)
                                    else -> route = KoraRoute.GeminiModel
                                }
                            },
                            onOpenSettings = { route = KoraRoute.Settings },
                            onOpenPhoneControl = { route = KoraRoute.PhoneControl },
                        )
                        KoraRoute.Call -> VoiceCallScreen(
                            callState = callState,
                            statusText = statusText,
                            transcript = transcript,
                            muted = muted,
                            speaker = speaker,
                            onToggleMute = { VoiceCallSession.toggleMute() },
                            onToggleSpeaker = { VoiceCallSession.toggleSpeaker() },
                            onSendText = { VoiceCallSession.sendText(it) },
                            onCollapse = { route = KoraRoute.Home },
                            onEndCall = {
                                VoiceCallSession.stop(this@MainActivity)
                                route = KoraRoute.Home
                            },
                        )
                        KoraRoute.Settings -> SettingsScreen(
                            config = config,
                            perms = perms,
                            onOpenGeminiModel = { route = KoraRoute.GeminiModel },
                            onOpenProvider = { route = KoraRoute.Provider },
                            onOpenMcp = { route = KoraRoute.Mcp },
                            onOpenPersonalMemory = { route = KoraRoute.PersonalMemory },
                            onOpenAppMemory = { route = KoraRoute.AppMemory },
                            onOpenPhoneControl = { route = KoraRoute.PhoneControl },
                            onOpenAppAccess = { route = KoraRoute.AppAccess },
                            onOpenNotifications = { route = KoraRoute.Notifications },
                            onOpenRecovery = { route = KoraRoute.Recovery },
                            onClearChat = {
                                VoiceCallSession.stop(this@MainActivity)
                                com.example.kora.live.HomeChatSession.clearAll()
                                route = KoraRoute.Home
                            },
                            onBack = { route = KoraRoute.Home },
                        )
                        KoraRoute.AppAccess -> AppAccessScreen(
                            onBack = { route = KoraRoute.Settings },
                        )
                        KoraRoute.Notifications -> NotificationsScreen(
                            onOpenFreeTtsApps = { route = KoraRoute.FreeTtsApps },
                            onBack = { route = KoraRoute.Settings },
                        )
                        KoraRoute.FreeTtsApps -> FreeTtsAppsScreen(
                            onBack = { route = KoraRoute.Notifications },
                        )
                        KoraRoute.Recovery -> RecoveryScreen(
                            perms = perms,
                            recovery = recoveryState,
                            shizukuActive = (shizukuStatus.shellBound || shizukuStatus.ready) &&
                                wirelessAdbState != com.example.kora.core.WirelessAdbState.Ready,
                            onToggleAutoA11y = { RecoveryManager.setAutoRepairAccessibility(this@MainActivity, it) },
                            onToggleBattery = { RecoveryManager.setBatteryWhitelist(this@MainActivity, it) },
                            onToggleBoot = { RecoveryManager.setRestoreAfterReboot(this@MainActivity, it) },
                            onRepairNow = {
                                scope.launch {
                                    RecoveryManager.repairAccessibility(this@MainActivity)
                                    perms = Permissions.check(this@MainActivity)
                                }
                            },
                            onFixBattery = { Permissions.openBatteryOptimizationSettings(this@MainActivity) },
                            onOpenAppInfo = { Permissions.openAppInfo(this@MainActivity) },
                            onBack = { route = KoraRoute.Settings },
                        )
                        KoraRoute.PairingWizard -> PairingWizardScreen(
                            perms = perms,
                            wirelessAdb = wirelessAdbState,
                            onOpenAccessibility = { Permissions.openAccessibilitySettings(this@MainActivity) },
                            onStartPairing = { WirelessAdbManager.startPairing(this@MainActivity) },
                            onDone = { route = KoraRoute.PhoneControl },
                        )
                        KoraRoute.PhoneControl -> PhoneControlScreen(
                            perms = perms,
                            shizuku = shizukuStatus,
                            wireless = wirelessStatus,
                            wirelessAdb = wirelessAdbState,
                            recovery = recoveryState,
                            onSelectTransport = { t ->
                                RecoveryManager.setShellTransport(this@MainActivity, t)
                                when (t) {
                                    com.example.kora.core.ShellTransport.Wireless ->
                                        WirelessAdbManager.connectIfPaired(this@MainActivity)
                                    com.example.kora.core.ShellTransport.Shizuku ->
                                        ShizukuHelper.reconnect()
                                    com.example.kora.core.ShellTransport.Auto -> {
                                        ShizukuHelper.reconnect()
                                    }
                                }
                            },
                            onShizukuAction = { ShizukuHelper.grantOrOpen(this@MainActivity) },
                            onPairAgain = { route = KoraRoute.PairingWizard },
                            onUnpair = { WirelessAdbManager.unpair(this@MainActivity) },
                            onGrantAll = {
                                scope.launch {
                                    if (shizukuStatus.ready) {
                                        com.example.kora.core.ShizukuHelper.provisionRecovery(this@MainActivity)
                                    }
                                    when {
                                        !perms.micAllowed || !perms.notificationsAllowed -> requestAudioAndNotifications()
                                        !perms.overlayAllowed -> Permissions.openOverlaySettings(this@MainActivity)
                                        !perms.batteryUnrestricted -> Permissions.openBatteryOptimizationSettings(this@MainActivity)
                                    }
                                    perms = Permissions.check(this@MainActivity)
                                }
                            },
                            onFixAccessibility = { Permissions.openAccessibilitySettings(this@MainActivity) },
                            onOpenRecovery = { route = KoraRoute.Recovery },
                            onBack = { route = KoraRoute.Settings },
                        )
                        KoraRoute.GeminiModel -> GeminiModelScreen(
                            config = config,
                            onSave = { key, model, voice, prompt ->
                                settings.save(key, model, voice, prompt)
                            },
                            onOpenProvider = { route = KoraRoute.Provider },
                            onBack = { route = KoraRoute.Settings },
                        )
                        KoraRoute.Provider -> com.example.kora.ui.ProviderSettingsScreen(
                            onBack = { route = KoraRoute.GeminiModel },
                        )
                        KoraRoute.Mcp -> com.example.kora.ui.McpSettingsScreen(
                            onBack = { route = KoraRoute.Settings },
                        )
                        KoraRoute.PersonalMemory -> com.example.kora.ui.PersonalMemoryScreen(
                            onBack = { route = KoraRoute.Settings },
                        )
                        KoraRoute.AppMemory -> com.example.kora.ui.AppMemoryScreen(
                            onBack = { route = KoraRoute.Settings },
                        )
                    }
                    }
                }
                    if (showSplash) {
                        KoraSplash(onFinished = { showSplash = false })
                    }
                }
            }
        }
    }

    companion object {
        const val EXTRA_OPEN_VOICE_CALL = "kora_open_voice_call"
        const val EXTRA_INSTANT_WAKE = "kora_instant_wake"
    }
}
