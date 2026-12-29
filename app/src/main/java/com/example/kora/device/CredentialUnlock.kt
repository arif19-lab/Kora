package com.example.kora.device

import android.os.Build

object CredentialUnlock {
    fun supported(sdk: Int = Build.VERSION.SDK_INT): Boolean = sdk >= Build.VERSION_CODES.TIRAMISU
}
