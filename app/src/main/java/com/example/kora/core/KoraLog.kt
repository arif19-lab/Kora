package com.example.kora.core

import android.content.Context
import android.util.Log
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Unified JSONL logger so ColorOS/OEM logcat rotation never drops tool or transcript traces. */
object KoraLog {
    private const val TAG = "Kora"
    private const val MAX_BYTES = 512 * 1024L
    private var logFile: File? = null
    private val lock = Any()
    private val tsFormat = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.US)

    fun init(context: Context) {
        synchronized(lock) {
            logFile = File(context.applicationContext.filesDir, "kora_tools.jsonl")
        }
    }

    fun event(kind: String, fields: JsonObject) {
        val line = buildJsonObject {
            put("ts", tsFormat.format(Date()))
            put("kind", kind)
            fields.forEach { (k, v) -> put(k, v) }
        }.toString()
        Log.i(TAG, line)
        append(line)
    }

    fun transcript(role: String, text: String) {
        val clean = text.trim()
        if (clean.isEmpty()) return
        event(
            "transcript",
            buildJsonObject {
                put("role", role)
                put("text", clean)
            },
        )
    }

    fun tool(name: String, args: JsonObject, result: JsonObject, elapsedMs: Long) {
        event(
            "tool",
            buildJsonObject {
                put("tool", name)
                put("elapsed_ms", elapsedMs)
                put("args", args)
                put("ok", result["ok"] ?: JsonPrimitive(false))
                put("result", result)
            },
        )
    }

    fun warn(tag: String, message: String) {
        Log.w(TAG, "[$tag] $message")
        event("warn", buildJsonObject { put("tag", tag); put("msg", message) })
    }

    fun readTail(maxLines: Int = 60): List<String> = synchronized(lock) {
        val f = logFile ?: return emptyList()
        if (!f.exists()) return emptyList()
        runCatching { f.readLines().takeLast(maxLines) }.getOrDefault(emptyList())
    }

    private fun append(line: String) {
        synchronized(lock) {
            val f = logFile ?: return
            runCatching {
                if (f.exists() && f.length() > MAX_BYTES) {
                    val tail = f.readLines().takeLast(200).joinToString("\n") + "\n"
                    f.writeText(tail)
                }
                f.appendText(line + "\n")
            }
        }
    }
}
