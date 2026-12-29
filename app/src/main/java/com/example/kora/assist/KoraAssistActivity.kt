package com.example.kora.assist

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import com.example.kora.MainActivity

/** Fallback entry point for OEMs (e.g. ColorOS) that invoke ACTION_ASSIST via Activity instead of VoiceInteractionService. */
class KoraAssistActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (!KoraVoiceInteractionService.showSession()) {
            startActivity(com.example.kora.ui.VoiceCallActivity.intent(this, instantWake = true))
        }
        finish()
    }
}
