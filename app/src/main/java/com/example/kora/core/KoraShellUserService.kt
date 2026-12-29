package com.example.kora.core

import android.content.Context
import android.os.Looper
import android.view.InputEvent
import androidx.annotation.Keep
import com.example.kora.shell.IKoraShell
import java.io.BufferedReader
import java.io.InputStreamReader
import java.util.concurrent.TimeUnit
import kotlin.system.exitProcess

/**
 * Privileged Shizuku UserService matching Mika's ShizukuShellUserService pattern.
 * Runs inside Shizuku's shell process so Kora can grant WRITE_SECURE_SETTINGS,
 * whitelist battery, and restart Accessibility without a computer or ADB.
 */
@Keep
class KoraShellUserService : IKoraShell.Stub {
    @Keep
    constructor(@Suppress("UNUSED_PARAMETER") context: Context) : super() {
        ensureMainLooper()
    }

    @Keep
    constructor() : super() {
        ensureMainLooper()
    }

    override fun exec(cmd: String): String {
        val process = ProcessBuilder("sh", "-c", cmd)
            .redirectErrorStream(true)
            .start()
        val output = BufferedReader(InputStreamReader(process.inputStream)).use { it.readText() }
        val finished = process.waitFor(12, TimeUnit.SECONDS)
        if (!finished) {
            process.destroyForcibly()
            return "ERR:timeout"
        }
        return if (process.exitValue() == 0) output.trim() else "ERR(${process.exitValue()}):${output.trim()}"
    }

    private val inputManagerInstance: Any? by lazy {
        // Android 14+ moved getInstance() to InputManagerGlobal; fall back to InputManager below API 34.
        for (cls in listOf("android.hardware.input.InputManagerGlobal", "android.hardware.input.InputManager")) {
            val instance = runCatching {
                Class.forName(cls).getMethod("getInstance").invoke(null)
            }.getOrNull()
            if (instance != null) return@lazy instance
        }
        null
    }

    override fun injectInputEvent(event: InputEvent, targetUid: Int): Boolean {
        val manager = inputManagerInstance ?: return false
        val cls = manager.javaClass
        if (targetUid >= 0) {
            val targeted = runCatching {
                val method = cls.getMethod(
                    "injectInputEvent",
                    InputEvent::class.java,
                    Int::class.javaPrimitiveType,
                    Int::class.javaPrimitiveType,
                )
                method.invoke(manager, event, INJECT_MODE_WAIT_FOR_FINISH, targetUid) as? Boolean
            }.getOrNull()
            if (targeted == true) return true
        }
        return runCatching {
            val method = cls.getMethod(
                "injectInputEvent",
                InputEvent::class.java,
                Int::class.javaPrimitiveType,
            )
            method.invoke(manager, event, INJECT_MODE_WAIT_FOR_FINISH) as? Boolean ?: false
        }.getOrDefault(false)
    }

    override fun destroy() {
        exitProcess(0)
    }

    private companion object {
        const val INJECT_MODE_WAIT_FOR_FINISH = 2
    }

    private fun ensureMainLooper() {
        if (Looper.getMainLooper() == null) {
            @Suppress("DEPRECATION")
            Looper.prepareMainLooper()
        }
    }
}
