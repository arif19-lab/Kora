package com.example.kora.ui

import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import com.example.kora.KoraApp
import com.example.kora.live.VoiceCallSession
import com.example.kora.ui.theme.KoraTheme

/**
 * Standalone Siri-like voice call overlay launched by WakeWordService / Default Digital Assistant.
 * Uses excludeFromRecents=true so ending the call returns the user cleanly to their previous app or Home
 * without leaving Kora's full MainActivity open.
 */
class VoiceCallActivity : ComponentActivity() {
    private var explicitEnd = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
        )
        val settings = (application as KoraApp).settings
        if (intent?.getBooleanExtra(EXTRA_INSTANT_WAKE, true) == true) {
            VoiceCallSession.start(this, settings.config.value)
        }
        setContent {
            KoraTheme(darkTheme = true) {
                val callState by VoiceCallSession.state.collectAsState()
                val statusText by VoiceCallSession.statusText.collectAsState()
                val transcript by VoiceCallSession.transcript.collectAsState()
                val muted by VoiceCallSession.muted.collectAsState()
                val speaker by VoiceCallSession.speaker.collectAsState()
                val autoEndTick by VoiceCallSession.autoEndTick.collectAsState()

                val initialEndTick = androidx.compose.runtime.remember { VoiceCallSession.autoEndTick.value }
                LaunchedEffect(autoEndTick) {
                    if (autoEndTick > initialEndTick) {
                        explicitEnd = true
                        finish()
                    }
                }
                BackHandler {
                    // Collapse back to previous app/Home while keeping call alive in background.
                    moveTaskToBack(true)
                }

                VoiceCallScreen(
                    callState = callState,
                    statusText = statusText,
                    transcript = transcript,
                    muted = muted,
                    speaker = speaker,
                    onToggleMute = { VoiceCallSession.toggleMute() },
                    onToggleSpeaker = { VoiceCallSession.toggleSpeaker() },
                    onSendText = { VoiceCallSession.sendText(it) },
                    onCollapse = { moveTaskToBack(true) },
                    onEndCall = {
                        explicitEnd = true
                        VoiceCallSession.stop()
                        finish()
                    },
                )
            }
        }
    }

    override fun onStart() {
        super.onStart()
        // Hide floating overlay completely while full-screen Call Activity is active
        com.example.kora.overlay.KoraOrbOverlay.setCallScreenActive(true)
        com.example.kora.overlay.KoraOrbOverlay.hide()
    }

    override fun onStop() {
        com.example.kora.overlay.KoraOrbOverlay.setCallScreenActive(false)
        // Show compact floating island overlay when call activity is minimized to Home/background
        if (VoiceCallSession.isCallActive() && !explicitEnd && !isChangingConfigurations) {
            com.example.kora.overlay.KoraOrbOverlay.show(applicationContext)
            com.example.kora.overlay.KoraOrbOverlay.setIslandMode(true)
        }
        super.onStop()
    }

    override fun onDestroy() {
        // NEVER kill the active call when Android/ColorOS finishes an excludeFromRecents overlay
        // upon launching another app (e.g. open_app("Calculator") or open_app("YouTube")).
        // Only stop when the user tapped End Call or auto-end fired.
        if (explicitEnd && !isChangingConfigurations) {
            VoiceCallSession.stop()
        }
        super.onDestroy()
    }

    companion object {
        const val EXTRA_INSTANT_WAKE = "kora_instant_wake"

        fun intent(context: Context, instantWake: Boolean = true): Intent =
            Intent(context, VoiceCallActivity::class.java).apply {
                addFlags(
                    Intent.FLAG_ACTIVITY_NEW_TASK or
                        Intent.FLAG_ACTIVITY_SINGLE_TOP or
                        Intent.FLAG_ACTIVITY_CLEAR_TOP or
                        Intent.FLAG_ACTIVITY_NO_ANIMATION,
                )
                putExtra(EXTRA_INSTANT_WAKE, instantWake)
            }
    }
}
