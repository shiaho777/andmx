package com.andmx.agent

import kotlinx.coroutines.Job

interface TaskRunner {
    fun launchTask(conversationId: Long, prompt: String, provider: String = "", model: String = "", review: Boolean = false): Job
    fun isTurnRunning(conversationId: Long): Boolean
    fun cancelTurn(conversationId: Long)
    suspend fun runDueAutomationsNow()
}
