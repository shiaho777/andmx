package com.andmx.ui2.chat

import com.andmx.agent.ModelCallTrace
import com.andmx.agent.TracedLlm
import com.andmx.agent.attempt
import com.andmx.agent.runtime.SessionContextRead
import com.andmx.agent.runtime.SessionControlHost
import com.andmx.agent.runtime.SessionCreateResult
import com.andmx.agent.runtime.SessionMutation
import com.andmx.agent.runtime.SessionSendResult
import com.andmx.agent.runtime.SessionSummary
import com.andmx.agent.runtime.SessionWaitState
import com.andmx.data.ConversationRepository
import com.andmx.llm.LlmClient
import com.andmx.settings.ProviderStore
import com.andmx.settings.SettingsStore
import com.andmx.workspace.ProjectManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

internal class SessionTools(
    private val controllerScope: CoroutineScope,
    private val sessionControl: SessionControl,
    private val settingsStore: SettingsStore,
    private val providerStore: ProviderStore,
    private val repo: ConversationRepository,
    private val projectManager: ProjectManager,
    private val persistence: ConversationPersistence,
    private val topicArchive: com.andmx.data.TopicArchive,
    private val launchTurn: (Long, String) -> Job,
) {
    companion object {
        private const val SESSION_TOOL_DRAIN_POLL_MS = 250L
    }
    private val sessions get() = sessionControl.sessions
    private val sessionToolQueues get() = sessionControl.sessionToolQueues
    private val sessionToolDrainJobs get() = sessionControl.sessionToolDrainJobs
    private val sessionSendLedger get() = sessionControl.sessionSendLedger
    suspend fun readSessionContext(
        conversationId: Long,
        sessionId: String,
        query: String,
        strategy: String,
        maxTokens: Int,
    ): com.andmx.agent.runtime.SessionContextRead {
        val current = sessionId == "current" || matchesConversation(conversationId, sessionId)
        if (strategy == "topic" && !current) {
            return com.andmx.agent.runtime.SessionContextRead(
                status = "failed",
                source = "none",
                sessionId = sessionId,
                content = "Topic history can only be read from the current session",
                error = "Topic history can only be read from the current session",
            )
        }
        if (strategy == "topic") {
            val id = if (sessionId == "current") conversationId.toString() else sessionId
            val result = topicArchive.read(id, query, cursor = 0, maxTokens = maxTokens)
            if (result.records.isEmpty()) {
                return com.andmx.agent.runtime.SessionContextRead(
                    status = "not_found",
                    source = "local",
                    sessionId = id,
                    content = com.andmx.agent.runtime.TOPIC_ARCHIVE_EMPTY_CONTENT,
                )
            }
            val content = kotlinx.serialization.json.buildJsonObject {
                put("coverage", kotlinx.serialization.json.JsonPrimitive("${result.records.size}/${result.total}"))
                put("records", kotlinx.serialization.json.JsonArray(result.records.map { rec ->
                    kotlinx.serialization.json.buildJsonObject {
                        put("id", kotlinx.serialization.json.JsonPrimitive(rec.id))
                        put("text", kotlinx.serialization.json.JsonPrimitive(rec.text))
                        put("senderType", kotlinx.serialization.json.JsonPrimitive(rec.senderType))
                        put("createdAt", kotlinx.serialization.json.JsonPrimitive(rec.createdAt))
                        if (rec.clipped) put("clipped", kotlinx.serialization.json.JsonPrimitive(true))
                    }
                }))
            }.toString()
            return com.andmx.agent.runtime.SessionContextRead(
                status = "success",
                source = "local",
                sessionId = id,
                content = content,
                truncated = result.truncated,
                nextCursor = result.nextCursor,
            )
        }
        val lookupId = if (sessionId == "current") conversationId.toString() else sessionId
        val rawId = lookupId.removePrefix("sess_").removePrefix("#")
        val convId = when {
            sessionId == "current" -> conversationId
            else -> rawId.toLongOrNull()
                ?: repo.conversationsByArchived(false).firstOrNull {
                    it.sessionId == sessionId || it.sessionId == rawId || it.id.toString() == rawId
                }?.id
        } ?: return com.andmx.agent.runtime.SessionContextRead(
            status = "not_found",
            sessionId = lookupId,
            content = "No persisted session was found for $lookupId.",
        )
        val msgs = repo.messages(convId).map { m ->
            com.andmx.agent.runtime.SessionContextSynthesis.Message(
                role = m.role,
                content = m.content,
                toolName = m.toolName,
            )
        }
        val synthesize: suspend (String) -> String? = lambda@{ prompt ->
            val settings = settingsStore.settings.firstOrNull() ?: return@lambda null
            val providers = providerStore.providers.firstOrNull().orEmpty()
            val provider = providers.firstOrNull { it.id == settings.activeProviderId && it.enabled }
                ?: providerStore.primary.firstOrNull() ?: return@lambda null
            val client = TracedLlm(LlmClient(provider, persistence.trackerFor(conversationId)), ModelCallTrace.Source.COMPACT)
            val req = com.andmx.llm.ChatRequest(
                model = settings.model,
                messages = listOf(com.andmx.llm.ApiMessage(role = "user", content = prompt)),
            )
            client.chat(req).getOrNull()?.content?.takeIf { it.isNotBlank() }
        }
        val result = if (strategy == "handoff") {
            com.andmx.agent.runtime.SessionContextSynthesis.handoff(query, msgs, maxTokens, synthesize)
        } else {
            com.andmx.agent.runtime.SessionContextSynthesis.relevant(query, msgs, maxTokens, summarize = true, model = synthesize)
        }
        return com.andmx.agent.runtime.SessionContextRead(
            status = "success",
            source = "local",
            sessionId = lookupId,
            content = result.content,
            truncated = result.truncated,
        )
    }

    private suspend fun matchesConversation(conversationId: Long, sessionId: String): Boolean {
        if (sessionId == conversationId.toString() || sessionId == "sess_$conversationId") return true
        val conv = repo.conversation(conversationId) ?: return false
        return conv.sessionId.isNotBlank() && (conv.sessionId == sessionId || conv.sessionId == sessionId.removePrefix("sess_"))
    }

    fun sessionControlHost(rootConversationId: Long): SessionControlHost = object : SessionControlHost {
        override suspend fun listSessions(query: String?, includeArchived: Boolean): List<SessionSummary> {
            val rows = if (includeArchived) {
                repo.conversationsByArchived(false) + repo.conversationsByArchived(true)
            } else {
                repo.conversationsByArchived(false)
            }
            val needle = query?.trim().orEmpty()
            return rows
                .filter { conv -> rootConversationId <= 0L || sessionToolInWorkspace(rootConversationId, conv) }
                .filter { needle.isEmpty() || it.title.contains(needle, ignoreCase = true) }
                .sortedByDescending { it.updatedAt }
                .map { conv ->
                    SessionSummary(
                        id = conv.id,
                        sessionId = conv.sessionId.ifBlank { conv.id.toString() },
                        title = conv.title,
                        archived = conv.archived,
                        running = sessionControl.isTurnRunning(conv.id),
                        lastActivity = conv.updatedAt,
                    )
                }
        }

        override suspend fun readSession(sessionId: String, maxTokens: Int): SessionContextRead {
            val conv = resolveSessionToolTarget(rootConversationId, sessionId)
                ?: return SessionContextRead(
                    status = "not_found",
                    sessionId = sessionId,
                    content = "No persisted session was found for $sessionId.",
                )
            return readSessionContext(rootConversationId, conv.id.toString(), "", "handoff", maxTokens)
        }

        override suspend fun createSession(title: String, task: String?, workspace: String?): SessionCreateResult {
            val project = sessionToolProject(rootConversationId)
            if (workspace != null && workspace != project) {
                throw IllegalArgumentException(
                    "CreateSession can only create sessions in the current workspace ($project).",
                )
            }
            val id = repo.createConversation(project = project, title = title)
            var firstMessage = "none"
            if (task != null) {
                firstMessage = dispatchSessionToolMessage(id, task).status
            }
            return SessionCreateResult(
                id = id,
                sessionId = id.toString(),
                title = title,
                firstMessageStatus = firstMessage,
            )
        }

        override suspend fun sendToSession(sessionId: String, message: String, requestId: String): SessionSendResult {
            val key = "$sessionId:$requestId"
            sessionSendLedger.get(key)?.let { return it }
            val conv = resolveSessionToolTarget(rootConversationId, sessionId)
            val result = if (conv == null) {
                SessionSendResult(
                    requestId = requestId,
                    sessionId = sessionId,
                    status = "failed",
                    error = "Session $sessionId was not found in this workspace.",
                )
            } else {
                dispatchSessionToolMessage(conv.id, message).copy(requestId = requestId)
            }
            sessionSendLedger.put(key, result)
            return result
        }

        override suspend fun mutateSession(action: SessionMutation, sessionId: String, value: String?): String {
            val target = requireNotNull(resolveSessionToolTarget(rootConversationId, sessionId)) {
                "Session $sessionId was not found in this workspace."
            }
            return when (action) {
                SessionMutation.FORK -> {
                    val newId = requireNotNull(repo.forkConversation(target.id)) { "Session no longer exists." }
                    "Created a fork of session $sessionId. New sessionId: $newId."
                }
                SessionMutation.INTERRUPT -> {
                    require(target.id != rootConversationId) { "Cannot interrupt the calling session." }
                    val job = requireNotNull(sessionControl.activeTurnJob(target.id)) { "Session has no active turn." }
                    job.cancel()
                    sessionControl.cancelSessionApproval(sessions[target.id])
                    "Stop requested for session $sessionId."
                }
                SessionMutation.RENAME -> {
                    repo.rename(target.id, requireNotNull(value))
                    "Renamed session $sessionId."
                }
                SessionMutation.ARCHIVE -> {
                    val archived = requireNotNull(value).toBooleanStrict()
                    require(!archived || !sessionControl.isTurnRunning(target.id)) { "Cannot archive a running session." }
                    repo.setArchived(target.id, archived)
                    "Updated the archive state of session $sessionId."
                }
                SessionMutation.PIN -> {
                    repo.setPinned(target.id, requireNotNull(value).toBooleanStrict())
                    "Updated the pinned state of session $sessionId."
                }
            }
        }

        override suspend fun waitState(sessionId: String): SessionWaitState? {
            val conv = resolveSessionToolTarget(rootConversationId, sessionId) ?: return null
            val queued = synchronized(sessionToolQueues) {
                sessionToolQueues[conv.id]?.size ?: 0
            }
            return SessionWaitState(
                sessionId = sessionId,
                running = sessionControl.isTurnRunning(conv.id),
                queued = queued,
                lastActivity = conv.updatedAt,
                taskStatus = conv.taskStatus,
            )
        }
    }

    private suspend fun sessionToolProject(rootConversationId: Long): String =
        repo.conversation(rootConversationId)?.project
            ?: projectManager.hostPath.value
            ?: projectManager.guestMountPath

    private suspend fun sessionToolInWorkspace(
        rootConversationId: Long,
        conv: com.andmx.data.ConversationEntity,
    ): Boolean {
        if (conv.id == rootConversationId) return true
        val project = repo.conversation(rootConversationId)?.project ?: return true
        return conv.project == project
    }

    private suspend fun resolveSessionToolTarget(
        rootConversationId: Long,
        sessionId: String,
    ): com.andmx.data.ConversationEntity? {
        val raw = sessionId.removePrefix("sess_").removePrefix("#")
        val direct = raw.toLongOrNull()?.let { repo.conversation(it) }
        val conv = direct ?: (repo.conversationsByArchived(false) + repo.conversationsByArchived(true))
            .firstOrNull { it.sessionId.isNotBlank() && (it.sessionId == sessionId || it.sessionId == raw) }
            ?: return null
        return if (sessionToolInWorkspace(rootConversationId, conv)) conv else null
    }

    private suspend fun dispatchSessionToolMessage(conversationId: Long, message: String): SessionSendResult {
        val sid = conversationId.toString()
        val queued = synchronized(sessionToolQueues) {
            val busy = com.andmx.agent.runtime.SessionToolLogic.busyDecision(
                running = sessionControl.isTurnRunning(conversationId),
                queued = sessionToolQueues[conversationId]?.size ?: 0,
            ) == "queued"
            if (busy) {
                sessionToolQueues.getOrPut(conversationId) { mutableListOf() } += message
            }
            busy
        }
        if (queued) {
            ensureSessionToolDrain(conversationId)
            return SessionSendResult(requestId = "", sessionId = sid, status = "queued")
        }
        launchTurn(conversationId, message)
        ensureSessionToolDrain(conversationId)
        return SessionSendResult(requestId = "", sessionId = sid, status = "sent")
    }

    private fun ensureSessionToolDrain(conversationId: Long) {
        synchronized(sessionToolDrainJobs) {
            val active = sessionToolDrainJobs[conversationId]
            if (active != null && active.isActive) return
            val job = controllerScope.launch { drainSessionToolQueue(conversationId) }
            sessionToolDrainJobs[conversationId] = job
            job.invokeOnCompletion { sessionToolDrainJobs.remove(conversationId, job) }
        }
    }

    private suspend fun drainSessionToolQueue(conversationId: Long) {
        while (true) {
            if (sessionControl.isTurnRunning(conversationId)) {
                delay(SESSION_TOOL_DRAIN_POLL_MS)
                continue
            }
            val next = synchronized(sessionToolQueues) {
                val queue = sessionToolQueues[conversationId]
                val item = queue?.firstOrNull()
                if (item != null) {
                    queue.removeAt(0)
                    if (queue.isEmpty()) sessionToolQueues.remove(conversationId)
                }
                item
            } ?: return
            val before = sessionControl.activeTurnJob(conversationId)
            val job = launchTurn(conversationId, next)
            if (before != null && job === before) {
                attempt { before.join() }
                synchronized(sessionToolQueues) {
                    sessionToolQueues.getOrPut(conversationId) { mutableListOf() }.add(0, next)
                }
                continue
            }
            attempt { job.join() }
        }
    }
}
