package com.example.kora.tools

/** Public task lifecycle. Terminal states cannot be promoted by later model output. */
enum class ExecutionState {
    PENDING,
    OBSERVING,
    PLANNING,
    EXECUTING,
    WAITING,
    VERIFYING,
    CANCELLING,
    VERIFIED,
    FAILED,
    UNVERIFIED,
    CANCELLED,
}

internal class ExecutionStateTracker(
    initial: ExecutionState = ExecutionState.PENDING,
    private val onChange: (ExecutionState) -> Unit = {},
) {
    var state: ExecutionState = initial
        private set

    fun move(next: ExecutionState): Boolean {
        if (next !in allowed[state].orEmpty()) return false
        state = next
        onChange(next)
        return true
    }

    companion object {
        private val allowed = mapOf(
            ExecutionState.PENDING to setOf(ExecutionState.OBSERVING, ExecutionState.FAILED, ExecutionState.CANCELLING, ExecutionState.CANCELLED),
            ExecutionState.OBSERVING to setOf(ExecutionState.PLANNING, ExecutionState.UNVERIFIED, ExecutionState.FAILED, ExecutionState.CANCELLING, ExecutionState.CANCELLED),
            ExecutionState.PLANNING to setOf(ExecutionState.PLANNING, ExecutionState.EXECUTING, ExecutionState.VERIFYING, ExecutionState.UNVERIFIED, ExecutionState.FAILED, ExecutionState.CANCELLING, ExecutionState.CANCELLED),
            ExecutionState.EXECUTING to setOf(ExecutionState.WAITING, ExecutionState.FAILED, ExecutionState.CANCELLING, ExecutionState.CANCELLED),
            ExecutionState.WAITING to setOf(ExecutionState.OBSERVING, ExecutionState.VERIFYING, ExecutionState.UNVERIFIED, ExecutionState.FAILED, ExecutionState.CANCELLING, ExecutionState.CANCELLED),
            ExecutionState.VERIFYING to setOf(ExecutionState.VERIFIED, ExecutionState.PLANNING, ExecutionState.UNVERIFIED, ExecutionState.FAILED, ExecutionState.CANCELLING, ExecutionState.CANCELLED),
            ExecutionState.CANCELLING to setOf(ExecutionState.CANCELLED),
        )
    }
}
