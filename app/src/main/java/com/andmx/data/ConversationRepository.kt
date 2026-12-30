package com.andmx.data

import com.andmx.agent.turn.TurnOutcome

import android.content.Context
import androidx.room.withTransaction
import kotlinx.coroutines.flow.Flow
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/** Thin repository over the Room DAO for conversations and messages. */
class ConversationRepository(context: Context) {
    private val appContext = context.applicationContext
    private val database = AndmxDatabase.get(context)
    private val dao = database.dao()
    private val executionModePrefs by lazy { appContext.getSharedPreferences("andmx_execution_modes", Context.MODE_PRIVATE) }

    fun observeConversations(): Flow<List<ConversationEntity>> = dao.observeConversations()

    suspend fun search(query: String): List<ConversationEntity> =
        if (query.isBlank()) emptyList() else dao.search(query.trim())

    suspend fun createConversation(project: String, title: String, worktreePath: String = "", taskNotes: String = ""): Long =
        dao.insertConversation(ConversationEntity(project = project, title = title, worktreePath = worktreePath, taskNotes = taskNotes))

    internal suspend fun importConversation(project: String, transfer: ConversationTransfer): Long = database.withTransaction {
        val id = createConversation(project, transfer.title.ifBlank { "导入的对话" })
        transfer.messages.forEach { message ->
            dao.insertMessage(MessageEntity(conversationId = id, role = message.role, content = message.text))
        }
        id
    }

    suspend fun setBrowserUrl(id: Long, url: String) = dao.setBrowserUrl(id, url)

    internal fun executionMode(id: Long): String? = executionModePrefs.getString(id.toString(), null)

    internal fun setExecutionMode(id: Long, mode: String) {
        executionModePrefs.edit().putString(id.toString(), mode).apply()
    }

    suspend fun conversation(id: Long): ConversationEntity? = dao.getConversation(id)

    fun observeConversation(id: Long): Flow<ConversationEntity?> = dao.observeConversation(id)

    /**
     * Fork a conversation: clone the row (fresh rollout/session ids) and copy
     * every message verbatim. Returns the new conversation id, or null when the
     * source does not exist.
     */
    suspend fun forkConversation(
        fromId: Long,
        untilMessageId: Long = Long.MAX_VALUE,
        worktreePath: String? = null,
    ): Long? = database.withTransaction {
        val src = dao.getConversation(fromId) ?: return@withTransaction null
        val now = System.currentTimeMillis()
        val newId = dao.insertConversation(
            src.copy(
                id = 0,
                title = src.title.ifBlank { "未命名会话" } + " · 分叉",
                createdAt = now,
                updatedAt = now,
                rolloutPath = "",
                sessionId = "",
                archived = false,
                pinned = false,
                taskStatus = "idle",
                goalText = "",
                goalPhase = "",
                goalStartedAt = 0L,
                goalUpdatedAt = 0L,
                goalNote = "",
                goalTokenBudget = 0,
                goalTokensUsed = 0,
                pendingQueueJson = "",
                dispatchJson = "",
                pendingTools = "",
                taskNotes = TaskNotes.beforeFork(src.taskNotes, fromId, untilMessageId),
                worktreePath = worktreePath ?: src.worktreePath,
                permissionGrantsJson = "",
                unreadAt = null,
            ),
        )
        dao.copyPrefix(fromId, newId, untilMessageId)
        dao.touchConversation(newId, src.title.ifBlank { "未命名会话" } + " · 分叉", now)
        newId
    }

    internal suspend fun captureGuide(id: Long, text: String, row: Long): String = database.withTransaction {
        val old = requireNotNull(dao.getConversation(id)).taskNotes
        val next = TaskNotes.capture(old, text, id, row)
        if (old != next) dao.setTaskNotes(id, next)
        TaskNotes.render(next)
    }

    internal suspend fun changeNotes(id: Long, input: String): Pair<String, String> = database.withTransaction {
        val old = requireNotNull(dao.getConversation(id)).taskNotes
        val result = TaskNotes.update(old, input)
        if (result.first != old) check(dao.setTaskNotes(id, result.first) == 1)
        result
    }

    suspend fun promptBefore(id: Long, before: Long) = dao.promptBefore(id, before)

    suspend fun prompt(id: Long, promptId: Long) = requireNotNull(dao.prompt(id, promptId))

    fun versions(id: Long) = dao.versions(id)

    suspend fun answerBranch(id: Long, promptId: Long, queue: (String) -> String): Pair<Long, String> = database.withTransaction {
        val source = requireNotNull(dao.getConversation(id))
        check(source.taskStatus !in setOf("running", "interrupted"))
        val prompt = prompt(id, promptId)
        val key = prompt.versionKey ?: java.util.UUID.randomUUID().toString()
        dao.markVersion(promptId, key)
        val branch = requireNotNull(forkConversation(id, promptId))
        rename(branch, source.title.substringBefore(" · 版本 ") + " · 版本 $branch")
        dao.setPendingQueue(branch, queue(key))
        branch to key
    }

