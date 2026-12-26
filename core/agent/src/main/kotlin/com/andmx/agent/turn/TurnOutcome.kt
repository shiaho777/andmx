package com.andmx.agent.turn

enum class TurnOutcome(val taskStatus: String, val automationStatus: String) {
    SUCCEEDED("completed", "succeeded"),
    FAILED("failed", "failed"),
    CANCELLED("cancelled", "cancelled"),
    INTERRUPTED("interrupted", "interrupted");

    fun resolve(hasPendingWork: Boolean): TurnOutcome = if (hasPendingWork) INTERRUPTED else this
}

class TurnCompletion {
    private var terminal: TurnOutcome? = null
    val outcome get() = terminal ?: TurnOutcome.FAILED

    fun complete() {
        if (terminal == null) terminal = TurnOutcome.SUCCEEDED
    }

    fun fail() {
        if (terminal != TurnOutcome.CANCELLED) terminal = TurnOutcome.FAILED
    }

    fun cancel() {
        terminal = TurnOutcome.CANCELLED
    }
}
