package com.example.kora.tools

import com.example.kora.accessibility.KoraAccessibilityService
import com.example.kora.core.ExecutorProviderSettings
import com.example.kora.core.KoraLog
import com.example.kora.overlay.AgentHudOverlay
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.util.UUID

/**
 * Lightweight coordination bridge between the Live voice model, Executor, and Chat.
 * Supports non-blocking task dispatch, truthful model/fallback status queries, cancellation,
 * and chunked result reads.
 */
object AgentTaskBridge {
    private const val RESULT_CHUNK_CHARS = 3_000
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private data class TaskRecord(
        val taskId: String,
        val title: String,
        val goal: String,
        val status: String, // pending | observing | planning | executing | waiting | verifying | verified | failed | unverified | cancelled
        val providerUsed: String = "",
        val fallbackReason: String = "",
        val stepsTaken: Int = 0,
        val resultJson: String = "",
        val startedAtMs: Long = System.currentTimeMillis(),
        val finishedAtMs: Long = 0L,
    )

    @Volatile
    private var activeJob: Job? = null

    @Volatile
    private var activeTaskId: String? = null

    @Volatile
    private var lastRecord: TaskRecord? = null

    private val records = LinkedHashMap<String, TaskRecord>()
    private val activeStates = setOf("pending", "observing", "planning", "executing", "waiting", "verifying")

    val specs: List<ToolSpec> = listOf(
        ToolSpec(
            name = "dispatch_task",
            description = "Start a multi-step phone goal in the background without blocking voice conversation. Returns task_id immediately. Use task_status and read_task_result to check progress or outcome.",
            params = listOf(
                ParamSpec("goal", "STRING", "Exact user goal to execute.", required = true),
                ParamSpec("title", "STRING", "Short task label (a few words).", required = false),
            ),
        ),
        ToolSpec(
            name = "task_status",
            description = "Check the status of the current or most recent Executor task, including which exact model/provider ran it and whether a fallback occurred. Always call this before claiming which model executed a task.",
            params = listOf(
                ParamSpec("task_id", "STRING", "Optional task id; omit for the latest task.", required = false),
            ),
        ),
        ToolSpec(
            name = "cancel_task",
            description = "Stop the currently running background Executor task when the user asks to cancel or stop it.",
            params = listOf(
                ParamSpec("task_id", "STRING", "Optional task id to stop.", required = false),
            ),
        ),
        ToolSpec(
            name = "read_task_result",
            description = "Read a finished Executor task's full result JSON in chunks.",
            params = listOf(
                ParamSpec("task_id", "STRING", "Optional task id; omit for the latest task.", required = false),
                ParamSpec("offset", "INTEGER", "Character offset to start reading from (default 0).", required = false),
            ),
        ),
    )

    fun dispatch(service: KoraAccessibilityService, runtime: ToolRuntime, args: JsonObject): JsonObject {
        val goal = args.strArg("goal").trim()
        if (goal.isEmpty()) return buildJsonObject { put("ok", false); put("error", "Missing goal") }
        val title = args.strArg("title").trim().ifBlank { goal.take(40) }
        val taskId = "task_${UUID.randomUUID().toString().take(8)}"

        val runningId = activeTaskId
        if (activeJob?.isCompleted == false && runningId != null) {
            return buildJsonObject {
                put("ok", false)
                put("error", "task_already_running")
                put("task_id", runningId)
                put("note", "Cancel or finish the active task before starting another one.")
            }
        }

        AgentHudOverlay.resetCancel()
        activeTaskId = taskId
        val initial = TaskRecord(taskId = taskId, title = title, goal = goal, status = "pending")
        record(initial)

        activeJob = scope.launch {
            try {
                val res = TaskExecutor.runGoal(service, runtime, buildJsonObject { put("goal", goal) }) { state ->
                    record(initial.copy(status = state.name.lowercase()), updateLatest = activeTaskId == taskId)
                }
                val ok = (res["ok"] as? JsonPrimitive)?.content?.toBooleanStrictOrNull() ?: false
                val stopped = (res["stopped_by_user"] as? JsonPrimitive)?.content?.toBooleanStrictOrNull() ?: false
                val resultStatus = (res["status"] as? JsonPrimitive)?.content?.lowercase()
                    ?: if (ok) "verified" else if (stopped) "cancelled" else "unverified"
                val provider = (res["provider_used"] as? JsonPrimitive)?.content.orEmpty()
                val fallback = (res["fallback_reason"] as? JsonPrimitive)?.content.orEmpty()
                val steps = (res["steps_taken"] as? JsonPrimitive)?.content?.toIntOrNull() ?: 0
                record(
                    initial.copy(
                        status = resultStatus,
                        providerUsed = provider,
                        fallbackReason = fallback,
                        stepsTaken = steps,
                        resultJson = res.toString(),
                        finishedAtMs = System.currentTimeMillis(),
                    ),
                    updateLatest = activeTaskId == taskId,
                )
            } catch (e: kotlinx.coroutines.CancellationException) {
                record(
                    initial.copy(status = "cancelled", finishedAtMs = System.currentTimeMillis()),
                    updateLatest = activeTaskId == taskId,
                )
                throw e
            } catch (e: Exception) {
                KoraLog.warn("bridge", "dispatch_task failed: ${e.message}")
                record(
                    initial.copy(
                        status = "failed",
                        resultJson = buildJsonObject { put("ok", false); put("error", e.message ?: "error") }.toString(),
                        finishedAtMs = System.currentTimeMillis(),
                    ),
                    updateLatest = activeTaskId == taskId,
                )
            }
        }

        return buildJsonObject {
            put("ok", true)
            put("task_id", taskId)
            put("status", "pending")
            put("execution_state", "PENDING")
            put("title", title)
        }
    }

