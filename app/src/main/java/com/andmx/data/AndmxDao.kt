package com.andmx.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.emitAll

data class HistoryRow(
    val id: Long, val conversationId: Long, val role: String, val content: String,
    val toolName: String?, val toolArgs: String, val toolError: Boolean, val imageUrlsJson: String,
    val feedback: Int, val createdAt: Long, val deferred: Boolean,
)

data class DeliveryRow(val conversationId: Long, val content: String)

data class ConversationMessageMatch(
    val conversationId: Long,
    val messageId: Long,
    val excerpt: String,
)

data class VersionLink(val promptId: Long, val conversationId: Long, val versionKey: String)

@Dao
interface AndmxDao {
    @Query("SELECT * FROM messages WHERE conversationId = :id AND role = 'tool' AND toolName = 'deliver_file' AND toolError = 0 ORDER BY id DESC LIMIT 16")
    suspend fun deliveryMessages(id: Long): List<MessageEntity>

    @Query("""SELECT id, role, substr(content, -2000) AS content, toolName, toolArgs, toolError FROM messages
        WHERE conversationId = :id AND id > :root AND role IN ('tool', 'assistant') ORDER BY id LIMIT 257""")
    suspend fun recoveryRows(id: Long, root: Long): List<RecoveryRow>

    @Query("SELECT payload FROM agent_state WHERE conversationId = :id AND slot = :slot")
    suspend fun agentState(id: Long, slot: String): String?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun saveAgentState(row: AgentStateEntity)

    @Query("DELETE FROM agent_state WHERE conversationId = :id AND slot = :slot")
    suspend fun clearAgentState(id: Long, slot: String)


    @Query("UPDATE conversations SET taskNotes = :notes WHERE id = :id")
    suspend fun setTaskNotes(id: Long, notes: String): Int


    @Query("""UPDATE conversations SET taskStatus = CASE
        WHEN dispatchJson != '' OR pendingTools != '' OR EXISTS (SELECT 1 FROM workspace_changes WHERE conversationId = :id AND pending = 1) THEN 'interrupted'
        ELSE :outcome END WHERE id = :id AND
        (taskStatus = 'running' OR dispatchJson != '' OR pendingTools != '' OR EXISTS (SELECT 1 FROM workspace_changes WHERE conversationId = :id AND pending = 1))""")
    suspend fun settleTurn(id: Long, outcome: String)

    @Query("UPDATE conversations SET dispatchJson = :payload, pendingQueueJson = :remaining, taskStatus = 'running' WHERE id = :id AND dispatchJson = '' AND taskStatus NOT IN ('interrupted', 'running')")
    suspend fun claimInput(id: Long, payload: String, remaining: String): Int

    @Query("UPDATE conversations SET dispatchJson = '', taskStatus = 'running' WHERE id = :id")
    suspend fun admitInput(id: Long)

    @Query("UPDATE conversations SET pendingTools = :names WHERE id = :id")
    suspend fun setPendingTools(id: Long, names: String)

    @Query("UPDATE conversations SET dispatchJson = '', pendingTools = '', taskStatus = 'idle' WHERE id = :id AND taskStatus = 'interrupted'")
    suspend fun acknowledgeInterruption(id: Long): Int

    @Query("SELECT EXISTS(SELECT 1 FROM messages WHERE requestId = :request)")
    suspend fun admitted(request: String): Boolean

    @Query("SELECT MAX(id) FROM messages WHERE conversationId = :id AND role = 'user' AND id < :before")
    suspend fun promptBefore(id: Long, before: Long): Long?

    @Query("SELECT * FROM messages WHERE id = :promptId AND conversationId = :id AND role = 'user'")
    suspend fun prompt(id: Long, promptId: Long): MessageEntity?

    @Query("""INSERT INTO messages (
        conversationId, role, content, toolName, toolArgs, toolError, approvalRisk, approvalModeLabel,
        approvalRiskDescription, imageUrlsJson, videosJson, feedback, createdAt
    ) SELECT :target, role, content, toolName, toolArgs, toolError, approvalRisk, approvalModeLabel,
        approvalRiskDescription, imageUrlsJson, videosJson, feedback, createdAt
    FROM messages WHERE conversationId = :source AND id < :untilId ORDER BY id""")
    suspend fun copyPrefix(source: Long, target: Long, untilId: Long)

    @Query("UPDATE messages SET versionKey = :key WHERE id = :id AND role = 'user'")
    suspend fun markVersion(id: Long, key: String)

