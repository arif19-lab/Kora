package com.example.kora.tools

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

object PlanTools {
    private var currentGoal: String = ""
    private var steps: MutableList<Pair<String, String>> = mutableListOf()

    val specs: List<ToolSpec> = listOf(
        ToolSpec(
            name = "plan_task",
            description = "Create a short step-by-step plan for a multi-step task.",
            params = listOf(
                ParamSpec("goal", "STRING", "Overall goal.", required = true),
                ParamSpec("steps", "ARRAY", "Short ordered steps.", required = true, itemType = "STRING"),
            ),
        ),
        ToolSpec(
            name = "update_step",
            description = "Update a plan step status.",
            params = listOf(
                ParamSpec("index", "INTEGER", "1-based step index.", required = true),
                ParamSpec("status", "STRING", "New status.", required = true, enumValues = listOf("pending", "doing", "done", "failed")),
            ),
        ),
    )

    fun planTask(args: JsonObject): JsonObject {
        val goal = args.strArg("goal").trim()
        val requestedSteps = args.strListArg("steps").map(String::trim).filter(String::isNotEmpty)
        if (goal.isEmpty() || requestedSteps.isEmpty()) {
            return buildJsonObject {
                put("ok", false)
                put("error", if (goal.isEmpty()) "Missing goal" else "Pass at least one non-empty step")
            }
        }
        currentGoal = goal
        steps = requestedSteps.map { it to "pending" }.toMutableList()
        return buildJsonObject {
            put("ok", true)
            put("goal", currentGoal)
            put("step_count", steps.size)
        }
    }

    fun updateStep(args: JsonObject): JsonObject {
        val idx = (args.intArg("index") ?: 0) - 1
        val status = args.strArg("status")
        if (status !in setOf("pending", "doing", "done", "failed")) {
            return buildJsonObject { put("ok", false); put("error", "Invalid step status") }
        }
        if (idx !in steps.indices) {
            return buildJsonObject {
                put("ok", false)
                put("error", "Step index out of range")
            }
        }
        steps[idx] = steps[idx].first to status
        return buildJsonObject {
            put("ok", true)
            put("step", steps[idx].first)
            put("status", status)
        }
    }
}
