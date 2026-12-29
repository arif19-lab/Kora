package com.example.kora.core

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.app.RemoteInput

class PairingCodeReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.action != WirelessAdbManager.ACTION_PAIR_CODE) return
        val code = RemoteInput.getResultsFromIntent(intent)
            ?.getCharSequence(WirelessAdbManager.KEY_PAIR_CODE)
            ?.toString()
            .orEmpty()
        WirelessAdbManager.submitPairingCode(context, code)
    }
}