    suspend fun claimInput(id: Long, request: String, payload: String, remaining: String) =
        database.withTransaction { !dao.admitted(request) && dao.claimInput(id, payload, remaining) == 1 }

    private suspend fun anchor(id: Long, last: Long): RecoveryAnchor =
        dao.agentState(id, "resume")?.let { Json.decodeFromString<RecoveryAnchor>(it) }?.takeIf { it.last == last }
            ?: RecoveryAnchor(last, last)

    private suspend fun saveAnchor(id: Long, anchor: RecoveryAnchor) {
        dao.saveAgentState(AgentStateEntity(id, "resume", Json.encodeToString(anchor)))
    }

    private suspend fun checkRecovery(id: Long): Long {
        val task = requireNotNull(dao.getConversation(id))
        require(task.taskStatus in setOf("failed", "cancelled", "idle") && task.pendingTools.isEmpty() &&
            task.dispatchJson.isEmpty() && task.pendingQueueJson in setOf("", "[]")) { "请先核对中断任务和待发队列，或等待当前任务结束" }
        val last = requireNotNull(dao.promptBefore(id, Long.MAX_VALUE)) { "没有可恢复的任务" }
        if (task.taskStatus == "idle") {
            val saved = dao.agentState(id, "resume")?.let { Json.decodeFromString<RecoveryAnchor>(it) }
            require(saved?.last == last) { "没有可恢复的中断记录" }
        }
        return last
    }

    internal suspend fun recovery(id: Long): RecoveryPlan = database.withTransaction {
        val current = anchor(id, checkRecovery(id))
        val rows = dao.recoveryRows(id, current.root)
        require(rows.size <= 256) { "记录过多，请核对历史后另发任务" }
        RecoveryPlan(current, requireNotNull(dao.prompt(id, current.root)).content, rows)
    }

    suspend fun acknowledge(id: Long, queue: String?) = database.withTransaction {
        val task = dao.getConversation(id) ?: return@withTransaction false
        val pending = task.pendingTools
        if (dao.acknowledgeInterruption(id) != 1) return@withTransaction false
        if (task.dispatchJson.isNotEmpty()) dao.clearAgentState(id, "resume")
        else dao.promptBefore(id, Long.MAX_VALUE)?.let { last ->
            val prior = anchor(id, last)
            val names = if (pending.length >= 300) listOf("*") else pending.split(", ").filter { it.isNotBlank() }
            saveAnchor(id, prior.copy(uncertain = prior.uncertain + names))
        }
        dao.acknowledgeChanges(id)
        if (queue != null) dao.setPendingQueue(id, queue)
        true
    }

    suspend fun rejectInput(id: Long) = database.withTransaction {
        dao.admitInput(id)
        dao.setTaskStatus(id, "failed")
    }

    suspend fun settleTurn(id: Long, outcome: TurnOutcome = TurnOutcome.FAILED): TurnOutcome = database.withTransaction {
        dao.settleTurn(id, outcome.taskStatus)
        val task = dao.getConversation(id) ?: return@withTransaction TurnOutcome.FAILED
        outcome.resolve(task.taskStatus == TurnOutcome.INTERRUPTED.taskStatus)
    }

    suspend fun completeTool(id: Long, remaining: String, persist: suspend () -> Long): Long =
        database.withTransaction {
            val row = persist()
            dao.setPendingTools(id, remaining)
            row
        }

    suspend fun setPendingTools(id: Long, names: String) = dao.setPendingTools(id, names)

    suspend fun admitUser(id: Long, text: String, images: List<String>, videos: List<com.andmx.llm.VideoAttachment>,
                          request: String?, version: String?, authored: String = "", resumeFrom: Long = 0, review: Boolean = false): Long = database.withTransaction {
        val task = requireNotNull(dao.getConversation(id))
        check(task.taskStatus != "interrupted")
        check(task.dispatchJson.isEmpty() || request != null &&
            Json.parseToJsonElement(task.dispatchJson).let { it as kotlinx.serialization.json.JsonObject }["requestId"] ==
                kotlinx.serialization.json.JsonPrimitive(request))
        check(request == null || !dao.admitted(request))
        if (resumeFrom > 0) check(checkRecovery(id) == resumeFrom) { "恢复点已变更" }
        val row = dao.insertMessage(MessageEntity(
            conversationId = id, role = "user", content = text, requestId = request, versionKey = version,
            imageUrlsJson = Json.encodeToString(images), videosJson = if (videos.isEmpty()) "" else Json.encodeToString(videos),
        ))
        if (resumeFrom > 0) saveAnchor(id, anchor(id, resumeFrom).copy(last = row))
        else if (review) saveAnchor(id, RecoveryAnchor(row, row, review = true))
        if (authored.isNotBlank()) {
            val captured = TaskNotes.capture(task.taskNotes, authored, id, row)
            if (captured != task.taskNotes) dao.setTaskNotes(id, captured)
        }
        dao.admitInput(id)
        dao.touchConversation(id, task.title, System.currentTimeMillis())
        row
    }

