package com.andmx.ui2.chat

import android.content.Context
import com.andmx.agent.AgentEngine
import com.andmx.agent.ConversationGoal
import com.andmx.agent.GoalPhase
import com.andmx.agent.GoalStatus
import com.andmx.agent.UpdatePlanTool
import com.andmx.agent.attempt
import com.andmx.data.ConversationRepository
import com.andmx.data.rollout.RolloutWriter
import com.andmx.data.rollout.SessionResumer
import com.andmx.exec.files.GuestFs
import com.andmx.llm.ApiMessage
import com.andmx.llm.TokenUsageTracker
import com.andmx.llm.provider.ProviderDefinition
import com.andmx.settings.ProviderSettings
import com.andmx.ui2.settings.tr
import com.andmx.workspace.ProjectManager
import com.andmx.workspace.WorkspaceAccess
import java.io.File
import kotlinx.serialization.json.JsonObject

internal class ConversationPersistence(
    private val context: Context,
    private val sessionControl: SessionControl,
    private val repo: ConversationRepository,
    private val projectManager: ProjectManager,
    private val access: WorkspaceAccess,
    private val guestFs: GuestFs,
    private val refreshTokenUsage: (Long) -> Unit,
) {
    private val rolloutWriters get() = sessionControl.rolloutWriters
    private val tokenTrackers get() = sessionControl.tokenTrackers
    val sessionEventStore = com.andmx.data.session.SessionEventStore(
        java.io.File(context.filesDir, "session-events"),
    )
    val sessionTraces get() = sessionControl.sessionTraces
    suspend fun loadHistoryForEngine(conversationId: Long, beforePrompt: Long): List<ApiMessage> {
        val projected = sessionEventStore.replayMessages(conversationId)
        if (projected.isNotEmpty()) return ChatControllerLogic.repairToolHistory(projected)
        val legacy = loadLegacyHistory(conversationId, beforePrompt)
        if (legacy.isNotEmpty()) {
            val trace = sessionTraces.computeIfAbsent(conversationId) {
                java.util.UUID.randomUUID().toString()
            }
            sessionEventStore.importMessages(conversationId, trace, legacy)
        }
        return legacy
    }

    private suspend fun loadLegacyHistory(conversationId: Long, beforePrompt: Long): List<ApiMessage> {
        val conv = repo.conversation(conversationId)
        val path = conv?.rolloutPath.orEmpty()
        if (path.isNotBlank()) {
            val file = File(path)
            if (file.exists() && file.length() > 0L) {
                val resumed = attempt { SessionResumer().resume(file) }.getOrNull()
                if (resumed != null) {
                    if (resumed.totalTokens > 0) {
                        trackerFor(conversationId).restore(
                            input = resumed.totalInputTokens.toInt(),
                            output = resumed.totalOutputTokens.toInt(),
                            cached = resumed.totalCachedTokens.toInt(),
                            written = resumed.totalCacheWrites.toInt(),
                            total = resumed.totalTokens.toInt(),
                        )
                        refreshTokenUsage(conversationId)
                    }
                    if (resumed.wasTruncated) {
                        sessionControl.emitLiveEvent(
                            conversationId,
                            ChatEvent.AssistantComplete(tr("_(已从 rollout 恢复：截断了未完成的最后一轮)_")),
                        )
                    }
                    val msgs = resumed.messages.filter { it.role != "system" }
                    if (msgs.isNotEmpty()) return msgs
                }
            }
        }
        return ChatControllerLogic.rebuildHistory(repo.messages(conversationId).takeWhile { it.id < beforePrompt })
    }

    suspend fun rebuildHistory(conversationId: Long): List<ApiMessage> =
        ChatControllerLogic.rebuildHistory(repo.messages(conversationId))

    fun writerFor(conversationId: Long): RolloutWriter =
        rolloutWriters.getOrPut(conversationId) { RolloutWriter(context) }

    fun trackerFor(conversationId: Long): TokenUsageTracker =
        tokenTrackers.getOrPut(conversationId) { TokenUsageTracker() }

    suspend fun ensureRolloutSession(
        conversationId: Long,
        provider: ProviderDefinition,
        settings: ProviderSettings,
    ) {
        val conv = repo.conversation(conversationId) ?: return
        val writer = writerFor(conversationId)
        val existingPath = conv.rolloutPath
        val currentPath = writer.currentFilePath().orEmpty()
        if (existingPath.isNotBlank() &&
            currentPath == existingPath &&
            writer.currentSessionId().isNotBlank()
        ) {
            return
        }
        if (existingPath.isNotBlank() && File(existingPath).exists()) {
            val sid = conv.sessionId.ifBlank { File(existingPath).nameWithoutExtension }
            val attached = attempt {
                writer.attachExisting(File(existingPath), sid)
            }.isSuccess
            if (attached) return
        }
        val sid = writer.startSession(
            cwd = access.displayCwd(),
            modelProvider = provider.id,
            baseInstructions = listOf(
                settings.customInstructions.trim(),
                attempt { guestFs.readUserInstructions() }
                    .getOrNull().orEmpty().trim(),
            ).filter { it.isNotEmpty() }.joinToString("\n\n"),
            cliVersion = "andmx-ui2",
        )
        persistRolloutMeta(conversationId, writer, sid, settings, conv.memoryMode, conv.firstUserMessage)
    }

    private suspend fun persistRolloutMeta(
        conversationId: Long,
        writer: RolloutWriter,
        sid: String,
        settings: ProviderSettings,
        memoryMode: String,
        firstUserMessage: String,
    ) {
        attempt {
            val dao = com.andmx.data.AndmxDatabase.get(context).dao()
            dao.updateSessionMetadata(
                id = conversationId,
                path = writer.currentFilePath().orEmpty(),
                sessionId = sid,
                sandboxPolicy = if (projectManager.isRemote) "remote-ssh" else "workspace-write",
                model = settings.model,
                reasoningEffort = settings.reasoningEffort,
                memoryMode = memoryMode.ifBlank { "enabled" },
                firstUserMessage = firstUserMessage,
            )
        }
    }

    suspend fun restoreGoalFromDb(conversationId: Long): ConversationGoal {
        val entity = repo.conversation(conversationId) ?: return ConversationGoal()
        val text = entity.goalText.trim()
        if (text.isBlank()) return ConversationGoal()
        val rawPhase = attempt { GoalPhase.valueOf(entity.goalPhase) }.getOrDefault(GoalPhase.READY)
        val phase = when (rawPhase) {
            GoalPhase.RUNNING, GoalPhase.WAITING_APPROVAL -> GoalPhase.PAUSED
            else -> rawPhase
        }
        val status = when (phase) {
            GoalPhase.RUNNING -> GoalStatus.ACTIVE
            GoalPhase.PAUSED -> GoalStatus.PAUSED
            GoalPhase.FAILED -> GoalStatus.BLOCKED
            GoalPhase.READY -> GoalStatus.COMPLETE
            GoalPhase.NEEDS_SETUP -> GoalStatus.BLOCKED
            GoalPhase.WAITING_APPROVAL -> GoalStatus.ACTIVE
            GoalPhase.EMPTY -> GoalStatus.EMPTY
        }
        val now = System.currentTimeMillis()
        return ConversationGoal(
            text = text,
            status = status,
            phase = phase,
            tokenBudget = entity.goalTokenBudget,
            tokensUsed = entity.goalTokensUsed,
            startedAt = entity.goalStartedAt.takeIf { it > 0L } ?: now,
            updatedAt = entity.goalUpdatedAt.takeIf { it > 0L } ?: now,
            note = entity.goalNote,
        )
    }

    suspend fun persistGoal(conversationId: Long, goal: ConversationGoal) {
        if (conversationId <= 0L) return
        attempt {
            repo.updateGoal(
                conversationId = conversationId,
                text = goal.text,
                phase = goal.phase.name,
                startedAt = goal.startedAt,
                updatedAt = goal.updatedAt,
                note = goal.note,
                tokenBudget = goal.tokenBudget,
                tokensUsed = goal.tokensUsed,
            )
        }
    }

    suspend fun restorePlanFromHistory(conversationId: Long, planTool: UpdatePlanTool) {
        val args = repo.latestPlan(conversationId) ?: return
        attempt {
            val el = kotlinx.serialization.json.Json.parseToJsonElement(args)
            val obj = el as? JsonObject ?: return
            planTool.execute(obj)
        }
    }

    suspend fun writePlanFile(conversationId: Long, plan: String) {
        if (plan.isBlank()) return
        attempt {
            access.writeText(com.andmx.agent.PlanFiles.planRelativePath(conversationId), plan)
        }
    }

    suspend fun planFileReminderBody(conversationId: Long): String? {
        val rel = com.andmx.agent.PlanFiles.planRelativePath(conversationId)
        val content = attempt {
            access.readText(rel, com.andmx.agent.PlanFiles.MAX_PLAN_CHARS * 4)
        }.getOrNull()?.takeIf { it.isNotBlank() } ?: return null
        return com.andmx.agent.PlanFiles.formatPlanFileReference(content, rel)
    }

    suspend fun injectPlanFileReminderIfPresent(conversationId: Long, engine: AgentEngine) {
        planFileReminderBody(conversationId)?.let {
            engine.injectSystemReminder(com.andmx.agent.SystemReminder.Source.PLAN_FILE_REFERENCE, it)
        }
    }
}
