package com.andmx.ui2.chat

import com.andmx.ui2.settings.tr

import com.andmx.agent.CustomCommandExpander
import com.andmx.agent.GoalAction
import com.andmx.agent.GoalStatus
import com.andmx.agent.SlashCommands
import com.andmx.agent.SlashResult
import com.andmx.agent.WorkflowPrompt
import com.andmx.agent.ApprovalMode

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.andmx.agent.plugins.SkillInstaller
import com.andmx.agent.plugins.PluginSystem
import com.andmx.agent.plugins.BuiltinPluginSeeder
import com.andmx.data.ConversationRepository
import com.andmx.exec.files.GuestFs
import com.andmx.llm.provider.ProviderDefinition
import com.andmx.llm.provider.ReasoningConfig
import com.andmx.settings.ProviderSettings
import com.andmx.settings.ProviderStore
import com.andmx.settings.SettingsStore
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import com.andmx.llm.VideoAttachment
import com.andmx.llm.VideoAttachments
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

/** 执行期增量输出的 UI 上限；Final 结果会覆盖成完整内容。 */
private const val MAX_LIVE_TOOL_OUTPUT_CHARS = 64_000

@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class ChatViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
) : ViewModel() {

    private val controller = ChatController.get(context)
    private val settingsStore = SettingsStore(context)
    private val providerStore = ProviderStore(context)
    private val repo = ConversationRepository(context)
    private val gitBaseline = com.andmx.workspace.GitBaseline(context, worktreeProvider = { activeWorktree.value })
    private val projectManager = com.andmx.workspace.ProjectManager(context)
    private val commitMessageGenerator = com.andmx.workspace.CommitMessageGenerator()
    private val remoteStore = com.andmx.workspace.RemoteWorkspaceStore(context)

    private val _messages = MutableStateFlow<List<ChatMessage>>(emptyList())
    val messages: StateFlow<List<ChatMessage>> = _messages.asStateFlow()

    private val _toolCalls = MutableStateFlow<List<ToolCall>>(emptyList())
    val toolCalls: StateFlow<List<ToolCall>> = _toolCalls.asStateFlow()

    private val _reasonings = MutableStateFlow<List<ReasoningItem>>(emptyList())
    val reasonings: StateFlow<List<ReasoningItem>> = _reasonings.asStateFlow()
    private var currentReasoningId: String? = null
    private val currentReasoningText = StringBuilder()
    val liveReasoning = StreamingDraft(viewModelScope)

    private val _approvals = MutableStateFlow<List<ApprovalItem>>(emptyList())
    val approvals: StateFlow<List<ApprovalItem>> = _approvals.asStateFlow()

    val subAgents: StateFlow<List<ChatController.SubAgentUi>> = controller.subAgents
    val mcpStatus: StateFlow<List<com.andmx.mcp.McpManager.Connected>> = controller.mcpStatus
    val tokenUsage: StateFlow<ChatController.TokenUsageUi> = controller.tokenUsage
    val goal: StateFlow<com.andmx.agent.ConversationGoal> = controller.goal
    val ambient = controller.ambient


    private val _contextTokens = MutableStateFlow(0)
    val contextTokens: StateFlow<Int> = _contextTokens.asStateFlow()
    private val _contextWindow = MutableStateFlow(128_000)
    val contextWindow: StateFlow<Int> = _contextWindow.asStateFlow()

    /** 上下文来源分解（ZCode chat.contextUsage.breakdown 对齐）。 */
    val contextBreakdown: StateFlow<List<ChatController.ContextBreakdownItem>> = controller.contextBreakdown

    data class CompactNotice(val running: Boolean, val text: String)

    private val _compactNotice = MutableStateFlow<CompactNotice?>(null)
    val compactNotice: StateFlow<CompactNotice?> = _compactNotice.asStateFlow()
    private val compactJobs = mutableMapOf<Long, Job>()
    private val compactJob get() = compactJobs[_currentConversationId.value]
    val runningConversationIds: StateFlow<Set<Long>> = controller.runningIds

    private val _subAgentItems = MutableStateFlow<List<SubAgentItem>>(emptyList())
    val subAgentItems: StateFlow<List<SubAgentItem>> = _subAgentItems.asStateFlow()

    /** Goal 完成度验证时间线（ZCode goalVerifications 对齐）。 */
    private val _goalVerifications = MutableStateFlow<List<GoalVerifyItem>>(emptyList())
    val goalVerifications: StateFlow<List<GoalVerifyItem>> = _goalVerifications.asStateFlow()


    val pendingApprovals = controller.pendingApprovals
    val planSteps: StateFlow<List<com.andmx.agent.UpdatePlanTool.PlanStep>> = controller.planSteps


    private val _isLoading = MutableStateFlow(false)
    val isLoading: StateFlow<Boolean> = _isLoading.asStateFlow()
    private var followupMode: String = "queue"

    private val _error = MutableStateFlow<String?>(null)
    val error: StateFlow<String?> = _error.asStateFlow()
    private val _retryStatus = MutableStateFlow<String?>(null)
    val retryStatus: StateFlow<String?> = _retryStatus.asStateFlow()

    /** 工作区名（项目目录名），跟随 hostPath 变化。 */
    val projectName: StateFlow<String> =
        projectManager.hostPath.map { projectManager.projectName }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), projectManager.projectName)

    val hostPath: StateFlow<String?> = projectManager.hostPath
    val workspaceKind: StateFlow<com.andmx.workspace.WorkspaceKind> = projectManager.workspaceKind
    val isRemoteWorkspace: Boolean get() = projectManager.isRemote

    fun previewFileExists(path: String): Boolean = controller.previewFileExists(path)
    val remoteProfiles: StateFlow<List<com.andmx.workspace.RemoteWorkspaceSpec>> = remoteStore.profiles
    val activeRemoteId: StateFlow<String?> = remoteStore.activeRemoteId

    /** 当前工作区的 git 信息（分支、变更等）；非 git 仓库时为 null。 */
    private val _gitInfo = MutableStateFlow<com.andmx.workspace.GitBaseline.GitInfo?>(null)
    val gitInfo: StateFlow<com.andmx.workspace.GitBaseline.GitInfo?> = _gitInfo.asStateFlow()

    private val _pendingYoloConfirmation = MutableStateFlow(false)
    val pendingYoloConfirmation: StateFlow<Boolean> = _pendingYoloConfirmation.asStateFlow()

    private val _queue = MutableStateFlow<List<QueuedMessage>>(emptyList())
    val queue: StateFlow<List<QueuedMessage>> = _queue.asStateFlow()

    /** 队列暂停原因（ZCode 对齐：停止/出错后队列不丢，等用户手动继续）。 */
    enum class QueuePause { NONE, STOPPED, ERROR }

    private data class TaskQueue(val items: List<QueuedMessage>, val pause: QueuePause)
    private val backgroundQueues = java.util.concurrent.ConcurrentHashMap<Long, TaskQueue>()
    private val _queuePaused = MutableStateFlow(QueuePause.NONE)
    val queuePaused: StateFlow<QueuePause> = _queuePaused.asStateFlow()

    /** turnSteer：运行中注入当前轮的引导消息（null = 无待引导）。 */
    private val _steeringMessage = MutableStateFlow<String?>(null)
    val steeringMessage: StateFlow<String?> = _steeringMessage.asStateFlow()

    /** 输入区上下文 chips（@ / # 等）。 */
    private val referenceDrafts = mutableMapOf<Long, List<ContextChip>>()
    private val attachmentDrafts = mutableMapOf<Long, androidx.compose.runtime.MutableState<List<Attachment>>>()
    internal fun attachmentDraft(id: Long) = attachmentDrafts.getOrPut(id) {
        androidx.compose.runtime.mutableStateOf(emptyList())
    }

    private val _contextChips = MutableStateFlow<List<ContextChip>>(emptyList())
    val contextChips: StateFlow<List<ContextChip>> = _contextChips.asStateFlow()

    /** 供 # 联想的最近会话。 */
    val recentConversations: StateFlow<List<ConversationPick>> =
        repo.observeConversations()
            .map { list ->
                list.take(30).map { c ->
                    ConversationPick(
                        id = c.id,
                        title = c.title.ifBlank { tr("未命名会话") },
                        subtitle = c.project.takeIf { it.isNotBlank() }.orEmpty(),
                    )
                }
            }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /** 供 $ 联想的已安装技能（读取 guest 文件系统）。 */
    private val _skills = MutableStateFlow<List<SkillInstaller.InstalledSkill>>(emptyList())
    val skills: StateFlow<List<SkillInstaller.InstalledSkill>> = _skills.asStateFlow()

    private val _pluginSlashSpecs = MutableStateFlow<List<SlashCommands.Spec>>(emptyList())
    val pluginSlashSpecs: StateFlow<List<SlashCommands.Spec>> = _pluginSlashSpecs.asStateFlow()

    private val _customSlashSpecs = MutableStateFlow<List<SlashCommands.Spec>>(emptyList())
    val customSlashSpecs: StateFlow<List<SlashCommands.Spec>> = _customSlashSpecs.asStateFlow()

    /** 供 @ 联想的子代理目录（内置 + 用户自定义，含启用态）。 */
    val subAgentCatalog: StateFlow<List<com.andmx.settings.CustomSubAgent>> =
        combine(settingsStore.customSubAgents, settingsStore.subagentState) { agents, state ->
            com.andmx.agent.multi.SubagentCatalog.listAll(agents, state)
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())
    private val skillInstaller = SkillInstaller(GuestFs(context))

    /** 供应商列表 + 当前选中设置（Composer 配置链）。 */
    data class ComposerConfig(
        val settings: ProviderSettings = ProviderSettings(),
        val providers: List<ProviderDefinition> = emptyList(),
        val primary: ProviderDefinition? = null,
    ) {
        val modelLabel: String
            get() {
                val mid = settings.model
                if (mid.isBlank()) return ""
                val p = providers.firstOrNull { it.enabled && it.id == settings.activeProviderId } ?: primary
                val display = p?.models?.get(mid)?.displayName?.takeIf { it.isNotBlank() }
                return display ?: mid
            }

        val reasoning: ReasoningConfig?
            get() {
                val mid = settings.model
                val p = providers.firstOrNull { it.enabled && it.id == settings.activeProviderId }
                    ?: primary
                    ?: providers.firstOrNull { it.models.containsKey(mid) }
                return p?.models?.get(mid)?.reasoning
            }

        val reasoningEffort: String get() = reasoning?.selectedLevel(settings.reasoningEffort) ?: "off"

        val execMode: ExecMode get() = ExecMode.from(settings.approvalMode)

        val supportsVideo: Boolean
            get() {
                val provider = providers.firstOrNull { it.id == settings.activeProviderId && it.enabled } ?: primary
                return provider != null && settings.model.isNotBlank() && VideoAttachments.supportedBy(provider, settings.model)
            }

        fun videoError(videos: List<VideoAttachment>): String? = when {
            videos.isEmpty() -> null
            !supportsVideo -> tr("当前模型或接口不支持视频附件。请选择支持视频的模型。")
            videos.sumOf { it.bytes } > VideoAttachments.MAX_REQUEST_BYTES -> tr("每条消息最多 20 MiB 视频")
            videos.any { !VideoAttachments.isAvailable(it) } -> tr("视频附件已失效，请重新添加。")
            else -> null
        }
    }

    internal val activeExecutionMode = controller.activeExecutionMode

    val composerConfig: StateFlow<ComposerConfig> =
        combine(
            settingsStore.settings,
            providerStore.providers,
            providerStore.primary,
        ) { settings, providers, primary ->
            ComposerConfig(settings = settings, providers = providers, primary = primary)
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), ComposerConfig())

    /** 当前会话 id，UI 据此高亮侧边栏选中项。0 表示尚未落库。 */
    private val _currentConversationId = MutableStateFlow(0L)
    val currentConversationId: StateFlow<Long> = _currentConversationId.asStateFlow()
    private val _restoringConversation = MutableStateFlow(false)
    val restoringConversation: StateFlow<Boolean> = _restoringConversation.asStateFlow()
    private var conversationLoadJob: Job? = null

    @OptIn(ExperimentalCoroutinesApi::class)
    val conversationTitle: StateFlow<String> = _currentConversationId.flatMapLatest { id ->
        if (id > 0L) repo.observeConversation(id).map { it?.title.orEmpty() }
        else kotlinx.coroutines.flow.flowOf("")
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), "")

    @OptIn(ExperimentalCoroutinesApi::class)
    val backgroundTasks: StateFlow<List<com.andmx.agent.BackgroundTasks.Snapshot>> =
        _currentConversationId.flatMapLatest { id ->
            if (id > 0L) controller.backgroundTasks(id)
            else kotlinx.coroutines.flow.flowOf(emptyList())
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    fun stopBackgroundTask(taskId: String) {
        val id = _currentConversationId.value
        if (id > 0L) controller.stopBackgroundTask(id, taskId)
    }

    fun backgroundTaskOutput(taskId: String): String? {
        val id = _currentConversationId.value
        return if (id > 0L) controller.backgroundTaskOutput(id, taskId) else null
    }

    private var processSortCursor = 0L
    private var streamingMessageId = 0L
    private var contextUsageJob: Job? = null
    private val currentAssistantText = StringBuilder()
    val liveAssistant = StreamingDraft(viewModelScope)
    private var pendingEditMessageId: Long? = null
    private val _editingMessageId = MutableStateFlow<Long?>(null)
    val editingMessageId: StateFlow<Long?> = _editingMessageId.asStateFlow()
    // Turn 指标采集（dsh StatsLine 对齐）：每个 turn 的起点/首 token/终点。
    private val _lastTurnMetrics = MutableStateFlow<TurnMetrics.Reading?>(null)
    val lastTurnMetrics: StateFlow<TurnMetrics.Reading?> = _lastTurnMetrics.asStateFlow()
    private var turnStartedAtMs = 0L
    private var turnFirstTokenAtMs = 0L
    private var turnUsageBaselineOutput = 0
    private var turnUsageBaselineTotal = 0
    private var turnEndedAtMs = 0L
    private var turnStepCount = 0

    /** 切换到指定会话：更新当前 id + 加载历史消息到 messages。 */
    val lastBrowserUrl = _currentConversationId.flatMapLatest { id ->
        if (id > 0L) repo.observeConversation(id).map { it?.browserUrl.orEmpty() }
        else kotlinx.coroutines.flow.flowOf("")
    }.stateIn(viewModelScope, SharingStarted.Eagerly, "")

    fun rememberBrowserUrl(conversationId: Long, url: String) {
        if (conversationId > 0L) viewModelScope.launch { repo.setBrowserUrl(conversationId, url) }
    }

    val activeWorktree = _currentConversationId.flatMapLatest { id ->
        if (id > 0L) repo.observeConversation(id).map { row ->
            row?.let { com.andmx.workspace.LocalWorktree.restore(it.project, it.worktreePath) }
        } else kotlinx.coroutines.flow.flowOf(null)
    }.stateIn(viewModelScope, SharingStarted.Eagerly, null)

    val interruptions = repo.observeConversations().map { tasks ->
        tasks.filter { it.taskStatus == "interrupted" }.map { task ->
            InterruptedTurn(task.id, task.title, task.pendingTools, task.dispatchJson.isNotBlank())
        }
    }.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    val answerVersions = _currentConversationId.flatMapLatest { repo.versions(it) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    fun resolveInterrupted(id: Long, restore: Boolean) {
        viewModelScope.launch {
            val task = repo.conversation(id) ?: return@launch
            if (id != _currentConversationId.value || controller.isTurnRunning(id)) return@launch
            val item = task.dispatchJson.takeIf { it.isNotBlank() }?.let {
                runCatching { kotlinx.serialization.json.Json.decodeFromString<QueuedMessage>(it) }.getOrNull()
            }
            if (restore && item == null) return@launch
            val recovered = if (restore) listOfNotNull(item) + _queue.value else _queue.value
            if (!repo.acknowledge(id, if (restore) kotlinx.serialization.json.Json.encodeToString(recovered) else null)) return@launch
            if (_currentConversationId.value == id) {
                _queue.value = recovered
                pauseQueue(QueuePause.STOPPED)
                _error.value = null
            } else backgroundQueues[id] = TaskQueue(recovered, QueuePause.STOPPED)
        }
    }

    private var observation: Job? = null

    private suspend fun observeHistory(id: Long): List<com.andmx.data.MessageEntity> {
        val channel = kotlinx.coroutines.channels.Channel<ChatEvent>(kotlinx.coroutines.channels.Channel.UNLIMITED)
        val live = controller.liveTurns
        while (true) {
            val revision = live.revision()
            val rows = repo.messages(id)
            currentCoroutineContext().ensureActive()
            val seed = live.attach(id, revision, channel) ?: continue
            val boundary = (seed.firstOrNull() as? ChatEvent.UserMessage)?.promptId
            observation = viewModelScope.launch(start = CoroutineStart.UNDISPATCHED) {
                try {
                    _restoringConversation.first { !it }
                    for (event in seed) handleSideEvent(event)
                    for (event in channel) {
                        if (_currentConversationId.value != id) break
                        handleSideEvent(event)
                    }
                } finally {
                    live.detach(id, channel)
                }
            }
            return if (boundary == null) rows else rows.takeWhile { it.id < boundary }
        }
    }

    fun switchToConversation(id: Long) {
        if (id == _currentConversationId.value) return
        cancelYoloMode()
        val oldId = _currentConversationId.value
        if (_contextChips.value.isNotEmpty()) referenceDrafts[oldId] = _contextChips.value
        _contextChips.value = referenceDrafts.remove(id).orEmpty()
        if (attachmentDrafts[oldId]?.value.isNullOrEmpty()) attachmentDrafts.remove(oldId)
        // 队列属于当前 task；切走前落盘，切回时再从该 task 读取。
        if (_queue.value.isNotEmpty()) backgroundQueues[oldId] = TaskQueue(_queue.value, _queuePaused.value)
        val savedQueue = backgroundQueues.remove(id)
        liveAssistant.reset()
        liveReasoning.reset()
        outputFlush?.cancel()
        outputBuffers.clear()
        observation?.cancel()
        conversationLoadJob?.cancel()
        _restoringConversation.value = true
        _fileRewindOpen.value = false
        _rewindResult.value = null
        _queue.value = savedQueue?.items.orEmpty()
        _recoverableQueue.value = emptyList()
        _steeringMessage.value = null
        _queuePaused.value = savedQueue?.pause ?: QueuePause.NONE
        _compactNotice.value = null
        if (_currentConversationId.value != id) _lastTurnMetrics.value = null
        _currentConversationId.value = id
        com.andmx.workspace.ChangeTracker.load(id)
        _isLoading.value = controller.isTurnRunning(id)
        viewModelScope.launch { runCatching { repo.setUnreadAt(id, null) } }
        currentAssistantText.clear()
        streamingMessageId = 0L
        pendingEditMessageId = null
        _editingMessageId.value = null
        _messages.value = emptyList()
        _toolCalls.value = emptyList()
        _reasonings.value = emptyList()
        currentReasoningId = null
        currentReasoningText.clear()
        _approvals.value = emptyList()
        _subAgentItems.value = emptyList()
        _goalVerifications.value = emptyList()
        _error.value = null
        conversationLoadJob = viewModelScope.launch {
            try {
                if (savedQueue == null) loadQueueFor(id)
                val history = observeHistory(id)
                ensureActive()
                val msgs = mutableListOf<ChatMessage>()
                val tools = mutableListOf<ToolCall>()
                val subItems = mutableListOf<SubAgentItem>()
                val reasonings = mutableListOf<ReasoningItem>()
                for (msg in history) {
                    when (msg.role) {
                        "user" -> msgs += ChatMessage(
                            id = msg.id,
                            role = "user",
                            content = msg.content,
                            sortKey = msg.createdAt,
                            createdAt = msg.createdAt,
                            imageUrls = decodeImageUrls(msg.imageUrlsJson).orEmpty(),
                        )
                        "assistant" -> msgs += ChatMessage(
                            id = msg.id,
                            role = "assistant",
                            content = msg.content,
                            sortKey = msg.createdAt,
                            isProcess = false,
                            createdAt = msg.createdAt,
                            completedAt = msg.createdAt,
                            feedback = msg.feedback,
                        )
                        "tool" -> {
                            tools += ToolCall(
                                id = "hist-${msg.id}",
                                name = msg.toolName ?: "tool",
                                args = com.andmx.agent.DeviceInputPrivacy.preview(msg.toolName, msg.toolArgs),
                                output = if (msg.toolName == "computer" && msg.content.startsWith("已输入文本:")) tr("已输入文本") else msg.content,
                                isRunning = false,
                                isError = msg.toolError,
                                sortKey = msg.createdAt,
                                imageUrls = decodeImageUrls(msg.imageUrlsJson),
                            )
                            if (msg.toolName in setOf("spawn_agent", "multi_agent", "Agent", "Task", "TaskOutput", "TaskStop")) {
                                val task = runCatching {
                                    val el = kotlinx.serialization.json.Json.parseToJsonElement(msg.toolArgs)
                                    (el as? kotlinx.serialization.json.JsonObject)
                                        ?.get("task")
                                        ?.let { (it as? kotlinx.serialization.json.JsonPrimitive)?.content }
                                }.getOrNull().orEmpty().ifBlank { msg.toolName ?: tr("子代理") }
                                subItems += SubAgentItem(
                                    id = "hist-sub-${msg.id}",
                                    task = task,
                                    state = if (msg.toolError) "FAILED" else "COMPLETED",
                                    result = msg.content,
                                    sortKey = msg.createdAt,
                                )
                            }
                        }
                        "reasoning" -> reasonings += ReasoningItem(
                            id = "hist-think-${msg.id}",
                            content = msg.content,
                            isStreaming = false,
                            sortKey = msg.createdAt,
                        )
                        "compact" -> msgs += ChatMessage(
                            id = msg.id,
                            role = "compact",
                            content = msg.content,
                            sortKey = msg.createdAt,
                            createdAt = msg.createdAt,
                            completedAt = msg.createdAt,
                        )
                    }
                }
                val annotated = annotateProcessMessages(msgs, tools)
                _messages.value = annotated
                _toolCalls.value = tools
                _subAgentItems.value = subItems
                _reasonings.value = reasonings
                processSortCursor = (annotated.maxOfOrNull { it.sortKey } ?: 0L)
                    .coerceAtLeast(tools.maxOfOrNull { it.sortKey } ?: 0L)
                    .coerceAtLeast(reasonings.maxOfOrNull { it.sortKey } ?: 0L)
                runCatching { controller.focusConversation(id) }
                ensureActive()
                refreshContextUsage()
            } catch (e: Exception) {
                ensureActive()
                _error.value = e.message ?: tr("无法恢复对话")
            } finally {
                if (isActive && _currentConversationId.value == id) _restoringConversation.value = false
            }
        }
    }

    /** 新建会话并切换过去。返回新会话 id。 */
    fun createConversation() {
        viewModelScope.launch {
            val project = projectManager.hostPath.value
                ?: projectManager.guestMountPath
            val id = repo.createConversation(project = project, title = tr("新任务"))
            switchToConversation(id)
        }
    }

    private suspend fun ensureConversationReady(): Long {
        val current = _currentConversationId.value
        if (current > 0L) {
            val existing = runCatching { repo.conversation(current) }.getOrNull()
            if (existing != null) return current
        }
        val project = projectManager.hostPath.value
            ?: projectManager.guestMountPath
        val id = repo.createConversation(project = project, title = tr("新任务"))
        controller.moveDraftExecutionMode(id)
        val waiting = if (current == 0L && _currentConversationId.value == current) _queue.value else emptyList()
        if (waiting.isNotEmpty()) {
            _queue.value = emptyList()
            backgroundQueues[id] = TaskQueue(waiting, _queuePaused.value)
            persistQueue(id, waiting)
        }
        switchToConversation(id)
        conversationLoadJob?.join()
        return id
    }

    init {
        viewModelScope.launch {
            settingsStore.customCommands.collect { commands ->
                _customSlashSpecs.value = commands.map { c ->
                    SlashCommands.Spec(
                        name = "/" + c.name.removePrefix("/"),
                        desc = c.description.ifBlank { tr("自定义命令") },
                        keywords = listOf("custom", "command"),
                    )
                }
            }
        }
        viewModelScope.launch {
            var previous = emptySet<Long>()
            controller.runningIds.collect { ids ->
                val current = _currentConversationId.value
                val finished = previous - ids
                previous = ids
                _isLoading.value = current in ids
                for (id in finished) {
                    if ((id == current && _queue.value.isNotEmpty()) || backgroundQueues.containsKey(id)) {
                        viewModelScope.launch {
                            if (repo.conversation(id)?.taskStatus == "completed") drainQueue(id)
                            else if (id == _currentConversationId.value && _queuePaused.value == QueuePause.NONE) {
                                pauseQueue(QueuePause.ERROR)
                            } else {
                                backgroundQueues.computeIfPresent(id) { _, queue ->
                                    if (queue.pause == QueuePause.NONE) queue.copy(pause = QueuePause.ERROR) else queue
                                }
                            }
                        }
                    }
                }
            }
        }
        viewModelScope.launch {
            settingsStore.settings.collect { followupMode = it.interactionBehavior }
        }
        controller.setQueuedConversationIdsProvider {
            val id = _currentConversationId.value
            backgroundQueues.keys.toSet() + listOfNotNull(id.takeIf { it > 0L && _queue.value.isNotEmpty() })
        }
        viewModelScope.launch {
            _queue.collect { items ->
                val id = _currentConversationId.value
                if (id > 0L && items.isNotEmpty()) controller.noteSessionActivity(id)
            }
        }
        viewModelScope.launch {
            combine(_currentConversationId, pendingApprovals) { id, requests -> requests[id] }.collect { req ->
                if (req == null) {
                    _approvals.value = _approvals.value.map {
                        if (it.status == "pending") it.copy(status = "closed") else it
                    }
                    return@collect
                }
                if (req.conversationId != _currentConversationId.value) return@collect
                val existing = _approvals.value.map {
                    if (it.status == "pending" && it.id != req.id) it.copy(status = "closed") else it
                }
                if (existing.any { it.id == req.id }) return@collect
                _approvals.value = existing + ApprovalItem(
                    id = req.id,
                    toolName = req.toolName,
                    summary = req.summary,
                    modeLabel = req.modeLabel,
                    status = "pending",
                    sortKey = req.createdAt,
                )
            }
        }
        viewModelScope.launch {
            // 确保旧 DataStore provider 已迁移到 Room，Composer 能列出模型
            runCatching {
                providerStore.ensureSeeded(settingsStore.legacyProvider())
            }
            // 拉取已安装技能，供 $ 联想；Alpine 未就绪则保持空列表
            runCatching {
                val fs = GuestFs(context)
                BuiltinPluginSeeder.ensureSeeded(context, fs)
                val system = PluginSystem(context, fs)
                val local = runCatching { skillInstaller.listInstalled() }.getOrDefault(emptyList())
                val pluginSkills = runCatching { system.listPluginSkills(includeDisabled = false) }
                    .getOrDefault(emptyList())
                    .map {
                        SkillInstaller.InstalledSkill(
                            name = it.name,
                            path = it.path,
                            hasSkillMd = true,
                            description = it.description,
                        )
                    }
                val merged = LinkedHashMap<String, SkillInstaller.InstalledSkill>()
                local.forEach { merged[it.name.lowercase()] = it }
                pluginSkills.forEach { merged.putIfAbsent(it.name.lowercase(), it) }
                _skills.value = merged.values.toList()
                val cmds = system.listPluginCommands()
                _pluginSlashSpecs.value = cmds.map { c ->
                    SlashCommands.Spec(
                        name = "/${c.name}",
                        desc = c.description.ifBlank { "插件命令 · ${c.pluginName}" },
                        keywords = listOf(c.pluginName, "plugin", "command"),
                    )
                }
            }.onFailure {
                _skills.value = runCatching { skillInstaller.listInstalled() }.getOrDefault(emptyList())
            }
        }
        // 工作区变化时刷新 git 信息（分支指示器）
        viewModelScope.launch {
            projectManager.hostPath.collect {
                _gitInfo.value = null
                refreshGitInfo()
            }
        }
    }

    /** 刷新当前工作区的 git 信息（分支、变更）。Alpine 失败时回退到主机 .git 探测。 */
    fun refreshGitInfo() {
        viewModelScope.launch {
            _gitInfo.value = workspaceExecPath()?.let { path ->
                runCatching { gitBaseline.collectWorkspaceGitInfo(path) }
                    .getOrNull()
                    ?.takeIf { it.isRepo && it.branch.isNotBlank() }
            }
        }
    }

    /** 列出本地分支（供分支切换 UI）。 */
    suspend fun listBranches(): List<com.andmx.workspace.GitBaseline.BranchInfo> {
        val execPath = workspaceExecPath()
        if (execPath != null) {
            val fromGuest = runCatching { gitBaseline.listBranches(execPath) }.getOrDefault(emptyList())
            if (fromGuest.isNotEmpty()) return fromGuest
        }
        val host = projectManager.hostPath.value
        if (host != null && !projectManager.isRemote) {
            return runCatching { gitBaseline.listHostBranches(host) }.getOrDefault(emptyList())
        }
        return emptyList()
    }

    /** 切换或新建分支，完成后刷新 git 信息。 */
    fun checkoutBranch(name: String, create: Boolean, onDone: (Boolean, String) -> Unit) {
        switchBranch(name, create) { onDone(it.ok, it.message) }
    }

    fun switchBranch(
        name: String,
        create: Boolean,
        onDone: (com.andmx.workspace.GitBaseline.SwitchResult) -> Unit,
    ) {
        viewModelScope.launch {
            val path = workspaceExecPath()
            if (path == null) {
                onDone(
                    com.andmx.workspace.GitBaseline.SwitchResult(
                        ok = false,
                        message = tr("未选择工作区"),
                        issue = com.andmx.workspace.GitBaseline.SwitchIssue.UNKNOWN,
                    )
                )
                return@launch
            }
            val result = runCatching { gitBaseline.switchBranch(path, name, create) }
                .getOrElse {
                    com.andmx.workspace.GitBaseline.SwitchResult(
                        ok = false,
                        message = it.message ?: tr("执行失败"),
                        issue = com.andmx.workspace.GitBaseline.SwitchIssue.UNKNOWN,
                    )
                }
            if (result.ok) refreshGitInfo()
            else result.gitInfo?.let { _gitInfo.value = it }
            onDone(result)
        }
    }

    fun commitAndSwitchBranch(
        name: String,
        create: Boolean,
        message: String,
        onDone: (com.andmx.workspace.GitBaseline.SwitchResult) -> Unit,
    ) {
        viewModelScope.launch {
            val path = workspaceExecPath()
            if (path == null) {
                onDone(
                    com.andmx.workspace.GitBaseline.SwitchResult(
                        ok = false,
                        message = tr("未选择工作区"),
                        issue = com.andmx.workspace.GitBaseline.SwitchIssue.UNKNOWN,
                    )
                )
                return@launch
            }
            val result = runCatching { gitBaseline.commitAndSwitch(path, name, create, message) }
                .getOrElse {
                    com.andmx.workspace.GitBaseline.SwitchResult(
                        ok = false,
                        message = it.message ?: tr("执行失败"),
                        issue = com.andmx.workspace.GitBaseline.SwitchIssue.UNKNOWN,
                    )
                }
            if (result.ok) refreshGitInfo()
            else result.gitInfo?.let { _gitInfo.value = it }
            onDone(result)
        }
    }

    /** 选择工作区目录（侧边栏工作区选择器调用）。 */
    fun workspaceExecPath(): String? {
        activeWorktree.value?.let { return it.path }
        if (projectManager.hostPath.value == null) return null
        return if (projectManager.isRemote) {
            projectManager.currentRemoteSpec()?.remotePath?.ifBlank { null }
                ?: projectManager.hostPath.value
        } else {
            projectManager.guestMountPath
        }
    }

    fun selectProject(path: String) {

        if (path.startsWith("ssh://")) {
            val spec = projectManager.currentRemoteSpec()?.takeIf { it.workspaceUri == path }
                ?: remoteStore.profiles.value.firstOrNull { it.workspaceUri == path }
            if (spec != null) {
                projectManager.selectRemoteProject(spec)
                remoteStore.setActive(spec.id)
                return
            }
        }
        remoteStore.clearActive()
        projectManager.selectProject(path)
    }

    /** 建议的工作区根目录（供选择器快捷入口）。 */
    fun suggestedRoots(): List<String> = projectManager.suggestedRoots()

    /** 空状态工作区菜单候选：最近 + 建议根目录。 */
    fun workspaceCandidates(): List<String> = projectManager.workspaceCandidates()

    suspend fun listChangedFiles(): List<com.andmx.workspace.GitBaseline.ChangedFile> {
        val path = workspaceExecPath() ?: return emptyList()
        return runCatching { gitBaseline.listChangedFiles(path) }.getOrDefault(emptyList())
    }

    fun fileDiff(pathInRepo: String, onDone: (String) -> Unit) {
        viewModelScope.launch {
            val path = workspaceExecPath()
            if (path == null) {
                onDone(tr("未选择工作区"))
                return@launch
            }
            val diff = runCatching { gitBaseline.fileDiff(path, pathInRepo) }
                .getOrElse { it.message ?: tr("读取差异失败") }
            onDone(diff)
        }
    }

    fun hasGitConflicts(onDone: (Boolean) -> Unit) {
        viewModelScope.launch {
            val path = workspaceExecPath()
            val conflicts = if (path == null) emptyList()
            else runCatching { gitBaseline.conflictedFiles(path) }.getOrDefault(emptyList())
            onDone(conflicts.isNotEmpty())
        }
    }

    fun conflictOps(): com.andmx.ui2.files.ConflictOps {
        fun pathOrEmpty() = workspaceExecPath().orEmpty()
        return com.andmx.ui2.files.ConflictOps(
            listFiles = { gitBaseline.conflictedFiles(pathOrEmpty()) },
            readFile = { p -> gitBaseline.readConflictFileText(pathOrEmpty(), p) },
            resolveFile = { p, content -> gitBaseline.resolveFile(pathOrEmpty(), p, content) },
            markResolved = { p ->
                val result = gitBaseline.markResolved(pathOrEmpty(), p)
                refreshGitInfo()
                result
            },
            removeFile = { p ->
                val result = gitBaseline.removeResolved(pathOrEmpty(), p)
                refreshGitInfo()
                result
            },
            continueOperation = {
                val result = gitBaseline.continueOperation(pathOrEmpty())
                refreshGitInfo()
                result
            },
            operation = { gitBaseline.mergeOperation(pathOrEmpty()) },
        )
    }

    fun generateCommitMessage(
        targetBranch: String? = null,
        onDone: (Result<String>) -> Unit,
    ) {
        viewModelScope.launch {
            val path = workspaceExecPath()
            if (path == null) {
                onDone(Result.failure(IllegalStateException("未选择工作区")))
                return@launch
            }
            val settings = settingsStore.settings.firstOrNull()
            val providers = providerStore.providers.firstOrNull().orEmpty()
            val provider = providers.firstOrNull { it.id == settings?.activeProviderId && it.enabled }
                ?: providerStore.primary.firstOrNull()
            if (provider == null || settings == null || !settings.hasSelection) {
                onDone(Result.failure(IllegalStateException("请先选择模型")))
                return@launch
            }
            val files = runCatching { gitBaseline.listChangedFiles(path) }.getOrDefault(emptyList())
            val stat = runCatching { gitBaseline.diffStat(path) }.getOrDefault("")
            val branch = _gitInfo.value?.branch.orEmpty()
            val result = commitMessageGenerator.generate(
                provider = provider,
                model = settings.model,
                branch = branch,
                files = files,
                diffStat = stat,
                targetBranch = targetBranch,
            )
            onDone(result)
        }
    }

    fun pushBranch(onDone: (com.andmx.workspace.GitBaseline.PushResult) -> Unit) {
        viewModelScope.launch {
            val path = workspaceExecPath()
            if (path == null) {
                onDone(
                    com.andmx.workspace.GitBaseline.PushResult(
                        ok = false,
                        message = tr("未选择工作区"),
                    )
                )
                return@launch
            }
            val result = runCatching { gitBaseline.push(path) }
                .getOrElse {
                    com.andmx.workspace.GitBaseline.PushResult(false, it.message ?: tr("推送失败"))
                }
            result.gitInfo?.let { _gitInfo.value = it.takeIf { g -> g.isRepo } }
            if (result.ok) refreshGitInfo()
            onDone(result)
        }
    }

    fun fetchRemote(onDone: (com.andmx.workspace.GitBaseline.PushResult) -> Unit) {
        viewModelScope.launch {
            val path = workspaceExecPath()
            if (path == null) {
                onDone(com.andmx.workspace.GitBaseline.PushResult(false, tr("未选择工作区")))
                return@launch
            }
            val result = runCatching { gitBaseline.fetch(path) }
                .getOrElse {
                    com.andmx.workspace.GitBaseline.PushResult(false, it.message ?: tr("获取失败"))
                }
            result.gitInfo?.let { _gitInfo.value = it.takeIf { g -> g.isRepo } }
            if (result.ok) refreshGitInfo()
            onDone(result)
        }
    }

    fun pullRemote(onDone: (com.andmx.workspace.GitBaseline.PushResult) -> Unit) {
        viewModelScope.launch {
            val path = workspaceExecPath()
            if (path == null) {
                onDone(com.andmx.workspace.GitBaseline.PushResult(false, tr("未选择工作区")))
                return@launch
            }
            val result = runCatching { gitBaseline.pull(path) }
                .getOrElse {
                    com.andmx.workspace.GitBaseline.PushResult(false, it.message ?: tr("拉取失败"))
                }
            result.gitInfo?.let { _gitInfo.value = it.takeIf { g -> g.isRepo } }
            if (result.ok) refreshGitInfo()
            onDone(result)
        }
    }

    fun setGitIdentity(
        name: String,
        email: String,
        onDone: (com.andmx.workspace.GitBaseline.BaselineResult) -> Unit,
    ) {
        viewModelScope.launch {
            val path = workspaceExecPath()
            if (path == null) {
                onDone(com.andmx.workspace.GitBaseline.BaselineResult(false, tr("未选择工作区")))
                return@launch
            }
            val result = runCatching { gitBaseline.setIdentity(path, name, email) }
                .getOrElse {
                    com.andmx.workspace.GitBaseline.BaselineResult(false, it.message ?: tr("保存身份失败"))
                }
            result.gitInfo?.let { _gitInfo.value = it.takeIf { g -> g.isRepo } }
            if (result.ok) refreshGitInfo()
            onDone(result)
        }
    }

    fun commitWorkspace(
        message: String,
        onDone: (com.andmx.workspace.GitBaseline.CommitResult) -> Unit,
    ) {
        viewModelScope.launch {
            val path = workspaceExecPath()
            if (path == null) {
                onDone(com.andmx.workspace.GitBaseline.CommitResult(false, tr("未选择工作区")))
                return@launch
            }
            val result = runCatching { gitBaseline.commitWorkspace(path, message) }
                .getOrElse { com.andmx.workspace.GitBaseline.CommitResult(false, it.message ?: tr("提交失败")) }
            result.gitInfo?.let { _gitInfo.value = it.takeIf { g -> g.isRepo } }
            if (result.ok) refreshGitInfo()
            onDone(result)
        }
    }

    fun commitAndPush(
        message: String,
        onDone: (com.andmx.workspace.GitBaseline.CommitResult, com.andmx.workspace.GitBaseline.PushResult?) -> Unit,
    ) {
        viewModelScope.launch {
            val path = workspaceExecPath()
            if (path == null) {
                onDone(com.andmx.workspace.GitBaseline.CommitResult(false, tr("未选择工作区")), null)
                return@launch
            }
            val pair = runCatching { gitBaseline.commitAndPush(path, message) }
                .getOrElse {
                    com.andmx.workspace.GitBaseline.CommitResult(false, it.message ?: tr("提交失败")) to null
                }
            pair.first.gitInfo?.let { _gitInfo.value = it.takeIf { g -> g.isRepo } }
            pair.second?.gitInfo?.let { _gitInfo.value = it.takeIf { g -> g.isRepo } }
            if (pair.first.ok) refreshGitInfo()
            onDone(pair.first, pair.second)
        }
    }

    fun loadCommitGraph(onDone: (List<com.andmx.ui2.files.CommitNode>) -> Unit) {
        viewModelScope.launch {
            val path = workspaceExecPath()
            if (path == null) {
                onDone(emptyList())
                return@launch
            }
            onDone(runCatching { gitBaseline.commitGraph(path) }.getOrDefault(emptyList()))
        }
    }

    fun loadCommitLog(onDone: (List<String>) -> Unit) {
        viewModelScope.launch {
            val path = workspaceExecPath()
            if (path == null) {
                onDone(emptyList())
                return@launch
            }
            onDone(runCatching { gitBaseline.commitLogRaw(path) }.getOrDefault(emptyList()))
        }
    }

    fun remoteProfilesSnapshot(): List<com.andmx.workspace.RemoteWorkspaceSpec> = remoteStore.profiles.value

    fun trustRemote(spec: com.andmx.workspace.RemoteWorkspaceSpec, proof: com.andmx.workspace.HostProof) {
        remoteStore.trust(spec, proof)
    }

    fun saveRemoteProfile(spec: com.andmx.workspace.RemoteWorkspaceSpec) {
        remoteStore.upsert(spec)
    }

    fun deleteRemoteProfile(id: String) {
        remoteStore.delete(id)
    }

    fun connectRemote(
        spec: com.andmx.workspace.RemoteWorkspaceSpec,
        onDone: (com.andmx.workspace.RemoteConnectResult) -> Unit,
    ) {
        viewModelScope.launch {
            val result = remoteStore.connect(spec)
            onDone(result)
        }
    }

    fun listRemoteDir(
        spec: com.andmx.workspace.RemoteWorkspaceSpec,
        path: String,
        onDone: (List<com.andmx.exec.remote.RemoteDirEntry>) -> Unit,
    ) {
        viewModelScope.launch {
            val entries = runCatching { remoteStore.listRemoteDir(spec, path) }
                .getOrDefault(emptyList())
            onDone(entries)
        }
    }

    fun openRemoteWorkspace(
        spec: com.andmx.workspace.RemoteWorkspaceSpec,
        remotePath: String,
        onDone: (com.andmx.workspace.RemoteConnectResult) -> Unit,
    ) {
        viewModelScope.launch {
            val result = remoteStore.openRemoteWorkspace(projectManager, spec, remotePath)
            if (result.ok) refreshGitInfo()
            onDone(result)
        }
    }

    fun probeRemote(
        spec: com.andmx.workspace.RemoteWorkspaceSpec,
        onDone: (com.andmx.workspace.RemoteProbeResult) -> Unit,
    ) {
        viewModelScope.launch {
            val result = remoteStore.probe(spec)
            onDone(result)
        }
    }

    fun clearActiveRemote() {
        remoteStore.clearActive()
    }

    fun setActiveRemote(id: String?) {
        remoteStore.setActive(id)
    }

    fun currentRemoteSpec(): com.andmx.workspace.RemoteWorkspaceSpec? =
        projectManager.currentRemoteSpec() ?: remoteStore.activeRemote


    fun sendMessage(text: String, attachments: List<Attachment> = emptyList()) {
        viewModelScope.launch(start = CoroutineStart.UNDISPATCHED) { submitMessage(text, attachments) }
    }

    private suspend fun submitMessage(text: String, attachments: List<Attachment>) {
        val trimmed = text.trim()
        if (trimmed.isEmpty() && _contextChips.value.isEmpty() && attachments.isEmpty()) return
        val conversationId = _currentConversationId.value
        if (interruptions.value.any { it.id == conversationId }) {
            _error.value = tr("请先核对中断任务")
            return
        }
        val preparedText = buildMessageWithContext(trimmed, attachments)
        val rawAttachments = attachments.filter { it.video == null && !it.uri.startsWith("data:image") }
        val resolvedAttachments = if (rawAttachments.isEmpty()) emptyList() else withContext(Dispatchers.IO) {
            rawAttachments.map { attachment ->
                com.andmx.ui.conversation.Attachments.fromUri(context, android.net.Uri.parse(attachment.uri), attachment.name)
            }
        }
        if (_currentConversationId.value != conversationId) return
        if (resolvedAttachments.any { it == null }) {
            _error.value = tr("无法读取附件，请检查文件类型和大小。")
            return
        }
        val withContext = com.andmx.ui.conversation.Attachments.augmentText(preparedText, resolvedAttachments.filterNotNull())
        val chips = _contextChips.value
        val slashText = if (attachments.isEmpty()) {
            when {
                chips.isEmpty() -> trimmed
                chips.singleOrNull()?.kind == ContextChipKind.COMMAND -> withContext.trim()
                else -> ""
            }
        } else ""
        if (slashText.startsWith("/") || slashText.startsWith("／") || slashText.startsWith("、")) {
            val command = "/" + slashText.drop(1)
            if (chips.isNotEmpty()) _contextChips.value = emptyList()
            if (handleSlash(command)) return
        }
        val images = resolvedAttachments.mapNotNull { it?.imageDataUrl } +
            attachments.mapNotNull { it.uri.takeIf { uri -> uri.startsWith("data:image") } }
        val videos = resolvedAttachments.mapNotNull { it?.video } + attachments.mapNotNull { it.video }
        composerConfig.value.videoError(videos)?.let {
            _error.value = it
            return
        }
        val pending = QueuedMessage(withContext, images, videos).identified()
        _contextChips.value = emptyList()
        if (compactJob?.isActive == true || conversationId in dispatching) {
            _queue.value = _queue.value + pending
            persistQueue()
            return
        }
        if (_isLoading.value || controller.isTurnRunning(_currentConversationId.value)) {
            if (followupMode == "guide" && images.isEmpty() && videos.isEmpty()) {
                admitGuide(withContext)
            } else {
                _queue.value = _queue.value + pending
                persistQueue()
            }
            return
        }
        val editId = pendingEditMessageId
        pendingEditMessageId = null
        _editingMessageId.value = null
        if (_steeringMessage.value != null && _queue.value.isNotEmpty()) {
            _steeringMessage.value = null
        }
        _isLoading.value = true
        runTurn(withContext, images, editMessageId = editId, videos = videos)
    }

    /** turnSteer（ZCode 对齐）：任务运行中把消息直接注入当前轮。 */
    fun steerCurrentTurn(text: String) {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return
        if (!_isLoading.value) {
            sendMessage(trimmed)
            return
        }
        admitGuide(buildMessageWithContext(trimmed))
    }

    private fun admitGuide(withContext: String, promoteAgents: Boolean = false) {
        _contextChips.value = emptyList()
        _steeringMessage.value = withContext
        viewModelScope.launch {
            val id = _currentConversationId.value
            if (id > 0L) {
                runCatching {
                    repo.addMessage(
                        conversationId = id,
                        role = "user",
                        content = withContext,
                    )
                }
                if (promoteAgents) controller.backgroundForegroundAgents(id)
                else controller.injectUserMessage(id, withContext)
            }
        }
    }

    fun cancelSteer() {
        _steeringMessage.value = null
    }

    private fun handleSlash(text: String): Boolean {
        when (val cmd = SlashCommands.parse(text)) {
            SlashResult.NotCommand -> return false
            SlashResult.Clear -> {
                createConversation()
                return true
            }
            SlashResult.Stop -> {
                stop()
                return true
            }
            SlashResult.Regenerate -> {
                regenerate()
                return true
            }
            is SlashResult.Compact -> {
                compressContext(cmd.args)
                return true
            }
            SlashResult.Checkpoint -> {
                viewModelScope.launch {
                    val id = ensureConversationReady()
                    appendLocalAssistant(controller.checkpointConversation(id))
                    refreshContextUsage()
                }
                return true
            }
            SlashResult.Status -> {
                viewModelScope.launch {
                    val id = ensureConversationReady()
                    appendLocalAssistant(controller.statusText(id))
                    refreshContextUsage()
                }
                return true
            }
            SlashResult.Tools -> {
                viewModelScope.launch {
                    val mcp = controller.mcpStatus.value
                    val body = buildString {
                        appendLine("内置工具：Read/Write/Edit/Bash/Grep/Glob/WebFetch/WebSearch/Todo/Plan/AskUserQuestion/Skill/Agent …")
                        appendLine("移动开发：android_*（andmx-android-dev）；存储清理：storage_*（andmx-storage-cleanup）；HTML影片：html_video_*（andmx-html-video）；工程环境：forge_*（andmx-dev-forge）")
                        if (mcp.isNotEmpty()) {
                            appendLine("MCP：")
                            mcp.forEach { appendLine("- ${it.name} (${it.transport}) · ${it.tools.size} tools") }
                        } else {
                            appendLine("MCP：未连接")
                        }
                    }.trim()
                    appendLocalAssistant(body)
                }
                return true
            }
            SlashResult.Help -> {
                val body = SlashCommands.list.joinToString("\n") { "${it.name} — ${com.andmx.ui2.settings.tr(it.desc)}" }
                appendLocalAssistant("可用命令：\n" + body)
                return true
            }
            is SlashResult.Mode -> {
                val mode = cmd.mode
                if (requestExecMode(mode)) appendLocalAssistant("已切换执行模式：${mode.label}")
                return true
            }
            SlashResult.OpenModel -> {
                ChatActionBus.openSettings()
                return true
            }
            is SlashResult.PluginSlash -> {
                val args = cmd.args
                val prompt = buildString {
                    append("执行插件斜杠命令 /")
                    append(cmd.name)
                    if (args.isNotBlank()) {
                        append(" ")
                        append(args)
                    }
                    append("。优先使用对应 Skill（Skill tool），并按技能工作流调用 android_* 工具。")
                }
                viewModelScope.launch {
                    sendMessage(prompt)
                }
                return true
            }
            is SlashResult.Unknown -> {
                val name = cmd.name.removePrefix("/")
                val hit = _pluginSlashSpecs.value.any { it.name.removePrefix("/") == name }
                if (hit) {
                    val args = text.substringAfter(' ', missingDelimiterValue = "").trim()
                    // re-enter as plugin slash
                    val prompt = buildString {
                        append("执行插件斜杠命令 /")
                        append(name)
                        if (args.isNotBlank()) {
                            append(" ")
                            append(args)
                        }
                        append("。优先使用对应 Skill（Skill tool），并按技能工作流调用 android_* 工具。")
                    }
                    viewModelScope.launch { sendMessage(prompt) }
                    return true
                }
                val owner = _currentConversationId.value
                viewModelScope.launch {
                    val custom = settingsStore.customCommands.firstOrNull()
                        ?.firstOrNull { it.name.removePrefix("/").equals(name, ignoreCase = true) }
                    if (_currentConversationId.value != owner) return@launch
                    val args = text.substringAfter(' ', missingDelimiterValue = "").trim()
                    val skill = skills.value.firstOrNull { it.hasSkillMd && it.name.equals(name, true) }
                    val agent = subAgentCatalog.value.firstOrNull { it.enabled && it.name.equals(name, true) }
                    when {
                        custom != null -> sendMessage(CustomCommandExpander.expand(custom.prompt, args))
                        skill != null -> {
                            addSkillByName(skill.name, skill.path)
                            if (args.isNotBlank()) sendMessage(args)
                        }
                        agent != null -> {
                            addAgentContext(agent.name)
                            if (args.isNotBlank()) sendMessage(args)
                        }
                        else -> appendLocalAssistant("未知命令：${cmd.name}。输入 /help 查看可用命令。")
                    }
                }
                return true
            }
            SlashResult.Handoff -> {
                viewModelScope.launch {
                    val id = ensureConversationReady()
                    appendLocalAssistant(controller.handoffText(id))
                }
                return true
            }
            SlashResult.ExportSession -> {
                sharePortableConversation()
                return true
            }
            SlashResult.ImportSession -> {
                ChatActionBus.openSessionImport()
                return true
            }
            SlashResult.Export -> {
                viewModelScope.launch {
                    val id = ensureConversationReady()
                    appendLocalAssistant(controller.exportConversationMarkdown(id))
                }
                return true
            }
            SlashResult.ForkWorktree -> {
                forkConversation(newWorktree = true)
                return true
            }
            SlashResult.Worktree -> {
                createWorktreeTask()
                return true
            }
            is SlashResult.Fork -> {
                forkConversation(cmd.target)
                return true
            }
            is SlashResult.Rewind -> {
                handleRewindSlash(cmd.target)
                return true
            }
            is SlashResult.Resume -> {
                resumeSession(cmd.sessionId)
                return true
            }
            SlashResult.ContinueLatest -> {
                continueLatestSession()
                return true
            }
            is SlashResult.Workflows -> {
                handleWorkflowSlash(cmd.args)
                return true
            }
            is SlashResult.WorkflowPrompt -> {
                viewModelScope.launch {
                    if (cmd.args.isBlank()) {
                        appendLocalAssistant(controller.workflowBlankArgsNotice())
                    } else {
                        sendMessage(controller.workflowPrompt(cmd.args))
                    }
                }
                return true
            }
            is SlashResult.Init -> {
                viewModelScope.launch {
                    sendMessage(controller.initPrompt(cmd.args))
                }
                return true
            }
            is SlashResult.Effort -> {
                viewModelScope.launch {
                    handleEffortSlash(cmd.args)
                }
                return true
            }
            is SlashResult.Mcp -> {
                viewModelScope.launch {
                    val sub = cmd.args.substringBefore(' ').trim().lowercase()
                    val arg = cmd.args.substringAfter(' ', "").trim()
                    when (sub) {
                        "connect" -> {
                            if (arg.isBlank()) appendLocalAssistant(tr("用法 `/mcp connect <server>`"))
                            else appendLocalAssistant(controller.mcpConnect(arg))
                        }
                        "disconnect" -> {
                            if (arg.isBlank()) appendLocalAssistant(tr("用法 `/mcp disconnect <server>`"))
                            else appendLocalAssistant(controller.mcpDisconnect(arg))
                        }
                        else -> {
                            val settings = settingsStore.settings.firstOrNull() ?: ProviderSettings()
                            val configured = runCatching {
                                com.andmx.mcp.McpServerConfig.parse(settings.mcpServers)
                            }.getOrDefault(emptyList())
                            val connected = controller.mcpStatus.value
                            val body = buildString {
                                if (configured.isEmpty() && connected.isEmpty()) {
                                    appendLine(tr("未配置 MCP 服务器（在设置 → MCP 中添加）。"))
                                } else {
                                    appendLine(tr("MCP 服务器："))
                                    configured.forEach { cfg ->
                                        val live = connected.firstOrNull { it.name == cfg.name }
                                        val state = if (live != null) "已连接 · ${live.tools.size} tools" else tr("未连接")
                                        appendLine("- ${cfg.name} (${cfg.transport}) · $state")
                                    }
                                    connected.filter { live -> configured.none { it.name == live.name } }
                                        .forEach { appendLine("- ${it.name} (${it.transport}) · 已连接 · ${it.tools.size} tools") }
                                }
                            }.trim()
                            appendLocalAssistant(body)
                        }
                    }
                }
                return true
            }
            is SlashResult.Plugins -> {
                val sub = cmd.args.substringBefore(' ').trim().lowercase()
                val arg = cmd.args.substringAfter(' ', "").trim()
                when (sub) {
                    "enable", "disable" -> {
                        if (arg.isBlank()) {
                            appendLocalAssistant("用法 `/plugins $sub <plugin>`")
                        } else {
                            viewModelScope.launch {
                                appendLocalAssistant(
                                    controller.pluginSetEnabled(arg, sub == "enable"),
                                )
                            }
                        }
                    }
                    "list" -> viewModelScope.launch {
                        val lines = controller.pluginStatusLines()
                        appendLocalAssistant(
                            if (lines.isEmpty()) tr("没有已发现的插件。")
                            else tr("插件：\n") + lines.joinToString("\n"),
                        )
                    }
                    else -> ChatActionBus.openPluginsSettings()
                }
                return true
            }
            is SlashResult.ModelSwitch -> {
                viewModelScope.launch { handleModelSlash(cmd.args) }
                return true
            }
            is SlashResult.Locale -> {
                viewModelScope.launch {
                    val cur = settingsStore.settings.firstOrNull() ?: ProviderSettings()
                    if (cmd.args.isBlank()) {
                        appendLocalAssistant(
                            "当前界面语言：`${cur.locale}`（system=跟随系统）\n" +
                                tr("可选：`system` / `zh-CN` / `en-US`，用法 `/locale <值>`"),
                        )
                        return@launch
                    }
                    val normalized = when (cmd.args.lowercase()) {
                        "system", "auto", "系统", "默认" -> "system"
                        "zh", "zh-cn", "zh_cn", "中文", "简体" -> "zh-CN"
                        "en", "en-us", "en_us", "english" -> "en-US"
                        else -> null
                    }
                    if (normalized == null) {
                        appendLocalAssistant("未知语言 `${cmd.args}`，可选：`system` / `zh-CN` / `en-US`")
                    } else {
                        settingsStore.update(cur.copy(locale = normalized))
                        appendLocalAssistant("界面语言已设为 `$normalized`（重启或重进页面后完全生效）")
                    }
                }
                return true
            }
            is SlashResult.ExecModeSwitch -> {
                val active = controller.executionMode(_currentConversationId.value)
                val cur = when {
                    active == null -> composerConfig.value.execMode
                    active.planEnabled -> ExecMode.PLAN
                    else -> active.permission
                }
                val options = ExecMode.permissionOptions.joinToString(" / ") { "`${it.id}`" }
                if (cmd.args.isBlank()) {
                    appendLocalAssistant(
                        "当前执行模式：`${cur.id}`（${cur.label}）\n可选：$options" +
                            tr("\n用法 `/mode <id>`"),
                    )
                } else {
                    val target = ExecMode.from(cmd.args).takeIf {
                        cmd.args.equals(it.id, true) ||
                            cmd.args.equals(it.name, true) ||
                            cmd.args.lowercase() in setOf(
                                "confirm", "ask", "autoedit", "auto_edit", "full", "full_access",
                                "readonly", "read_only", "read", "yolo", "build", "edit", "plan",
                                "guarded", "auto",
                            )
                    }
                    if (target == null) {
                        appendLocalAssistant("未知模式 `${cmd.args}`，可选：$options")
                    } else if (requestExecMode(target)) {
                        appendLocalAssistant("已切换执行模式：${target.label}")
                    }
                }
                return true
            }
            is SlashResult.SkillInvoke -> {
                if (cmd.name.isBlank()) {
                    val names = _skills.value.map { it.name }
                    appendLocalAssistant(
                        if (names.isEmpty()) tr("没有已安装的技能（在设置 → 技能中安装）。")
                        else "已安装技能（${names.size}）：\n" + names.joinToString("\n") { "- `$it`" } +
                            tr("\n用法 `/skill <名称> [任务]`"),
                    )
                } else {
                    val skill = _skills.value.firstOrNull { it.name.equals(cmd.name, true) }
                    if (skill == null) {
                        appendLocalAssistant("未找到技能 `${cmd.name}`。")
                    } else {
                        addSkillByName(skill.name, skill.path)
                        if (cmd.task.isNotBlank()) sendMessage(cmd.task)
                    }
                }
                return true
            }
            is SlashResult.Expert -> {
                handleExpertSlash(cmd.args)
                return true
            }
            is SlashResult.Goal -> {
                if (cmd.action in setOf(GoalAction.SET, GoalAction.EDIT, GoalAction.RESUME) &&
                    (_isLoading.value || controller.isTurnRunning(_currentConversationId.value) || compactJob?.isActive == true)
                ) {
                    _queue.value = _queue.value + QueuedMessage(text, goalCommand = true).identified()
                    persistQueue()
                } else {
                    viewModelScope.launch(start = CoroutineStart.UNDISPATCHED) { applyGoalCommand(cmd, ensureConversationReady()) }
                }
                return true
            }
            else -> {
                appendLocalAssistant(tr("未知命令。输入 /help 查看可用命令。"))
                return true
            }
        }
    }

    fun pauseGoal() {
        if (controller.isTurnRunning(_currentConversationId.value)) stop() else handleSlash("/goal pause")
    }

    fun resumeGoal() {
        handleSlash("/goal resume")
    }

    private suspend fun applyGoalCommand(cmd: SlashResult.Goal, id: Long, input: QueuedMessage? = null): Boolean {
        fun show(text: String) {
            if (id == _currentConversationId.value) appendLocalAssistant(text)
        }
        val goal = controller.goalFor(id)
        val startsTurn = cmd.action in setOf(GoalAction.SET, GoalAction.EDIT, GoalAction.RESUME)
        val planning = controller.executionMode(id)?.planEnabled ?: (composerConfig.value.execMode == ExecMode.PLAN)
        if (startsTurn && planning) {
            show(tr("请先退出计划模式，再启动或恢复目标。"))
            return false
        }
        when (cmd.action) {
            GoalAction.SHOW -> show(
                if (!goal.hasGoal) tr("当前没有目标。用法：/goal <目标文本>")
                else "目标：${goal.text}\n状态：${goal.status.label}\n预算：${goal.tokensUsed}/${goal.tokenBudget}",
            )
            GoalAction.CLEAR -> {
                controller.setGoalText(id, "")
                show(tr("已清除目标"))
            }
            GoalAction.PAUSE, GoalAction.RESUME -> {
                if (!goal.hasGoal) {
                    show(tr("当前没有目标。用法：/goal <目标文本>"))
                    return false
                }
                if (cmd.action == GoalAction.RESUME && goal.status != GoalStatus.PAUSED) {
                    show(tr("只有已暂停的目标可以继续。"))
                    return false
                }
                val status = if (cmd.action == GoalAction.PAUSE) GoalStatus.PAUSED else GoalStatus.ACTIVE
                controller.setGoalStatus(id, status)
            }
            GoalAction.SET, GoalAction.EDIT -> controller.setGoalText(id, cmd.text)
        }
        if (startsTurn) {
            val objective = if (cmd.action == GoalAction.RESUME) goal.text else cmd.text
            runTurn(objective, owner = id, input = input)
        }
        return startsTurn
    }

    private fun pruneSubAgentItems(list: List<SubAgentItem>): List<SubAgentItem> {
        if (list.size <= 24) return list
        val live = list.filter { it.state == "RUNNING" || it.state == "WAITING" }
        val done = list.filterNot { it.state == "RUNNING" || it.state == "WAITING" }.takeLast(16)
        return live + done
    }

    private fun handleExpertSlash(args: String) {
        viewModelScope.launch {
            val svc = controller.workflowService
            val parts = args.split(Regex("\\s+")).filter { it.isNotBlank() }
            when (parts.firstOrNull()?.lowercase()) {
                "status" -> {
                    val runId = parts.getOrNull(1)
                    val runs = svc.listRuns().filter {
                        it.kind == com.andmx.agent.workflow.ExpertWorkflow.KIND &&
                            (runId == null || it.runId == runId)
                    }
                    val lines = runs.map { r ->
                        val phase = svc.getRun(r.runId)?.currentPhase ?: "-"
                        "- `${r.runId}` · ${r.status} · phase=$phase · ${r.task.take(60)}"
                    }
                    appendLocalAssistant(
                        if (lines.isEmpty()) tr("没有专家工作流运行。") else lines.joinToString("\n"),
                    )
                }
                "stop", "cancel" -> {
                    val runId = parts.getOrNull(1)
                    if (runId == null) {
                        appendLocalAssistant(tr("用法 `/expert stop <runId>`"))
                    } else {
                        val (ok, err) = svc.cancel(runId)
                        appendLocalAssistant(if (ok) "已请求取消运行 `$runId`。" else "无法取消 `$runId`：${err ?: "未知原因"}")
                    }
                }
                "resume" -> {
                    val runId = parts.getOrNull(1)
                    if (runId == null) {
                        appendLocalAssistant(tr("用法 `/expert resume <runId>`"))
                    } else {
                        val (snap, err) = svc.resume(runId)
                        appendLocalAssistant(
                            if (snap != null) "已恢复运行 `$runId`（phase=${snap.currentPhase ?: "-"}）。"
                            else "无法恢复 `$runId`：${err ?: "未知原因"}",
                        )
                    }
                }
                else -> {
                    val task = args.trim()
                    if (task.isBlank()) {
                        openWorkflows()
                        return@launch
                    }
                    val convId = ensureConversationReady()
                    val snap = svc.start(
                        definition = com.andmx.agent.workflow.ExpertWorkflow.definition(),
                        task = task,
                        conversationId = convId,
                        cwd = "/",
                        parentSessionId = null,
                    )
                    appendLocalAssistant(
                        "专家工作流已启动：runId=`${snap.runId}`，后台运行中。\n" +
                            tr("用 `/expert status` 或 /workflows 查看进度。"),
                    )
                }
            }
        }
    }

    fun importPortableConversation(uri: android.net.Uri) {
        val project = projectManager.hostPath.value ?: projectManager.guestMountPath
        viewModelScope.launch {
            runCatching {
                val payload = withContext(Dispatchers.IO) {
                    requireNotNull(context.contentResolver.openInputStream(uri)).use {
                        com.andmx.data.ConversationTransfer.read(it)
                    }
                }
                repo.importConversation(project, payload)
            }.onSuccess(::switchToConversation).onFailure {
                _error.value = tr("无法导入会话，请检查文件格式和大小。")
            }
        }
    }

    fun sharePortableConversation() {
        val id = currentConversationId.value.takeIf { it > 0L } ?: return
        viewModelScope.launch {
            runCatching {
                val conv = requireNotNull(repo.conversation(id))
                val contents = com.andmx.data.ConversationTransfer.serialize(conv.title, repo.messages(id))
                withContext(Dispatchers.IO) {
                    val folder = java.io.File(context.cacheDir, "share").apply { mkdirs() }
                    java.io.File(folder, "andmx-session-$id.json").apply { writeText(contents) }
                }
            }.onSuccess { file ->
                val uri = androidx.core.content.FileProvider.getUriForFile(
                    context, "${context.packageName}.fileprovider", file,
                )
                val intent = android.content.Intent(android.content.Intent.ACTION_SEND).apply {
                    type = "application/json"
                    putExtra(android.content.Intent.EXTRA_STREAM, uri)
                    addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    clipData = android.content.ClipData.newUri(context.contentResolver, "conversation", uri)
                }
                startChooser(intent, tr("分享对话文本文件"))
            }.onFailure {
                _error.value = tr("无法导出会话。文件为空或超过大小上限。")
            }
        }
    }

    fun shareConversation() {
        val id = currentConversationId.value.takeIf { it > 0 } ?: return
        viewModelScope.launch {
            val md = controller.conversationMarkdownForShare(id)
            val conv = repo.conversation(id)
            val file = java.io.File(
                context.cacheDir,
                "share/andmx-${(conv?.title ?: "conversation").take(24).replace(Regex("[^\\w\\u4e00-\\u9fff-]"), "_")}-$id.md",
            )
            runCatching {
                file.parentFile?.mkdirs()
                file.writeText(md)
            }.onFailure {
                sharePlainText(tr("AndMX 对话"), md)
                return@launch
            }
            val uri = androidx.core.content.FileProvider.getUriForFile(
                context, "${context.packageName}.fileprovider", file,
            )
            val intent = android.content.Intent(android.content.Intent.ACTION_SEND).apply {
                type = "text/markdown"
                putExtra(android.content.Intent.EXTRA_STREAM, uri)
                putExtra(android.content.Intent.EXTRA_TEXT, md.take(4000))
                putExtra(android.content.Intent.EXTRA_SUBJECT, conv?.title ?: tr("AndMX 对话"))
                addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
                clipData = android.content.ClipData.newUri(context.contentResolver, "conversation", uri)
            }
            startChooser(intent, tr("分享对话"))
        }
    }

    fun sharePlainText(subject: String, text: String) {
        val intent = android.content.Intent(android.content.Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(android.content.Intent.EXTRA_TEXT, text)
            putExtra(android.content.Intent.EXTRA_SUBJECT, subject)
        }
        startChooser(intent, tr("分享"))
    }

    private fun startChooser(intent: android.content.Intent, title: String) {
        runCatching {
            val chooser = android.content.Intent.createChooser(intent, title)
                .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(chooser)
        }
    }

    private fun appendLocalAssistant(text: String) {
        if (text.isBlank()) return
        val shown = text.lineSequence().joinToString("\n") { com.andmx.ui2.settings.tr(it) }
        if (shown.isBlank()) return
        val key = nextProcessSortKey()
        val now = System.currentTimeMillis()
        _messages.value = _messages.value + ChatMessage(
            id = key,
            role = "assistant",
            content = shown,
            sortKey = key,
            isProcess = false,
            createdAt = now,
            completedAt = now,
        )
    }


    fun copyMessage(content: String) {
        copyTextToClipboard(content, toast = tr("已复制"))
    }

    fun beginEditUserMessage(messageId: Long): String? {
        if (_isLoading.value) {
            _error.value = tr("请等待当前回复完成后再编辑")
            return null
        }
        if (pendingEditMessageId == messageId) {
            cancelEditUserMessage()
            return ""
        }
        val msg = _messages.value.firstOrNull { it.id == messageId && it.role == "user" }
            ?: return null
        pendingEditMessageId = messageId
        _editingMessageId.value = messageId
        return msg.content
    }

    fun cancelEditUserMessage() {
        pendingEditMessageId = null
        _editingMessageId.value = null
    }

    fun copyTurnLog(messageId: Long) {
        val log = buildTurnLog(messageId)
        if (log.isBlank()) {
            android.widget.Toast.makeText(context, tr("没有可复制的内容"), android.widget.Toast.LENGTH_SHORT).show()
            return
        }
        copyTextToClipboard(log, toast = tr("已复制完整日志"))
    }

    private fun copyTextToClipboard(text: String, toast: String) {
        val cm = context.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
        cm.setPrimaryClip(android.content.ClipData.newPlainText("andmx-log", text))
        android.widget.Toast.makeText(context, toast, android.widget.Toast.LENGTH_SHORT).show()
    }

    private fun buildTurnLog(messageId: Long): String = turnLog(
        messageId = messageId,
        messages = _messages.value,
        reasonings = _reasonings.value,
        tools = _toolCalls.value,
        approvals = _approvals.value,
        subAgents = _subAgentItems.value,
    )

    fun branchFromMessage(messageId: Long) {
        if (_isLoading.value) {
            _error.value = tr("任务结束后可分叉")
            return
        }
        viewModelScope.launch {
            val parentId = _currentConversationId.value
            if (parentId <= 0L) {
                _error.value = tr("当前没有可分叉的对话")
                return@launch
            }
            val live = _messages.value
            val liveIdx = live.indexOfFirst { it.id == messageId }
            if (liveIdx < 0) {
                _error.value = tr("原对话已不包含分叉那条消息")
                return@launch
            }
            val history = runCatching { repo.messages(parentId) }.getOrDefault(emptyList())
            if (history.isEmpty() && liveIdx < 0) {
                _error.value = tr("派生自旧对话（已丢失追溯信息）")
                return@launch
            }
            val slice: List<com.andmx.data.MessageEntity> = when {
                history.isNotEmpty() -> {
                    val byId = history.indexOfFirst { it.id == messageId }
                    val idx = if (byId >= 0) byId else {
                        val liveMsg = live.getOrNull(liveIdx)
                        if (liveMsg == null) -1
                        else history.indexOfLast {
                            it.role == liveMsg.role && it.content == liveMsg.content
                        }
                    }
                    if (idx < 0) emptyList() else history.take(idx + 1)
                }
                else -> emptyList()
            }
            if (slice.isEmpty()) {
                _error.value = tr("找不到分叉点 checkpoint")
                return@launch
            }
            val parent = runCatching { repo.conversation(parentId) }.getOrNull()
            val project = parent?.project
                ?: projectManager.hostPath.value
                ?: projectManager.guestMountPath
            val titleSeed = slice.firstOrNull { it.role == "user" }?.content?.take(24).orEmpty()
            val title = tr("(分支) ") + titleSeed.ifBlank { tr("会话") }
            val childId = repo.createConversation(project = project, title = title)
            for (m in slice) {
                repo.addMessage(
                    conversationId = childId,
                    role = m.role,
                    content = m.content,
                    toolName = m.toolName,
                    toolArgs = m.toolArgs,
                    toolError = m.toolError,
                    approvalRisk = m.approvalRisk,
                    approvalModeLabel = m.approvalModeLabel,
                    approvalRiskDescription = m.approvalRiskDescription,
                )
            }
            runCatching { repo.recordSpawnEdge(parentId, childId, status = "branched") }
            switchToConversation(childId)
            android.widget.Toast.makeText(context, tr("已分叉会话"), android.widget.Toast.LENGTH_SHORT).show()
        }
    }

    fun regenerate() {
        val answer = _messages.value.lastOrNull { it.role == "assistant" && !it.isProcess } ?: return
        retryFromAssistant(answer.id)
    }

    fun retryFromAssistant(assistantMessageId: Long) {
        if (_isLoading.value || _restoringConversation.value) return
        val source = _currentConversationId.value
        val messages = _messages.value
        val index = messages.indexOfFirst { it.id == assistantMessageId && it.role == "assistant" }
        if (index < 0) return
        val promptId = messages.take(index).lastOrNull { it.role == "user" }?.id ?: return
        viewModelScope.launch {
            try {
                val prompt = repo.prompt(source, promptId)
                val clips = kotlinx.serialization.json.Json.decodeFromString<List<VideoAttachment>>(prompt.videosJson.ifBlank { "[]" })
                val images = kotlinx.serialization.json.Json.decodeFromString<List<String>>(prompt.imageUrlsJson.ifBlank { "[]" })
                check(clips.all(VideoAttachments::isAvailable)) { tr("视频附件不可用，请重新选择") }
                composerConfig.value.videoError(clips)?.let { error(it) }
                if (source != _currentConversationId.value || _isLoading.value) return@launch
                val queued = QueuedMessage(prompt.content, images, clips).identified()
                val (branch, key) = repo.answerBranch(source, promptId) { version ->
                    kotlinx.serialization.json.Json.encodeToString(listOf(queued.copy(versionKey = version)))
                }
                val input = queued.copy(versionKey = key)
                if (source != _currentConversationId.value) return@launch
                switchToConversation(branch)
                conversationLoadJob?.join()
                if (_currentConversationId.value == branch && _queue.value.singleOrNull() == input) resumeQueue()
            } catch (e: Exception) {
                ensureActive()
                _error.value = e.message ?: tr("无法生成新版本")
            }
        }
    }

    private fun buildMessageWithContext(text: String, attachments: List<Attachment> = emptyList()): String {
        val chips = _contextChips.value
        if (chips.isEmpty() && attachments.isEmpty()) return text
        val mentions = buildString {
            chips.forEach { chip ->
                when (chip.kind) {
                    ContextChipKind.SKILL -> {
                        val name = chip.label.removePrefix("$").ifBlank {
                            chip.payload.substringAfterLast('/').ifBlank { chip.id.removePrefix("skill:") }
                        }
                        val path = chip.payload
                        if (path.isNotBlank() && path != name && path.contains('/')) {
                            append("[$" + name + "](" + path + ") ")
                        } else {
                            append("$" + name + " ")
                        }
                    }
                    ContextChipKind.COMMAND -> {
                        val cmd = chip.payload.ifBlank { "/${chip.label}" }
                        append(if (cmd.startsWith("/")) "$cmd " else "/$cmd ")
                    }
                    ContextChipKind.FILE -> append("@${chip.payload} ")
                    ContextChipKind.CONVERSATION -> append("${chip.label} ")
                    ContextChipKind.ATTACHMENT -> append("${chip.label} ")
                    ContextChipKind.MESSAGE -> append("<quote id=\"${chip.id}\">${chip.payload}</quote> ")
                    ContextChipKind.PASTE -> append("<paste>${chip.payload}</paste> ")
                    ContextChipKind.AGENT -> append("@agent:${chip.payload} ")
                }
            }
        }.trim()
        val extra = buildString {
            val files = chips.filter { it.kind == ContextChipKind.FILE }
            val convs = chips.filter { it.kind == ContextChipKind.CONVERSATION }
            val selMsgs = chips.filter { it.kind == ContextChipKind.MESSAGE }
            val pastes = chips.filter { it.kind == ContextChipKind.PASTE }
            val agents = chips.filter { it.kind == ContextChipKind.AGENT }
            if (files.isNotEmpty() || convs.isNotEmpty() || selMsgs.isNotEmpty() ||
                pastes.isNotEmpty() || agents.isNotEmpty() || attachments.isNotEmpty()
            ) {
                val body = buildString {
                    appendLine("[上下文]")
                    files.forEach { appendLine("- 文件: ${it.payload}") }
                    convs.forEach { appendLine("- 关联会话: ${it.label} (id=${it.payload})") }
                    selMsgs.forEach { appendLine("- 对话引用: ${it.label}") }
                    pastes.forEach { appendLine("- ${it.label}") }
                    agents.forEach { appendLine("- 子代理: ${it.payload}") }
                    attachments.forEach { appendLine("- 附件: ${it.name}") }
                }.trimEnd()
                appendLine()
                appendLine(
                    com.andmx.agent.SystemReminder.wrap(
                        com.andmx.agent.SystemReminder.Source.PROMPT_ATTACHMENT,
                        body,
                    ).trimEnd(),
                )
            }
        }
        return buildString {
            if (mentions.isNotEmpty()) append(mentions)
            if (text.isNotBlank()) {
                if (mentions.isNotEmpty()) append(' ')
                append(text)
            }
            append(extra)
        }.trim()
    }

    private suspend fun truncateFromUserMessage(conversationId: Long, messageId: Long) {
        val msgs = _messages.value
        val idx = msgs.indexOfFirst { it.id == messageId && it.role == "user" }
        if (idx < 0) return
        val cut = msgs[idx]
        val cutKey = cut.sortKey

        // rewind/edit 之后旧分支的排队消息和引导消息必须丢弃，不能送进截断后的会话。
        _queue.value = emptyList()
        _steeringMessage.value = null
        _queuePaused.value = QueuePause.NONE
        _recoverableQueue.value = emptyList()
        queueWrite?.join()
        runCatching { repo.setPendingQueue(conversationId, "") }

        _messages.value = msgs.take(idx)
        _toolCalls.value = _toolCalls.value.filter { it.sortKey < cutKey }
        _reasonings.value = _reasonings.value.filter { it.sortKey < cutKey }
        _approvals.value = _approvals.value.filter { it.sortKey < cutKey }
        _subAgentItems.value = _subAgentItems.value.filter { it.sortKey < cutKey }
        _goalVerifications.value = _goalVerifications.value.filter { it.sortKey < cutKey }
        currentReasoningId = null
        currentReasoningText.clear()
        currentAssistantText.clear()
        streamingMessageId = 0L
        processSortCursor = maxOf(
            _messages.value.maxOfOrNull { it.sortKey } ?: 0L,
            _toolCalls.value.maxOfOrNull { it.sortKey } ?: 0L,
            _reasonings.value.maxOfOrNull { it.sortKey } ?: 0L,
            _approvals.value.maxOfOrNull { it.sortKey } ?: 0L,
            _subAgentItems.value.maxOfOrNull { it.sortKey } ?: 0L,
        )

        val dbMsgs = runCatching { repo.messages(conversationId) }.getOrDefault(emptyList())
        val userOrdinal = msgs.take(idx + 1).count { it.role == "user" } - 1
        val dbId = when {
            dbMsgs.any { it.id == messageId } -> messageId
            else -> {
                val exact = dbMsgs.firstOrNull {
                    it.role == "user" &&
                        it.content == cut.content &&
                        (it.createdAt == cut.createdAt || it.createdAt == cutKey)
                }?.id
                exact
                    ?: dbMsgs.filter { it.role == "user" && it.content == cut.content }
                        .minByOrNull { kotlin.math.abs(it.createdAt - cutKey) }
                        ?.id
                    ?: dbMsgs.firstOrNull { it.createdAt >= cutKey }?.id
                    ?: dbMsgs.filter { it.role == "user" }.getOrNull(userOrdinal)?.id
            }
        }
        if (dbId != null && dbId > 0L) {
            runCatching { repo.truncateFrom(conversationId, dbId) }
        }
        runCatching { controller.reseedFromDb(conversationId) }
    }

    private fun runTurn(
        text: String,
        images: List<String> = emptyList(),
        editMessageId: Long? = null,
        videos: List<com.andmx.llm.VideoAttachment> = emptyList(),
        owner: Long = _currentConversationId.value,
        input: QueuedMessage? = null,
    ) {
        viewModelScope.launch {
            val conversationId = owner.takeIf { it > 0 } ?: ensureConversationReady()
            if (conversationId == _currentConversationId.value) {
                _error.value = null
                turnStartedAtMs = 0L
                turnFirstTokenAtMs = 0L
                turnEndedAtMs = 0L
                turnUsageBaselineOutput = 0
                turnUsageBaselineTotal = 0
                _isLoading.value = true
            }
            if (interruptions.value.any { it.id == conversationId }) {
                if (conversationId == _currentConversationId.value) _isLoading.value = false
                return@launch
            }
            if (input == null) runCatching { repo.setUnreadAt(conversationId, null) }
            if (editMessageId != null) {
                truncateFromUserMessage(conversationId, editMessageId)
            }
            controller.launchTurn(conversationId, text, images, videos, input)
        }
    }

    fun turnHandle(id: Long) = controller.turnHandle(id)

    fun stopIfCurrent(id: Long, job: Job?) {
        if (id == _currentConversationId.value && job != null && job === controller.turnHandle(id)) stop()
    }

    fun stop() {
        pauseQueue(QueuePause.STOPPED)
        flushOutputs()
        finalizeReasoning()
        val id = _currentConversationId.value
        if (id > 0L) controller.cancelTurn(id)
        _isLoading.value = false
        val running = _toolCalls.value.map {
            if (it.isRunning) {
                val output = listOfNotNull(it.output?.takeIf(String::isNotBlank), "已停止").joinToString("\n")
                it.copy(isRunning = false, isError = true, output = output, awaitingApproval = false)
            } else it
        }
        _toolCalls.value = running
        _subAgentItems.value = _subAgentItems.value.map {
            if (it.state == "RUNNING" || it.state == "WAITING") {
                it.copy(state = "CLOSED", result = it.result.ifBlank { tr("已停止") })
            } else it
        }
        val current = _messages.value.toMutableList()
        val idx = current.indexOfLast { it.role == "assistant" && it.isStreaming }
        if (idx >= 0) current[idx] = current[idx].copy(isStreaming = false, content = currentAssistantText.toString())
        streamingMessageId = 0L
        _messages.value = current
        currentAssistantText.clear()
        refreshContextUsage()
    }

    fun refreshContextUsage() {
        contextUsageJob?.cancel()
        contextUsageJob = viewModelScope.launch {
            kotlinx.coroutines.delay(120)
            val id = _currentConversationId.value
            val estimated = if (id > 0L) controller.estimateContextTokens(id) else 0
            _contextTokens.value = if (estimated > 0) estimated else {
                val texts = _messages.value.map { it.content } + _toolCalls.value.map { it.args + (it.output ?: "") }
                com.andmx.agent.TokenEstimate.estimateAll(texts)
            }
            val settings = settingsStore.settings.firstOrNull()
            val providers = providerStore.providers.firstOrNull().orEmpty()
            val provider = providers.firstOrNull { it.id == settings?.activeProviderId }
            val window = provider?.models?.get(settings?.model.orEmpty())?.contextWindow?.takeIf { it > 0 } ?: 128_000
            _contextWindow.value = window
        }
    }

    /** ZCode `/compact`：对话里出分隔状态，不把结果伪装成一条助手回复。 */
    fun compressContext(instructions: String = "") {
        if (compactJob?.isActive == true) {
            _compactNotice.value = CompactNotice(running = false, text = tr("已有压缩任务正在运行或排队。"))
            return
        }
        if (_isLoading.value || controller.isTurnRunning(_currentConversationId.value)) {
            _compactNotice.value = CompactNotice(running = false, text = tr("运行中不能压缩上下文，请等待当前任务结束。"))
            return
        }
        viewModelScope.launch {
            val id = _currentConversationId.value.takeIf { it > 0 } ?: ensureConversationReady()
            if (compactJobs[id]?.isActive == true) return@launch
            compactJobs[id] = currentCoroutineContext()[Job]!!
            _compactNotice.value = CompactNotice(running = true, text = tr("正在压缩上下文"))
            try {
                val label = compactOutcome(controller.compactConversation(id, instructions))
                appendCompactMarker(id, label)
                if (_currentConversationId.value == id) {
                    _compactNotice.value = CompactNotice(running = false, text = label)
                    refreshContextUsage()
                }
            } catch (c: kotlinx.coroutines.CancellationException) {
                if (_currentConversationId.value == id) _compactNotice.value = CompactNotice(false, tr("上下文压缩已中断"))
                throw c
            } catch (_: Exception) {
                val label = tr("上下文压缩失败")
                if (_currentConversationId.value == id) _compactNotice.value = CompactNotice(false, label)
                appendCompactMarker(id, label)
            } finally {
                compactJobs.remove(id)
                if (isActive) drainQueue(id)
            }
        }
    }

    private fun compactOutcome(raw: String): String = when {
        raw.startsWith("已压缩") -> {
            val detail = raw.removePrefix("已压缩：").trim()
            if (detail.isEmpty()) tr("上下文已压缩") else "上下文已压缩 · $detail"
        }
        raw == "上下文较短，无需压缩" -> tr("上下文已是最新，无需压缩")
        else -> tr("上下文压缩失败")
    }

    private fun appendCompactMarker(conversationId: Long, label: String) {
        viewModelScope.launch {
            runCatching { repo.addMessage(conversationId, "compact", label) }
        }
        if (_currentConversationId.value != conversationId) return
        val key = nextProcessSortKey()
        val now = System.currentTimeMillis()
        _messages.value = _messages.value + ChatMessage(
            id = key,
            role = "compact",
            content = label,
            sortKey = key,
            createdAt = now,
            completedAt = now,
        )
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    val fileChanges: StateFlow<List<com.andmx.workspace.FileChange>> =
        _currentConversationId.flatMapLatest { id ->
            if (id > 0L) com.andmx.workspace.ChangeTracker.changesFor(id)
            else kotlinx.coroutines.flow.flowOf(emptyList())
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    private val _rewindResult = MutableStateFlow<com.andmx.ui2.chat.ChatController.RewindResult?>(null)
    val rewindResult: StateFlow<com.andmx.ui2.chat.ChatController.RewindResult?> = _rewindResult.asStateFlow()

    fun rewindFiles() {
        if (_isLoading.value) return
        val id = _currentConversationId.value
        if (id <= 0L) return
        viewModelScope.launch {
            val res = controller.revertFileChanges(id)
            _rewindResult.value = res
            refreshGitInfo()
        }
    }

    fun clearRewindResult() { _rewindResult.value = null }

    private val _fileRewindOpen = MutableStateFlow(false)
    val fileRewindOpen: StateFlow<Boolean> = _fileRewindOpen.asStateFlow()

    fun openFileRewind() {
        if (fileChanges.value.isEmpty()) return
        _fileRewindOpen.value = true
    }

    fun dismissFileRewind() { _fileRewindOpen.value = false }

    fun revertSingleFile(path: String) {
        if (_isLoading.value) return
        val id = _currentConversationId.value
        if (id <= 0L) return
        viewModelScope.launch {
            val res = controller.revertFileChange(id, path)
            _rewindResult.value = res
            refreshGitInfo()
            if (fileChanges.value.isEmpty()) _fileRewindOpen.value = false
        }
    }

    /** ZCode selection side-chat 对齐：针对一段回复开独立会话，注入选段上下文。 */
    fun startSideChat(excerpt: String, question: String) {
        viewModelScope.launch {
            val project = projectManager.hostPath.value ?: projectManager.guestMountPath
            val id = repo.createConversation(project = project, title = tr("新任务"))
            val body = buildString {
                append("The user opened a side chat about this excerpt from the parent conversation:\n\n---\n")
                append(excerpt.take(6_000))
                append("\n---\n\nAnswer their question about it.")
            }
            controller.injectPersistedReminder(
                id,
                com.andmx.agent.SystemReminder.Source.SELECTION_SIDE_CHAT,
                body,
            )
            switchToConversation(id)
            sendMessage(question)
        }
    }

    // ── /fork /rewind /resume ─────────────────────────────────────────────

    private val _rewindPickerOpen = MutableStateFlow(false)
    val rewindPickerOpen: StateFlow<Boolean> = _rewindPickerOpen.asStateFlow()

    /** /rewind 的检查点候选：每条用户消息 = 「回到这轮发送前」。 */
    val rewindCheckpoints: StateFlow<List<ChatMessage>> =
        _messages.map { list -> list.filter { it.role == "user" } }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    fun openRewindPicker() {
        if (_isLoading.value) return
        if (rewindCheckpoints.value.isEmpty()) {
            appendLocalAssistant(tr("没有可回滚的检查点：先发送一条用户消息。"))
            return
        }
        _rewindPickerOpen.value = true
    }

    fun dismissRewindPicker() { _rewindPickerOpen.value = false }

    // ── /workflows ────────────────────────────────────────────

    data class WorkflowOpenHole(
        val siteId: String,
        val ordinal: Int,
        val name: String,
        val since: Long,
    )

    data class WorkflowArtifactView(
        val label: String,
        val path: String,
        val content: String,
    )

    private val _workflowsOpen = MutableStateFlow(false)
    val workflowsOpen: StateFlow<Boolean> = _workflowsOpen.asStateFlow()
    private val _workflowDefs = MutableStateFlow<List<com.andmx.agent.workflow.WorkflowDefinition>>(emptyList())
    val workflowDefs: StateFlow<List<com.andmx.agent.workflow.WorkflowDefinition>> = _workflowDefs.asStateFlow()
    private val _workflowRuns = MutableStateFlow<List<com.andmx.data.WorkflowStore.RunListItem>>(emptyList())
    val workflowRuns: StateFlow<List<com.andmx.data.WorkflowStore.RunListItem>> = _workflowRuns.asStateFlow()
    private val _workflowDetail = MutableStateFlow<com.andmx.agent.workflow.WorkflowRunSnapshot?>(null)
    val workflowDetail: StateFlow<com.andmx.agent.workflow.WorkflowRunSnapshot?> = _workflowDetail.asStateFlow()
    private val _workflowDetailEvents = MutableStateFlow<List<com.andmx.agent.workflow.WorkflowEvent>>(emptyList())
    val workflowDetailEvents: StateFlow<List<com.andmx.agent.workflow.WorkflowEvent>> = _workflowDetailEvents.asStateFlow()
    private val _workflowOpenHoles = MutableStateFlow<List<WorkflowOpenHole>>(emptyList())
    val workflowOpenHoles: StateFlow<List<WorkflowOpenHole>> = _workflowOpenHoles.asStateFlow()
    private val _workflowArtifactView = MutableStateFlow<WorkflowArtifactView?>(null)
    val workflowArtifactView: StateFlow<WorkflowArtifactView?> = _workflowArtifactView.asStateFlow()

    fun openWorkflows() {
        _workflowsOpen.value = true
        viewModelScope.launch {
            _workflowDefs.value = controller.workflowService.listDefinitions()
            _workflowRuns.value = controller.workflowService.listRuns()
        }
    }

    fun refreshWorkflowRuns() {
        viewModelScope.launch {
            _workflowRuns.value = controller.workflowService.listRuns()
        }
    }

    /** 时间线 workflow 卡的实时状态行（上游 workflow-card 等价）。 */
    suspend fun workflowStatusLine(runId: String): String? {
        val snap = controller.workflowService.getRun(runId) ?: return null
        val done = snap.phases.count {
            it.status == com.andmx.agent.workflow.WorkflowNodeStatus.completed
        }
        return buildString {
            append(snap.status.name.lowercase())
            snap.currentPhase?.let { append(" · $it") }
            if (snap.phases.isNotEmpty()) append(" · 阶段 $done/${snap.phases.size}")
        }
    }

    /** /expert 参数联想等轻量消费者：defs 为空时惰性加载一次。 */
    fun ensureWorkflowDefs() {
        if (_workflowDefs.value.isNotEmpty()) return
        viewModelScope.launch {
            _workflowDefs.value = controller.workflowService.listDefinitions()
        }
    }

    fun dismissWorkflows() {
        _workflowsOpen.value = false
        _workflowDetail.value = null
        _workflowDetailEvents.value = emptyList()
        _workflowOpenHoles.value = emptyList()
        _workflowArtifactView.value = null
    }

    fun openWorkflowDetail(runId: String) {
        viewModelScope.launch {
            val snapshot = controller.workflowService.getRun(runId)
            _workflowDetail.value = snapshot
            _workflowDetailEvents.value = controller.workflowService.events(runId).takeLast(60)
            _workflowOpenHoles.value = loadOpenHoles(runId, snapshot?.kind)
        }
    }

    fun dismissWorkflowDetail() {
        _workflowDetail.value = null
        _workflowDetailEvents.value = emptyList()
        _workflowOpenHoles.value = emptyList()
        _workflowArtifactView.value = null
    }

    fun openWorkflowArtifact(label: String, path: String) {
        if (path.isBlank()) return
        viewModelScope.launch {
            val content = controller.workflowService.readArtifactText(path)
                ?: "无法读取产物：$path"
            _workflowArtifactView.value = WorkflowArtifactView(
                label = label,
                path = path,
                content = content.take(128 * 1024),
            )
        }
    }

    fun dismissWorkflowArtifact() {
        _workflowArtifactView.value = null
    }

    private suspend fun loadOpenHoles(runId: String, kind: String?): List<WorkflowOpenHole> {
        if (kind != "dynamic") return emptyList()
        val raw = controller.dynamicWorkflowRunner.openHoles(runId)
        val array = runCatching {
            kotlinx.serialization.json.Json.parseToJsonElement(raw)
                as kotlinx.serialization.json.JsonArray
        }.getOrNull() ?: return emptyList()
        return array.mapNotNull { element ->
            val obj = element as? kotlinx.serialization.json.JsonObject ?: return@mapNotNull null
            fun text(key: String): String? =
                (obj[key] as? kotlinx.serialization.json.JsonPrimitive)?.content
            WorkflowOpenHole(
                siteId = text("siteId") ?: return@mapNotNull null,
                ordinal = text("ordinal")?.toIntOrNull() ?: 1,
                name = text("name").orEmpty(),
                since = text("since")?.toLongOrNull() ?: 0L,
            )
        }
    }

    fun cancelWorkflowRun(runId: String) {
        viewModelScope.launch {
            val snapshot = controller.workflowService.getRun(runId)
            if (snapshot?.kind == "dynamic") {
                controller.dynamicWorkflowRunner.cancel(runId)
            } else {
                controller.workflowService.cancel(runId)
            }
            _workflowRuns.value = controller.workflowService.listRuns()
            _workflowDetail.value = controller.workflowService.getRun(runId)
        }
    }

    fun resumeWorkflowRun(runId: String) {
        viewModelScope.launch {
            val snapshot = controller.workflowService.getRun(runId)
            val err = if (snapshot?.kind == "dynamic") {
                controller.dynamicWorkflowRunner.resume(runId).second
            } else {
                controller.workflowService.resume(
                    runId,
                    parentSessionId = _currentConversationId.value.takeIf { it > 0 }?.toString(),
                ).second
            }
            _workflowRuns.value = controller.workflowService.listRuns()
            _workflowDetail.value = controller.workflowService.getRun(runId)
            if (err != null) appendLocalAssistant("工作流恢复失败：$err")
        }
    }

    /** /dwf [list|cancel <runId>|resume <runId>]（上游 /dwf 子命令对齐）。 */
    fun handleWorkflowSlash(args: String) {
        val sub = args.substringBefore(' ').trim().lowercase()
        val runId = args.substringAfter(' ', "").trim()
        when {
            args.isBlank() || sub == "list" -> openWorkflows()
            sub == "cancel" -> {
                if (runId.isBlank()) {
                    openWorkflows()
                } else {
                    cancelWorkflowRun(runId)
                    openWorkflows()
                }
            }
            sub == "resume" -> {
                if (runId.isBlank()) {
                    appendLocalAssistant(tr("用法：/dwf resume <runId>"))
                } else {
                    resumeWorkflowRun(runId)
                    openWorkflowDetail(runId)
                }
            }
            sub == "holes" -> {
                if (runId.isBlank()) {
                    appendLocalAssistant(tr("用法：/dwf holes <runId>"))
                } else {
                    viewModelScope.launch {
                        val snapshot = controller.workflowService.getRun(runId)
                        val holes = loadOpenHoles(runId, snapshot?.kind)
                        appendLocalAssistant(
                            if (holes.isEmpty()) {
                                "工作流 $runId 当前没有等待补全的留白。"
                            } else {
                                buildString {
                                    append(tr("工作流 ")).append(runId).append(tr(" 的待补全留白：\n"))
                                    holes.forEach { hole ->
                                        append("- ").append(hole.siteId)
                                        if (hole.name.isNotBlank()) append(" · ").append(hole.name)
                                        append(tr("（第 ")).append(hole.ordinal).append(tr(" 个实例）\n"))
                                    }
                                    append(tr("用 FillWorkflowHole 提供补全后的脚本和 hole_id。"))
                                }
                            },
                        )
                    }
                    openWorkflowDetail(runId)
                }
            }
            else -> openWorkflowDetail(args)
        }
    }

    private fun createWorktreeTask() {
        val project = projectManager.hostPath.value?.takeUnless { projectManager.isRemote }
            ?: run {
                _error.value = tr("请先选择本地 Git 项目。")
                return
            }
        viewModelScope.launch {
            runCatching {
                val worktree = com.andmx.workspace.LocalWorktree.create(context, project)
                repo.createConversation(project, tr("Worktree 任务"), worktree.path)
            }.onSuccess(::switchToConversation).onFailure { _error.value = it.message }
        }
    }

    fun forkConversation(target: String = "", newWorktree: Boolean = false) {
        if (_isLoading.value) return
        viewModelScope.launch {
            val id = ensureConversationReady()
            val until = when {
                target.isBlank() -> Long.MAX_VALUE
                target == "latest" -> rewindCheckpoints.value.lastOrNull()?.id ?: Long.MAX_VALUE
                else -> target.toLongOrNull()
                    ?: _messages.value.firstOrNull {
                        it.role == "user" && it.id.toString().startsWith(target)
                    }?.id
            }
            if (until == null) {
                appendLocalAssistant("找不到检查点 `$target`。")
                return@launch
            }
            val newId = runCatching {
                val worktreePath = if (newWorktree) {
                    val task = requireNotNull(repo.conversation(id))
                    val source = com.andmx.workspace.LocalWorktree.restore(task.project, task.worktreePath)
                    com.andmx.workspace.LocalWorktree.create(context, task.project, source, carryChanges = true).path
                } else null
                requireNotNull(repo.forkConversation(id, until, worktreePath))
            }.getOrElse {
                _error.value = it.message?.takeIf { message -> message.isNotBlank() } ?: tr("分叉失败")
                return@launch
            }
            if (!newWorktree) runCatching { com.andmx.workspace.ChangeTracker.copy(id, newId) }
            runCatching { repo.recordSpawnEdge(id, newId, "completed") }
            runCatching {
                repo.addMessage(
                    conversationId = newId,
                    role = "reminder",
                    content = com.andmx.agent.SystemReminder.wrap(
                        com.andmx.agent.SystemReminder.Source.CONVERSATION_FORK,
                        "This conversation was forked from session #$id. The messages above were copied verbatim.",
                    ).trimEnd(),
                )
            }
            runCatching {
                repo.addMessage(
                    conversationId = newId,
                    role = "assistant",
                    content = "已从会话 #$id 分叉，以上为复制的历史。",
                )
            }
            switchToConversation(newId)
        }
    }

    /** 回滚到某条用户消息之前：对话截断 + 该时点之后的文件改动一并还原。 */
    fun rewindToCheckpoint(messageId: Long) {
        if (_isLoading.value) return
        _rewindPickerOpen.value = false
        val conversationId = _currentConversationId.value
        if (conversationId <= 0L) return
        val cut = _messages.value.firstOrNull { it.id == messageId && it.role == "user" }
            ?: return
        viewModelScope.launch {
            val files = runCatching { controller.revertFileChanges(conversationId, sinceMs = cut.createdAt) }
                .getOrNull()
            runCatching { controller.noteConversationRewind(conversationId, cut.content) }
            truncateFromUserMessage(conversationId, messageId)
            runCatching {
                controller.injectPersistedReminder(
                    conversationId,
                    com.andmx.agent.SystemReminder.Source.REWIND_NOTICE,
                    "The conversation was rewound to a checkpoint before the user's next message. " +
                        "Messages and tool calls after that point were removed; file changes made " +
                        "after the checkpoint were reverted where possible.",
                )
            }
            val fileNote = when {
                files == null || (files.reverted == 0 && files.unsafe == 0) -> ""
                else -> buildString {
                    append("\n文件改动：已回滚 ${files.reverted} 个")
                    if (files.unsafe > 0) {
                        append("，跳过 ${files.unsafe} 个被外部改动的文件（${files.unsafePaths.joinToString("、")}）")
                    }
                }
            }
            appendLocalAssistant("已回滚到该检查点。$fileNote".trim())
            refreshGitInfo()
        }
    }

    /** /resume [sessionId]：无参开抽屉挑选；带 id 直接恢复（上游 /resume 对齐）。 */
    fun resumeSession(sessionId: String = "") {
        if (sessionId.isBlank()) {
            appendLocalAssistant(tr("在左侧会话列表中选择要恢复的历史会话。"))
            ChatActionBus.openDrawer()
            return
        }
        viewModelScope.launch {
            val id = sessionId.toLongOrNull()
            val all = repo.conversationsByArchived(false) + repo.conversationsByArchived(true)
            val hit = if (id != null) {
                all.firstOrNull { it.id == id }
            } else {
                all.firstOrNull { it.id.toString().startsWith(sessionId) }
            }
            if (hit == null) {
                appendLocalAssistant("找不到会话 `$sessionId`。")
            } else if (hit.id == _currentConversationId.value) {
                appendLocalAssistant(tr("已在该会话中。"))
            } else {
                switchToConversation(hit.id)
            }
        }
    }

    /** /rewind [status|latest|checkpointId]：无参开选择器；latest/消息 id 直接回滚。 */
    fun handleRewindSlash(target: String) {
        if (target.isBlank()) {
            openRewindPicker()
            return
        }
        val checkpoints = rewindCheckpoints.value
        if (target == "status") {
            val latest = checkpoints.lastOrNull()
            appendLocalAssistant(
                if (latest == null) tr("没有可回滚的检查点：先发送一条用户消息。")
                else "最近检查点：#${latest.id} · ${latest.content.take(60)}",
            )
            return
        }
        val hit = if (target == "latest") {
            checkpoints.lastOrNull()
        } else {
            target.toLongOrNull()?.let { id -> checkpoints.firstOrNull { it.id == id } }
                ?: checkpoints.firstOrNull { it.id.toString().startsWith(target) }
        }
        if (hit == null) {
            appendLocalAssistant("找不到检查点 `$target`。可选：" +
                checkpoints.takeLast(5).joinToString("、") { "#${it.id}" })
            return
        }
        rewindToCheckpoint(hit.id)
    }

    /** assistant 消息赞/踩（上游 assistant-feedback）：同值再点清除。 */
    fun setMessageFeedback(messageId: Long, value: Int) {
        val cur = _messages.value.firstOrNull { it.id == messageId } ?: return
        val next = if (cur.feedback == value) 0 else value
        _messages.value = _messages.value.map {
            if (it.id == messageId) it.copy(feedback = next) else it
        }
        viewModelScope.launch { runCatching { repo.setMessageFeedback(messageId, next) } }
    }

    /** /continue：直接恢复最近一条会话（上游 /continue 对齐）。 */
    fun continueLatestSession() {
        viewModelScope.launch {
            val latest = repo.conversationsByArchived(false)
                .firstOrNull { it.id != _currentConversationId.value }
            if (latest == null) {
                appendLocalAssistant(tr("没有可恢复的历史会话。"))
            } else {
                switchToConversation(latest.id)
            }
        }
    }

    // ── 切模型上下文守卫 ───────────────────────────────────────────────────
    data class ModelSwitchGuard(
        val providerId: String,
        val modelId: String,
        val modelLabel: String,
        val used: Int,
        val target: Int,
        val running: Boolean,
    )

    private val _modelSwitchGuard = MutableStateFlow<ModelSwitchGuard?>(null)
    val modelSwitchGuard: StateFlow<ModelSwitchGuard?> = _modelSwitchGuard.asStateFlow()

    /** /model [list|provider/model|modelId]：上游语义——空/list 列可选，带参直切。 */
    private suspend fun handleModelSlash(args: String) {
        if (args.isBlank()) {
            ChatActionBus.openModelMenu()
            return
        }
        val providers = providerStore.providers.first().filter { it.enabled }
        val settings = settingsStore.settings.first()
        val current = providers.firstOrNull { it.id == settings.activeProviderId } ?: providerStore.primary.first()
        if (args.equals("list", true)) {
            val curProvider = current
            val curModel = settings.model
            val body = buildString {
                appendLine("当前：`${curProvider?.id ?: "-"}/${curModel.ifBlank { "-" }}`")
                appendLine(tr("可选模型："))
                providers.forEach { p ->
                    p.models.keys.forEach { m ->
                        val mark = if (p.id == curProvider?.id && m == curModel) "（current）" else ""
                        appendLine("- `${p.id}/$m`$mark")
                    }
                }
            }.trim()
            appendLocalAssistant(body)
            return
        }
        val slash = args.indexOf('/')
        val hit = if (slash > 0) {
            val pid = args.substringBefore('/').trim()
            val mid = args.substringAfter('/').trim()
            providers.firstOrNull { it.id.equals(pid, true) }?.let { p -> p to mid }
        } else {
            (listOfNotNull(current) + providers).firstNotNullOfOrNull { p ->
                if (args in p.models) p to args else null
            }
        }
        if (hit == null || hit.second.isBlank() || hit.second !in hit.first.models) {
            appendLocalAssistant("未知模型 `$args`。用法 `/model <provider/model>` 或 `/model list`")
            return
        }
        requestSwitchModel(hit.first.id, hit.second)
    }

    fun requestSwitchModel(providerId: String, modelId: String) {
        viewModelScope.launch {
            val providers = providerStore.providers.firstOrNull().orEmpty()
            val provider = providers.firstOrNull { it.id == providerId }
            val target = provider?.models?.get(modelId)
            val window = target?.contextWindow?.takeIf { it > 0 } ?: 0
            val maxOut = target?.maxOutputTokens ?: 0
            val effective = if (window > 0) (window - maxOut).coerceAtLeast(1) else 0
            val used = _contextTokens.value
            if (effective > 0 && used > effective) {
                _modelSwitchGuard.value = ModelSwitchGuard(
                    providerId = providerId,
                    modelId = modelId,
                    modelLabel = target?.displayName?.takeIf { it.isNotBlank() } ?: modelId,
                    used = used,
                    target = effective,
                    running = _isLoading.value,
                )
            } else {
                switchModel(providerId, modelId)
                _modelSwitchGuard.value = null
            }
        }
    }

    fun confirmSwitchModel(compressFirst: Boolean) {
        val g = _modelSwitchGuard.value ?: return
        _modelSwitchGuard.value = null
        if (compressFirst && !g.running) {
            viewModelScope.launch {
                val id = ensureConversationReady()
                runCatching { controller.compactConversation(id) }
                refreshContextUsage()
                switchModel(g.providerId, g.modelId)
            }
        } else {
            switchModel(g.providerId, g.modelId)
        }
    }

    fun cancelSwitchModel() { _modelSwitchGuard.value = null }

    private fun drainQueue(owner: Long = _currentConversationId.value) {
        if (owner in dispatching || interruptions.value.any { it.id == owner } || controller.isTurnRunning(owner) || compactJobs[owner]?.isActive == true) return
        if (owner == _currentConversationId.value) {
            if (_queuePaused.value != QueuePause.NONE) return
            _steeringMessage.value = null
            val next = _queue.value.firstOrNull() ?: return
            if (pauseForVideoError(next)) return
            _queue.value = _queue.value.drop(1)
            dispatchQueued(next, owner, _queue.value)
            return
        }
        val queue = backgroundQueues[owner] ?: return
        if (queue.pause != QueuePause.NONE) return
        val next = queue.items.firstOrNull() ?: return
        if (composerConfig.value.videoError(next.videos) != null) {
            backgroundQueues[owner] = queue.copy(pause = QueuePause.ERROR)
            return
        }
        val remaining = queue.items.drop(1)
        if (remaining.isEmpty()) backgroundQueues.remove(owner)
        else backgroundQueues[owner] = queue.copy(items = remaining)
        dispatchQueued(next, owner, remaining)
    }

    private var queueWrite: Job? = null
    private val dispatching = mutableSetOf<Long>()

    private fun writeQueue(block: suspend () -> Unit) {
        val earlier = queueWrite
        queueWrite = viewModelScope.launch {
            earlier?.join()
            try {
                block()
            } catch (e: Exception) {
                ensureActive()
                _error.value = e.message ?: tr("无法保存队列")
            }
        }
    }

    private fun dispatchQueued(raw: QueuedMessage, owner: Long, remaining: List<QueuedMessage>) {
        val item = raw.identified()
        dispatching.add(owner)
        writeQueue {
            try {
                val json = if (remaining.isEmpty()) "" else kotlinx.serialization.json.Json.encodeToString(remaining)
                if (controller.isTurnRunning(owner) || !repo.claimInput(owner, item.requestId, kotlinx.serialization.json.Json.encodeToString(item), json)) {
                    val saved = readQueue(owner)
                    if (owner == _currentConversationId.value) _queue.value = saved
                    else if (saved.isNotEmpty()) backgroundQueues[owner] = TaskQueue(saved, QueuePause.STOPPED)
                    return@writeQueue
                }
                val cmd = if (item.goalCommand) SlashCommands.parse(item.text) as? SlashResult.Goal else null
                if (cmd == null) {
                    runTurn(item.text, item.images, videos = item.videos, owner = owner, input = item)
                } else if (!applyGoalCommand(cmd, owner, item)) {
                    repo.rejectInput(owner)
                }
            } catch (e: Exception) {
                currentCoroutineContext().ensureActive()
                repo.settleTurn(owner)
                val saved = readQueue(owner)
                if (owner == _currentConversationId.value) {
                    _queue.value = saved
                    pauseQueue(QueuePause.ERROR)
                } else backgroundQueues[owner] = TaskQueue(saved, QueuePause.ERROR)
                throw e
            } finally {
                dispatching.remove(owner)
            }
        }
    }

    /** ZCode 对齐：stop 后队列不丢，进入暂停态等用户手动继续。 */
    fun resumeQueue() {
        if (_isLoading.value) return
        _queuePaused.value = QueuePause.NONE
        drainQueue()
    }

    private fun pauseQueue(reason: QueuePause) {
        if (_queue.value.isNotEmpty()) _queuePaused.value = reason
    }

    private fun pauseForVideoError(item: QueuedMessage): Boolean {
        val error = composerConfig.value.videoError(item.videos) ?: return false
        _error.value = error
        pauseQueue(QueuePause.ERROR)
        return true
    }

    fun removeFromQueue(index: Int) {
        _queue.value = _queue.value.filterIndexed { i, _ -> i != index }
        persistQueue()
    }

    /** ZCode 队列面板编辑对齐：取出排队消息回填输入框。 */
    fun takeQueuedForEdit(index: Int): QueuedMessage? {
        val item = _queue.value.getOrNull(index) ?: return null
        _queue.value = _queue.value.filterIndexed { i, _ -> i != index }
        persistQueue()
        return item
    }

    fun sendQueuedNow(index: Int) {
        val item = _queue.value.getOrNull(index) ?: return
        if (pauseForVideoError(item)) return
        val id = _currentConversationId.value
        if (id in dispatching || interruptions.value.any { it.id == id }) return
        if (compactJob?.isActive == true || (_isLoading.value || controller.isTurnRunning(id)) &&
            (item.goalCommand || item.images.isNotEmpty() || item.videos.isNotEmpty())
        ) {
            moveQueued(index, -index)
            return
        }
        _queue.value = _queue.value.filterIndexed { i, _ -> i != index }
        if (_isLoading.value || controller.isTurnRunning(id)) {
            if (controller.steerActiveTurn(id, item.text)) {
                persistQueue()
                admitGuide(item.text, promoteAgents = true)
            } else {
                _queue.value = listOf(item) + _queue.value
                persistQueue()
            }
        } else {
            dispatchQueued(item, id, _queue.value)
        }
    }

    fun moveQueued(index: Int, delta: Int) {
        val list = _queue.value.toMutableList()
        val target = index + delta
        if (index !in list.indices || target !in list.indices) return
        val item = list.removeAt(index)
        list.add(target, item)
        _queue.value = list
        persistQueue()
    }

    private fun decodeImageUrls(json: String): List<String>? {
        if (json.isBlank()) return null
        return runCatching {
            (kotlinx.serialization.json.Json.parseToJsonElement(json)
                as? kotlinx.serialization.json.JsonArray)
                ?.mapNotNull { (it as? kotlinx.serialization.json.JsonPrimitive)?.content }
                ?.takeIf { it.isNotEmpty() }
        }.getOrNull()
    }

    /** busy 期排队输入落盘：进程重启后经 PendingCommandRecoveryBanner 恢复。 */
    private fun persistQueue(id: Long = _currentConversationId.value, items: List<QueuedMessage> = _queue.value) {
        if (id <= 0L) return
        writeQueue {
            val json = withContext(Dispatchers.Default) {
                if (items.isEmpty()) "" else kotlinx.serialization.json.Json.encodeToString(items)
            }
            repo.setPendingQueue(id, json)
        }
    }

    private val _recoverableQueue = MutableStateFlow<List<QueuedMessage>>(emptyList())
    val recoverableQueue: StateFlow<List<QueuedMessage>> = _recoverableQueue.asStateFlow()

    private suspend fun loadQueueFor(conversationId: Long) {
        queueWrite?.takeUnless { it === currentCoroutineContext()[Job] }?.join()
        val restored = readQueue(conversationId)
        currentCoroutineContext().ensureActive()
        if (_currentConversationId.value == conversationId) {
            _queue.value = restored
            if (restored.isNotEmpty() && !controller.isTurnRunning(conversationId)) _queuePaused.value = QueuePause.STOPPED
            _recoverableQueue.value = emptyList()
        }
    }

    private suspend fun readQueue(conversationId: Long): List<QueuedMessage> {
        val raw = runCatching { repo.conversation(conversationId)?.pendingQueueJson.orEmpty() }
            .getOrDefault("")
        return QueuedMessage.decode(raw)
    }

    fun recoverPendingQueue() {
        val items = _recoverableQueue.value
        if (items.isEmpty()) return
        _queue.value = _queue.value + items
        _recoverableQueue.value = emptyList()
        persistQueue()
    }

    fun discardPendingQueue() {
        _recoverableQueue.value = emptyList()
        val id = _currentConversationId.value
        if (id > 0L) viewModelScope.launch { runCatching { repo.setPendingQueue(id, "") } }
    }

    // ── 配置链写入 ─────────────────────────────────────────────────────────

    fun switchModel(providerId: String, modelId: String) {
        viewModelScope.launch {
            val cur = settingsStore.settings.firstOrNull() ?: ProviderSettings()
            // 先切换 primary provider，再写 model 选择
            if (providerId.isNotBlank()) {
                providerStore.setPrimary(providerId)
            }
            settingsStore.update(
                cur.copy(
                    activeProviderId = providerId,
                    model = modelId,
                ),
            )
        }
    }

    fun setReasoningEffort(effort: String) {
        viewModelScope.launch {
            val cur = settingsStore.settings.firstOrNull() ?: ProviderSettings()
            settingsStore.update(cur.copy(reasoningEffort = effort))
        }
    }

    private suspend fun handleEffortSlash(args: String) {
        val config = composerConfig.value
        val levels = config.reasoning?.selectableLevels.orEmpty()
        if (levels.isEmpty()) {
            appendLocalAssistant(tr("当前模型不支持推理档位。"))
            return
        }
        val arg = args.trim()
        if (arg.isEmpty() || arg.equals("list", true)) {
            val body = levels.joinToString("\n") { if (it == config.reasoningEffort) "- $it  [current]" else "- $it" }
            appendLocalAssistant(tr("推理强度：") + "\n" + body)
            return
        }
        val target = levels.firstOrNull { it.equals(arg, true) } ?: when {
            isThoughtOff(arg) -> levels.firstOrNull(::isThoughtOff)
            arg.equals("on", true) -> levels.lastOrNull { !isThoughtOff(it) }
            else -> null
        }
        if (target == null) {
            appendLocalAssistant("未知推理档位「$arg」。可选：" + levels.joinToString("、"))
            return
        }
        setReasoningEffort(target)
        appendLocalAssistant("已设置推理强度：$target")
    }

    fun cycleConversation(delta: Int) {
        viewModelScope.launch {
            val list = repo.conversationsByArchived(false)
                .sortedByDescending { maxOf(it.updatedAt, it.createdAt) }
            if (list.isEmpty()) return@launch
            val cur = _currentConversationId.value
            val idx = list.indexOfFirst { it.id == cur }.let { if (it < 0) 0 else it }
            val next = list[Math.floorMod(idx + delta, list.size)]
            if (next.id != cur) switchToConversation(next.id)
        }
    }

    fun adjustUiFont(delta: Int?) {
        viewModelScope.launch {
            val cur = settingsStore.settings.firstOrNull() ?: return@launch
            val size = if (delta == null) 14 else (cur.uiFontSizePx + delta).coerceIn(12, 20)
            if (size != cur.uiFontSizePx) settingsStore.update(cur.copy(uiFontSizePx = size))
        }
    }

    fun cycleTheme() {
        viewModelScope.launch {
            val cur = settingsStore.settings.firstOrNull() ?: return@launch
            val next = when (cur.themeMode) {
                "light" -> "dark"
                "dark" -> "system"
                else -> "light"
            }
            settingsStore.update(cur.copy(themeMode = next))
        }
    }

    fun setExecMode(mode: ExecMode) {
        requestExecMode(mode)
    }

    private fun requestExecMode(mode: ExecMode): Boolean {
        val id = _currentConversationId.value
        val current = controller.executionMode(id)?.permission ?: composerConfig.value.execMode
        if (requiresYoloConfirmation(current, mode)) {
            _pendingYoloConfirmation.value = true
            return false
        }
        controller.applyExecMode(mode, id, selectPermission = true)
        return true
    }

    fun confirmYoloMode() {
        if (!_pendingYoloConfirmation.value) return
        _pendingYoloConfirmation.value = false
        controller.applyExecMode(ExecMode.YOLO, _currentConversationId.value, selectPermission = true)
    }

    fun cancelYoloMode() {
        _pendingYoloConfirmation.value = false
    }

    fun exitPlanMode() {
        controller.exitPlan(_currentConversationId.value)
    }

    // ── 上下文 chips ───────────────────────────────────────────────────────

    fun addContextChip(chip: ContextChip) {
        if (_contextChips.value.any { it.id == chip.id }) return
        _contextChips.value = _contextChips.value + chip
    }

    fun removeContextChip(id: String) {
        _contextChips.value = _contextChips.value.filterNot { it.id == id }
    }

    fun addFileContext(path: String) {
        val label = path.substringAfterLast('/').ifBlank { path }
        addContextChip(
            ContextChip(
                id = "file:$path",
                kind = ContextChipKind.FILE,
                label = "@$label",
                payload = path,
            ),
        )
    }

    /**
     * 对话引用（ZCode chat.selections 对齐）：把一条消息引用到输入框。
     * 超限返回拒绝原因（单条 8k / 最多 8 条 / 总计 16k），由 UI 提示。
     */
    fun addMessageSelection(messageId: Long, role: String, content: String): String? {
        val id = "msg:$messageId"
        val result = MessageSelections.validate(_contextChips.value, content, id)
        if (result is MessageSelections.AddResult.Rejected) return result.reason
        val typeLabel = if (role == "user") tr("用户消息") else tr("助手消息")
        addContextChip(
            ContextChip(
                id = id,
                kind = ContextChipKind.MESSAGE,
                label = "$typeLabel #${messageId}",
                payload = content,
            ),
        )
        return null
    }

    /** @ 提及子代理（ZCode @agents 对齐）：消息内联 @agent:<name>。 */
    fun addAgentContext(name: String) {
        val bare = name.trim().removePrefix("@")
        if (bare.isBlank()) return
        addContextChip(
            ContextChip(
                id = "agent:$bare",
                kind = ContextChipKind.AGENT,
                label = bare,
                payload = bare,
            ),
        )
    }

    /** 长文本粘贴转附件 chip（ZCode paste-as-attachment 对齐）。 */
    fun addPastedText(content: String) {
        if (content.isBlank()) return
        addContextChip(
            ContextChip(
                id = "paste:${java.util.UUID.randomUUID()}",
                kind = ContextChipKind.PASTE,
                label = "粘贴文本 ${content.length} 字符",
                payload = content,
            ),
        )
    }

    fun addConversationContext(pick: ConversationPick) {
        addContextChip(
            ContextChip(
                id = "conv:${pick.id}",
                kind = ContextChipKind.CONVERSATION,
                label = "#${pick.title}",
                payload = pick.id.toString(),
            ),
        )
    }

    fun addSkillContext(skill: SkillInstaller.InstalledSkill) {
        addSkillByName(skill.name, skill.path)
    }

    fun addSkillByName(name: String, path: String) {
        val bare = name.trim().removePrefix("$").removePrefix("/")
        if (bare.isBlank()) return
        addContextChip(
            ContextChip(
                id = "skill:$bare",
                kind = ContextChipKind.SKILL,
                label = bare,
                payload = path.ifBlank { bare },
            ),
        )
    }

    fun addCommandByName(name: String, payload: String = "") {
        val raw = name.trim().let { if (it.startsWith("/")) it else "/$it" }
        val bare = raw.removePrefix("/")
        if (bare.isBlank()) return
        val skill = _skills.value.firstOrNull { it.name.equals(bare, ignoreCase = true) }
        if (skill != null) {
            addSkillByName(skill.name, skill.path)
            return
        }
        addContextChip(
            ContextChip(
                id = "cmd:$bare",
                kind = ContextChipKind.COMMAND,
                label = bare,
                payload = payload.ifBlank { raw },
            ),
        )
    }


    private fun annotateProcessMessages(
        messages: List<ChatMessage>,
        tools: List<ToolCall>,
    ): List<ChatMessage> {
        return TurnProcessFolding.markProcessMessages(messages, tools.map { it.sortKey })
    }

    private fun finalizeReasoning() {
        val id = currentReasoningId ?: return
        val text = currentReasoningText.toString()
        currentReasoningId = null
        currentReasoningText.clear()
        if (text.isBlank()) {
            _reasonings.value = _reasonings.value.filterNot { it.id == id }
            return
        }
        _reasonings.value = _reasonings.value.map {
            if (it.id == id) {
                val duration = (System.currentTimeMillis() - it.sortKey).coerceAtLeast(0L)
                it.copy(content = text, isStreaming = false, durationMs = duration)
            } else it
        }
    }

    private fun nextProcessSortKey(): Long {
        val now = System.currentTimeMillis()
        processSortCursor = maxOf(processSortCursor + 1L, now)
        return processSortCursor
    }

    private val outputBuffers = mutableMapOf<String, StringBuilder>()
    private var outputFlush: Job? = null

    private fun flushOutputs() {
        if (outputBuffers.isEmpty()) return
        _toolCalls.value = _toolCalls.value.map { call ->
            val chunk = outputBuffers[call.id]
            if (call.isRunning && chunk != null) call.copy(
                output = (call.output.orEmpty() + chunk).takeLast(MAX_LIVE_TOOL_OUTPUT_CHARS),
            ) else call
        }
        outputBuffers.clear()
    }

    private fun handleEvent(event: ChatEvent) {
        when (event) {
            is ChatEvent.StepStarted -> {
                if (turnStartedAtMs == 0L) {
                    turnStartedAtMs = event.startedAtMs
                    val usage = controller.tokenUsage.value
                    turnUsageBaselineOutput = usage.output
                    turnUsageBaselineTotal = usage.total
                }
                turnStepCount += 1
            }
            is ChatEvent.FirstToken -> {
                if (turnFirstTokenAtMs == 0L) turnFirstTokenAtMs = event.atMs
            }
            is ChatEvent.UserMessage -> {
                if (event.promptId != null && _messages.value.any { it.id == event.promptId }) return
                val key = nextProcessSortKey()
                _messages.value += ChatMessage(
                    id = event.promptId ?: key,
                    role = "user",
                    content = event.text,
                    sortKey = key,
                    createdAt = key,
                    imageUrls = event.imageUrls,
                )
            }
            is ChatEvent.ReasoningChunk -> {
                val first = currentReasoningId == null
                if (first) {
                    val key = nextProcessSortKey()
                    currentReasoningId = "think-$key"
                    currentReasoningText.clear()
                    _reasonings.value = _reasonings.value + ReasoningItem(
                        id = currentReasoningId!!,
                        content = "",
                        isStreaming = true,
                        sortKey = key,
                    )
                }
                currentReasoningText.append(event.text)
                liveReasoning.publish(currentReasoningId!!, currentReasoningText)
            }
            is ChatEvent.ReasoningDone -> {
                finalizeReasoning()
            }
            is ChatEvent.AssistantChunk -> {
                finalizeReasoning()
                currentAssistantText.append(event.text)
                if (streamingMessageId == 0L) {
                    val key = nextProcessSortKey()
                    streamingMessageId = key
                    _messages.value += ChatMessage(
                        id = key, role = "assistant", content = event.text, isStreaming = true,
                        sortKey = key, isProcess = true, createdAt = key,
                    )
                }
                liveAssistant.publish(streamingMessageId.toString(), currentAssistantText)
            }
            is ChatEvent.AssistantComplete -> {
                val text = event.fullText
                currentAssistantText.clear()
                val completedStreamId = streamingMessageId
                streamingMessageId = 0L
                if (text.isBlank()) {
                    // drop empty streaming placeholder
                    val current = _messages.value.toMutableList()
                    val lastIndex = current.indexOfLast { it.role == "assistant" && it.isStreaming }
                    if (lastIndex >= 0) {
                        current.removeAt(lastIndex)
                        _messages.value = current
                    }
                    return
                }
                val current = _messages.value.toMutableList()
                val streamIndex = current.indexOfLast {
                    it.role == "assistant" && (it.isStreaming || (completedStreamId != 0L && it.id == completedStreamId))
                }
                // Intermediate process narration stays as its own item (ZCode agent_message).
                // Only mark final answer when turn ends (Done) — for now each complete is process
                // if tools continue; Done will promote the last one.
                val isProcess = true
                val finishedAt = System.currentTimeMillis()
                if (streamIndex >= 0) {
                    val prev = current[streamIndex]
                    current[streamIndex] = prev.copy(
                        content = text,
                        isStreaming = false,
                        isProcess = isProcess,
                        createdAt = if (prev.createdAt > 0L) prev.createdAt else prev.sortKey,
                        completedAt = finishedAt,
                    )
                } else {
                    val key = nextProcessSortKey()
                    current.add(
                        ChatMessage(
                            id = key,
                            role = "assistant",
                            content = text,
                            isStreaming = false,
                            sortKey = key,
                            isProcess = isProcess,
                            createdAt = key,
                            completedAt = finishedAt,
                        ),
                    )
                }
                _messages.value = current
            }
            is ChatEvent.ToolCallArgsDelta -> {
                finalizeReasoning()
                val current = _toolCalls.value.toMutableList()
                val byId = event.id?.let { id -> current.indexOfFirst { it.id == id } } ?: -1
                val byNameRunning = if (byId < 0 && !event.name.isNullOrBlank()) {
                    current.indexOfFirst { it.isRunning && it.name == event.name }
                } else -1
                val idx = when {
                    byId >= 0 -> byId
                    byNameRunning >= 0 -> byNameRunning
                    else -> -1
                }
                if (idx >= 0) {
                    val prev = current[idx]
                    current[idx] = prev.copy(
                        id = event.id ?: prev.id,
                        name = event.name ?: prev.name,
                        args = event.args,
                        isRunning = true,
                    )
                    _toolCalls.value = current
                } else if (ToolPresentation.showStreamingPlaceholder(event.name)) {
                    _toolCalls.value = current + ToolCall(
                        id = event.id ?: "stream-tool-${event.index}",
                        name = event.name ?: "tool",
                        args = event.args,
                        isRunning = true,
                        sortKey = nextProcessSortKey(),
                    )
                }
            }
            is ChatEvent.ToolCallStarted -> {
                finalizeReasoning()
                val msgs = _messages.value.toMutableList()
                val streamIndex = msgs.indexOfLast { it.role == "assistant" && it.isStreaming }
                if (streamIndex >= 0) {
                    msgs[streamIndex] = msgs[streamIndex].copy(
                        content = currentAssistantText.toString().ifBlank { msgs[streamIndex].content },
                        isStreaming = false,
                        isProcess = true,
                    )
                    currentAssistantText.clear()
                    streamingMessageId = 0L
                    _messages.value = msgs
                }
                val tools = _toolCalls.value.toMutableList()
                val existing = tools.indexOfFirst {
                    it.id == event.id ||
                        (it.isRunning && it.name == event.name && (it.id.startsWith("stream-tool-") || it.args == event.args.take(it.args.length)))
                }
                if (existing >= 0) {
                    val prev = tools[existing]
                    tools[existing] = prev.copy(
                        id = event.id,
                        name = event.name,
                        args = event.args.ifBlank { prev.args },
                        isRunning = true,
                    )
                    _toolCalls.value = tools
                } else {
                    _toolCalls.value = tools + ToolCall(
                        id = event.id,
                        name = event.name,
                        args = event.args,
                        isRunning = true,
                        sortKey = nextProcessSortKey(),
                    )
                }
            }
            is ChatEvent.ToolOutputDelta -> {
                val buffer = outputBuffers.getOrPut(event.id) { StringBuilder() }
                buffer.append(event.text)
                if (buffer.length > MAX_LIVE_TOOL_OUTPUT_CHARS) buffer.delete(0, buffer.length - MAX_LIVE_TOOL_OUTPUT_CHARS)
                if (outputFlush?.isActive != true) outputFlush = viewModelScope.launch {
                    kotlinx.coroutines.delay(64)
                    flushOutputs()
                }
            }
            is ChatEvent.ToolCallFinished -> {
                outputBuffers.remove(event.id)
                val current = _toolCalls.value.toMutableList()
                val index = current.indexOfFirst { it.id == event.id }
                if (index >= 0) {
                    current[index] = current[index].copy(
                        output = event.output, isRunning = false, isError = event.isError,
                        imageUrls = event.imageUrls, durationMs = event.durationMs,
                    )
                }
                _toolCalls.value = current
                refreshContextUsage()
            }
            is ChatEvent.PlanUpdated -> {
            }
            is ChatEvent.ApprovalRequested -> {
                if (_approvals.value.none { it.id == event.id }) {
                    _approvals.value = _approvals.value + ApprovalItem(
                        id = event.id,
                        toolName = event.toolName,
                        summary = event.summary,
                        modeLabel = event.modeLabel,
                        status = "pending",
                    )
                }
            }
            is ChatEvent.ApprovalResolved -> {
                _approvals.value = _approvals.value.map {
                    if (it.id == event.id) it.copy(status = if (event.allowed) "allowed" else "denied") else it
                }
            }
            is ChatEvent.SubAgentStarted,
            is ChatEvent.SubAgentDelta,
            is ChatEvent.SubAgentToolActivity,
            is ChatEvent.SubAgentCompleted,
            is ChatEvent.SubAgentFailed -> handleSideEvent(event)
            is ChatEvent.GoalVerifying -> {
                val key = nextProcessSortKey()
                _goalVerifications.value = _goalVerifications.value + GoalVerifyItem(
                    iteration = event.iteration,
                    sortKey = key,
                )
            }
            is ChatEvent.GoalVerified -> {
                val list = _goalVerifications.value
                val idx = list.indexOfLast { it.iteration == event.iteration && it.passed == null }
                val item = GoalVerifyItem(
                    iteration = event.iteration,
                    passed = event.passed,
                    reason = event.reason,
                    nextAction = event.nextAction,
                    sortKey = if (idx >= 0) list[idx].sortKey else nextProcessSortKey(),
                )
                _goalVerifications.value = if (idx >= 0) {
                    list.toMutableList().also { it[idx] = item }
                } else {
                    list + item
                }
            }
            is ChatEvent.Retrying -> {
                _retryStatus.value = "请求失败，${event.delayMs / 1000}s 后重试（${event.attempt}/${event.maxAttempts}）"
            }
            is ChatEvent.Error -> {
                _retryStatus.value = null
                _error.value = event.message
                finalizeReasoning()
                val partial = currentAssistantText.toString()
                _messages.value = _messages.value.map { if (it.isStreaming) it.copy(content = partial, isStreaming = false) else it }
                currentAssistantText.clear()
                streamingMessageId = 0L
                pauseQueue(QueuePause.ERROR)
            }
            is ChatEvent.Done -> {
                _retryStatus.value = null
                finalizeReasoning()
                // Turn 指标收口（诚实规则：时间戳不完整则不产出）。
                turnEndedAtMs = System.currentTimeMillis()
                val usage = controller.tokenUsage.value
                val reading = TurnMetrics.reading(
                    turnStartMs = turnStartedAtMs,
                    firstTokenMs = turnFirstTokenAtMs,
                    turnEndMs = turnEndedAtMs,
                    outputTokens = (usage.output - turnUsageBaselineOutput).coerceAtLeast(0),
                    totalTokens = (usage.total - turnUsageBaselineTotal).coerceAtLeast(0),
                )
                _lastTurnMetrics.value = reading.takeIf { it.ttftMs != null }
                turnStartedAtMs = 0L
                turnFirstTokenAtMs = 0L
                turnEndedAtMs = 0L
                turnUsageBaselineOutput = 0
                turnUsageBaselineTotal = 0
                // Last assistant item without trailing tools becomes final answer (non-process).
                val msgs = _messages.value.toMutableList()
                val tools = _toolCalls.value
                val lastToolKey = tools.maxOfOrNull { it.sortKey } ?: -1L
                val lastAssistantIndex = msgs.indexOfLast { it.role == "assistant" && !it.isStreaming }
                val now = System.currentTimeMillis()
                if (lastAssistantIndex >= 0) {
                    val m = msgs[lastAssistantIndex]
                    if (m.sortKey >= lastToolKey) {
                        msgs[lastAssistantIndex] = m.copy(
                            isProcess = false,
                            completedAt = if (m.completedAt > 0L) m.completedAt else now,
                            createdAt = if (m.createdAt > 0L) m.createdAt else m.sortKey,
                        )
                        _messages.value = msgs
                    }
                }
                // close dangling stream
                val streamIdx = msgs.indexOfLast { it.isStreaming }
                if (streamIdx >= 0) {
                    val m = msgs[streamIdx]
                    msgs[streamIdx] = m.copy(
                        isStreaming = false,
                        content = currentAssistantText.toString().ifBlank { m.content },
                        isProcess = false,
                        completedAt = now,
                        createdAt = if (m.createdAt > 0L) m.createdAt else m.sortKey,
                    )
                    _messages.value = msgs
                }
                currentAssistantText.clear()
                streamingMessageId = 0L
                refreshContextUsage()
            }
        }
    }

    private fun handleSideEvent(event: ChatEvent) {
        when (event) {
            is ChatEvent.SubAgentStarted -> {
                val list = _subAgentItems.value.toMutableList()
                val idx = list.indexOfFirst { it.id == event.agentId }
                val item = SubAgentItem(
                    id = event.agentId,
                    task = event.task,
                    state = "RUNNING",
                    result = "",
                )
                if (idx >= 0) list[idx] = item else list += item
                _subAgentItems.value = list
            }
            is ChatEvent.SubAgentDelta -> {
                val list = _subAgentItems.value.toMutableList()
                val idx = list.indexOfFirst { it.id == event.agentId }
                if (idx >= 0) {
                    val cur = list[idx]
                    list[idx] = cur.copy(result = (cur.result + event.text).takeLast(4000), state = "RUNNING")
                    _subAgentItems.value = list
                }
            }
            is ChatEvent.SubAgentToolActivity -> {
                val list = _subAgentItems.value.toMutableList()
                val idx = list.indexOfFirst { it.id == event.agentId }
                if (idx >= 0) {
                    val cur = list[idx]
                    val line = buildString {
                        append(if (event.running) "▶ " else "✓ ")
                        append(event.toolName)
                        val d = event.detail.trim().replace('\n', ' ')
                        if (d.isNotBlank()) append(" · ").append(d.take(80))
                    }
                    val acts = (cur.activities + line).takeLast(30)
                    list[idx] = cur.copy(activities = acts, state = "RUNNING")
                    _subAgentItems.value = list
                }
            }
            is ChatEvent.SubAgentCompleted -> {
                val list = _subAgentItems.value.toMutableList()
                val idx = list.indexOfFirst { it.id == event.agentId }
                if (idx >= 0) {
                    list[idx] = list[idx].copy(state = "COMPLETED", result = event.result.take(2000))
                } else {
                    list += SubAgentItem(id = event.agentId, task = event.agentId, state = "COMPLETED", result = event.result.take(2000))
                }
                _subAgentItems.value = pruneSubAgentItems(list)
            }
            is ChatEvent.SubAgentFailed -> {
                val list = _subAgentItems.value.toMutableList()
                val idx = list.indexOfFirst { it.id == event.agentId }
                if (idx >= 0) {
                    list[idx] = list[idx].copy(state = "FAILED", result = event.error.take(1000))
                } else {
                    list += SubAgentItem(id = event.agentId, task = event.agentId, state = "FAILED", result = event.error.take(1000))
                }
                _subAgentItems.value = pruneSubAgentItems(list)
            }
            else -> handleEvent(event)
        }
    }

    fun resolveApproval(
        request: ApprovalRequest,
        allow: Boolean,
        scope: ApprovalScope = ApprovalScope.ONCE,
        suggestion: com.andmx.agent.permission.PermissionSuggestion? = null,
    ) {
        if (request.conversationId != _currentConversationId.value) return
        if (!controller.resolveApproval(request, allow, scope, suggestion)) return
        val denied = scope == ApprovalScope.SESSION_DENY ||
            scope == ApprovalScope.PROJECT_DENY
        _approvals.value = _approvals.value.map {
            if (it.id == request.id) it.copy(status = if (allow && !denied) "allowed" else "denied") else it
        }
    }

    fun resolveUserQuestion(request: ApprovalRequest, answersJson: String) {
        if (request.conversationId != _currentConversationId.value) return
        if (!controller.resolveUserQuestion(request, answersJson)) return
        _approvals.value = _approvals.value.map {
            if (it.id == request.id) it.copy(status = "allowed", summary = answersJson.take(200)) else it
        }
    }

    fun snoozeUserQuestion(request: ApprovalRequest) {
        if (request.conversationId == _currentConversationId.value) controller.snoozeUserQuestion(request)
    }

    val questionAutoResolve: StateFlow<Boolean> = controller.questionAutoResolve

    fun setQuestionAutoResolve(enabled: Boolean) = controller.setQuestionAutoResolve(enabled)

    fun clearError() {
        _error.value = null
    }

    fun dismissAmbient(id: String) {
        controller.dismissAmbient(id)
    }

}
