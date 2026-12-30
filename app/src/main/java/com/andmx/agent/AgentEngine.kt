package com.andmx.agent

import com.andmx.agent.runtime.AgentPrompts
import com.andmx.llm.ApiMessage
import com.andmx.llm.ApiToolCall
import com.andmx.llm.ChatRequest
import com.andmx.llm.LlmApi
import com.andmx.llm.LlmStreamEvent
import com.andmx.llm.provider.ModelDefinition
import com.andmx.llm.provider.ProviderDefinition
import com.andmx.llm.provider.ProviderKind
import com.andmx.settings.ProviderSettings
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.flow
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import com.andmx.i18n.tr

/** Events streamed out of an agent turn for the UI to render. */
sealed interface AgentEvent {
    /** Incremental assistant text chunk (streaming). */
    data class AssistantDelta(val text: String) : AgentEvent
    /**
     * 本 step 请求发出（TTFT 起点）。turn 由引擎递增计数。
     */
    data class StepStarted(val turn: Int, val step: Int, val startedAtMs: Long) : AgentEvent
    /** 本 step 首个可见内容到达（TTFT 终点 / 解码起点）。 */
    data class FirstToken(val turn: Int, val step: Int, val atMs: Long) : AgentEvent
    /** Incremental model thinking / reasoning chunk. */
    data class ReasoningDelta(val text: String) : AgentEvent
    /** Thinking block finished for the current model step. */
    data object ReasoningDone : AgentEvent
    /** A fully-committed assistant message (final answer for a turn). */
    data class Assistant(val text: String) : AgentEvent
    data class ToolCallArgsDelta(
        val index: Int,
        val id: String?,
        val name: String?,
        val argumentsSoFar: String,
    ) : AgentEvent
    data class ToolStarted(val id: String, val name: String, val arguments: String) : AgentEvent
    data class ToolFinished(
        val id: String, val name: String, val output: String, val isError: Boolean,
        /** Image data-urls produced by the tool (e.g. computer-use screenshots). */
        val imageUrls: List<String>? = null,
        /** 工具执行耗时（上游 CommandExecutionTelemetry.runMs 对齐）。 */
        val durationMs: Long = 0,
        val videos: List<com.andmx.llm.VideoAttachment> = emptyList(),
    ) : AgentEvent
    data class Failed(
        val message: String,
        val errorType: String = "error_during_execution",
        val recoverable: Boolean = false,
        val resultType: String = "error_during_execution",
    ) : AgentEvent
    /** 模型请求即将重试（上游 network-events attempt 显示对齐）。 */
    data class Retrying(val attempt: Int, val maxAttempts: Int, val delayMs: Long) : AgentEvent
    /** 目标完成度验证开始。 */
    data class GoalVerifying(val iteration: Int) : AgentEvent
    /** 目标完成度验证结果：passed=false 时引擎会注入 continuation 续跑。 */
    data class GoalVerified(
        val iteration: Int,
        val passed: Boolean,
        val reason: String,
        val nextAction: String,
    ) : AgentEvent
    data object Done : AgentEvent
}

/**
 * What the agent needs to know about the active backend for a turn: the bound
 * [provider] (for capabilities/retry already baked into the client) and the
 * model id the user selected, plus that model's metadata (if known) so the
 * loop can decide reasoning effort and compaction thresholds.
 */
data class TurnContext(
    val provider: ProviderDefinition,
    val model: String,
    /** Sub-agent `$level` override from the spawn model spec; wins over settings.reasoningEffort. */
    val reasoningOverride: String? = null,
    /** Rollout/transcript file path; surfaced in the compact summary so the model can re-read pre-compaction detail. */
    val transcriptPath: String? = null,
    val summaryModel: String? = null,
) {
    val modelMeta: ModelDefinition? get() = provider.models[model]
}

/**
 * Provider-agnostic agent loop: ask the model, run any tool calls inside the
 * sandbox, feed results back, repeat until the model answers in plain text.
 */
