package com.example.kora.adb

import java.io.File

internal object AtomicFiles {
    enum class Move { Rename, Replace }

    fun write(target: File, content: ByteArray, durable: Boolean = false, move: Move = Move.Rename): Boolean {
        return runCatching {
            target.parentFile?.mkdirs()
            val tmp = File(target.parentFile, "${target.name}.tmp")
            tmp.writeBytes(content)
            if (durable) {
                tmp.outputStream().use { it.write(content); it.fd.sync() }
            }
            if (!tmp.renameTo(target)) {
                target.writeBytes(content)
                tmp.delete()
            }
            true
        }.getOrDefault(false)
    }
}
