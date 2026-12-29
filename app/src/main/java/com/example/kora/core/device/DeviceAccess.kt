package com.example.kora.core.device

import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Primary screen state. If status cannot be read, port returns error instead of assuming unlocked. */
data class DeviceState(
    val interactive: Boolean,
    val keyguardShowing: Boolean,
    val deviceLocked: Boolean,
    val secure: Boolean,
    val helperAvailable: Boolean,
    val userUnlocked: Boolean,
) {
    val ready: Boolean get() = interactive && !keyguardShowing && !deviceLocked && userUnlocked
}

enum class CredentialKind { Pin, Password, Pattern }

/** Result of a single lockscreen probe. */
data class CredentialProbe(
    val ready: Boolean,
    val detectedKind: CredentialKind? = null,
    val diagnostics: List<String> = emptyList(),
    val lockoutDetected: Boolean = false,
)

/** Device credential held temporarily in memory and zeroed out after use. */
class DeviceCredential(val kind: CredentialKind, val value: CharArray, val revision: String = "") : AutoCloseable {
    override fun close() { value.fill('\u0000') }
    override fun toString() = "DeviceCredential($kind, redacted)"

    companion object {
        fun valid(kind: CredentialKind, value: CharArray): Boolean = when (kind) {
            CredentialKind.Pin -> value.size in 4..16 && value.all { it in '0'..'9' }
            CredentialKind.Password -> value.size in 4..64 && value.all { it in ' '..'~' }
            CredentialKind.Pattern -> value.size in 4..9 &&
                value.all { it in '0'..'8' } &&
                value.toSet().size == value.size
        }
    }
}

/** Platform adaptation for wake, dismiss, probe, and credential entry. */
interface DeviceAccessPort {
    suspend fun state(): DeviceState
    suspend fun wake(): Boolean
    suspend fun dismiss(): Boolean
    suspend fun revealCredentialFromLockscreen(afterWake: Boolean, authorized: () -> Boolean): Boolean = false
    suspend fun revealCredential(): Boolean = false
    suspend fun revealCredentialSlow(): Boolean = false
    suspend fun revealCredentialFallback(): Boolean = false
    suspend fun probeCredential(kind: CredentialKind): CredentialProbe?
    suspend fun enter(credential: DeviceCredential): Boolean
    fun consumeTrace(): List<String> = emptyList()
    fun recordSuccess(kind: CredentialKind) {}
    fun preferredReveal(kind: CredentialKind): String? = null
}

/** Storage interface for Device Access configuration and credentials. */
interface DeviceAccessStore {
    val enabled: Boolean
    val localEnabled: Boolean get() = false
    val credentialConfigured: Boolean
    val attemptBlocked: Boolean
    fun credential(): DeviceCredential?
    fun beginAttempt(credential: DeviceCredential): Boolean
    fun beginLocalAttempt(): Boolean = false
    fun completeAttempt(credential: DeviceCredential)
}

data class DeviceAccessResult(
    val status: String,
    val state: DeviceState?,
    val enabled: Boolean,
    val credentialConfigured: Boolean,
    val attemptBlocked: Boolean,
    val storedKind: CredentialKind? = null,
    val detectedKind: CredentialKind? = null,
    val keyguardDiagnostics: List<String> = emptyList(),
    val performedUnlock: Boolean = false,
    val activeMethods: List<String> = emptyList(),
)