    fun status(args: JsonObject): JsonObject {
        val requestedId = args.strArg("task_id").trim()
        val rec = synchronized(records) {
            if (requestedId.isNotEmpty()) records[requestedId] else lastRecord
        }
        if (requestedId.isNotEmpty() && rec == null) {
            return buildJsonObject {
                put("ok", false)
                put("error", "task_not_found")
                put("task_id", requestedId)
                put("note", "No task with this id exists. Omit task_id to read the latest task.")
            }
        }
        val lastReport = ExecutorProviderSettings.lastRun.value
        return buildJsonObject {
            put("ok", true)
            if (rec != null) {
                put("task_id", rec.taskId)
                put("title", rec.title)
                put("goal", rec.goal)
                put("status", rec.status)
                put("execution_state", rec.status.uppercase())
                put("provider_used", rec.providerUsed.ifBlank { lastReport?.providerUsed.orEmpty() })
                if (rec.fallbackReason.isNotBlank()) put("fallback_reason", rec.fallbackReason)
                put("steps_taken", rec.stepsTaken)
            } else if (lastReport != null) {
                put("status", lastReport.status.lowercase())
                put("execution_state", lastReport.status)
                put("goal", lastReport.goal)
                put("provider_used", lastReport.providerUsed)
                put("steps_taken", lastReport.steps)
                put("reason", lastReport.reason)
            } else {
                put("status", "idle")
                put("note", "No executor task has run yet.")
            }
        }
    }

    fun cancel(args: JsonObject): JsonObject {
        val requestedId = args.strArg("task_id").trim()
        val taskId = requestedId.ifEmpty { activeTaskId.orEmpty() }
        val rec = synchronized(records) { records[taskId] }
        val job = if (taskId.isNotEmpty() && taskId == activeTaskId) activeJob else null
        if (rec == null) {
            return buildJsonObject {
                put("ok", requestedId.isEmpty())
                put("cancelled", false)
                if (requestedId.isNotEmpty()) { put("error", "task_not_found"); put("task_id", requestedId) }
            }
        }
        if (job == null || !job.isActive || rec.status !in activeStates) {
            return buildJsonObject {
                put("ok", true)
                put("cancelled", false)
                put("task_id", rec.taskId)
                put("status", rec.status)
            }
        }
        AgentHudOverlay.requestStop()
        job.cancel()
        record(rec.copy(status = "cancelled", finishedAtMs = System.currentTimeMillis()))
        return buildJsonObject {
            put("ok", true)
            put("cancelled", true)
            put("task_id", rec.taskId)
            put("status", "cancelled")
        }
    }

    fun readResult(args: JsonObject): JsonObject {
        val requestedId = args.strArg("task_id").trim()
        val offset = args.strArg("offset").toIntOrNull()?.coerceAtLeast(0) ?: 0
        val rec = synchronized(records) {
            if (requestedId.isNotEmpty()) records[requestedId] else lastRecord
        }
        if (rec == null) {
            return buildJsonObject {
                put("ok", false)
                if (requestedId.isNotEmpty()) {
                    put("error", "task_not_found")
                    put("task_id", requestedId)
                } else {
                    put("error", "No task result available yet.")
                }
            }
        }
        val full = rec.resultJson
        if (full.isEmpty()) {
            return buildJsonObject {
                put("ok", true)
                put("task_id", rec.taskId)
                put("status", rec.status)
                put("result", "")
            }
        }
        val safeOffset = offset.coerceAtMost(full.length)
        val end = (safeOffset + RESULT_CHUNK_CHARS).coerceAtMost(full.length)
        return buildJsonObject {
            put("ok", true)
            put("task_id", rec.taskId)
            put("status", rec.status)
            put("execution_state", rec.status.uppercase())
            put("provider_used", rec.providerUsed)
            if (rec.fallbackReason.isNotBlank()) put("fallback_reason", rec.fallbackReason)
            put("offset", safeOffset)
            put("total_chars", full.length)
            put("truncated", end < full.length)
            put("result", full.substring(safeOffset, end))
        }
    }

    private fun record(entry: TaskRecord, updateLatest: Boolean = true) {
        synchronized(records) {
            records[entry.taskId] = entry
            if (updateLatest) lastRecord = entry
            while (records.size > 12) {
                val oldest = records.keys.firstOrNull() ?: break
                records.remove(oldest)
            }
        }
    }
}