    @Query("""SELECT m.id AS promptId, m.conversationId, m.versionKey FROM messages m
        JOIN conversations c ON c.id = m.conversationId
        WHERE c.archived = 0 AND m.versionKey IN
        (SELECT versionKey FROM messages WHERE conversationId = :id AND versionKey IS NOT NULL)
        ORDER BY m.id""")
    fun versions(id: Long): Flow<List<VersionLink>>


    @Insert
    suspend fun insertConversation(c: ConversationEntity): Long

    @Update
    suspend fun updateConversation(c: ConversationEntity)

    @Query("UPDATE conversations SET browserUrl = :url WHERE id = :id")
    suspend fun setBrowserUrl(id: Long, url: String)

    @Query("SELECT * FROM conversations WHERE archived = 0 ORDER BY pinned DESC, updatedAt DESC")
    fun observeConversations(): Flow<List<ConversationEntity>>

    @Query("SELECT * FROM conversations WHERE archived = 1 ORDER BY updatedAt DESC")
    fun observeArchived(): Flow<List<ConversationEntity>>

    @Query("SELECT * FROM conversations ORDER BY updatedAt DESC")
    fun observeAllConversations(): Flow<List<ConversationEntity>>

    @Query("UPDATE conversations SET pinned = :pinned WHERE id = :id")
    suspend fun setPinned(id: Long, pinned: Boolean)

    @Query(
        "SELECT DISTINCT c.* FROM conversations c " +
            "LEFT JOIN messages m ON m.conversationId = c.id " +
            "WHERE c.title LIKE '%' || :q || '%' OR m.content LIKE '%' || :q || '%' " +
            "ORDER BY c.updatedAt DESC LIMIT 50",
    )
    suspend fun search(q: String): List<ConversationEntity>

    @Query(
        """
        SELECT c.id AS conversationId, m.id AS messageId,
               substr(m.content, max(1, instr(lower(m.content), lower(:term)) - 24), 140) AS excerpt
        FROM conversations c
        JOIN messages m ON m.id = (
            SELECT candidate.id FROM messages candidate
            WHERE candidate.conversationId = c.id AND candidate.role IN ('user', 'assistant')
              AND instr(lower(candidate.content), lower(:term)) > 0
            ORDER BY candidate.id DESC LIMIT 1
        )
        WHERE c.archived = :archived
        """,
    )
    fun scanConversationMessages(term: String, archived: Boolean): Flow<List<ConversationMessageMatch>>

    @Query("""SELECT m.id, m.content FROM pending_terms p JOIN messages m ON m.id=p.id LIMIT 32""")
    suspend fun pendingDocuments(): List<SearchDocument>

    @Query("DELETE FROM pending_terms WHERE id = :id AND EXISTS (SELECT 1 FROM messages WHERE id=:id AND content=:body)")
    suspend fun completeDocument(id: Long, body: String): Int

    @androidx.room.RawQuery(observedEntities = [MessageEntity::class, ConversationEntity::class])
    fun indexedConversationMessages(query: androidx.sqlite.db.SupportSQLiteQuery): Flow<List<ConversationMessageMatch>>

    fun observeConversationMessageMatches(term: String, archived: Boolean): Flow<List<ConversationMessageMatch>> =
        if (term.length < 2) scanConversationMessages(term, archived)
        else indexedConversationMessages(MessageIndex.search(term, archived)).catch { failure ->
            if (failure !is android.database.sqlite.SQLiteException) throw failure
            emitAll(scanConversationMessages(term, archived))
        }

    @Query("UPDATE conversations SET project = :project WHERE id = :id AND worktreePath = '' AND taskStatus = 'idle' AND pendingQueueJson = '' AND dispatchJson = '' AND NOT EXISTS (SELECT 1 FROM messages WHERE conversationId = :id)")
    suspend fun bindEmptyTask(id: Long, project: String): Int

    @Query("SELECT * FROM conversations WHERE id = :id")
    suspend fun getConversation(id: Long): ConversationEntity?

    @Query("SELECT * FROM conversations WHERE id = :id")
    fun observeConversation(id: Long): Flow<ConversationEntity?>

    @Query("UPDATE conversations SET title = :title, updatedAt = :ts WHERE id = :id")
    suspend fun touchConversation(id: Long, title: String, ts: Long)

