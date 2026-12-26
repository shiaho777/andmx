package com.andmx.ui2.chat

import android.content.Context
import com.andmx.agent.attempt
import com.andmx.agent.turn.TurnCompletion
import com.andmx.agent.turn.TurnOutcome
import com.andmx.data.ConversationRepository
import com.andmx.data.CronStore
import com.andmx.ui2.settings.tr
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow

internal class TurnExecutor(
    private val context: Context,
    private val controllerScope: CoroutineScope,
    private val sessionControl: SessionControl,
    private val repo: ConversationRepository,
    private val cronStore: CronStore,
    private val workspace: WorkspaceCoordinator,
    private val scheduler: AutomationScheduler,
    private val pauseGoal: suspend (Long, String) -> Unit,
) {
    private val automationTurnIds get() = sessionControl.automationTurnIds
    private val offPeakTurnIds get() = sessionControl.offPeakTurnIds
    private val automationIdsByConversation get() = sessionControl.automationIdsByConversation

    fun executeTurn(
        conversationId: Long,
        automation: com.andmx.data.CronAutomationEntity?,
        events: suspend () -> Flow<ChatEvent>,
    ): Job = startTurnJob(conversationId) {
        var run: com.andmx.data.AutomationRunEntity? = null
        val completion = TurnCompletion()
        val offPeak = automation != null && com.andmx.agent.runtime.OffPeakSchedule.isOffPeak(automation.kind, automation.title)
        val bucket = if (offPeak) offPeakTurnIds else automationTurnIds
        try {
            if (automation != null) {
                require(automation.conversationId == conversationId)
                kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable) { run = cronStore.claim(automation) }
                val claimed = run ?: return@startTurnJob
                bucket += conversationId
                automationIdsByConversation[conversationId] = automation.id
                cronStore.started(claimed)
            }
            check(repo.conversation(conversationId)?.taskStatus != "interrupted") { tr("请先核对中断任务") }
            workspace.runInTaskWorkspace(conversationId) {
                val reasoning = StringBuilder()
                events().collect { ev ->
                    if (ev is ChatEvent.ReasoningChunk) reasoning.append(ev.text)
                    if (ev is ChatEvent.ReasoningDone && reasoning.isNotBlank()) {
                        repo.addMessage(conversationId, "reasoning", reasoning.toString())
                        reasoning.clear()
                    }
                    if (ev is ChatEvent.Error) {
                        completion.fail()
                        pauseGoal(conversationId, ev.message)
                    }
                    if (ev is ChatEvent.Done) completion.complete()
                    if (ev !is ChatEvent.Done) sessionControl.emitLiveEvent(conversationId, ev)
                }
            }
        } catch (cancel: kotlinx.coroutines.CancellationException) {
            completion.cancel()
            throw cancel
        } catch (error: Exception) {
            completion.fail()
            sessionControl.emitLiveEvent(conversationId, ChatEvent.Error(error.message ?: tr("任务失败")))
        } finally {
            kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable) {
                attempt {
                    if (automation != null && run == null) return@attempt
                    val outcome = repo.settleTurn(conversationId, completion.outcome)
                    run?.let { claimed ->
                        cronStore.finish(claimed, outcome)
                        repo.setUnreadAt(conversationId, System.currentTimeMillis())
                    }
                    when (outcome) {
                        TurnOutcome.SUCCEEDED -> sessionControl.emitLiveEvent(conversationId, ChatEvent.Done)
                        TurnOutcome.INTERRUPTED -> sessionControl.emitLiveEvent(conversationId, ChatEvent.Error(tr("请先核对中断任务")))
                        else -> Unit
                    }
                }.onFailure {
                    sessionControl.emitLiveEvent(conversationId, ChatEvent.Error(tr("无法保存任务状态")))
                }
                sessionControl.liveTurns.finish(conversationId)
                if (automation != null && run != null) {
                    bucket -= conversationId
                    automationIdsByConversation.remove(conversationId, automation.id)
                    attempt { scheduler.scheduleAutomationWake() }
                }
            }
        }
    }

    private fun startTurnJob(conversationId: Long, block: suspend () -> Unit): Job =
        sessionControl.startTurnJob(
            conversationId = conversationId,
            scope = controllerScope,
            acquire = { AgentRunService.acquire(context) },
            release = { AgentRunService.release(context) },
            block = block,
        )
}
