package com.example.kora.core

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.IBinder
import com.example.kora.BuildConfig
import com.example.kora.shell.IKoraShell
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import rikka.shizuku.Shizuku
import kotlin.coroutines.resume

data class ShizukuStatus(
    val installed: Boolean = false,
    val running: Boolean = false,
    val permissionGranted: Boolean = false,
    val shellBound: Boolean = false,
    val connecting: Boolean = false,
) {
    val ready: Boolean get() = running && permissionGranted

    val summary: String
        get() = when {
            !installed -> "Not installed"
            !running -> "Not running"
            !permissionGranted -> "Running · Permission needed"
            connecting -> "Connecting..."
            shellBound -> "Running · Shell ready"
            else -> "Running · Permission granted"
        }
}

/**
 * Pure official Shizuku API + UserService shell executor matching Mika's ShizukuController.
 * Grants WRITE_SECURE_SETTINGS, battery whitelist, and restarts Accessibility without a PC.
 */
object ShizukuHelper {
    private const val SHIZUKU_PKG = "moe.shizuku.privileged.api"
    private const val REQUEST_CODE = 4091
    // Bump whenever IKoraShell.aidl changes so Shizuku replaces any cached daemon.
    private const val SHELL_SCHEMA_VERSION = 2

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var started = false
    private var appContext: Context? = null
    @Volatile
    private var shellService: IKoraShell? = null
    val shell: IKoraShell? get() = shellService
    @Volatile
    private var bindInFlight = false
    private var bindWaiters = mutableListOf<(IKoraShell?) -> Unit>()

    private val _status = MutableStateFlow(ShizukuStatus())
    val status: StateFlow<ShizukuStatus> = _status.asStateFlow()

    private val binderReceivedListener = Shizuku.OnBinderReceivedListener {
        refresh()
        autoBindIfReady()
    }
    private val binderDeadListener = Shizuku.OnBinderDeadListener {
        shellService = null
        bindInFlight = false
        refresh()
    }
    private val permissionListener = Shizuku.OnRequestPermissionResultListener { code, _ ->
        if (code == REQUEST_CODE) {
            refresh()
            autoBindIfReady()
        }
    }