    @Query(
        "UPDATE conversations SET goalText = :text, goalPhase = :phase, " +
            "goalStartedAt = :startedAt, goalUpdatedAt = :updatedAt, goalNote = :note, " +
            "goalTokenBudget = :tokenBudget, goalTokensUsed = :tokensUsed, " +
            "updatedAt = CASE WHEN :updatedAt > updatedAt THEN :updatedAt ELSE updatedAt END WHERE id = :id",
    )
    suspend fun updateGoal(
        id: Long,
        text: String,
        phase: String,
        startedAt: Long,
        updatedAt: Long,
        note: String,
        tokenBudget: Int,
        tokensUsed: Int,
    )

    @Query(
        "UPDATE conversations SET workPaneTab = :workPaneTab, workPaneVisible = :workPaneVisible, " +
            "terminalDockVisible = :terminalDockVisible, terminalDockTall = :terminalDockTall, " +
            "selectedFilePath = :selectedFilePath, selectedDiffPath = :selectedDiffPath, " +
            "browserUrl = :browserUrl, fileCurrentGuestPath = :fileCurrentGuestPath, " +
            "fileViewingGuestPath = :fileViewingGuestPath WHERE id = :id",
    )
    suspend fun updateWorkbenchState(
        id: Long,
        workPaneTab: String,
        workPaneVisible: Boolean,
        terminalDockVisible: Boolean,
        terminalDockTall: Boolean,
        selectedFilePath: String,
        selectedDiffPath: String,
        browserUrl: String,
        fileCurrentGuestPath: String,
        fileViewingGuestPath: String,
    )

    @Insert
    suspend fun insertMessage(m: MessageEntity): Long

    @Query("UPDATE messages SET content = :content WHERE id = :id AND conversationId = :conversation AND role = 'tool' AND toolName = 'deliver_file' AND toolError = 0")
    suspend fun publishDelivery(id: Long, conversation: Long, content: String)

    @Query("SELECT m.conversationId, m.content FROM messages m JOIN conversations c ON m.conversationId = c.id WHERE c.project = :project AND m.role = 'tool' AND m.toolName = 'deliver_file' AND m.toolError = 0 AND m.content LIKE '{%' ORDER BY m.id DESC")
    fun deliveries(project: String): Flow<List<DeliveryRow>>

    @Query("SELECT * FROM thread_spawn_edges WHERE childConversationId IN (:ids)")
    fun observeParents(ids: List<Long>): Flow<List<ThreadSpawnEdgeEntity>>

    @Query("""SELECT id,conversationId,role,
        CASE WHEN role='tool' AND length(content)>4096 AND toolName NOT IN
            ('computer','spawn_agent','multi_agent','Agent','Task','TaskOutput','TaskStop')
            THEN substr(content,1,4096) ELSE content END AS content,
        toolName,toolArgs,toolError,imageUrlsJson,feedback,createdAt,
        role='tool' AND length(content)>4096 AS `deferred`
        FROM messages WHERE conversationId=:id AND id<:before AND role IN ('user','assistant','tool','reasoning','compact')
        ORDER BY id DESC LIMIT :limit""")
    suspend fun historyPage(id: Long, before: Long, limit: Int): List<HistoryRow>

    @Query("SELECT content FROM messages WHERE id=:id AND role='tool'")
    suspend fun toolOutput(id: Long): String?

    @Query("""SELECT id,content FROM messages WHERE conversationId=:id AND id<:before
        AND role IN ('user','assistant') ORDER BY id DESC LIMIT 128""")
    suspend fun findPage(id: Long, before: Long): List<SearchDocument>

    @Query("SELECT toolArgs FROM messages WHERE conversationId=:id AND role='tool' AND toolName='update_plan' AND trim(toolArgs) != '' ORDER BY id DESC LIMIT 1")
    suspend fun latestPlan(id: Long): String?

    @Query("SELECT * FROM messages WHERE conversationId = :id ORDER BY id DESC LIMIT :limit")
    suspend fun recentMessages(id: Long, limit: Int): List<MessageEntity>

    @Query("SELECT * FROM messages WHERE conversationId = :conversationId ORDER BY id ASC")
    suspend fun messagesFor(conversationId: Long): List<MessageEntity>

    @Query("""SELECT id, role, CASE WHEN role = 'tool' THEN substr(content, 1, 600) ELSE content END AS body,
        toolName, toolError, CASE WHEN :media THEN imageUrlsJson ELSE '' END AS images,
        CASE WHEN :media THEN videosJson ELSE '' END AS videos FROM messages
        WHERE conversationId = :id AND id > :after AND (role IN ('user','assistant') OR (:tools AND role = 'tool'))
        ORDER BY id LIMIT 32""")
    suspend fun archivePage(id: Long, after: Long, tools: Boolean, media: Boolean): List<ArchiveRow>