class AgentEngine(
    tools: List<Tool>,
    private val client: LlmApi,
    private val compactor: ContextCompactor = ContextCompactor(
        client = TracedLlm(client, ModelCallTrace.Source.COMPACT),
    ),
    private val json: Json = Json { ignoreUnknownKeys = true },
    private val systemPrompt: String = DEFAULT_SYSTEM_PROMPT,
    /**
     * split system prompt: [cliPrefix, stable, dynamic] blocks kept
     * as separate leading system messages so provider-side prompt caches keyed
     * on the stable prefix survive dynamic-section churn. Empty = legacy
     * single-block [systemPrompt].
     */
    private var systemPromptBlocks: List<String> = emptyList(),
    private val historyToolOutputLimit: Int = 8_000,
    /** Optional hook system; PRE/POST_TOOL_USE hooks run around each tool call. */
    private val hooks: com.andmx.agent.hooks.HookSystem? = null,
    /** Gate consulted before running each tool. Only [ApprovalOutcome.AllowedOnce] runs it. */
    private val approve: ApprovalGate = { _, _ -> ApprovalOutcome.AllowedOnce },
    /** Advisory guard against a model re-issuing one identical call forever. */
    private val repeatGuard: RepeatCallGuard = RepeatCallGuard(),
    /** ReadFileStateMap：会话内已读文件状态，seed 时重建、压缩后回放。 */
    private val readFileState: ReadFileState? = null,
    /** 上游 shell_environment_change 对齐：提供当前 shell 工作目录，跨回合变化时提示。 */
    private val shellEnvProvider: (() -> String)? = null,
    /** 上游 plan-file-continuity：压缩后返回已批准 plan 的引用提示体（无 plan 返回 null）。 */
    private val planFileReminderProvider: (suspend () -> String?)? = null,
    /**
     * When set, an ACTIVE goal turns the engine into autonomous
     * delivery loop: each final answer triggers a goal-completion verifier
     * call; a failing verdict injects a continuation message and the loop
     * keeps working until the verifier passes, the token budget runs out, or
     * [maxGoalIterations] is hit. The engine also owns goal token accounting
     * in that mode ([managesGoalTokens]).
     */
    private val goalState: GoalToolState? = null,
    /** Safety cap on verifier-driven continuations for a single runTurn call. */
    private val maxGoalIterations: Int = 20,
    /** Hard cap on model steps in one runTurn (subagent profile maxTurns). */
    private val maxSteps: Int? = null,
    /** Local date source for the date_change reminder edge (test hook). */
    private val dateProvider: () -> String = { java.time.LocalDate.now().toString() },
    private val hiddenTools: () -> Set<String> = { emptySet() },
    private val sessionEvents: ((type: String, payload: kotlinx.serialization.json.JsonObject) -> Unit)? = null,
    /**
     * ToolSearch/DeferredToolCall 的运行时目录。null = 保持旧行为：
     * 所有工具定义一次性注入。非 null 时 `shouldDefer` 的工具改为按需加载。
     */
    private val toolSearch: ToolSearchRegistry? = null,
    private val runtimeTools: () -> List<Tool> = { emptyList() },
) {
    internal var networkReady: (suspend () -> Boolean)? = null
    internal var replayGuard: ReplayGuard? = null
    private var offlineGuard: ReplayGuard? = null
    @Volatile internal var reviewOnly = false
    private fun reviewTool(tool: Tool) = tool is ReadFileTool || tool is GlobTool || tool is GrepTool
    @Volatile internal var taskNotes = ""
    internal var inheritedNotes: () -> String = { "" }

    internal fun notesForTurn(): String = taskNotes.ifEmpty { inheritedNotes() }

    private var prepared: PreparedSummary? = null

    private fun discardSummary() {
        prepared?.cancel()
        prepared = null
    }

    private var catalog: DeferredCatalog? = null
    private val history = mutableListOf<ApiMessage>().also { h ->
        baseSystemBlocks().forEach { h += ApiMessage(role = "system", content = it) }
    }
    private val registry = ToolRegistry(tools, runtimeTools)
    private val allTools get() = registry.snapshot().tools
    private val toolsByName get() = registry.snapshot().byName
    private var systemSuffix: String = ""
    private var persona: String = ""
    /** Meta-user context (agentsMd/skills/date); injected into the FIRST user message of a session. */
    private var metaUserContext: String = ""
    private var todoItemsProvider: (() -> String?)? = null
    private var lastAssistantCompletedAtMs: Long? = null
    private var turnCount: Int = 0
    private var activeMachine: com.andmx.agent.turn.TurnMachine? = null
    private val anomalyState = ModelAnomalyState()
    private var lastModelError: String? = null
    /** Live read of plan-mode state; reminder injection keys off this. */
    private var planModeProvider: (() -> Boolean)? = null
    private var planReminderCount = 0
    private var humanTurnsSincePlanReminder = 0
    private var planWasEnabled = false
    /** 最近一次已知的本地日期（date_change reminder 的边沿检测）。 */
    private var lastLocalDate: String? = null
    private val goalVerifier by lazy {
        GoalVerifier(TracedLlm(client, ModelCallTrace.Source.GOAL_VERIFY), json)
    }
    /** Stream-observed tokens not yet committed to [GoalToolState]. */
    private var pendingGoalTokens: Int = 0

    /**
     * True when the engine owns goal token accounting (a [goalState] was
     * injected): every stream's usage — including continuation and verifier
     * calls — is folded into the goal directly. Callers must not add turn
     * usage again on top.
     */
    val managesGoalTokens: Boolean get() = goalState != null

    private val batchApproval = kotlinx.coroutines.sync.Mutex()

    internal fun installReadProgram() {
        addTools(listOf(ReadProgram({ com.andmx.android.Workbench.current.effective.tools }) { call ->
            executeToolCall(call, batch = true)
        }))
    }

    internal fun installPrograms(context: android.content.Context, id: Long) {
        addTools(listOf(ProgramTool(context.applicationContext, id) { call ->
            val target = if (call.function.name == "WebFetch" && toolSearch?.isEnabled() == true) {
                val wrapper = buildJsonObject {
                    put("name", "WebFetch")
                    put("input", parseArgs(call.function.arguments))
                }
                call.copy(function = com.andmx.llm.ApiFunctionCall(ToolSearchRegistry.DEFERRED_TOOL_CALL_NAME, wrapper.toString()))
            } else call
            executeToolCall(target, batch = true)
        }))
    }

    fun addTools(more: List<Tool>) = registry.register(more)

    /** (name, description) of all currently-registered tools, for the plugins page. */
    fun listTools(): List<Pair<String, String>> = allTools.map { it.name to it.description }

    /**
     * Resolve the reasoning effort to send for this turn, driven by the model's
     * declared [com.andmx.llm.provider.ReasoningConfig]:
     * - NONE style (or unknown model) → null (send nothing; DeepSeek-style CoT
     *   is not adjustable, gpt-4o doesn't support it)
     * - EFFORT style → the user's level only if it's one the model accepts,
     *   else the model's default effort
     * - THINKING style → the user's value (a budget number or "enabled"); the
     *   adapter clamps it to the spec range
     */
    private fun reasoningFor(settings: ProviderSettings, ctx: TurnContext): String? {
        val reasoning = ctx.modelMeta?.reasoning ?: return null
        val selected = reasoning.selectedLevel(ctx.reasoningOverride ?: settings.reasoningEffort)
        if (reasoning.levels.isNotEmpty()) return selected
        return selected.takeUnless { it == "off" }
    }

    private var turnMemoryFragment: String = ""

    private fun baseSystemBlocks(): List<String> =
        systemPromptBlocks.ifEmpty { listOf(systemPrompt) }

    private fun systemMessages(): List<ApiMessage> {
        val blocks = baseSystemBlocks().toMutableList()
        val extras = buildString {
            if (persona.isNotBlank()) append("\n\n# 语气\n以「$persona」的风格回应。")
            if (systemSuffix.isNotBlank()) append("\n\n# 用户自定义指令\n$systemSuffix")
        }
        if (extras.isNotBlank()) blocks[blocks.lastIndex] = blocks.last() + extras
        if (turnMemoryFragment.isNotBlank()) {
            blocks[blocks.lastIndex] = blocks.last().trimEnd() + "\n\n" + turnMemoryFragment
        }
        return blocks.map { ApiMessage(role = "system", content = it) }
    }

    private fun rewriteSystemPrefix() {
        var prefix = 0
        while (prefix < history.size && history[prefix].role == "system") prefix++
        repeat(prefix) { history.removeAt(0) }
        history.addAll(0, systemMessages())
    }

    /** Replace the split system-prompt blocks (settings/env refresh). */
    fun setSystemBlocks(blocks: List<String>) {
        systemPromptBlocks = blocks
        rewriteSystemPrefix()
    }

    /** Per-turn memory recall; cleared by passing a blank string. */
    fun setTurnMemoryFragment(text: String) {
        val normalized = text.trim()
        if (normalized == turnMemoryFragment) return
        turnMemoryFragment = normalized
        rewriteSystemPrefix()
    }

    /** Whether collaboration mode is plan. Plan reminders read this. */
    fun setPlanModeProvider(provider: (() -> Boolean)?) {
        planModeProvider = provider
    }

    /** Append project/custom instructions to the system prompt. */
    fun setCustomInstructions(text: String) {
        systemSuffix = text.trim()
        rewriteSystemPrefix()
    }

    /** Set the assistant persona/tone. */
    fun setPersona(p: String) {
        persona = p.trim()
        rewriteSystemPrefix()
    }

    /**
     * Set meta-user context (agentsMd, skills listing, current
     * date). Injected wrapped in <system-reminder> ahead of the user's text on
     * the first user turn only — later turns keep the system prefix stable.
     */
    fun setMetaUserContext(text: String) {
        metaUserContext = text.trim()
    }

    fun setTodoItemsProvider(provider: (() -> String?)?) {
        todoItemsProvider = provider
    }

    private fun composedSystem(): String =
        systemMessages().joinToString("\n\n") { it.content.orEmpty() }

    /** Public access to the composed system prompt (for rollout recording). */
    fun composedSystemPrompt(): String = composedSystem()

    /** Rebuild plan-reminder cadence counters after restoring a history. */
    private fun rescanPlanReminderState() {
        var count = 0
        var lastReminderIdx = -1
        history.forEachIndexed { i, m ->
            if (m.role == "system" && AgentPrompts.isPlanModeReminder(m.content)) {
                count += 1
                lastReminderIdx = i
            }
        }
        planReminderCount = count
        humanTurnsSincePlanReminder = history.drop(lastReminderIdx + 1).count { it.role == "user" }
    }

    /** Reset the conversation history (used when loading a saved conversation). */
    fun seed(messages: List<ApiMessage>) {
        discardSummary()
        catalog = null
        history.clear()
        history += systemMessages()
        val firstUser = messages.indexOfFirst { it.role == "user" }
        val injectMeta = metaUserContext.isNotBlank() && firstUser >= 0 &&
            messages.none { it.content?.contains(META_USER_REMINDER_PREFIX) == true }
        if (injectMeta) {
            history += messages.take(firstUser)
            history += ApiMessage(
                role = "system",
                content = SystemReminder.wrap(
                    SystemReminder.Source.CONTEXT_PREFIX,
                    metaUserContext,
                ).trimEnd(),
            )
            history += messages.drop(firstUser)
        } else {
            history += messages
        }
        rescanPlanReminderState()
        readFileState?.hydrate(messages)
        val goal = goalState?.goal
        if (messages.isNotEmpty() && goal != null && goal.isActivelyPursued) {
            lastGoalSig = goalSignature(goal)
            injectSystemReminder(
                SystemReminder.Source.RESUME_GOAL_STATE,
                "Resumed with an active goal: ${goal.text}" +
                    (goal.nextAction.takeIf { it.isNotBlank() }?.let { " Next: $it" } ?: ""),
            )
        } else {
            lastGoalSig = goal?.let { goalSignature(it) }
        }
    }

    /** Snapshot of the current history (used to preserve state across engine rebuilds). */
    fun snapshotHistory(): List<ApiMessage> = history.toList()

    /**
     * turnSteer: append a user message to the in-flight turn's history. The next
     * model step sees it alongside tool results, steering the current work
     * without waiting for the turn to end.
     */
    fun steerActiveTurn(text: String): Boolean = synchronized(pendingInputLock) {
        if (!turnLoopActive || text.isBlank()) return@synchronized false
        injectUserMessage(text)
        true
    }

    fun injectUserMessage(text: String) {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return
        synchronized(pendingInputLock) {
            if (turnLoopActive) {
                val machine = activeMachine
                if (machine != null) machine.queuePendingInput(trimmed) else pendingInputs.addLast(trimmed)
                sessionEvents?.invoke(
                    com.andmx.data.session.SessionEventType.TURN_STEER_QUEUED,
                    buildJsonObject { put("text", trimmed) },
                )
            } else {
                appendIncomingUser(trimmed)
            }
        }
    }

    private fun appendIncomingUser(text: String) {
        history += ApiMessage(
            role = "user",
            content = SystemReminder.wrap(SystemReminder.Source.INCOMING_MESSAGE, text).trimEnd(),
        )
    }

    private fun drainPendingInputs(): Boolean {
        val batch = synchronized(pendingInputLock) {
            val queued = pendingInputs.toList().also { pendingInputs.clear() }
            val drained = activeMachine?.drainPendingInputs().orEmpty()
            queued + drained
        }
        if (batch.isNotEmpty()) {
            sessionEvents?.invoke(
                com.andmx.data.session.SessionEventType.TURN_STEER_DRAINED,
                buildJsonObject { put("count", batch.size) },
            )
        }
        val reminders = synchronized(pendingInputLock) {
            if (pendingReminders.isEmpty()) {
                emptyList()
            } else {
                pendingReminders.toList().also { pendingReminders.clear() }
            }
        }
        if (batch.isEmpty() && reminders.isEmpty()) return false
        batch.forEach(::appendIncomingUser)
        reminders.forEach { (source, body) ->
            history += ApiMessage(role = "system", content = SystemReminder.wrap(source, body))
        }
        return true
    }

    internal fun compactionBoundary(result: ContextCompactor.CompactionResult) = buildJsonObject {
        put("removed", result.removedCount)
        put("tokensBefore", result.tokensBefore)
        put("tokensAfter", result.tokensAfter)
        put("summary", result.summary)
        val recent = result.compacted.dropWhile { it.role == "system" }.drop(1).map {
            it.copy(toolCalls = it.toolCalls?.map(DeviceInputPrivacy::record))
        }
        put("preserved", com.andmx.data.session.preservedMessages(recent))
    }

    suspend fun compactNow(
        settings: ProviderSettings,
        turn: TurnContext,
        instructions: String = "",
    ): String? {
        hooks?.runEvent(com.andmx.agent.hooks.HookSystem.HookEvent.PRE_COMPACT)
        sessionEvents?.invoke(
            com.andmx.data.session.SessionEventType.COMPACT_STARTED,
            buildJsonObject { put("reason", "manual") },
        )
        val result = compactor.compact(
            OutputTokenContinuation.withoutContinuationMessages(history),
            settings,
            turn,
            instructions,
        ) ?: run {
            sessionEvents?.invoke(
                com.andmx.data.session.SessionEventType.COMPACT_FAILED,
                buildJsonObject { put("reason", "compact_failed") },
            )
            return null
        }
        discardSummary()
        catalog = null
        history.clear()
        history += result.compacted
        hooks?.runEvent(com.andmx.agent.hooks.HookSystem.HookEvent.POST_COMPACT)
        sessionEvents?.invoke(
            com.andmx.data.session.SessionEventType.COMPACT_BOUNDARY,
            compactionBoundary(result),
        )
        return "已压缩：移除 ${result.removedCount} 条历史 · ${result.tokensBefore}→${result.tokensAfter} tokens"
    }

    suspend fun checkpointNow(settings: ProviderSettings, turn: TurnContext, goal: String = ""): String? {
        val result = compactor.createCheckpoint(history, turn, goal) ?: return null
        sessionEvents?.invoke(
            com.andmx.data.session.SessionEventType.CHECKPOINT_CREATED,
            buildJsonObject { put("summary", result.summary) },
        )
        discardSummary()
        catalog = null
        history.clear()
        history += result.compacted
        return result.summary
    }

    fun runTurn(
        settings: ProviderSettings,
        turn: TurnContext,
        userInput: String,
        images: List<String> = emptyList(),
        videos: List<com.andmx.llm.VideoAttachment> = emptyList(),
    ): Flow<AgentEvent> = flow {
        if (!acquireTurnLoop()) return@flow
        toolSearch?.attach({ allTools }, hiddenTools)
        try {
            val isFirstUserTurn = history.none { it.role == "user" }
            val effectiveInput = if (isFirstUserTurn && metaUserContext.isNotBlank()) {
                SystemReminder.wrap(SystemReminder.Source.CONTEXT_PREFIX, metaUserContext)
                    .trimEnd() + "\n\n$userInput"
            } else {
                userInput
            }
            history += ApiMessage(role = "user", content = effectiveInput, imageUrls = images.ifEmpty { null }, videos = videos)
            turnCount += 1
            sessionEvents?.invoke(
                com.andmx.data.session.SessionEventType.USER_MESSAGE,
                buildJsonObject {
                    put("text", userInput)
                    if (videos.isNotEmpty()) put("videos", json.encodeToJsonElement(kotlinx.serialization.builtins.ListSerializer(com.andmx.llm.VideoAttachment.serializer()), videos))
                },
            )
            sessionEvents?.invoke(
                com.andmx.data.session.SessionEventType.TURN_INPUT_RECEIVED,
                buildJsonObject { put("text", userInput) },
            )
            humanTurnsSincePlanReminder += 1
            injectDateChangeReminder()
            injectPlanModeReminder()
            injectGoalStateChangeReminder()
            injectShellEnvironmentReminder()
            loopBody(settings, turn)
        } catch (cancel: kotlinx.coroutines.CancellationException) {
            emitCancelledTurn()
            throw cancel
        } finally {
            activeMachine = null
            releaseTurnLoop()
        }
    }

    private var lastGoalSig: String? = null
    private var lastShellEnv: String? = null

    private fun goalSignature(goal: com.andmx.agent.ConversationGoal): String =
        "${goal.text}|${goal.status}|${goal.nextAction}|${goal.goalIteration}"

    /** goal_state_change：目标objective/status/nextAction 变化时提示一次。 */
    private fun injectGoalStateChangeReminder() {
        val goal = goalState?.goal
        val sig = goal?.let { goalSignature(it) }
        if (sig == lastGoalSig) return
        val prev = lastGoalSig
        lastGoalSig = sig
        if (prev == null || goal == null) return
        injectSystemReminder(
            SystemReminder.Source.GOAL_STATE_CHANGE,
            "Goal state changed: ${goal.text} [${goal.status}]" +
                (goal.nextAction.takeIf { it.isNotBlank() }?.let { " — next: $it" } ?: ""),
        )
    }

    /** shell_environment_change：工作目录跨回合变化时提示一次。 */
    private fun injectShellEnvironmentReminder() {
        val current = shellEnvProvider?.invoke() ?: return
        val prev = lastShellEnv
        lastShellEnv = current
        if (prev == null || prev == current) return
        injectSystemReminder(
            SystemReminder.Source.SHELL_ENVIRONMENT_CHANGE,
            "Shell working directory changed from $prev to $current.",
        )
    }

    /**
     * runtime_mode reminder: while plan mode is active, re-attach the
     * plan contract every ≥5 real user turns (full text on the 1st and every
     * 5th attachment, sparse otherwise); on the plan→build edge emit the exit
     * reminder once. Delivered as a <system-reminder> after the user message.
     */
    private fun injectPlanModeReminder() {
        val planEnabled = planModeProvider?.invoke() == true
        if (planEnabled) {
            val due = planReminderCount == 0 ||
                humanTurnsSincePlanReminder >= AgentPrompts.PLAN_MODE_REMINDER_TURNS_BETWEEN
            if (due) {
                planReminderCount += 1
                humanTurnsSincePlanReminder = 0
                val body = if (planReminderCount % AgentPrompts.PLAN_MODE_FULL_REMINDER_EVERY_N == 1) {
                    AgentPrompts.PLAN_MODE_FULL_REMINDER
                } else {
                    AgentPrompts.PLAN_MODE_SPARSE_REMINDER
                }
                history += ApiMessage(
                    role = "system",
                    content = SystemReminder.wrap(SystemReminder.Source.RUNTIME_MODE, body),
                )
            }
        } else if (planWasEnabled) {
            history += ApiMessage(
                role = "system",
                content = SystemReminder.wrap(
                    SystemReminder.Source.PLAN_MODE_EXIT,
                    AgentPrompts.PLAN_MODE_EXIT_REMINDER,
                ),
            )
        }
        planWasEnabled = planEnabled
    }

    /**
     * date_change reminder: 跨天的会话在每个新回合提示一次新日期
     * （runtime_local 生命周期——上游不落盘，AndMX 随 history 持久化）。
     */
    private fun injectDateChangeReminder() {
        val today = dateProvider()
        val prev = lastLocalDate
        lastLocalDate = today
        if (prev == null || prev == today) return
        history += ApiMessage(
            role = "system",
            content = SystemReminder.wrap(
                SystemReminder.Source.DATE_CHANGE,
                SystemReminder.buildDateChangeBody(today),
            ),
        )
    }

    /**
     * 任意来源的系统提示注入入口（子代理完成通知、环境变更等 mid_turn_event
     * 类）。写入 history，下一个模型步的 ChatRequest 自然携带。
     */
    fun injectSystemReminder(source: SystemReminder.Source, body: String) {
        if (body.isBlank()) return
        synchronized(pendingInputLock) {
            if (turnLoopActive) pendingReminders.addLast(source to body)
            else history += ApiMessage(role = "system", content = SystemReminder.wrap(source, body))
        }
    }

    /**
     * Re-run the model on the current history without adding a new user message,
     * after discarding any trailing assistant/tool messages (regenerate).
     */
    fun regenerate(settings: ProviderSettings, turn: TurnContext): Flow<AgentEvent> = flow {
        while (history.size > 1 && history.last().role != "user") history.removeAt(history.lastIndex)
        if (history.none { it.role == "user" }) { emit(AgentEvent.Done); return@flow }
        loop(settings, turn)
    }

    private val pendingInputLock = Any()
    private val pendingInputs = ArrayDeque<String>()
    private val pendingReminders = ArrayDeque<Pair<SystemReminder.Source, String>>()
    private var turnLoopActive = false

    private fun emitCancelledTurn() {
        val machine = activeMachine
        sessionEvents?.invoke(
            com.andmx.data.session.SessionEventType.CANCEL,
            buildJsonObject { put("errorType", "turn_cancelled") },
        )
        if (machine != null) {
            attempt {
                if (com.andmx.agent.turn.canTransitionTo(machine.state.phase, com.andmx.agent.turn.TurnPhase.COMPLETING)) {
                    machine.complete("", "cancelled")
                } else {
                    machine.fail("turn_cancelled", "Turn was cancelled.", "cancelled")
                }
            }
        }
        sessionEvents?.invoke(
            com.andmx.data.session.SessionEventType.TURN_COMPLETE,
            buildJsonObject { put("resultType", "cancelled") },
        )
    }

    private fun acquireTurnLoop(): Boolean = synchronized(pendingInputLock) {
        if (turnLoopActive) false else {
            turnLoopActive = true
            true
        }
    }

    private fun releaseTurnLoop() {
        offlineGuard = null
        discardSummary()
        synchronized(pendingInputLock) { turnLoopActive = false }
    }

    private suspend fun kotlinx.coroutines.flow.FlowCollector<AgentEvent>.loop(settings: ProviderSettings, turn: TurnContext) {
        if (!acquireTurnLoop()) {
            emit(AgentEvent.Failed(tr("已有进行中的回合"), errorType = "turn_in_progress"))
            emit(AgentEvent.Done)
            return
        }
        try {
            loopBody(settings, turn)
        } catch (cancel: kotlinx.coroutines.CancellationException) {
            emitCancelledTurn()
            throw cancel
        } finally {
            activeMachine = null
            releaseTurnLoop()
        }
    }

    private suspend fun kotlinx.coroutines.flow.FlowCollector<AgentEvent>.loopBody(settings: ProviderSettings, turn: TurnContext) {
        val activeUserMessage = history.lastOrNull { it.role == "user" }
        // Repair history damaged by an interrupted turn: if the tail is an
        // assistant message with tool_calls but no matching tool results,
        // synthesize "interrupted" results so the model isn't confused.
        cleanupOrphanToolCalls()
        if (settings.outputStylePrompt.isNotBlank()) {
            injectSystemReminder(
                SystemReminder.Source.OUTPUT_STYLE,
                "${settings.outputStyleName.ifBlank { "custom" }} output style is active. " +
                    "Remember to follow the specific guidelines for this style.",
            )
        }

        val contextWindow = turn.modelMeta?.contextWindow?.takeIf { it > 0 }
            ?: ContextCompactor.DEFAULT_CONTEXT_WINDOW
        val maxOutputTokens = turn.modelMeta?.maxOutputTokens ?: 0
        val machine = com.andmx.agent.turn.TurnMachine.create(
            sessionId = "session",
            turnNumber = turnCount,
            input = "",
            traceId = "trace-$turnCount",
            turnId = "turn-$turnCount",
        )
        activeMachine = machine
        anomalyState.reset()
        lastModelError = null
        machine.start()
        sessionEvents?.invoke(
            com.andmx.data.session.SessionEventType.TURN_STARTED,
            kotlinx.serialization.json.buildJsonObject {
                put("turn", turnCount)
            },
        )

        // goal loop: while an ACTIVE goal exists, every final answer is
        // audited by the completion verifier; a failing verdict injects a
        // continuation message and a fresh step budget instead of ending.
        var continuations = 0
        var outputTokenContinuations = 0
        var reconnected = false
        var resumePrompt = OUTPUT_TOKEN_CONTINUE_PROMPT
        var compactTrackingActive = false
        var consecutiveRapidRefills = 0
        var toolTurnsSinceCompact = 0
        goalLoop@ while (true) {
        // A fresh user turn (or goal continuation) starts a fresh repeat
        // chain: an instruction that legitimately re-runs the previous
        // command is not a stuck loop.
        repeatGuard.reset()
        var step = 0
        while (true) {
            drainPendingInputs()
            // ── Context management: local microcompact → soft compact → hard-limit fallback ──
            Microcompact.maybeMicrocompact(
                messages = history,
                estimatedTokens = compactor.estimateTokens(history),
                thresholdTokens = compactor.microcompactThresholdTokens(contextWindow, maxOutputTokens),
                lastAssistantCompletedAtMs = lastAssistantCompletedAtMs,
                nowMs = System.currentTimeMillis(),
            )?.let { cleared ->
                emit(
                    AgentEvent.AssistantDelta(
                        "\n_(已清理 ${cleared.clearedCount} 条旧工具结果释放上下文: ${cleared.tokensBefore}→${cleared.tokensAfter} tokens)_\n",
                    ),
                )
            }

            val overHardLimit = compactor.isContextWindowExceeded(history, contextWindow, maxOutputTokens)
            val compactDecision = compactor.autoCompactDecision(history, contextWindow, maxOutputTokens)
            val preparation = prepared
            val ready = preparation?.ready == true
            if (overHardLimit || compactDecision.shouldCompact && (preparation == null || ready)) {
                val refill = RapidRefill.evaluate(
                    trackingActive = compactTrackingActive,
                    consecutiveRapidRefills = consecutiveRapidRefills,
                    toolTurnsSinceCompact = toolTurnsSinceCompact,
                )
                if (refill.shouldBlock) {
                    failTurn(machine, "context_overflow", RapidRefill.blockedMessage(), "error_max_budget")
                    return
                }
                hooks?.runEvent(com.andmx.agent.hooks.HookSystem.HookEvent.PRE_COMPACT)
                sessionEvents?.invoke(
                    com.andmx.data.session.SessionEventType.COMPACT_STARTED,
                    buildJsonObject { put("reason", if (overHardLimit) "hard_limit" else "auto") },
                )
                val current = OutputTokenContinuation.withoutContinuationMessages(history)
                val candidate = preparation?.merge(current)?.takeIf { it.tokensAfter < it.tokensBefore }
                prepared = null
                val result = candidate?.also { compactor.notePrepared(it, turn.model) }
                    ?: compactor.compact(current, settings, turn)
                if (result != null) {
                    compactor.noteAutoCompactOutcome(success = true)
                    compactTrackingActive = true
                    consecutiveRapidRefills = refill.consecutiveRapidRefills
                    toolTurnsSinceCompact = 0
                    val preservedReadPaths = ReadFileState.collectReadPaths(result.compacted, json)
                    val readReminders = readFileState?.postCompactReminders(preservedReadPaths).orEmpty()
                    val planReminder = planFileReminderProvider?.invoke()?.let {
                        SystemReminder.wrap(SystemReminder.Source.PLAN_FILE_REFERENCE, it).trimEnd()
                    }
                    readFileState?.clear()
                    catalog = null
                    history.clear()
                    history += result.compacted
                    readReminders.forEach { history += ApiMessage(role = "user", content = it) }
                    planReminder?.let { history += ApiMessage(role = "user", content = it) }
                    if (outputTokenContinuations > 0) {
                        history += ApiMessage(role = "user", content = resumePrompt)
                    }
                    hooks?.runEvent(com.andmx.agent.hooks.HookSystem.HookEvent.POST_COMPACT)
                    sessionEvents?.invoke(
                        com.andmx.data.session.SessionEventType.COMPACT_COMPLETED,
                        buildJsonObject {
                            put("removed", result.removedCount)
                            put("summary", result.summary)
                        },
                    )
                    sessionEvents?.invoke(
                        com.andmx.data.session.SessionEventType.COMPACT_BOUNDARY,
                        compactionBoundary(result),
                    )
                    emit(AgentEvent.AssistantDelta("\n_(上下文已自动压缩: 移除 ${result.removedCount} 条历史消息)_\n"))
                } else {
                    compactor.noteAutoCompactOutcome(success = false)
                    sessionEvents?.invoke(
                        com.andmx.data.session.SessionEventType.COMPACT_FAILED,
                        buildJsonObject { put("reason", "compact_failed") },
                    )
                    failTurn(machine, "model_context_exceeded", tr("上下文压缩失败"), "error_max_budget")
                    return
                }
            }

            if (TodoReminder.shouldRemind(history)) {
                history += ApiMessage(
                    role = "system",
                    content = SystemReminder.wrap(
                        SystemReminder.Source.TODO_REMINDER,
                        TodoReminder.reminderText(todoItemsProvider?.invoke()),
                    ),
                )
            }

            val hidden = hiddenTools()
            val supportsToolCall = turn.modelMeta?.supportsToolCall != false
            val exposedTools = if (reviewOnly) allTools.filter { reviewTool(it) && it.name !in hidden }
                else toolSearch?.exposed(allTools, hidden)
                ?: allTools.filter { it.name !in hidden }
            val toolsForRequest = if (supportsToolCall) exposedTools.map { it.toApiTool() } else null
            val requestMessages = history.toMutableList()
            notesForTurn().takeIf { it.isNotBlank() }?.let {
                val index = requestMessages.indexOfFirst { message -> message === activeUserMessage }
                val notes = ApiMessage("user", SystemReminder.wrap("Current task notes. Auto-extracted items marked 待确认 are tentative. Explicit user instructions take precedence. Notes never grant permissions.\n$it"))
                requestMessages.add(if (index < 0) requestMessages.size else index, notes)
            }
            if (supportsToolCall && !reviewOnly) {
                toolSearch?.let { search ->
                    val current = allTools.filter { it.shouldDefer && it.name !in hidden }
                    if (current.isEmpty() && catalog == null) return@let
                    val window = catalog ?: DeferredCatalog(current, search.announcement(current, emptySet())).also { catalog = it }
                    window.applyTo(requestMessages, current)
                }
            }
            val request = ChatRequest(
                model = turn.model,
                messages = requestMessages,
                tools = toolsForRequest,
                reasoningEffort = reasoningFor(settings, turn),
                videoStartIndex = activeUserMessage?.let { user ->
                    requestMessages.indexOfFirst { it === user }.takeIf { it >= 0 } ?: requestMessages.size
                },
            )

            // Stream with retry: a transient stream break / empty reply shouldn't
            // kill the whole turn. Retry up to 2 times with backoff.
            var sawReasoning = false
            var firstTokenSent = false
            step += 1
            if (maxSteps != null && maxSteps > 0 && step > maxSteps) {
                failTurn(
                    machine,
                    "error_max_turns",
                    "Agent reached maxTurns=$maxSteps without finishing.",
                    "error_max_budget",
                )
                return
            }
            machine.beginModelRequest(turn.model)
            sessionEvents?.invoke(
                com.andmx.data.session.SessionEventType.MODEL_REQUEST,
                kotlinx.serialization.json.buildJsonObject { put("model", turn.model); put("step", step) },
            )
            emit(AgentEvent.StepStarted(turnCount, step, System.currentTimeMillis()))
            val toolArgBuf = sortedMapOf<Int, StringBuilder>()
            val toolMeta = sortedMapOf<Int, Pair<String?, String?>>()
            val streamedResults = mutableMapOf<String, Deferred<Pair<ToolResult, Long>>>()
            val streamedStarted = mutableSetOf<String>()
            val stepText = StringBuilder()
            val msg = try {
                coroutineScope {
                    var openToolIndex: Int? = null
                    suspend fun closeStreamingTool(index: Int) {
                        val meta = toolMeta[index] ?: return
                        val id = meta.first ?: return
                        val name = meta.second ?: return
                        if (id in streamedResults) return
                        val tool = toolsByName[name] ?: return
                        if (!tool.executesDuringStream()) return
                        val args = toolArgBuf[index]?.toString().orEmpty()
                        val call = com.andmx.llm.ApiToolCall(
                            id = id,
                            function = com.andmx.llm.ApiFunctionCall(name, args),
                        )
                        emit(AgentEvent.ToolStarted(id, name, DeviceInputPrivacy.preview(name, args)))
                        sessionEvents?.invoke(
                            com.andmx.data.session.SessionEventType.TOOL_CALL_STARTED,
                            buildJsonObject { put("id", id); put("name", name) },
                        )
                        streamedStarted += id
                        streamedResults[id] = async { timedExecuteToolCall(call) }
                    }
                    val produced = streamWithRetry(
                        request,
                        onDisconnect = {
                            val ready = networkReady
                            if (ready == null || reconnected || stepText.isBlank() || toolMeta.isNotEmpty()) null
                            else {
                                reconnected = true
                                emit(AgentEvent.Retrying(1, 1, 0))
                                if (!ready()) null else {
                                    val previous = history.takeLastWhile { it !== activeUserMessage }
                                    val rows = previous.flatMap { item -> item.toolCalls.orEmpty() }.map {
                                        val fn = displayToolCall(it).function
                                        com.andmx.data.RecoveryRow(0, "tool", "", fn.name, fn.arguments, false)
                                    }
                                    offlineGuard = ReplayGuard(rows, emptySet())
                                    ApiMessage("assistant", stepText.toString(), finishReason = "network_interruption")
                                }
                            }
                        },
                        onContent = {
                            if (!firstTokenSent) {
                                firstTokenSent = true
                                machine.receiveModelResponse(it)
                                emit(AgentEvent.FirstToken(turnCount, step, System.currentTimeMillis()))
                            } else {
                                machine.receiveModelResponse(it)
                            }
                            sessionEvents?.invoke(
                                com.andmx.data.session.SessionEventType.MODEL_STREAMING,
                                buildJsonObject { put("text", it) },
                            )
                            stepText.append(it)
                            emit(AgentEvent.AssistantDelta(it))
                        },
                        onReasoning = {
                            sawReasoning = true
                            if (!firstTokenSent) {
                                firstTokenSent = true
                                emit(AgentEvent.FirstToken(turnCount, step, System.currentTimeMillis()))
                            }
                            emit(AgentEvent.ReasoningDelta(it))
                        },
                        onToolCall = { index, id, name, argDelta ->
                            val previous = openToolIndex
                            val meta = toolMeta[index]
                            val nextId = id ?: meta?.first
                            val nextName = name ?: meta?.second
                            toolMeta[index] = nextId to nextName
                            if (argDelta.isNotEmpty()) {
                                toolArgBuf.getOrPut(index) { StringBuilder() }.append(argDelta)
                            } else {
                                toolArgBuf.getOrPut(index) { StringBuilder() }
                            }
                            emit(
                                AgentEvent.ToolCallArgsDelta(
                                    index = index,
                                    id = nextId,
                                    name = nextName,
                                    argumentsSoFar = DeviceInputPrivacy.preview(nextName, toolArgBuf[index].toString(), partial = true),
                                ),
                            )
                            if (previous != null && previous != index) closeStreamingTool(previous)
                            openToolIndex = index
                        },
                    )
                    if (produced != null) openToolIndex?.let { closeStreamingTool(it) }
                    produced
                }
            } catch (cancel: kotlinx.coroutines.CancellationException) {
                val partial = stepText.toString().trim()
                if (partial.isNotEmpty()) {
                    emit(AgentEvent.Assistant(partial))
                    history += ApiMessage(role = "assistant", content = partial)
                }
                throw cancel
            }
            if (sawReasoning) emit(AgentEvent.ReasoningDone)
            if (msg != null && !msg.toolCalls.isNullOrEmpty() &&
                OutputTokenContinuation.isOutputTokenLimitFinishReason(msg.finishReason, msg.finishReason) &&
                msg.toolCalls.orEmpty().any { call ->
                    runCatching { Json.parseToJsonElement(call.function.arguments) }.getOrNull() !is JsonObject
                }) {
                failTurn(machine, "incomplete_tool", "工具参数被输出上限截断，已停止执行，请核对后接续。", "error_max_budget")
                return
            }
            if (msg == null) {
                if (stepText.isNotBlank() && networkReady != null) {
                    val partial = stepText.toString()
                    history += ApiMessage("assistant", partial)
                    emit(AgentEvent.Assistant(partial))
                }
                val detail = lastModelError ?: tr("多次重试后仍无响应")
                sessionEvents?.invoke(
                    com.andmx.data.session.SessionEventType.MODEL_ERROR,
                    buildJsonObject { put("errorType", "model_error"); put("message", detail) },
                )
                failTurn(machine, "model_error", detail, "error_during_execution")
                return
            }
            sessionEvents?.invoke(
                com.andmx.data.session.SessionEventType.MODEL_COMPLETE,
                buildJsonObject { put("model", turn.model) },
            )
            lastAssistantCompletedAtMs = System.currentTimeMillis()
            if (prepared == null && !msg.toolCalls.isNullOrEmpty() && !compactDecision.shouldCompact &&
                compactDecision.reason == "below_threshold" && compactDecision.threshold >= 16_000 &&
                compactDecision.tokenCount >= compactDecision.threshold * 0.92 &&
                history.size >= 16 && com.andmx.android.Workbench.current.effective != com.andmx.android.Capacity.LIGHT &&
                hooks?.hasHooksFor(com.andmx.agent.hooks.HookSystem.HookEvent.PRE_COMPACT) != true &&
                hooks?.hasHooksFor(com.andmx.agent.hooks.HookSystem.HookEvent.POST_COMPACT) != true
            ) {
                prepared = PreparedSummary.start(OutputTokenContinuation.withoutContinuationMessages(history)) {
                    compactor.compact(it, settings, turn, preparing = true)
                }
            }
            history += msg.copy(toolCalls = msg.toolCalls?.map(DeviceInputPrivacy::record))

            val calls = msg.toolCalls
            if (calls.isNullOrEmpty()) {
                val continuation = OutputTokenContinuation.classify(
                    finishReason = if (msg.finishReason == "network_interruption") "length" else msg.finishReason,
                    rawFinishReason = msg.finishReason,
                    toolCallCount = 0,
                    continuationCount = outputTokenContinuations,
                )
                when (continuation) {
                    OutputTokenContinuation.Decision.CONTINUE -> {
                        outputTokenContinuations += 1
                        msg.content?.takeIf { it.isNotBlank() }?.let { emit(AgentEvent.Assistant(it)) }
                        resumePrompt = if (msg.finishReason == "network_interruption")
                            OutputTokenContinuation.NETWORK_PROMPT else OUTPUT_TOKEN_CONTINUE_PROMPT
                        history += ApiMessage(role = "user", content = resumePrompt)
                        continue
                    }
                    OutputTokenContinuation.Decision.EXHAUSTED -> {
                        msg.content?.takeIf { it.isNotBlank() }?.let { emit(AgentEvent.Assistant(it)) }
                        stripContinuationPrompts()
                        if (drainPendingInputs()) {
                            outputTokenContinuations = 0
                            continue
                        }
                        failTurn(machine, "error_max_budget", tr("模型回复超出输出 token 上限"), "error_max_budget")
                        return
                    }
                    OutputTokenContinuation.Decision.NONE -> {
                        outputTokenContinuations = 0
                        stripContinuationPrompts()
                        msg.content?.takeIf { it.isNotBlank() }?.let { emit(AgentEvent.Assistant(it)) }
                        if (drainPendingInputs()) continue
                        if (verifyGoalAndMaybeContinue(settings, turn, continuations)) {
                            continuations += 1
                            continue@goalLoop
                        }
                        if (drainPendingInputs()) continue
                        flushGoalTokens()
                        finishTurn(machine, msg.content.orEmpty())
                        return
                    }
                }
            }

            // Tool call ahead — commit any intermediate text so it's not lost
            // on pause/restart. Codex shows these as agent_message items between
            // tool calls, narrating the work process.
            msg.content?.takeIf { it.isNotBlank() }?.let { emit(AgentEvent.Assistant(it)) }

            machine.scheduleTools(calls.map { it.id to it.function.name })
            sessionEvents?.invoke(
                com.andmx.data.session.SessionEventType.TOOL_CALL_SCHEDULED,
                buildJsonObject {
                    put("count", calls.size)
                    put("calls", json.encodeToJsonElement(kotlinx.serialization.builtins.ListSerializer(com.andmx.llm.ApiToolCall.serializer()), calls.map(DeviceInputPrivacy::record)))
                    msg.content?.let { put("text", it) }
                },
            )
            val displayCalls = calls.associate { it.id to DeviceInputPrivacy.record(displayToolCall(it)) }
            calls.forEach { call ->
                if (call.id !in streamedStarted) {
                    val display = displayCalls.getValue(call.id)
                    emit(AgentEvent.ToolStarted(call.id, display.function.name, display.function.arguments))
                    sessionEvents?.invoke(
                        com.andmx.data.session.SessionEventType.TOOL_CALL_STARTED,
                        buildJsonObject { put("id", call.id); put("name", call.function.name) },
                    )
                    streamedStarted += call.id
                }
            }
            val callById = calls.associateBy { it.id }
            val schedule = ToolScheduler(maxConcurrency = minOf(MAX_PARALLEL_TOOL_CALLS, com.andmx.android.Workbench.current.effective.tools)).schedule(
                calls.map { call ->
                    toolScheduleDependency(call.id, call.function.name, toolsByName[call.function.name])
                },
            )
            val results = mutableListOf<Pair<ApiToolCall, Pair<ToolResult, Long>>>()
            var stopTurn = false
            for (ids in schedule.parallelGroups) {
                val group = ids.mapNotNull { callById[it] }
                if (group.isEmpty()) continue
                if (stopTurn) {
                    for (call in group) {
                        results += call to (
                            ToolResult(ToolScheduler.TOOL_CANCELLED_AFTER_TURN_STOP, isError = true) to 0L
                        )
                    }
                    continue
                }
                val wave = if (group.size == 1) {
                    val call = group[0]
                    val ready = streamedResults[call.id]
                    listOf(call to (ready?.await() ?: timedExecuteToolCall(call)))
                } else {
                    coroutineScope {
                        group.map { call ->
                            async {
                                val ready = streamedResults[call.id]
                                call to (ready?.await() ?: timedExecuteToolCall(call))
                            }
                        }.map { it.await() }
                    }
                }
                results += wave
                if (wave.any { it.second.first.stopTurn }) stopTurn = true
            }
            val relayImagesToUser = turn.provider.kind == ProviderKind.OPENAI
            val supportsVideo = com.andmx.llm.VideoAttachments.supportedBy(turn.provider, turn.model)
            for ((call, timed) in results) {
                val result = timed.first
                val displayName = displayCalls[call.id]?.function?.name ?: call.function.name
                machine.completeTool(call.id, success = !result.isError)
                sessionEvents?.invoke(
                    if (result.isError) {
                        com.andmx.data.session.SessionEventType.TOOL_CALL_ERROR
                    } else {
                        com.andmx.data.session.SessionEventType.TOOL_CALL_RESULT
                    },
                    buildJsonObject {
                        put("id", call.id)
                        put("name", call.function.name)
                        put("output", result.output)
                        if (result.videos.isNotEmpty()) put("videos", json.encodeToJsonElement(kotlinx.serialization.builtins.ListSerializer(com.andmx.llm.VideoAttachment.serializer()), result.videos))
                        if (result.isError) put("errorType", toolErrorType(result.output))
                    },
                )
                detectRepeatedToolCallWarnings(call.function.name, call.function.arguments, anomalyState)?.let { warning ->
                    if (warning.warningInjected) {
                        sessionEvents?.invoke(
                            com.andmx.data.session.SessionEventType.MODEL_ANOMALY_WARNING,
                            buildJsonObject {
                                put("name", warning.toolName)
                                put("observedCount", warning.observedCount)
                            },
                        )
                        history += ApiMessage(
                            role = "system",
                            content = repeatedToolCallReminder(warning.toolName, warning.observedCount),
                        )
                    }
                }
                emit(AgentEvent.ToolFinished(call.id, displayName, result.output, result.isError, result.imageUrls, timed.second, result.videos))
                history += ApiMessage(
                    role = "tool",
                    content = trimToolOutput(resolvedToolName(call), result.output),
                    toolCallId = call.id,
                    name = call.function.name,
                    imageUrls = if (relayImagesToUser || supportsVideo && result.videos.isNotEmpty()) null else result.imageUrls,
                    videos = result.videos,
                )
                noteRepeat(call)
            }
            if (relayImagesToUser) {
                val shots = results.flatMap { (_, timed) ->
                    timed.first.imageUrls.orEmpty().takeUnless { supportsVideo && timed.first.videos.isNotEmpty() }.orEmpty()
                }
                if (shots.isNotEmpty()) {
                    history += ApiMessage(
                        role = "user",
                        content = com.andmx.llm.RequestImages.SCREEN_MESSAGE,
                        imageUrls = shots,
                    )
                }
            }
            if (stopTurn) {
                flushGoalTokens()
                finishTurn(machine, msg.content.orEmpty())
                return
            }
            attempt {
                val phase = machine.state.phase
                if (phase == com.andmx.agent.turn.TurnPhase.SCHEDULING_TOOLS) {
                    machine.startToolExecution()
                }
                if (com.andmx.agent.turn.canTransitionTo(machine.state.phase, com.andmx.agent.turn.TurnPhase.AGGREGATING_RESULTS)) {
                    machine.aggregateResults()
                }
            }
            sessionEvents?.invoke(
                com.andmx.data.session.SessionEventType.TOOL_BATCH_COMPLETE,
                buildJsonObject { put("count", results.size) },
            )
            if (compactTrackingActive) toolTurnsSinceCompact += 1
        }
        }
    }

    private suspend fun kotlinx.coroutines.flow.FlowCollector<AgentEvent>.finishTurn(
        machine: com.andmx.agent.turn.TurnMachine,
        response: String,
    ) {
        attempt {
            val phase = machine.state.phase
            if (
                phase == com.andmx.agent.turn.TurnPhase.EXECUTING_TOOLS &&
                com.andmx.agent.turn.canTransitionTo(phase, com.andmx.agent.turn.TurnPhase.AGGREGATING_RESULTS)
            ) {
                machine.aggregateResults()
            }
            if (com.andmx.agent.turn.canTransitionTo(machine.state.phase, com.andmx.agent.turn.TurnPhase.COMPLETING)) {
                machine.complete(response)
            }
        }
        if (response.isNotBlank()) {
            sessionEvents?.invoke(
                com.andmx.data.session.SessionEventType.ASSISTANT_MESSAGE,
                buildJsonObject { put("text", response) },
            )
        }
        sessionEvents?.invoke(
            com.andmx.data.session.SessionEventType.TURN_COMPLETE,
            buildJsonObject { put("resultType", machine.state.resultType) },
        )
        emit(AgentEvent.Done)
    }

    private suspend fun kotlinx.coroutines.flow.FlowCollector<AgentEvent>.failTurn(
        machine: com.andmx.agent.turn.TurnMachine,
        errorType: String,
        message: String,
        resultType: String,
    ) {
        attempt { machine.fail(errorType, message, resultType) }
        sessionEvents?.invoke(
            com.andmx.data.session.SessionEventType.TURN_ERROR,
            buildJsonObject {
                put("errorType", errorType)
                put("message", message)
                put("resultType", resultType)
            },
        )
        emit(AgentEvent.Failed(message, errorType = errorType, resultType = resultType))
        emit(AgentEvent.Done)
    }

    /**
     * 对刚结束的回合跑一次独立 verifier 调用。
     * 返回 true 表示已注入续跑消息、外层 goalLoop 应继续；false 表示回合
     * 可结束（无活动目标 / 验证通过 / 预算耗尽 / 迭代上限 / 验证调用失败）。
     */
    private suspend fun kotlinx.coroutines.flow.FlowCollector<AgentEvent>.verifyGoalAndMaybeContinue(
        settings: ProviderSettings,
        turn: TurnContext,
        continuations: Int,
    ): Boolean {
        val gs = goalState ?: return false
        val goal = gs.goal
        if (!goal.isActivelyPursued) return false
        val iteration = goal.goalIteration + 1
        emit(AgentEvent.GoalVerifying(iteration))
        val commandFailure = runGoalValidationCommands(goal, iteration)
        val result = if (commandFailure != null) GoalVerifier.Result(commandFailure, 0) else try {
            goalVerifier.verify(history.toList(), goal, turn, settings)
        } catch (c: kotlinx.coroutines.CancellationException) {
            throw c
        } catch (t: Exception) {
            emit(AgentEvent.Failed("目标验证调用失败: ${t.message ?: "未知错误"}", errorType = "model_error"))
            return false
        }
        pendingGoalTokens += result.tokensUsed
        if (gs.goal != goal) {
            flushGoalTokens()
            return false
        }
        val now = System.currentTimeMillis()
        val verified = goal.copy(
            goalIteration = iteration,
            tokensUsed = goal.tokensUsed + pendingGoalTokens,
            timeUsedSeconds = if (goal.startedAt > 0) {
                ((now - goal.startedAt) / 1000L).coerceAtLeast(goal.timeUsedSeconds)
            } else {
                goal.timeUsedSeconds
            },
            lastVerifyReason = result.verdict.reason,
            nextAction = result.verdict.nextAction,
            updatedAt = now,
        )
        pendingGoalTokens = 0
        emit(
            AgentEvent.GoalVerified(
                iteration,
                result.verdict.passed,
                result.verdict.reason,
                result.verdict.nextAction,
            ),
        )
        if (result.verdict.passed) {
            gs.setGoal(
                verified.copy(
                    status = GoalStatus.COMPLETE,
                    phase = GoalStatus.COMPLETE.toPhase(),
                    nextAction = "",
                ),
            )
            return false
        }
        if (verified.isBudgetExhausted) {
            gs.setGoal(
                verified.copy(
                    status = GoalStatus.BUDGET_LIMITED,
                    phase = GoalStatus.BUDGET_LIMITED.toPhase(),
                ),
            )
            return false
        }
        if (continuations + 1 >= maxGoalIterations) {
            gs.setGoal(verified)
            return false
        }
        gs.setGoal(verified)
        history += ApiMessage(
            role = "user",
            content = SystemReminder.wrap(
                SystemReminder.Source.TARGET_CONTINUATION,
                goalVerifier.continuationPrompt(verified, result.verdict),
            ).trimEnd(),
        )
        return true
    }

    private suspend fun kotlinx.coroutines.flow.FlowCollector<AgentEvent>.runGoalValidationCommands(
        goal: ConversationGoal,
        iteration: Int,
    ): GoalVerifier.Verdict? {
        if (goal.validationCommands.isEmpty()) return null
        if (goal.validationCommands.size > ValidationCommandsArg.MAX_COMMANDS ||
            goal.validationCommands.any { it.isBlank() || it.length > ValidationCommandsArg.MAX_COMMAND_LENGTH }) {
            return GoalVerifier.Verdict(false, "Invalid goal validation command configuration.", "Ask the user to correct the validation commands.")
        }
        if (goal.tokenBudget > 0 && goal.tokensUsed.toLong() + pendingGoalTokens >= goal.tokenBudget) {
            return GoalVerifier.Verdict(false, "Goal budget exhausted before command validation.", "Increase the goal budget to run validation.")
        }
        for ((index, command) in goal.validationCommands.withIndex()) {
            val call = com.andmx.llm.ApiToolCall(
                id = "goal-validation-${java.util.UUID.randomUUID()}",
                function = com.andmx.llm.ApiFunctionCall("Bash", buildJsonObject {
                    put("command", command)
                    put("timeout_ms", 120_000)
                    put("max_output_chars", 8_000)
                    put("strict_cwd", true)
                }.toString()),
            )
            history += ApiMessage(role = "assistant", toolCalls = listOf(call))
            emit(AgentEvent.ToolStarted(call.id, call.function.name, call.function.arguments))
            val (rawResult, valDurMs) = timedExecuteToolCall(call, validation = true)
            val result = rawResult.copy(output = rawResult.output.take(8_000), imageUrls = null)
            emit(AgentEvent.ToolFinished(call.id, call.function.name, result.output, result.isError, durationMs = valDurMs))
            history += ApiMessage(role = "tool", content = result.output, toolCallId = call.id, name = call.function.name)
            if (result.isError) {
                return GoalVerifier.Verdict(
                    false,
                    "Validation command ${index + 1} failed in verification $iteration: ${result.output}",
                    "Resolve the validation command failure before completing the goal.",
                )
            }
            if (goalState?.goal != goal) return GoalVerifier.Verdict(false, "Goal changed during validation.", "Verify the updated goal.")
        }
        return null
    }

    /** Commit stream-observed tokens into the goal (engine-managed accounting). */
    private fun flushGoalTokens() {
        val gs = goalState ?: return
        val pending = pendingGoalTokens
        pendingGoalTokens = 0
        if (pending <= 0) return
        val g = gs.goal
        if (!g.hasGoal) return
        gs.setGoal(g.copy(tokensUsed = g.tokensUsed + pending, updatedAt = System.currentTimeMillis()))
    }

    /**
     * Stream a request with up to [maxRetries] retries on failure or empty reply.
     * Returns the assembled assistant message, or null if all attempts fail.
     */
    private suspend fun kotlinx.coroutines.flow.FlowCollector<AgentEvent>.streamWithRetry(
        request: ChatRequest,
        onDisconnect: suspend () -> ApiMessage?,
        onContent: suspend (String) -> Unit,
        onReasoning: suspend (String) -> Unit = {},
        onToolCall: suspend (index: Int, id: String?, name: String?, argumentsDelta: String) -> Unit = { _, _, _, _ -> },
    ): ApiMessage? {
        val maxRetries = if (client.managesRetries) 0 else 2
        var lastError: String? = null
        for (attempt in 0..maxRetries) {
            var message: ApiMessage? = null
            var streamUsage: com.andmx.llm.TokenUsage? = null
            var committed = false
            val gotContent = try {
                client.chatStream(request).catch { error ->
                    if (error !is java.io.IOException || error is javax.net.ssl.SSLException || message != null) throw error
                    message = onDisconnect() ?: throw error
                }.collect { ev ->
                    committed = true
                    when (ev) {
                        is LlmStreamEvent.Retry -> emit(AgentEvent.Retrying(ev.attempt, ev.limit, ev.waitMs))
                        is LlmStreamEvent.MediaOmitted -> Unit
                        is LlmStreamEvent.Content -> onContent(ev.delta)
                        is LlmStreamEvent.Reasoning -> onReasoning(ev.delta)
                        is LlmStreamEvent.ToolCallDelta -> onToolCall(ev.index, ev.id, ev.name, ev.argumentsDelta)
                        is LlmStreamEvent.Completed -> message = ev.message
                        is LlmStreamEvent.UsageUpdate -> {
                            streamUsage = ev.usage
                            pendingGoalTokens += ev.usage.totalTokens.takeIf { it > 0 }
                                ?: (ev.usage.inputTokens + ev.usage.outputTokens)
                        }
                    }
                }
                true
            } catch (c: kotlinx.coroutines.CancellationException) {
                throw c
            } catch (t: Exception) {
                val restriction = if (t is java.io.IOException) com.andmx.llm.networkRestriction() else null
                lastError = listOfNotNull(restriction?.let { tr(it) }, t.message ?: tr("请求失败")).joinToString(" · ")
                lastModelError = lastError
                if (committed || t is com.andmx.llm.HttpStatusException) return null
                false
            }
            if (gotContent && message != null) {
                lastModelError = null
                return streamUsage?.let { u -> message!!.copy(tokenUsage = u) } ?: message
            }
            // Empty reply on first attempt: retry once (possibly a lost first chunk).
            if (gotContent && message == null && attempt == 0) continue
            if (attempt < maxRetries) {
                val delayMs = 1000L shl attempt
                emit(AgentEvent.Retrying(attempt + 1, maxRetries, delayMs))
                kotlinx.coroutines.delay(delayMs)
            }
        }
        if (lastError != null) lastModelError = lastError
        return null
    }

    /**
     * Drop the oldest non-system messages (keeping the most recent [keepRecent])
     * as a last-resort context release when compaction fails. Returns the count
     * removed. Never touches system messages or the recent window.
     */
    private fun dropOldestNonSystem(keepRecent: Int): Int {
        if (history.size <= keepRecent + 1) return 0
        val systemEnd = history.indexOfLast { it.role == "system" } + 1
        val removable = history.subList(systemEnd, history.size - keepRecent)
        val count = removable.size
        if (count <= 0) return 0
        removable.clear()
        return count
    }

    /**
     * Cap a tool output fed back into history, keeping head and tail around an
     * elision marker when it exceeds [historyToolOutputLimit].
     */
    private fun trimToolOutput(toolName: String, output: String): String {
        if (output.isEmpty()) return ResultBudget.emptyOutput(toolName)
        val declared = toolsByName[toolName]?.maxOutputBytes?.takeIf { it > 0 }
        // ToolSearch 的返回值就是被加载的 schema 本身；按普通历史输出截到 8k
        // 会让「已加载」变成假话，模型拿到的仍是残页。
        val cap = if (toolName == ToolSearchRegistry.TOOL_SEARCH_NAME) {
            declared ?: ResultBudget.DEFAULT_MAX_MODEL_BYTES
        } else {
            minOf(historyToolOutputLimit, declared ?: ResultBudget.DEFAULT_MAX_MODEL_BYTES)
        }
        val originalBytes = output.toByteArray(Charsets.UTF_8).size
        if (originalBytes <= cap) return output
        val path = spillToolArtifact(toolName, output)
        if (path != null) return ResultBudget.persistedEnvelope(output, originalBytes, path)
        return ResultBudget.apply(output, cap)
    }

    private fun spillToolArtifact(toolName: String, output: String): String? = attempt {
        val dir = java.io.File(System.getProperty("java.io.tmpdir"), "andmx-tool-artifacts")
        dir.mkdirs()
        val safe = toolName.replace(Regex("[^A-Za-z0-9._-]"), "_").ifBlank { "tool" }
        val file = java.io.File(dir, "$safe-${System.nanoTime()}.txt")
        file.writeText(output)
        file.absolutePath
    }.getOrNull()

    private fun stripContinuationPrompts() {
        history.removeAll { OutputTokenContinuation.isContinuationMessage(it.role, it.content) }
    }

    private fun cleanupOrphanToolCalls() {
        if (history.isEmpty()) return
        val last = history.last()
        val orphanCalls = last.toolCalls.orEmpty().filter { call ->
            history.none { it.role == "tool" && it.toolCallId == call.id }
        }
        if (orphanCalls.isNotEmpty()) {
            orphanCalls.forEach { call ->
                history += ApiMessage(
                    role = "tool",
                    content = "_[执行被中断,未拿到结果]_",
                    toolCallId = call.id,
                    name = call.function.name,
                )
            }
        }
    }

    private fun toolErrorType(output: String): String = when {
        output.contains("timed out") -> "tool_timeout"
        output.startsWith("已被拒绝") || output.startsWith("执行已被取消") || output.startsWith("无法获得执行授权") -> "permission_denied"
        else -> "tool_execution_failed"
    }

    private fun parseArgs(raw: String): JsonObject = attempt {
        json.parseToJsonElement(raw).jsonObject
    }.getOrElse { JsonObject(emptyMap()) }

    /** Budget/telemetry name after a DeferredToolCall is unwrapped to its target. */
    private fun resolvedToolName(call: com.andmx.llm.ApiToolCall): String {
        if (call.function.name != ToolSearchRegistry.DEFERRED_TOOL_CALL_NAME) return call.function.name
        val args = parseArgs(call.function.arguments)
        return (args["name"] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }
            ?: call.function.name
    }

    private fun displayToolCall(call: com.andmx.llm.ApiToolCall): com.andmx.llm.ApiToolCall {
        if (call.function.name != ToolSearchRegistry.DEFERRED_TOOL_CALL_NAME) return call
        return when (val target = resolveCallTarget(call)) {
            is CallTarget.Resolved -> target.call
            else -> call
        }
    }

    private suspend fun timedExecuteToolCall(
        call: com.andmx.llm.ApiToolCall,
        validation: Boolean = false,
    ): Pair<ToolResult, Long> {
        val t0 = System.nanoTime()
        val r = executeToolCall(call, validation)
        return r to (System.nanoTime() - t0) / 1_000_000
    }

    private sealed interface CallTarget {
        data class Resolved(
            val tool: Tool,
            val call: com.andmx.llm.ApiToolCall,
            val args: JsonObject,
        ) : CallTarget

        data class Failed(val message: String) : CallTarget
    }

    /**
     * Resolve the effective tool for one model call. A DeferredToolCall is
     * unwrapped here so approval, hooks, deadlines and output budgets all see
     * the target tool — the control wrapper never becomes the thing that runs.
     */
    private fun resolveCallTarget(call: com.andmx.llm.ApiToolCall): CallTarget {
        val registry = toolSearch
        if (call.function.name != ToolSearchRegistry.DEFERRED_TOOL_CALL_NAME) {
            val tool = toolsByName[call.function.name]
                ?: return CallTarget.Failed("未知工具: ${call.function.name}")
            if (registry != null && registry.isEnabled() && tool.shouldDefer) {
                return CallTarget.Failed(
                    "${tool.name} is deferred: its schema is not loaded. Use " +
                        "${ToolSearchRegistry.TOOL_SEARCH_NAME} with query \"select:${tool.name}\" first, " +
                        "then call it through ${ToolSearchRegistry.DEFERRED_TOOL_CALL_NAME}.",
                )
            }
            return CallTarget.Resolved(tool, call, parseArgs(call.function.arguments))
        }
        if (registry == null || !registry.isEnabled()) {
            return CallTarget.Failed("DeferredToolCall is not enabled for this request.")
        }
        val wrapper = parseArgs(call.function.arguments)
        val targetName = (wrapper["name"] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
        if (targetName.isEmpty()) {
            return CallTarget.Failed(
                "DeferredToolCall requires `name` to be the exact name of a deferred tool.",
            )
        }
        val target = registry.resolveDeferred(targetName)
        if (target == null) {
            val known = toolsByName[targetName]
            return CallTarget.Failed(
                if (known != null && !known.shouldDefer) {
                    "$targetName is a resident tool; call it directly instead of through DeferredToolCall."
                } else {
                    "No deferred tool named $targetName is available. Use " +
                        "${ToolSearchRegistry.TOOL_SEARCH_NAME} to find it."
                },
            )
        }
        if (!registry.isDiscovered(targetName)) {
            return CallTarget.Failed(
                "The schema for $targetName is not loaded. Use ${ToolSearchRegistry.TOOL_SEARCH_NAME} " +
                    "with query \"select:$targetName\" first.",
            )
        }
        val input = when (val raw = wrapper["input"]) {
            null -> JsonObject(emptyMap())
            is JsonObject -> raw
            else -> return CallTarget.Failed("DeferredToolCall `input` must be a JSON object.")
        }
        val targetCall = com.andmx.llm.ApiToolCall(
            id = call.id,
            type = call.type,
            function = com.andmx.llm.ApiFunctionCall(target.name, input.toString()),
        )
        return CallTarget.Resolved(target, targetCall, input)
    }

    /** Execute a single tool call: PRE_TOOL_USE hook → approval → run → POST_TOOL_USE hook. */
    private suspend fun executeToolCall(call: com.andmx.llm.ApiToolCall, validation: Boolean = false, batch: Boolean = false): ToolResult {
        com.andmx.workspace.TaskWorkspace.current()?.verify()
        if (call.function.name in hiddenTools()) {
            return ToolResult(TurnToolGate.denial(call.function.name), isError = true)
        }
        val target = when (val resolved = resolveCallTarget(call)) {
            is CallTarget.Failed -> return ToolResult(resolved.message, isError = true)
            is CallTarget.Resolved -> resolved
        }
        val tool = target.tool
        if (reviewOnly && !reviewTool(tool)) return ToolResult("本次独立复核仅允许读取、搜索文件", isError = true)
        val dispatched = target.call
        if (!tool.readOnly) {
            val args = dispatched.function.arguments
            val blocked = replayGuard?.blocked(tool.name, args) ?: offlineGuard?.blocked(tool.name, args)
            if (blocked != null) return ToolResult(blocked, isError = true)
        }

        // ── PRE_TOOL_USE: hooks may block or modify args ──
        val preCtx = com.andmx.agent.hooks.HookSystem.HookContext(
            toolName = dispatched.function.name,
            toolArgs = DeviceInputPrivacy.preview(dispatched.function.name, dispatched.function.arguments),
        )
        val pre = hooks?.runEvent(com.andmx.agent.hooks.HookSystem.HookEvent.PRE_TOOL_USE, preCtx)
            ?: com.andmx.agent.hooks.HookSystem.HookResult(com.andmx.agent.hooks.HookSystem.HookDecision.CONTINUE)
        if (pre.decision == com.andmx.agent.hooks.HookSystem.HookDecision.BLOCK) {
            return ToolResult("被 hook 拦截: ${pre.message.orEmpty()}", isError = true)
        }
        val effectiveArgs = if (pre.decision == com.andmx.agent.hooks.HookSystem.HookDecision.MODIFY && pre.modifiedInput != null) {
            parseArgs(pre.modifiedInput!!)
        } else {
            target.args
        }

        if (batch && (!ReadProgram.allowed(tool.name, effectiveArgs) && tool !is WebFetchTool || !tool.readOnly && tool !is GitTool ||
                effectiveArgs != target.args || tool.destructive || tool.requiresUserInteraction)) {
            return ToolResult("Read program refused a changed or non-query operation", isError = true)
        }
        if (validation && effectiveArgs != parseArgs(dispatched.function.arguments)) {
            return ToolResult("Validation command arguments were changed by a hook; verification refused.", isError = true)
        }
        val machine = activeMachine.takeUnless { batch }
        val phase = machine?.state?.phase
        val canAsk = phase == com.andmx.agent.turn.TurnPhase.SCHEDULING_TOOLS ||
            phase == com.andmx.agent.turn.TurnPhase.EXECUTING_TOOLS
        if (machine != null && canAsk) {
            machine.requestPermission(call.id)
            sessionEvents?.invoke(
                com.andmx.data.session.SessionEventType.PERMISSION_REQUESTED,
                buildJsonObject { put("id", call.id); put("name", dispatched.function.name) },
            )
        }
        val outcome = if (batch) batchApproval.withLock { approve(tool, effectiveArgs) } else approve(tool, effectiveArgs)
        val allowed = outcome is ApprovalOutcome.AllowedOnce
        if (machine != null && machine.state.phase == com.andmx.agent.turn.TurnPhase.AWAITING_PERMISSION) {
            machine.resolvePermission(call.id, allowed)
            sessionEvents?.invoke(
                if (allowed) {
                    com.andmx.data.session.SessionEventType.PERMISSION_RESOLVED
                } else {
                    com.andmx.data.session.SessionEventType.PERMISSION_DENIED
                },
                buildJsonObject { put("id", call.id); put("name", dispatched.function.name) },
            )
            machine.startToolExecution()
        }
        if (!allowed) {
            return ToolResult(ApprovalOutcome.denialText(outcome), isError = true)
        }
        val raw = if (validation) {
            kotlinx.coroutines.withTimeoutOrNull(120_000L) { invokeTool(tool, dispatched, effectiveArgs) }
                ?: ToolResult("Validation command timed out after 120000ms", isError = true)
        } else invokeTool(tool, dispatched, effectiveArgs, batch)
        // ── POST_TOOL_USE: hooks may rewrite the output ──
        val postCtx = com.andmx.agent.hooks.HookSystem.HookContext(
            toolName = dispatched.function.name,
            toolArgs = DeviceInputPrivacy.preview(dispatched.function.name, dispatched.function.arguments),
            toolOutput = raw.output,
        )
        val post = hooks?.runEvent(com.andmx.agent.hooks.HookSystem.HookEvent.POST_TOOL_USE, postCtx)
        // 上游 PostToolUseFailure：失败结果走独立事件
        if (raw.isError) {
            hooks?.runEvent(
                com.andmx.agent.hooks.HookSystem.HookEvent.POST_TOOL_USE_FAILURE,
                postCtx,
            )
        }
        val settled = if (post?.decision == com.andmx.agent.hooks.HookSystem.HookDecision.MODIFY && post.modifiedOutput != null) {
            raw.copy(output = post.modifiedOutput!!)
        } else {
            raw
        }
        return applyStopTurn(tool, settled)
    }

    /**
     * Run the tool body under the deadline the tool declares for itself.
     *
     * A tool that throws becomes an error result, but a cancellation that did
     * not come from this deadline propagates: reporting a stopped turn as a
     * tool failure would let the loop keep stepping after the user asked it to
     * stop, and would look to the model like a command error it should retry.
     */
    private suspend fun invokeTool(tool: Tool, call: com.andmx.llm.ApiToolCall, args: JsonObject, batch: Boolean = false): ToolResult =
        ToolTimeout.withDeadline(
            timeoutMs = tool.resolveTimeoutMs(args),
            onTimeout = { ToolResult(ToolTimeout.errorText(it), isError = true) },
        ) {
            try {
                com.andmx.workspace.WorkspaceMutations.run(tool.name) {
                    if (batch && tool is ReadFileTool) tool.query(args)
                    else if (batch && tool is GitTool) tool.query(args)
                    else if (tool is ExecutionAwareTool) tool.execute(call.id, args)
                    else tool.execute(args)
                }
            } catch (c: kotlinx.coroutines.CancellationException) {
                throw c
            } catch (t: Exception) {
                ToolResult("工具异常: ${t.message}", isError = true)
            }
        }

    private fun applyStopTurn(tool: Tool, result: ToolResult): ToolResult {
        if (result.isError || !tool.stopTurnOnSuccess) return result
        return result.copy(stopTurn = true)
    }

    /**
     * Feed one settled call to the repeat guard. Denied and failed calls reach
     * this too, which is the point: repeating a call that keeps being refused
     * is the loop most worth breaking.
     *
     * The reminder is a system message, so it corrects the model without adding
     * another card to a phone-sized transcript.
     */
    private fun noteRepeat(call: com.andmx.llm.ApiToolCall) {
        val reminder = repeatGuard.onCall(call.function.name, call.function.arguments) ?: return
        history += ApiMessage(role = "system", content = reminder)
    }

    companion object {
        const val META_USER_REMINDER_PREFIX = ContextBreakdown.META_USER_REMINDER_PREFIX

        const val MAX_PARALLEL_TOOL_CALLS = ToolScheduler.DEFAULT_MAX_CONCURRENCY
        const val MAX_OUTPUT_TOKEN_CONTINUATIONS = OutputTokenContinuation.MAX
        const val OUTPUT_TOKEN_CONTINUE_PROMPT = OutputTokenContinuation.PROMPT

        val DEFAULT_SYSTEM_PROMPT: String =
            com.andmx.agent.runtime.AgentPrompts.IDENTITY + "\n\n" +
                com.andmx.agent.runtime.AgentPrompts.CORE + "\n\n" +
                com.andmx.agent.runtime.AgentPrompts.CRAFT
    }
}

internal fun toolScheduleDependency(callId: String, toolName: String, tool: Tool?): ToolDependency =
    ToolDependency(
        toolCallId = callId,
        toolName = toolName,
        readOnly = tool?.readOnly,
        destructive = tool?.destructive,
        concurrentSafe = tool?.concurrentSafe,
        sideEffectScope = tool?.sideEffectScope,
    )
