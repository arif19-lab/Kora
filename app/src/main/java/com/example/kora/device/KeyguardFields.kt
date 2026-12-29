package com.example.kora.device

import com.example.kora.core.device.CredentialKind

internal object KeyguardFields {
    private val KNOWN_ID_PREFIXES = listOf(
        "com.android.systemui:id/",
        "android:id/",
        "com.miui.",
        "com.samsung.",
        "com.oplus.",
        "com.coloros.",
        "com.vivo.",
        "com.huawei.",
    )

    fun isKeyguardPackage(pkg: CharSequence?): Boolean {
        val lower = pkg?.toString()?.lowercase().orEmpty()
        return lower == "com.android.systemui" ||
            "systemui" in lower ||
            "keyguard" in lower ||
            "lockscreen" in lower
    }

    fun isLockoutText(raw: CharSequence?): Boolean {
        val t = raw?.toString()?.lowercase().orEmpty()
        if (t.isEmpty()) return false
        return "try again in" in t ||
            "too many attempts" in t ||
            "too many wrong" in t ||
            "too many incorrect" in t ||
            "locked out" in t ||
            ("locked for" in t && ("second" in t || "minute" in t || "hour" in t))
    }

    fun matches(kind: CredentialKind, id: String, className: String, password: Boolean, editable: Boolean, numeric: Boolean,
        untyped: Boolean = false, digitPad: Boolean = false): Boolean {
        val lowerId = id.lowercase()
        if (!password || "sim" in lowerId || "emergency" in lowerId) return false
        val knownPrefix = KNOWN_ID_PREFIXES.any { lowerId.startsWith(it) }
        // Accept known OEM keyguard IDs, or obfuscated fields that still look like real password/PIN inputs.
        val structuralMatch = editable || (untyped && digitPad)
        if (!knownPrefix && !structuralMatch) return false
        val pinView = id == "com.android.systemui:id/pinEntry" &&
            (className == "com.android.keyguard.PasswordTextView" || digitPad && (editable || untyped))
        val pinField = numeric || untyped && digitPad
        return when (kind) {
            CredentialKind.Pin -> pinView || editable && pinField
            CredentialKind.Password -> editable && !pinField && !pinView
            CredentialKind.Pattern -> false
        }
    }

    fun digitKey(text: String?, description: String?): Char? =
        listOfNotNull(text, description).firstNotNullOfOrNull { s ->
            s.trim().takeIf { it.isNotEmpty() && it[0] in '0'..'9' && (it.length == 1 || !it[1].isLetterOrDigit()) }?.get(0)
        }

    fun isDigitPad(keys: Set<Char>): Boolean = ('0'..'9').all { it in keys }
}