    /** 该会话的消息数（用于空会话检测：新建时若已有空会话则不重复创建）。 */
    @Query("SELECT COUNT(*) FROM messages WHERE conversationId = :conversationId")
    suspend fun messageCount(conversationId: Long): Int

    /** Delete a message and everything after it in the same conversation (for re-edit). */
    @Query("DELETE FROM messages WHERE conversationId = :conversationId AND id >= :fromId")
    suspend fun deleteMessagesFrom(conversationId: Long, fromId: Long)

    @Query("DELETE FROM conversations WHERE id = :id")
    suspend fun deleteConversation(id: Long)

    // ── v7: Rollout / session metadata ──

    @Query(
        "UPDATE conversations SET rolloutPath = :path, sessionId = :sessionId, " +
            "sandboxPolicy = :sandboxPolicy, model = :model, " +
            "reasoningEffort = :reasoningEffort, memoryMode = :memoryMode, " +
            "firstUserMessage = :firstUserMessage WHERE id = :id",
    )
    suspend fun updateSessionMetadata(
        id: Long,
        path: String,
        sessionId: String,
        sandboxPolicy: String,
        model: String,
        reasoningEffort: String,
        memoryMode: String,
        firstUserMessage: String,
    )

    @Query("UPDATE conversations SET archived = :archived WHERE id = :id")
    suspend fun setArchived(id: Long, archived: Boolean)

    @Query("UPDATE conversations SET unreadAt = :at WHERE id = :id")
    suspend fun setUnreadAt(id: Long, at: Long?)

    @Query("UPDATE conversations SET taskStatus = :status WHERE id = :id")
    suspend fun setTaskStatus(id: Long, status: String)

    @Query("SELECT * FROM conversations WHERE archived = :archived ORDER BY updatedAt DESC")
    suspend fun conversationsByArchived(archived: Boolean): List<ConversationEntity>

    // ── v7: Thread goals ──

    @Insert
    suspend fun insertGoal(goal: ThreadGoalEntity): Long

    @Update
    suspend fun updateGoal(goal: ThreadGoalEntity)

    @Query("SELECT * FROM thread_goals WHERE conversationId = :conversationId ORDER BY createdAtMs ASC")
    suspend fun goalsFor(conversationId: Long): List<ThreadGoalEntity>

    @Query("UPDATE thread_goals SET status = :status, tokensUsed = :tokensUsed, timeUsedSeconds = :timeUsed, updatedAtMs = :updatedAtMs WHERE id = :id")
    suspend fun updateGoalProgress(id: Long, status: String, tokensUsed: Int, timeUsed: Int, updatedAtMs: Long)

    @Query("DELETE FROM thread_goals WHERE id = :id")
    suspend fun deleteGoal(id: Long)

    // ── v7: Thread spawn edges ──

    @Insert
    suspend fun insertSpawnEdge(edge: ThreadSpawnEdgeEntity): Long

    @Query("SELECT * FROM thread_spawn_edges WHERE parentConversationId = :parentId ORDER BY createdAtMs ASC")
    suspend fun childEdges(parentId: Long): List<ThreadSpawnEdgeEntity>

    @Query("UPDATE thread_spawn_edges SET status = :status WHERE id = :id")
    suspend fun updateSpawnEdgeStatus(id: Long, status: String)

    // ── v7: Logs ──

    @Insert
    suspend fun insertLog(log: LogEntity): Long

    @Query("SELECT * FROM logs WHERE conversationId = :conversationId ORDER BY ts DESC, tsNanos DESC, id DESC LIMIT :limit")
    suspend fun logsFor(conversationId: Long, limit: Int = 200): List<LogEntity>

    @Query(
        "SELECT * FROM logs WHERE conversationId = :conversationId AND content LIKE '%' || :q || '%' " +
            "ORDER BY ts DESC, tsNanos DESC, id DESC LIMIT 100",
    )
    suspend fun searchLogs(conversationId: Long, q: String): List<LogEntity>

    @Query("DELETE FROM logs WHERE conversationId = :conversationId")
    suspend fun deleteLogs(conversationId: Long)

    // ── v8: Providers ──