/** Process-wide singleton device access coordinator. Parallel calls are serialized via Mutex. */
class DeviceAccess(
    private val port: DeviceAccessPort,
    private val store: DeviceAccessStore,
    private val pollMs: Long = 150,
    private val waitMs: Long = 5_000,
    private val monotonicMillis: () -> Long = { System.nanoTime() / 1_000_000 },
) {
    private val mutex = Mutex()

    suspend fun state(): DeviceAccessResult {
        val s = read()
        return result(if (s == null) "device_unavailable" else "state", s)
    }

    suspend fun wake(): DeviceAccessResult = mutex.withLock {
        prepare(local = false) { true }?.let { return@withLock it }
        val before = read() ?: return@withLock result("device_unavailable")
        if (before.interactive) return@withLock result("awake", before)
        port.wake()
        val after = await { it.interactive }
        result(if (after?.interactive == true) "awake" else "wake_failed", after)
    }

    suspend fun unlock(authorized: () -> Boolean = { true }): DeviceAccessResult = unlockUsing(local = false, authorized)

    suspend fun unlockLocal(authorized: () -> Boolean = { true }): DeviceAccessResult = unlockUsing(local = true, authorized)

    private suspend fun unlockUsing(local: Boolean, authorized: () -> Boolean): DeviceAccessResult = mutex.withLock {
        port.consumeTrace()
        fun allowed() = (if (local) store.localEnabled else store.enabled) && authorized()
        prepare(local, authorized)?.let { return@withLock it }
        var now = read() ?: return@withLock result("device_unavailable")
        if (now.ready) return@withLock result("unlocked", now)
        var woke = false
        if (!now.interactive) {
            if (!allowed()) return@withLock result("disabled", now)
            port.wake()
            woke = true
            now = await { !allowed() || it.interactive } ?: return@withLock result("device_unavailable")
            if (!allowed()) return@withLock result("disabled", now)
            if (!now.interactive) return@withLock result("wake_failed", now)
        }
        if (!allowed()) return@withLock result("disabled", now)
        val wasSecure = now.secure
        val budget = WaitBudget()
        val steps = linkedMapOf<String, NavigationStep>()
        suspend fun navigate(name: String, action: suspend () -> Boolean): Boolean {
            val started = budget.elapsedMillis()
            val sent = action()
            steps[name] = NavigationStep(sent, budget.elapsedMillis() - started, (steps[name]?.attempts ?: 0) + 1)
            return sent
        }
        fun navigationDiagnostics() = steps.map { (name, step) ->
            "$name[sent=${step.sent},elapsed_ms=${step.elapsedMillis},attempts=${step.attempts}]"
        }
        val panelRevealed = wasSecure && budget.hasTime() && allowed() && navigate("reveal_credential_from_lockscreen") {
            port.revealCredentialFromLockscreen(woke) { budget.hasTime() && allowed() }
        }
        if (!panelRevealed && !retrying(budget, enabled = woke, ::allowed) { navigate("dismiss", port::dismiss) }) {
            if (!allowed()) return@withLock result("disabled", now)
            return@withLock result("dismiss_failed", read() ?: now, keyguardDiagnostics = navigationDiagnostics())
        }
        now = await(budget, now) { !allowed() || it.ready || (it.secure && it.keyguardShowing) }
            ?: return@withLock result("device_unavailable")
        if (!allowed()) return@withLock result("disabled", now)
        if (now.ready) return@withLock result("unlocked", now, performedUnlock = woke || !wasSecure)
        if (!now.secure) return@withLock result("unlock_failed", now)
        if (!local && store.attemptBlocked) return@withLock result("attempt_blocked", now)
        val credential = store.credential() ?: return@withLock result("credential_required", now)
        credential.use {
            if (!DeviceCredential.valid(it.kind, it.value)) return@withLock result("credential_unavailable", now)
            val preferredReveal = port.preferredReveal(it.kind)
            var targetReady = false
            var revealed = false
            var slowRevealed = false
            var fallbackTried = false
            var lastProbe: CredentialProbe? = null
            var nextNavigationAt = budget.elapsedMillis() + pollMs
            while (!targetReady && budget.hasTime()) {
                val current = read() ?: return@withLock result("device_unavailable", activeMethods = port.consumeTrace())
                now = current
                if (current.ready) {
                    port.recordSuccess(it.kind)
                    return@withLock result("unlocked", current, activeMethods = port.consumeTrace())
                }
                if (!allowed()) return@withLock result("disabled", current, activeMethods = port.consumeTrace())
                if (!current.helperAvailable) return@withLock result("helper_unavailable", current, activeMethods = port.consumeTrace())
                if (!current.interactive || !budget.hasTime()) break
                val probe = port.probeCredential(it.kind)
                if (probe != null) lastProbe = probe
                if (probe?.lockoutDetected == true) {
                    val trace = port.consumeTrace() + "Guard: OS lockout timer detected — stopping to protect attempts"
                    return@withLock result("attempt_blocked", current, it.kind, probe.detectedKind,
                        probe.diagnostics + "lockout_banner_detected", activeMethods = trace)
                }
                if (!budget.hasTime()) break
                targetReady = probe?.ready == true
                if (!targetReady) {
                    if (!allowed()) return@withLock result("disabled", current, activeMethods = port.consumeTrace())
                    if (probe != null && budget.elapsedMillis() >= nextNavigationAt) {
                        if (!revealed) {
                            revealed = true
                            // Try the last winning reveal strategy for this device first.
                            if (preferredReveal == "swipe_slow") {
                                slowRevealed = true
                                navigate("reveal_credential_slow", port::revealCredentialSlow)
                            } else {
                                navigate("reveal_credential", port::revealCredential)
                            }
                            nextNavigationAt = budget.elapsedMillis() + pollMs
                        } else if (!slowRevealed) {
                            slowRevealed = true
                            navigate("reveal_credential_slow", port::revealCredentialSlow)
                            nextNavigationAt = budget.elapsedMillis() + pollMs
                        } else if (!fallbackTried) {
                            fallbackTried = true
                            navigate("reveal_credential_fallback", port::revealCredentialFallback)
                        }
                    }
                    budget.pause()
                }
            }
            if (!targetReady) {
                read()?.let { now = it }
                if (now.ready) {
                    port.recordSuccess(it.kind)
                    return@withLock result("unlocked", now, activeMethods = port.consumeTrace())
                }
                if (!allowed()) return@withLock result("disabled", now, activeMethods = port.consumeTrace())
                val active = now.interactive && now.keyguardShowing && now.deviceLocked
                val detected = lastProbe?.detectedKind?.takeIf { active }
                val diagnostics = navigationDiagnostics() +
                    (lastProbe?.diagnostics ?: if (active) emptyList() else listOf("keyguard_not_active"))
                val trace = port.consumeTrace()
                if (detected != null && detected != it.kind) {
                    return@withLock result("credential_kind_mismatch", now, it.kind, detected, diagnostics, activeMethods = trace)
                }
                return@withLock result("unsupported_keyguard", now, keyguardDiagnostics = diagnostics, activeMethods = trace)
            }
            if (!allowed()) return@withLock result("disabled", read(), activeMethods = port.consumeTrace())
            val reserved = if (local) store.beginLocalAttempt() else store.beginAttempt(it)
            if (!reserved) return@withLock result("attempt_blocked", read(), activeMethods = port.consumeTrace())
            if (!allowed()) return@withLock result("disabled", read(), activeMethods = port.consumeTrace())
            if (!port.enter(it)) {
                val after = read()
                val trace = port.consumeTrace()
                if (after?.ready == true) {
                    port.recordSuccess(it.kind)
                    store.completeAttempt(it)
                    return@withLock result("unlocked", after, activeMethods = trace)
                }
                return@withLock result("input_failed", after, activeMethods = trace)
            }
            // Re-read live device state after entering credentials instead of trusting stale `now`.
            val verifyStart = monotonicMillis()
            val after = await(WaitBudget(), read() ?: now) { !allowed() || it.ready }
                ?: return@withLock result("device_unavailable", now, activeMethods = port.consumeTrace())
            val verifyMs = monotonicMillis() - verifyStart
            if (!allowed()) return@withLock result("disabled", after, activeMethods = port.consumeTrace())
            val realTrace = port.consumeTrace() +
                "Verify: ${if (after.ready) "Unlocked" else "Still locked"} (${verifyMs}ms)"
            if (after.ready) {
                port.recordSuccess(it.kind)
                store.completeAttempt(it)
                result("unlocked", after, performedUnlock = true, activeMethods = realTrace)
            } else {
                result("unlock_failed", after, activeMethods = realTrace)
            }
        }
    }

    private suspend fun prepare(local: Boolean, authorized: () -> Boolean): DeviceAccessResult? {
        val on = if (local) store.localEnabled else store.enabled
        if (!on || !authorized()) return result("disabled", read())
        val s = read() ?: return result("device_unavailable")
        if (!s.userUnlocked) return result("first_unlock_required", s)
        if (!s.helperAvailable) return result("helper_unavailable", s)
        return null
    }

    private suspend fun read(): DeviceState? = try { port.state() } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (_: Exception) { null }

    private suspend fun await(
        budget: WaitBudget = WaitBudget(),
        previous: DeviceState? = null,
        done: (DeviceState) -> Boolean,
    ): DeviceState? {
        var latest = previous
        while (budget.hasTime()) {
            latest = read() ?: return null
            if (done(latest)) break
            budget.pause()
        }
        return latest
    }

    private suspend fun retrying(budget: WaitBudget, enabled: Boolean, allowed: () -> Boolean, action: suspend () -> Boolean): Boolean {
        while (budget.hasTime() && allowed()) {
            if (action()) return true
            if (!enabled || !allowed()) break
            budget.pause()
        }
        return false
    }

    private data class NavigationStep(val sent: Boolean, val elapsedMillis: Long, val attempts: Int)

    private inner class WaitBudget {
        private val start = monotonicMillis()
        fun elapsedMillis() = monotonicMillis() - start
        fun hasTime() = elapsedMillis() < waitMs
        suspend fun pause() {
            val remaining = waitMs - elapsedMillis()
            if (remaining > 0) delay(minOf(pollMs, remaining))
        }
    }

    private fun result(
        status: String,
        s: DeviceState? = null,
        storedKind: CredentialKind? = null,
        detectedKind: CredentialKind? = null,
        keyguardDiagnostics: List<String> = emptyList(),
        performedUnlock: Boolean = false,
        activeMethods: List<String> = emptyList(),
    ) = DeviceAccessResult(
        status = status,
        state = s,
        enabled = store.enabled,
        credentialConfigured = store.credentialConfigured,
        attemptBlocked = store.attemptBlocked,
        storedKind = storedKind,
        detectedKind = detectedKind,
        keyguardDiagnostics = keyguardDiagnostics,
        performedUnlock = performedUnlock,
        activeMethods = activeMethods,
    )
}
