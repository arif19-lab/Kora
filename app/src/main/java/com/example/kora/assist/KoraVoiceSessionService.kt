package com.example.kora.assist

import android.content.Intent
import android.os.Bundle
import android.service.voice.VoiceInteractionSession
import android.service.voice.VoiceInteractionSessionService
import com.example.kora.MainActivity

/** Handles system assistant invocations (power button hold, home gesture, corner swipe). */
class KoraVoiceSessionService : VoiceInteractionSessionService() {
    override fun onNewSession(args: Bundle?): VoiceInteractionSession = KoraVoiceSession(this)
}

private class KoraVoiceSession(private val host: VoiceInteractionSessionService) : VoiceInteractionSession(host) {
    override fun onShow(args: Bundle?, showFlags: Int) {
        super.onShow(args, showFlags)
        val intent = com.example.kora.ui.VoiceCallActivity.intent(host, instantWake = true)
        runCatching { host.startActivity(intent) }
        finish()
    }
}
