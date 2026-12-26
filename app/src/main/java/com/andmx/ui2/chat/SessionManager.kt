package com.andmx.ui2.chat

import com.andmx.agent.attempt
import com.andmx.agent.runtime.PlanModeState
import com.andmx.mcp.McpManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

internal class SessionManager(
    private val sessionControl: SessionControl,
    private val controllerScope: CoroutineScope,
    private val mcpManager: McpManager,
    private val pendingModeStates: java.util.concurrent.ConcurrentHashMap<Long, PlanModeState>,
    private val onEvict: (Long) -> Unit,
) {
    private val sessions get() = sessionControl.sessions
    private val toolSearchRegistries get() = sessionControl.toolSearchRegistries
    private val orchestrators get() = sessionControl.orchestrators
    private val subAgentWatchJobs get() = sessionControl.subAgentWatchJobs
    private val shellWatchJobs get() = sessionControl.shellWatchJobs
    private val rolloutWriters get() = sessionControl.rolloutWriters
    private val tokenTrackers get() = sessionControl.tokenTrackers
    private val sessionAccessOrder get() = sessionControl.sessionAccessOrder

    fun clearSession(conversationId: Long) {
        val session = sessions.remove(conversationId)
        sessionControl.cancelSessionApproval(session)
        session?.planModeState?.let { pendingModeStates[conversationId] = it }
        com.andmx.agent.JsReplRuntime.dispose("conv-$conversationId")
        sessionControl.readFileStates.remove(conversationId)
        sessionControl.sessionTraces.remove(conversationId)
        toolSearchRegistries.remove(conversationId)
        attempt { mcpManager.closeSession(conversationId.toString()) }
        orchestrators.remove(conversationId)?.shutdown()
        subAgentWatchJobs.remove(conversationId)?.cancel()
        shellWatchJobs.remove(conversationId)?.cancel()
        rolloutWriters.remove(conversationId)?.let { w ->
            controllerScope.launch { attempt { w.close() } }
        }
        sessionControl.clearLiveEvents(conversationId)
        tokenTrackers.remove(conversationId)
        sessionAccessOrder.remove(conversationId)
        sessionControl.lastAccessAt.remove(conversationId)
        sessionControl.clearPendingApprovalFor(conversationId)
        onEvict(conversationId)
    }

    fun touchSession(conversationId: Long) {
        synchronized(sessionAccessOrder) {
            sessionAccessOrder.remove(conversationId)
            sessionAccessOrder.add(conversationId)
        }
        sessionControl.touchAccess(conversationId)
        evictIdleSessions(keepId = conversationId)
    }

    fun evictIdleSessions(now: Long = System.currentTimeMillis(), keepId: Long? = null) {
        val candidates = sessions.keys.map { id ->
            val facts = sessionControl.protectedFacts(id)
            SessionEvictionCandidate(
                id = id,
                lastAccessAt = sessionControl.lastAccessAt[id] ?: now,
                protectedFacts = if (id == keepId) facts + "operation" else facts,
            )
        }
        val limit = com.andmx.android.Workbench.current.effective.sessions
        SessionEvictionPolicy.selectEvictions(candidates, now, SessionEvictionConfig(limit, limit / 2)).forEach { id ->
            if (id != keepId && sessionControl.protectedFacts(id).isEmpty()) clearSession(id)
        }
    }
}