    private val serviceConnection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
            val svc = binder?.let { IKoraShell.Stub.asInterface(it) }
            shellService = svc
            bindInFlight = false
            refresh()
            val waiters = synchronized(bindWaiters) {
                val copy = bindWaiters.toList()
                bindWaiters.clear()
                copy
            }
            waiters.forEach { it(svc) }
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            shellService = null
            bindInFlight = false
            refresh()
        }
    }

    fun start(context: Context) {
        appContext = context.applicationContext
        if (!started) {
            started = true
            runCatching {
                Shizuku.addBinderReceivedListenerSticky(binderReceivedListener)
                Shizuku.addBinderDeadListener(binderDeadListener)
                Shizuku.addRequestPermissionResultListener(permissionListener)
            }
        }
        refresh()
        autoBindIfReady()
    }

    /** Refreshes Shizuku binder + UserService health and pulses Connecting -> Ready for transport switches. */
    fun reconnect() {
        val ctx = appContext ?: return
        refresh()
        if (!_status.value.ready || bindInFlight) return
        bindInFlight = true
        _status.value = _status.value.copy(connecting = true)
        scope.launch {
            val svc = ensureShell()
            if (svc != null) {
                runCatching { svc.exec("true") }.onFailure {
                    shellService = null
                }
                if (shellService == null) {
                    ensureShell()?.let { provisionRecovery(ctx) }
                }
            }
            kotlinx.coroutines.delay(250L)
            bindInFlight = false
            refresh()
        }
    }

    /** Automatically binds KoraShellUserService & provisions recovery whenever Shizuku is running + granted. */
    fun autoBindIfReady() {
        val ctx = appContext ?: return
        refresh()
        if (!_status.value.ready || shellService != null || bindInFlight) return
        bindInFlight = true
        _status.value = _status.value.copy(connecting = true)
        scope.launch {
            try {
                var svc = ensureShell()
                if (svc == null && _status.value.ready) {
                    // Retry once after cold start or Wi-Fi switch.
                    kotlinx.coroutines.delay(1_200L)
                    refresh()
                    if (_status.value.ready) svc = ensureShell()
                }
                if (svc != null) {
                    provisionRecovery(ctx)
                }
            } finally {
                bindInFlight = false
                refresh()
            }
        }
    }

    fun refresh() {
        val ctx = appContext ?: return
        val installed = runCatching {
            ctx.packageManager.getPackageInfo(SHIZUKU_PKG, 0) != null
        }.getOrDefault(false)
        val running = runCatching { Shizuku.pingBinder() }.getOrDefault(false)
        val granted = running && runCatching {
            !Shizuku.isPreV11() && Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
        }.getOrDefault(false)
        _status.value = ShizukuStatus(
            installed = installed,
            running = running,
            permissionGranted = granted,
            shellBound = granted && shellService != null,
            connecting = bindInFlight && shellService == null,
        )
    }

    /** Pops the official Shizuku permission dialog if running, or opens Shizuku app otherwise. */
    fun grantOrOpen(context: Context) {
        refresh()
        val s = _status.value
        if (s.running && !s.permissionGranted) {
            runCatching { Shizuku.requestPermission(REQUEST_CODE) }
            return
        }
        openShizukuApp(context)
    }

    fun openShizukuApp(context: Context): Boolean {
        val intent = context.packageManager.getLaunchIntentForPackage(SHIZUKU_PKG)?.apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        } ?: return false
        return runCatching { context.startActivity(intent); true }.getOrDefault(false)
    }

    suspend fun awaitShell(): IKoraShell? = ensureShell()

    private suspend fun ensureShell(): IKoraShell? {
        shellService?.let { return it }
        val ctx = appContext ?: return null
        refresh()
        if (!_status.value.ready) return null
        return withTimeoutOrNull(8000L) {
            suspendCancellableCoroutine { cont ->
                val waiter: (IKoraShell?) -> Unit = { svc ->
                    if (cont.isActive) cont.resume(svc)
                }
                synchronized(bindWaiters) {
                    bindWaiters.add(waiter)
                }
                cont.invokeOnCancellation {
                    synchronized(bindWaiters) { bindWaiters.remove(waiter) }
                }
                val args = Shizuku.UserServiceArgs(
                    ComponentName(ctx.packageName, KoraShellUserService::class.java.name),
                )
                    .daemon(true)
                    .tag("kora_shell")
                    .processNameSuffix("shell")
                    .debuggable(BuildConfig.DEBUG)
                    .version(BuildConfig.VERSION_CODE + SHELL_SCHEMA_VERSION)
                val startedBind = runCatching { Shizuku.bindUserService(args, serviceConnection); true }.getOrDefault(false)
                if (!startedBind && cont.isActive) {
                    synchronized(bindWaiters) { bindWaiters.remove(waiter) }
                    cont.resume(null)
                }
            }
        }
    }

    suspend fun runCommand(cmd: String): Result<String> = withContext(Dispatchers.IO) {
        val svc = ensureShell() ?: return@withContext Result.failure(IllegalStateException("Shizuku shell unavailable"))
        runCatching {
            val out = svc.exec(cmd)
            if (out.startsWith("ERR")) error(out) else out
        }
    }

    /** Grants WRITE_SECURE_SETTINGS, battery whitelist, and restricted settings via Shizuku. */
    suspend fun provisionRecovery(context: Context): Result<Unit> = withContext(Dispatchers.IO) {
        val pkg = context.packageName
        val svc = ensureShell() ?: return@withContext Result.failure(IllegalStateException("Shizuku shell not ready"))
        runCatching {
            svc.exec("pm grant $pkg android.permission.WRITE_SECURE_SETTINGS")
            svc.exec("appops set $pkg ACCESS_RESTRICTED_SETTINGS allow")
            svc.exec("dumpsys deviceidle whitelist +$pkg")
            svc.exec("cmd notification allow_listener $pkg/$pkg.notifications.KoraNoticeListener")
            KoraLog.warn("shizuku", "Provisioned WRITE_SECURE_SETTINGS, restricted settings, battery whitelist, and notification listener via Shizuku")
            RecoveryManager.refresh(context)
            Unit
        }
    }
}