    suspend fun addMessage(
        conversationId: Long,
        role: String,
        content: String,
        toolName: String? = null,
        toolArgs: String = "",
        toolError: Boolean = false,
        approvalRisk: String = "",
        approvalModeLabel: String = "",
        approvalRiskDescription: String = "",
        imageUrls: List<String> = emptyList(),
        videos: List<com.andmx.llm.VideoAttachment> = emptyList(),
    ): Long {
        val safeId = if (conversationId > 0 && dao.getConversation(conversationId) != null) {
            conversationId
        } else {
            dao.insertConversation(
                ConversationEntity(
                    project = "/root",
                    title = content.take(24).ifBlank { "新任务" },
                ),
            )
        }
        val messageId = dao.insertMessage(
            MessageEntity(
                conversationId = safeId,
                role = role,
                content = content,
                toolName = toolName,
                toolArgs = toolArgs,
                toolError = toolError,
                approvalRisk = approvalRisk,
                approvalModeLabel = approvalModeLabel,
                approvalRiskDescription = approvalRiskDescription,
                imageUrlsJson = Json.encodeToString(imageUrls),
                videosJson = if (videos.isEmpty()) "" else Json.encodeToString(videos),
            ),
        )
        dao.touchConversation(safeId, titleKeep(safeId), System.currentTimeMillis())
        return messageId
    }

    suspend fun deliveryMessages(id: Long) = dao.deliveryMessages(id)

    suspend fun publishDeliveries(conversation: Long, files: Map<Long, String>) = database.withTransaction {
        files.forEach { (id, value) -> dao.publishDelivery(id, conversation, value) }
    }

    private suspend fun titleKeep(id: Long): String = dao.getConversation(id)?.title ?: "对话"

    suspend fun historyPage(id: Long, before: Long, limit: Int) = dao.historyPage(id, before, limit)

    suspend fun toolOutput(id: Long) = dao.toolOutput(id)

    suspend fun findPage(id: Long, before: Long) = dao.findPage(id, before)

    suspend fun latestPlan(id: Long) = dao.latestPlan(id)

    suspend fun messageCount(id: Long) = dao.messageCount(id)

    suspend fun recentMessages(id: Long, limit: Int) = dao.recentMessages(id, limit).asReversed()

    suspend fun messages(conversationId: Long): List<MessageEntity> = dao.messagesFor(conversationId)

    suspend fun rename(conversationId: Long, title: String) =
        dao.touchConversation(conversationId, title, System.currentTimeMillis())

    suspend fun updateGoal(
        conversationId: Long,
        text: String,
        phase: String,
        startedAt: Long,
        updatedAt: Long,
        note: String,
        tokenBudget: Int = 0,
        tokensUsed: Int = 0,
    ) = dao.updateGoal(
        conversationId,
        text,
        phase,
        startedAt,
        updatedAt,
        note,
        tokenBudget,
        tokensUsed,
    )

    suspend fun updateWorkbenchState(
        conversationId: Long,
        workPaneTab: String,
        workPaneVisible: Boolean,
        terminalDockVisible: Boolean,
        terminalDockTall: Boolean,
        selectedFilePath: String,
        selectedDiffPath: String,
        browserUrl: String,
        fileCurrentGuestPath: String,
        fileViewingGuestPath: String,
    ) = dao.updateWorkbenchState(
        id = conversationId,
        workPaneTab = workPaneTab,
        workPaneVisible = workPaneVisible,
        terminalDockVisible = terminalDockVisible,
        terminalDockTall = terminalDockTall,
        selectedFilePath = selectedFilePath,
        selectedDiffPath = selectedDiffPath,
        browserUrl = browserUrl,
        fileCurrentGuestPath = fileCurrentGuestPath,
        fileViewingGuestPath = fileViewingGuestPath,
    )

    suspend fun delete(conversationId: Long) {
        val session = dao.getConversation(conversationId)
        if (session != null) purgeSessionArtifacts(session)
        dao.deleteConversation(conversationId)
    }

    suspend fun purgeSessionArtifacts(session: ConversationEntity) {
        executionModePrefs.edit().remove(session.id.toString()).apply()
        purgePathsFor(appContext.filesDir, session).forEach { runCatching { it.delete() } }
        if (session.sessionId.isNotBlank()) {
            runCatching {
                com.andmx.data.rollout.SessionIndex(appContext).remove(session.sessionId)
            }
        }
    }

