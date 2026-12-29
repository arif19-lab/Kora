package com.example.kora.assist

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.service.voice.VoiceInteractionService
import android.service.voice.VoiceInteractionSession
import com.example.kora.MainActivity
import com.example.kora.wakeword.WakeWordService

/**
 * Enables Kora as Android's Default Digital Assistant (Settings > Default apps > Digital assistant).
 * Keeps Kora's WakeWordService alive and provides BAL-exempt launching into the voice call screen.
 */
class KoraVoiceInteractionService : VoiceInteractionService() {
    override fun onReady() {
        super.onReady()
        active = this
        WakeWordService.ensureRunning(this)
    }

    override fun onShutdown() {
        if (active === this) active = null
        super.onShutdown()
    }

    companion object {
        @Volatile
        private var active: KoraVoiceInteractionService? = null

        fun isBound(): Boolean = active != null

        fun showSession(): Boolean {
            val service = active ?: return false
            return runCatching {
                service.showSession(
                    Bundle(),
                    VoiceInteractionSession.SHOW_WITH_ASSIST or VoiceInteractionSession.SHOW_WITH_SCREENSHOT,
                )
            }.isSuccess
        }

        fun openVoiceCall(context: Context, instantWake: Boolean = true): Boolean {
            val service = active ?: return false
            val intent = com.example.kora.ui.VoiceCallActivity.intent(context, instantWake = instantWake)
            return runCatching { service.startActivity(intent) }.isSuccess
        }
    }
}