    @Query("SELECT * FROM providers ORDER BY isPrimary DESC, name ASC")
    fun observeProviders(): Flow<List<ProviderEntity>>

    @Query("SELECT * FROM providers WHERE isPrimary = 1 LIMIT 1")
    fun observePrimaryProvider(): Flow<ProviderEntity?>

    @Query("SELECT * FROM providers WHERE id = :id")
    suspend fun getProvider(id: String): ProviderEntity?

    @Query("SELECT * FROM providers")
    suspend fun allProviders(): List<ProviderEntity>

    @Insert(onConflict = androidx.room.OnConflictStrategy.REPLACE)
    suspend fun upsertProvider(p: ProviderEntity)

    @Query("DELETE FROM providers WHERE id = :id")
    suspend fun deleteProvider(id: String)

    @Query("UPDATE providers SET isPrimary = 0")
    suspend fun clearPrimary()

    @Query("UPDATE providers SET isPrimary = 1 WHERE id = :id")
    suspend fun setPrimary(id: String)

    // ── Task groups（自定义分组）──

    @Query("SELECT * FROM task_groups ORDER BY sortOrder ASC, createdAt ASC")
    fun observeTaskGroups(): Flow<List<TaskGroupEntity>>

    @Query("SELECT * FROM task_groups ORDER BY sortOrder ASC, createdAt ASC")
    suspend fun allTaskGroups(): List<TaskGroupEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertTaskGroup(group: TaskGroupEntity)

    @Query("DELETE FROM task_groups WHERE id = :id")
    suspend fun deleteTaskGroup(id: String)

    @Query("UPDATE conversations SET groupId = :groupId WHERE id = :conversationId")
    suspend fun setConversationGroup(conversationId: Long, groupId: String)

    @Query("UPDATE conversations SET pendingQueueJson = :json WHERE id = :conversationId")
    suspend fun setPendingQueue(conversationId: Long, json: String)

    @Query("UPDATE conversations SET permissionGrantsJson = :json WHERE id = :conversationId")
    suspend fun setPermissionGrants(conversationId: Long, json: String)

    // ── v14: Cron automations ──

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAutomation(a: CronAutomationEntity)

    @Query("SELECT * FROM cron_automations ORDER BY nextRunAt ASC")
    suspend fun allAutomations(): List<CronAutomationEntity>

    @Query("SELECT * FROM cron_automations WHERE id = :id")
    suspend fun automation(id: String): CronAutomationEntity?

    @Query("SELECT * FROM cron_automations WHERE enabled = 1 AND lifecycleStatus = 'active' AND nextRunAt <= :now ORDER BY nextRunAt ASC")
    suspend fun dueAutomations(now: Long): List<CronAutomationEntity>

    @Query("DELETE FROM cron_automations WHERE id = :id")
    suspend fun deleteAutomation(id: String): Int

    // ── dwf 工作流───────────

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertWorkflowDefinition(d: WorkflowDefinitionEntity)

    @Query("SELECT * FROM workflow_definitions ORDER BY title ASC")
    suspend fun allWorkflowDefinitions(): List<WorkflowDefinitionEntity>

    @Query("SELECT * FROM workflow_definitions WHERE id = :id")
    suspend fun workflowDefinition(id: String): WorkflowDefinitionEntity?

    @Query("DELETE FROM workflow_definitions WHERE id = :id")
    suspend fun deleteWorkflowDefinition(id: String): Int

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertWorkflowRun(r: WorkflowRunEntity)

    @Query("SELECT * FROM workflow_runs WHERE runId = :runId")
    suspend fun workflowRun(runId: String): WorkflowRunEntity?

    @Query("SELECT * FROM workflow_runs ORDER BY updatedAtMs DESC LIMIT :limit")
    suspend fun workflowRuns(limit: Int = 50): List<WorkflowRunEntity>

    @Query("SELECT * FROM workflow_runs WHERE status IN (:statuses) ORDER BY updatedAtMs DESC")
    suspend fun workflowRunsByStatus(statuses: List<String>): List<WorkflowRunEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertWorkflowEvent(e: WorkflowEventEntity)

    @Query("SELECT COALESCE(MAX(seq), 0) FROM workflow_events WHERE runId = :runId")
    suspend fun workflowEventMaxSeq(runId: String): Long

    @Query("SELECT * FROM workflow_events WHERE runId = :runId ORDER BY seq ASC")
    suspend fun workflowEvents(runId: String): List<WorkflowEventEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertWorkflowJournal(journal: WorkflowJournalEntity)

