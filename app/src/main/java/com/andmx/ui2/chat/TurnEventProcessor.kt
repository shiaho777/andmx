package com.andmx.ui2.chat

import android.content.Context
import com.andmx.agent.AgentEvent
import com.andmx.agent.ConversationGoal
import com.andmx.agent.UpdatePlanTool
import com.andmx.agent.attempt
import com.andmx.agent.memory.MemorySystem
import com.andmx.data.ConversationRepository
import com.andmx.data.rollout.EventMsg
import com.andmx.data.rollout.RolloutWriter
import com.andmx.llm.LlmClient
import com.andmx.llm.TokenUsage
import com.andmx.settings.ProviderStore
import com.andmx.settings.SettingsStore
import com.andmx.ui2.settings.tr
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.launch

internal class TurnEventProcessor(
    private val context: Context,
    private val controllerScope: CoroutineScope,
    private val settingsStore: SettingsStore,
    private val providerStore: ProviderStore,
    private val repo: ConversationRepository,
    private val notifyIfBackground: suspend (Long, String, String) -> Unit,
    private val persistence: ConversationPersistence,
    private val memorySystem: MemorySystem,
    private val memoryAgent: com.andmx.agent.memory.MemoryAgentRunner,
    private val focusedConversationId: () -> Long,
    private val _planSteps: MutableStateFlow<List<UpdatePlanTool.PlanStep>>,
    private val _goal: MutableStateFlow<ConversationGoal>,
    private val refreshTokenUsage: (Long) -> Unit,
) {
    companion object {
        private const val TOOL_OUTPUT_DB_LIMIT = 12_000
        private const val TOOL_OUTPUT_MEMORY_LIMIT = 4_000
    }

    suspend fun handleAgentEvent(
        emit: suspend (ChatEvent) -> Unit,
        conversationId: Long,
        session: Session,
        writer: RolloutWriter,
        turnId: String,
        usageStart: TokenUsage,
        deliveries: MutableMap<Long, String>,
        toolArgsById: MutableMap<String, AgentEvent.ToolStarted>,
        event: AgentEvent,
        userTextForTitle: String? = null,
    ) {
        when (event) {
            is AgentEvent.AssistantDelta -> emit(ChatEvent.AssistantChunk(event.text))
            is AgentEvent.StepStarted -> emit(ChatEvent.StepStarted(event.turn, event.step, event.startedAtMs))
            is AgentEvent.FirstToken -> emit(ChatEvent.FirstToken(event.turn, event.step, event.atMs))
            is AgentEvent.ReasoningDelta -> emit(ChatEvent.ReasoningChunk(event.text))
            is AgentEvent.ReasoningDone -> emit(ChatEvent.ReasoningDone)
            is AgentEvent.ToolCallArgsDelta -> emit(ChatEvent.ToolCallArgsDelta(event.index, event.id, event.name, event.argumentsSoFar))
            is AgentEvent.Assistant -> {
                emit(ChatEvent.AssistantComplete(event.text))
                if (event.text.isNotBlank()) {
                    session.lastAssistantText = event.text
                    session.lastAssistantTurnId = turnId
                    repo.addMessage(conversationId, "assistant", event.text)
                }
            }
            is AgentEvent.ToolStarted -> {
                toolArgsById[event.id] = event
                repo.setPendingTools(conversationId, toolArgsById.values.joinToString(", ") { it.name }.take(300))
                emit(ChatEvent.ToolCallStarted(event.id, event.name, event.arguments))
            }
            is AgentEvent.ToolFinished -> {
                val args = toolArgsById.remove(event.id)?.arguments.orEmpty()
                val out = event.output
                val outDb = out.take(TOOL_OUTPUT_DB_LIMIT)
                val outMem = out.take(TOOL_OUTPUT_MEMORY_LIMIT)
                session.turnToolOutputs += event.name to outMem
                if (session.turnToolOutputs.size > 24) {
                    session.turnToolOutputs.subList(0, session.turnToolOutputs.size - 24).clear()
                }
                emit(ChatEvent.ToolCallFinished(event.id, outDb, event.isError, event.imageUrls, event.durationMs))
                val delivery = if (event.name == "deliver_file" && !event.isError)
                    Delivery.decode(out)?.copy(source = event.id, turn = turnId) else null
                val remaining = toolArgsById.values.joinToString(", ") { it.name }.take(300)
                val messageId = repo.completeTool(conversationId, remaining) {
                    repo.addMessage(
                        conversationId,
                        "tool",
                        delivery?.let { "登记文件 · ${it.path}" } ?: outDb,
                        toolName = event.name,
                        toolArgs = args,
                        toolError = event.isError,
                        imageUrls = event.imageUrls.orEmpty(),
                        videos = event.videos,
                    )
                }
                if (delivery != null) deliveries[messageId] = delivery.encode()
                if (event.name == "update_plan") {
                    if (focusedConversationId() == conversationId) _planSteps.value = session.planTool.state.value
                    emit(
                        ChatEvent.PlanUpdated(
                            session.planTool.state.value.map {
                                PlanStepUi(it.content, it.status.name.lowercase())
                            },
                        ),
                    )
                }
                if (userTextForTitle != null) {
                    maybeAutoTitle(conversationId, event.name, userTextForTitle)
                }
            }
            is AgentEvent.GoalVerifying -> {
                emit(ChatEvent.GoalVerifying(event.iteration))
            }
            is AgentEvent.GoalVerified -> {
                emit(
                    ChatEvent.GoalVerified(
                        iteration = event.iteration,
                        passed = event.passed,
                        reason = event.reason,
                        nextAction = event.nextAction,
                    ),
                )
                attempt {
                    writer.writeEventMsg(
                        EventMsg(
                            type = "goal_verification",
                            turnId = turnId,
                            errorMessage = if (event.passed) null else event.reason,
                        ),
                    )
                }
            }
            is AgentEvent.Retrying -> {
                emit(ChatEvent.Retrying(event.attempt, event.maxAttempts, event.delayMs))
            }
            is AgentEvent.Failed -> {
                deliveries.clear()
                attempt {
                    writer.writeEventMsg(
                        EventMsg(type = "task_failed", turnId = turnId, errorMessage = event.message),
                    )
                }
                notifyIfBackground(conversationId, tr("任务失败"), com.andmx.data.DiagnosticText.clean(event.message))
                if (focusedConversationId() != conversationId) {
                    attempt { repo.setUnreadAt(conversationId, System.currentTimeMillis()) }
                }
                emit(ChatEvent.Error(event.message))
            }
            is AgentEvent.Done -> {
                // 上游 turn_complete 兜底：整回合无 Assistant 事件但 history 末尾已有
                // 权威回答（流中断/通知驱动路径）时补写一条，按内容防双写。
                if (session.lastAssistantTurnId != turnId) {
                    val fallback = session.engine.snapshotHistory()
                        .lastOrNull { it.role == "assistant" }?.content?.trim().orEmpty()
                    if (fallback.isNotBlank() && fallback != session.lastAssistantText.trim()) {
                        session.lastAssistantText = fallback
                        session.lastAssistantTurnId = turnId
                        repo.addMessage(conversationId, "assistant", fallback)
                        emit(ChatEvent.AssistantComplete(fallback))
                    }
                }
                if (deliveries.isNotEmpty()) repo.publishDeliveries(conversationId, deliveries)
                extractMemory(session, conversationId)
                val usage = persistence.trackerFor(conversationId).sessionUsage.value.deltaFrom(usageStart)
                attempt {
                    if (usage.inputTokens > 0 || usage.outputTokens > 0 || usage.totalTokens > 0) {
                        writer.writeEventMsg(
                            EventMsg(
                                type = "token_usage",
                                eventId = turnId,
                                usageScope = "delta",
                                cacheWriteTokens = usage.cacheWriteTokens,
                                turnId = turnId,
                                inputTokens = usage.inputTokens,
                                cachedInputTokens = usage.cachedInputTokens,
                                outputTokens = usage.outputTokens,
                                reasoningOutputTokens = usage.reasoningOutputTokens,
                                totalTokens = usage.totalTokens.takeIf { it > 0 }
                                    ?: (usage.inputTokens + usage.outputTokens),
                            ),
                        )
                    }
                    writer.writeEventMsg(EventMsg(type = "task_completed", turnId = turnId))
                }
                applyGoalTokenUsage(session, usage)
                refreshTokenUsage(conversationId)
                notifyIfBackground(
                    conversationId, tr("任务完成"),
                    session.lastAssistantText.trim().ifBlank { tr("回合已结束") },
                )
                if (focusedConversationId() != conversationId) {
                    attempt { repo.setUnreadAt(conversationId, System.currentTimeMillis()) }
                }
                if (focusedConversationId() == conversationId) _goal.value = session.goalState.goal
                persistence.persistGoal(conversationId, session.goalState.goal)
                attempt { writer.flush() }
                emit(ChatEvent.Done)
            }
        }
    }

    private fun extractMemory(session: Session, conversationId: Long) {
        val tools = session.turnToolOutputs.toList()
        if (tools.isEmpty()) return
        val user = session.lastUserText
        val assistant = session.lastAssistantText
        if (user.isBlank() || assistant.isBlank()) return
        controllerScope.launch(com.andmx.workspace.LocalWorktree.inherit()) {
            val enabled = attempt { settingsStore.settings.firstOrNull()?.memoryEnabled ?: true }.getOrDefault(true)
            if (!enabled) return@launch
            attempt {
                memorySystem.extractFromTurn(
                    userMessage = user,
                    assistantMessage = assistant,
                    toolOutputs = tools,
                    sessionId = conversationId.toString(),
                )
            }
            if (com.andmx.agent.memory.MemoryAgentRunner.shouldSkip(
                    user, tools, MemorySystem.MEMORY_DIR,
                )
            ) {
                return@launch
            }
            val settings = settingsStore.settings.firstOrNull() ?: return@launch
            val provider = providerStore.providers.firstOrNull().orEmpty()
                .firstOrNull { it.id == settings.activeProviderId && it.enabled }
                ?: providerStore.primary.firstOrNull()
                ?: return@launch
            val model = settings.model.ifBlank {
                provider.models.keys.firstOrNull().orEmpty()
            }
            val transcript = buildList {
                add("[user] ${user.take(2_000)}")
                tools.forEach { (n, o) -> add("[tool:$n] ${o.take(600)}") }
                add("[assistant] ${assistant.take(3_000)}")
            }
            attempt {
                memoryAgent.extract(
                    client = LlmClient(provider, persistence.trackerFor(conversationId)),
                    provider = provider,
                    model = model,
                    settings = settings,
                    transcript = transcript,
                )
            }
        }
    }

    private fun applyGoalTokenUsage(session: Session, usage: TokenUsage) {
        if (session.engine.managesGoalTokens) return
        val add = usage.totalTokens.takeIf { it > 0 } ?: (usage.inputTokens + usage.outputTokens)
        if (add <= 0) return
        val g = session.goalState.goal
        if (!g.hasGoal) return
        val next = g.copy(tokensUsed = g.tokensUsed + add, updatedAt = System.currentTimeMillis())
        session.goalState.setGoal(next)
        controllerScope.launch { persistence.persistGoal(session.conversationId, next) }
    }

    private suspend fun maybeAutoTitle(conversationId: Long, toolName: String, userText: String) {
        if (toolName !in setOf(
                "write_file", "Write", "edit_file", "Edit", "apply_patch",
                "run_shell", "Bash", "grep", "glob",
            )
        ) return
        val conv = repo.conversation(conversationId) ?: return
        if (conv.title != "新任务" && conv.title.isNotBlank()) return
        val title = userText.lineSequence().firstOrNull { it.isNotBlank() }?.take(32) ?: return
        repo.rename(conversationId, title)
    }
}