    /**
     * Truncate a conversation: delete every message whose DB id >= [fromDbId]
     * (inclusive). Used by re-edit to roll the transcript back to a given point.
     */
    suspend fun truncateFrom(conversationId: Long, fromDbId: Long) = database.withTransaction {
        val old = dao.getConversation(conversationId)?.taskNotes.orEmpty()
        val next = TaskNotes.beforeFork(old, conversationId, fromDbId)
        if (next != old) dao.setTaskNotes(conversationId, next)
        dao.clearAgentState(conversationId, "program")
        dao.clearAgentState(conversationId, "resume")
        dao.deleteMessagesFrom(conversationId, fromDbId)
    }

    /** Delete all messages in a conversation (keeps the conversation row itself). */
    suspend fun clearMessages(conversationId: Long) {
        truncateFrom(conversationId, 0)
    }

    // ── v7: Session metadata ──

    suspend fun updateSessionMetadata(
        conversationId: Long,
        rolloutPath: String,
        sessionId: String,
        sandboxPolicy: String,
        model: String,
        reasoningEffort: String,
        memoryMode: String,
        firstUserMessage: String,
    ) = dao.updateSessionMetadata(
        conversationId, rolloutPath, sessionId, sandboxPolicy,
        model, reasoningEffort, memoryMode, firstUserMessage,
    )

    suspend fun setArchived(conversationId: Long, archived: Boolean) =
        dao.setArchived(conversationId, archived)

    suspend fun setUnreadAt(conversationId: Long, at: Long?) =
        dao.setUnreadAt(conversationId, at)

    suspend fun setTaskStatus(conversationId: Long, status: String) =
        dao.setTaskStatus(conversationId, status)

    suspend fun setPinned(conversationId: Long, pinned: Boolean) =
        dao.setPinned(conversationId, pinned)

    fun observeArchived(): Flow<List<ConversationEntity>> = dao.observeArchived()

    suspend fun setPendingQueue(conversationId: Long, json: String) =
        dao.setPendingQueue(conversationId, json)

    suspend fun conversationsByArchived(archived: Boolean): List<ConversationEntity> =
        dao.conversationsByArchived(archived)

    // ── v7: Thread goals ──

    suspend fun createGoal(
        conversationId: Long,
        goalId: String,
        objective: String,
        tokenBudget: Int? = null,
    ): Long = dao.insertGoal(
        ThreadGoalEntity(
            conversationId = conversationId,
            goalId = goalId,
            objective = objective,
            tokenBudget = tokenBudget,
        )
    )

    suspend fun goals(conversationId: Long): List<ThreadGoalEntity> = dao.goalsFor(conversationId)

    suspend fun updateGoalProgress(
        goalId: Long,
        status: String,
        tokensUsed: Int,
        timeUsedSeconds: Int,
    ) = dao.updateGoalProgress(goalId, status, tokensUsed, timeUsedSeconds, System.currentTimeMillis())

    suspend fun deleteGoal(goalId: Long) = dao.deleteGoal(goalId)

    // ── v7: Thread spawn edges ──

    suspend fun recordSpawnEdge(parentId: Long, childId: Long, status: String = "pending"): Long =
        dao.insertSpawnEdge(ThreadSpawnEdgeEntity(parentConversationId = parentId, childConversationId = childId, status = status))

    suspend fun childEdges(parentId: Long): List<ThreadSpawnEdgeEntity> = dao.childEdges(parentId)

    suspend fun updateSpawnEdgeStatus(edgeId: Long, status: String) = dao.updateSpawnEdgeStatus(edgeId, status)

    // ── v7: Logs ──

    suspend fun addLog(
        conversationId: Long,
        content: String,
        level: String = "info",
        processUuid: String? = null,
    ): Long {
        val now = System.currentTimeMillis()
        return dao.insertLog(
            LogEntity(
                conversationId = conversationId,
                ts = now / 1000,
                tsNanos = (now % 1000).toInt(),
                processUuid = processUuid,
                content = DiagnosticText.clean(content),
                level = level,
            )
        )
    }

    suspend fun logs(conversationId: Long, limit: Int = 200): List<LogEntity> =
        dao.logsFor(conversationId, limit).map { it.copy(content = DiagnosticText.clean(it.content)) }

    suspend fun searchLogs(conversationId: Long, query: String): List<LogEntity> =
        if (query.isBlank()) emptyList() else dao.searchLogs(conversationId, query.trim())
            .map { it.copy(content = DiagnosticText.clean(it.content)) }

    suspend fun deleteLogs(conversationId: Long) = dao.deleteLogs(conversationId)
}
