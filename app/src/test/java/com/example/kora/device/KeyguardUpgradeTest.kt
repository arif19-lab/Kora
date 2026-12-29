package com.example.kora.device

import com.example.kora.core.device.CredentialKind
import com.example.kora.core.device.DeviceCredential
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class KeyguardUpgradeTest {
    @Test
    fun patternValidationEnforcesFourToNineUniqueDots() {
        assertTrue(DeviceCredential.valid(CredentialKind.Pattern, "01258".toCharArray()))
        assertFalse(DeviceCredential.valid(CredentialKind.Pattern, "012".toCharArray()))
        assertFalse(DeviceCredential.valid(CredentialKind.Pattern, "0112".toCharArray()))
        assertFalse(DeviceCredential.valid(CredentialKind.Pattern, "0129".toCharArray()))
    }

    @Test
    fun oemNeutralKeyguardPackageDetection() {
        assertTrue(KeyguardFields.isKeyguardPackage("com.android.systemui"))
        assertTrue(KeyguardFields.isKeyguardPackage("com.miui.keyguard"))
        assertTrue(KeyguardFields.isKeyguardPackage("com.samsung.android.lockscreen"))
        assertFalse(KeyguardFields.isKeyguardPackage("com.android.settings"))
    }

    @Test
    fun lockoutTextDetectionAvoidsFalsePositives() {
        assertTrue(KeyguardFields.isLockoutText("Try again in 30 seconds"))
        assertTrue(KeyguardFields.isLockoutText("Too many attempts"))
        assertTrue(KeyguardFields.isLockoutText("Phone locked for 5 minutes"))
        assertFalse(KeyguardFields.isLockoutText("Enter your PIN"))
        assertFalse(KeyguardFields.isLockoutText("12:30 PM"))
    }

    @Test
    fun matchesOemFieldAndRejectsSimOrEmergency() {
        assertTrue(
            KeyguardFields.matches(
                kind = CredentialKind.Password,
                id = "com.miui.keyguard:id/password_entry",
                className = "android.widget.EditText",
                password = true,
                editable = true,
                numeric = false,
            ),
        )
        assertFalse(
            KeyguardFields.matches(
                kind = CredentialKind.Pin,
                id = "com.android.systemui:id/simPinEntry",
                className = "android.widget.EditText",
                password = true,
                editable = true,
                numeric = true,
            ),
        )
    }
}
