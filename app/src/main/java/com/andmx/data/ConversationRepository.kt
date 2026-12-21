package com.andmx.data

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

    suspend fun createConversation(project: String, title: String, worktreePath: String = ""): Long =
        dao.insertConversation(ConversationEntity(project = project, title = title, worktreePath = worktreePath))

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
                pendingQueueJson = "",
                worktreePath = worktreePath ?: src.worktreePath,
                permissionGrantsJson = "",
                unreadAt = null,
            ),
        )
        dao.messagesFor(fromId).filter { it.id < untilMessageId }.forEach { m ->
            dao.insertMessage(m.copy(id = 0, conversationId = newId))
        }
        dao.touchConversation(newId, src.title.ifBlank { "未命名会话" } + " · 分叉", now)
        newId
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
    ) {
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
        dao.insertMessage(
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
    }

    private suspend fun titleKeep(id: Long): String = dao.getConversation(id)?.title ?: "对话"

    suspend fun recentMessages(id: Long, limit: Int) = dao.recentMessages(id, limit).asReversed()

    suspend fun messages(conversationId: Long): List<MessageEntity> = dao.messagesFor(conversationId)

    suspend fun setMessageFeedback(id: Long, v: Int) = dao.setMessageFeedback(id, v)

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
    suspend fun truncateFrom(conversationId: Long, fromDbId: Long) =
        dao.deleteMessagesFrom(conversationId, fromDbId)

    /** Delete all messages in a conversation (keeps the conversation row itself). */
    suspend fun clearMessages(conversationId: Long) {
        dao.deleteMessagesFrom(conversationId, 0)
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
                content = content,
                level = level,
            )
        )
    }

    suspend fun logs(conversationId: Long, limit: Int = 200): List<LogEntity> =
        dao.logsFor(conversationId, limit)

    suspend fun searchLogs(conversationId: Long, query: String): List<LogEntity> =
        if (query.isBlank()) emptyList() else dao.searchLogs(conversationId, query.trim())

    suspend fun deleteLogs(conversationId: Long) = dao.deleteLogs(conversationId)
}