    @Query("SELECT * FROM workflow_journals WHERE runId = :runId")
    suspend fun workflowJournal(runId: String): WorkflowJournalEntity?

    @Query("DELETE FROM workflow_journals WHERE runId = :runId")
    suspend fun deleteWorkflowJournal(runId: String): Int

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertWorkflowActorMessages(messages: WorkflowActorMessageEntity)

    @Query("SELECT * FROM workflow_actor_messages WHERE sessionId = :sessionId")
    suspend fun workflowActorMessages(sessionId: String): WorkflowActorMessageEntity?

    @Query("DELETE FROM workflow_actor_messages WHERE runId = :runId")
    suspend fun deleteWorkflowActorMessages(runId: String): Int

    // ── per-conversation file changes ─────────────────────────

    @Query("SELECT * FROM workspace_changes WHERE conversationId = :conversationId ORDER BY id")
    suspend fun workspaceChanges(conversationId: Long): List<WorkspaceChangeEntity>

    @Insert
    suspend fun stageChanges(changes: List<WorkspaceChangeEntity>): List<Long>

    @Query("UPDATE workspace_changes SET pending = 0 WHERE conversationId = :id AND pending = 1")
    suspend fun acknowledgeChanges(id: Long)

    @Query("UPDATE workspace_changes SET pending = 0 WHERE id IN (:ids)")
    suspend fun confirmChanges(ids: List<Long>)

    @Query("DELETE FROM workspace_changes WHERE id IN (:ids)")
    suspend fun discardChanges(ids: List<Long>)

    @Query("SELECT id FROM messages WHERE conversationId = :id AND role = 'user' ORDER BY id DESC LIMIT 1")
    suspend fun lastPromptId(id: Long): Long?

    @Query("SELECT id FROM messages WHERE conversationId = :id AND role = 'user' ORDER BY id")
    suspend fun promptIds(id: Long): List<Long>

    @Insert
    suspend fun insertRun(run: AutomationRunEntity)

    @Query("SELECT * FROM automation_runs WHERE id = :id")
    suspend fun runById(id: String): AutomationRunEntity?

    @Query("UPDATE automation_runs SET state = :state, finishedAt = :finished WHERE id = :id AND state IN ('claimed', 'running')")
    suspend fun changeRun(id: String, state: String, finished: Long? = null): Int

    @Query("UPDATE cron_automations SET lifecycleStatus = 'running' WHERE id = :id AND enabled = 1 AND lifecycleStatus = 'active' AND nextRunAt = :due AND NOT EXISTS (SELECT 1 FROM automation_runs WHERE conversationId = cron_automations.conversationId AND state IN ('claimed','running'))")
    suspend fun claimAutomation(id: String, due: Long): Int

    @Query("UPDATE cron_automations SET nextRunAt = :next WHERE id = :id AND lifecycleStatus = 'active' AND nextRunAt = :due")
    suspend fun deferAutomation(id: String, due: Long, next: Long)

    @Query("DELETE FROM automation_runs WHERE automationId = :id")
    suspend fun deleteRuns(id: String)

    // ── v23: ToolSearch discovered tools ──────────────────────

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertDiscoveredTool(tool: DiscoveredToolEntity)

    @Query("SELECT * FROM discovered_tools WHERE conversationId = :conversationId ORDER BY discoveredAt ASC")
    suspend fun discoveredTools(conversationId: Long): List<DiscoveredToolEntity>

    @Query("DELETE FROM discovered_tools WHERE conversationId = :conversationId")
    suspend fun deleteDiscoveredTools(conversationId: Long)

    @Query("DELETE FROM discovered_tools WHERE conversationId = :conversationId AND toolName = :toolName")
    suspend fun deleteDiscoveredTool(conversationId: Long, toolName: String)

    // ── v23: Background task metadata ─────────────────────────

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertBackgroundTask(task: BackgroundTaskEntity)

    @Query("SELECT * FROM background_tasks WHERE conversationId = :conversationId ORDER BY startedAt DESC")
    suspend fun backgroundTasksFor(conversationId: Long): List<BackgroundTaskEntity>

    @Query("SELECT * FROM background_tasks WHERE status = :status ORDER BY startedAt DESC")
    suspend fun backgroundTasksByStatus(status: String): List<BackgroundTaskEntity>

    @Query("DELETE FROM background_tasks WHERE id = :id")
    suspend fun deleteBackgroundTask(id: String)
}
