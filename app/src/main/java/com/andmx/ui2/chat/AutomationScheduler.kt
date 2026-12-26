package com.andmx.ui2.chat

import android.content.Context
import com.andmx.agent.attempt
import com.andmx.data.CronStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

internal class AutomationScheduler(
    private val context: Context,
    private val controllerScope: CoroutineScope,
    private val cronStore: CronStore,
    private val isRunning: (Long) -> Boolean,
    private val launchAutomation: (com.andmx.data.CronAutomationEntity) -> Unit,
) {
    private val lock = Mutex()

    fun start() {
        controllerScope.launch {
            attempt { scheduleAutomationWake() }
            while (true) {
                delay(15_000L)
                attempt { runDueAutomationsNow() }.onFailure {
                    android.util.Log.w("AutomationScheduler", it.javaClass.simpleName)
                }
            }
        }
    }

    private suspend fun cronTick() {
        cronStore.due(System.currentTimeMillis()).forEach { auto ->
            if (isRunning(auto.conversationId)) {
                cronStore.defer(auto, 60_000L)
            } else {
                launchAutomation(auto)
            }
        }
    }

    suspend fun runDueAutomationsNow() = lock.withLock {
        try {
            cronTick()
        } finally {
            scheduleAutomationWake()
        }
    }

    suspend fun scheduleAutomationWake() {
        val next = cronStore.list()
            .filter { it.enabled && it.lifecycleStatus == "active" && it.nextRunAt > 0L }
            .minOfOrNull { it.nextRunAt }
            ?: return
        com.andmx.automation.AutomationWake.schedule(context, next)
    }
}
