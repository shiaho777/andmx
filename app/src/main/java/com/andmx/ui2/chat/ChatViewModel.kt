package com.andmx.ui2.chat

import com.andmx.data.ConversationFile
import com.andmx.data.TaskArchive
import com.andmx.data.ConversationTransfer
import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.andmx.agent.CustomCommandExpander
import com.andmx.agent.GoalAction
import com.andmx.agent.GoalStatus
import com.andmx.agent.SlashCommands
import com.andmx.agent.SlashResult
import com.andmx.agent.WorkflowPrompt
import com.andmx.agent.attempt
import com.andmx.agent.plugins.BuiltinPluginSeeder
import com.andmx.agent.plugins.PluginSystem
import com.andmx.agent.plugins.SkillInstaller
import com.andmx.data.ConversationRepository
import com.andmx.exec.files.GuestFs
import com.andmx.llm.VideoAttachment
import com.andmx.llm.VideoAttachments
import com.andmx.llm.provider.ProviderDefinition
import com.andmx.llm.provider.ReasoningConfig
import com.andmx.settings.ProviderSettings
import com.andmx.settings.ProviderStore
import com.andmx.settings.SettingsStore
import com.andmx.ui2.settings.tr
import com.andmx.workspace.ProjectManager
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString

@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class ChatViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val controller: ChatController,
    private val settingsStore: SettingsStore,
    private val providerStore: ProviderStore,
    private val repo: ConversationRepository,
    private val projectManager: ProjectManager,
    private val remoteStore: com.andmx.workspace.RemoteWorkspaceStore,
) : ViewModel() {

    val subAgents: StateFlow<List<ChatController.SubAgentUi>> = controller.subAgents
    val mcpStatus: StateFlow<List<com.andmx.mcp.McpManager.Connected>> = controller.mcpStatus
    val tokenUsage: StateFlow<ChatController.TokenUsageUi> = controller.tokenUsage
    val goal: StateFlow<com.andmx.agent.ConversationGoal> = controller.goal
    val ambient = controller.ambient

    private val _contextTokens = MutableStateFlow(0)
    val contextTokens: StateFlow<Int> = _contextTokens.asStateFlow()
    private val _contextWindow = MutableStateFlow(128_000)
    val contextWindow: StateFlow<Int> = _contextWindow.asStateFlow()

    /** 上下文来源分解。 */
    val contextBreakdown: StateFlow<List<ChatController.ContextBreakdownItem>> = controller.contextBreakdown

    data class CompactNotice(val running: Boolean, val text: String)

    private val _compactNotice = MutableStateFlow<CompactNotice?>(null)
    val compactNotice: StateFlow<CompactNotice?> = _compactNotice.asStateFlow()
    private val compactJobs = mutableMapOf<Long, Job>()
    private val compactJob get() = compactJobs[_currentConversationId.value]
    val runningConversationIds: StateFlow<Set<Long>> = controller.runningIds

    val pendingApprovals = controller.pendingApprovals
    val planSteps: StateFlow<List<com.andmx.agent.UpdatePlanTool.PlanStep>> = controller.planSteps

    private val _isLoading = MutableStateFlow(false)
    val isLoading: StateFlow<Boolean> = _isLoading.asStateFlow()
    private var followupMode: String = "queue"

    private val _error = MutableStateFlow<String?>(null)
    val error: StateFlow<String?> = _error.asStateFlow()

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

    /** 队列暂停原因（停止/出错后队列不丢，等用户手动继续）。 */
    enum class QueuePause { NONE, STOPPED, ERROR }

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

    private var contextUsageJob: Job? = null
    private var pendingEditMessageId: Long? = null
    private val _editingMessageId = MutableStateFlow<Long?>(null)
    val editingMessageId: StateFlow<Long?> = _editingMessageId.asStateFlow()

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

    private var observation: Job? = null

    private var earlierJob: Job? = null
    private val _olderBefore = MutableStateFlow<Long?>(null)
    val olderBefore = _olderBefore.asStateFlow()

    private suspend fun readPage(id: Long, before: Long, untilId: Long? = null, untilTime: Long? = null) =
        withContext(Dispatchers.Default) {
            val rows = ArrayList<com.andmx.data.HistoryRow>()
            var cursor = before
            var next: Long?
            do {
                val page = repo.historyPage(id, cursor, 81)
                rows.addAll(page.take(80))
                next = if (page.size > 80) page[79].id else null
                cursor = next ?: break
            } while ((untilId != null && cursor > untilId) ||
                (untilTime != null && rows.last().createdAt > untilTime))
            historyPage(rows) to next
        }

    fun loadEarlier(untilId: Long? = null) {
        val before = _olderBefore.value ?: return
        if (earlierJob?.isActive == true) return
        val id = _currentConversationId.value
        earlierJob = viewModelScope.launch {
            try {
                val (page, next) = readPage(id, before, untilId)
                ensureActive()
                if (id == _currentConversationId.value && before == _olderBefore.value) {
                    transcript.prepend(page)
                    _olderBefore.value = next
                }
            } catch (e: Exception) {
                ensureActive()
                _error.value = e.message ?: tr("无法恢复对话")
            }
        }
    }

    suspend fun olderMatches(id: Long, before: Long, query: String) = withContext(Dispatchers.Default) {
        val hits = mutableListOf<Pair<Long, IntRange>>()
        var cursor = before
        while (true) {
            val page = repo.findPage(id, cursor)
            for (item in page) {
                for (range in ChatFind.rangesIn(item.content, query)) hits.add(item.id to range)
            }
            if (page.size < 128) break
            cursor = page.last().id
        }
        hits
    }

    private suspend fun observeHistory(id: Long): HistoryPage {
        val channel = LiveEventBuffer()
        val live = controller.liveTurns
        while (true) {
            val revision = live.revision()
            val position = ChatScrollMemory(context).load(id)
            val (page, next) = readPage(id, live.before(id), untilTime = position?.sortKey)
            currentCoroutineContext().ensureActive()
            val seed = live.attach(id, revision, channel) ?: continue
            _olderBefore.value = next
            observation = viewModelScope.launch(start = CoroutineStart.UNDISPATCHED) {
                try {
                    _restoringConversation.first { !it }
                    for (event in seed) transcript.handleSideEvent(event)
                    for (signal in channel.ready) {
                        if (_currentConversationId.value != id) break
                        channel.drain().forEach(transcript::handleSideEvent)
                        kotlinx.coroutines.yield()
                    }
                } finally {
                    live.detach(id, channel)
                }
            }
            return page
        }
    }

    fun switchToConversation(id: Long) {
        if (id == _currentConversationId.value) return
        val oldId = _currentConversationId.value
        composer.switchDraft(oldId, id)
        val restoredQueue = outbox.switchQueue(oldId, id)
        transcript.resetStream()
        // 队列属于当前 task；切走前落盘，切回时再从该 task 读取。
        earlierJob?.cancel()
        _olderBefore.value = null
        observation?.cancel()
        conversationLoadJob?.cancel()
        _restoringConversation.value = true
        _fileRewindOpen.value = false
        _rewindResult.value = null
        _compactNotice.value = null
        _currentConversationId.value = id
        com.andmx.workspace.ChangeTracker.load(id)
        _isLoading.value = controller.isTurnRunning(id)
        viewModelScope.launch { attempt { repo.setUnreadAt(id, null) } }
        pendingEditMessageId = null
        _editingMessageId.value = null
        _error.value = null
        conversationLoadJob = viewModelScope.launch {
            try {
                if (!restoredQueue) outbox.loadQueueFor(id)
                val history = observeHistory(id)
                ensureActive()
                transcript.restore(history.messages, history.tools, history.agents, history.reasonings)
                attempt { controller.focusConversation(id) }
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
            val existing = attempt { repo.conversation(current) }.getOrNull()
            if (existing != null) return current
        }
        val project = projectManager.hostPath.value
            ?: projectManager.guestMountPath
        val id = repo.createConversation(project = project, title = tr("新任务"))
        controller.moveDraftExecutionMode(id)
        val waiting = if (current == 0L && _currentConversationId.value == current) queue.value else emptyList()
        if (waiting.isNotEmpty()) {
            outbox.transferDraft(id, waiting)
        }
        switchToConversation(id)
        conversationLoadJob?.join()
        return id
    }

    private val workspace = WorkspaceActions(
        viewModelScope, _error, context, projectManager, remoteStore, settingsStore, providerStore,
    ) { activeWorktree.value }
    val gitInfo get() = workspace.gitInfo

    fun refreshGitInfo() = workspace.refreshGitInfo()
    suspend fun listBranches() = workspace.listBranches()
    fun checkoutBranch(name: String, create: Boolean, onDone: (Boolean, String) -> Unit) = workspace.checkoutBranch(name, create, onDone)
    fun switchBranch(
        name: String,
        create: Boolean,
        onDone: (com.andmx.workspace.GitBaseline.SwitchResult) -> Unit,
    ) = workspace.switchBranch(name, create, onDone)
    fun commitAndSwitchBranch(
        name: String,
        create: Boolean,
        message: String,
        onDone: (com.andmx.workspace.GitBaseline.SwitchResult) -> Unit,
    ) = workspace.commitAndSwitchBranch(name, create, message, onDone)
    fun workspaceExecPath() = workspace.workspaceExecPath()
    fun selectProject(path: String) = workspace.selectProject(path)
    fun suggestedRoots() = workspace.suggestedRoots()
    fun workspaceCandidates() = workspace.workspaceCandidates()
    suspend fun listChangedFiles() = workspace.listChangedFiles()
    fun fileDiff(pathInRepo: String, onDone: (String) -> Unit) = workspace.fileDiff(pathInRepo, onDone)
    fun hasGitConflicts(onDone: (Boolean) -> Unit) = workspace.hasGitConflicts(onDone)
    fun conflictOps() = workspace.conflictOps()
    fun generateCommitMessage(
        targetBranch: String? = null,
        onDone: (Result<String>) -> Unit,
    ) = workspace.generateCommitMessage(targetBranch, onDone)
    fun pushBranch(onDone: (com.andmx.workspace.GitBaseline.PushResult) -> Unit) = workspace.pushBranch(onDone)
    fun fetchRemote(onDone: (com.andmx.workspace.GitBaseline.PushResult) -> Unit) = workspace.fetchRemote(onDone)
    fun pullRemote(onDone: (com.andmx.workspace.GitBaseline.PushResult) -> Unit) = workspace.pullRemote(onDone)
    fun setGitIdentity(
        name: String,
        email: String,
        onDone: (com.andmx.workspace.GitBaseline.BaselineResult) -> Unit,
    ) = workspace.setGitIdentity(name, email, onDone)
    fun commitWorkspace(
        message: String,
        onDone: (com.andmx.workspace.GitBaseline.CommitResult) -> Unit,
    ) = workspace.commitWorkspace(message, onDone)
    fun commitAndPush(
        message: String,
        onDone: (com.andmx.workspace.GitBaseline.CommitResult, com.andmx.workspace.GitBaseline.PushResult?) -> Unit,
    ) = workspace.commitAndPush(message, onDone)
    fun loadCommitGraph(onDone: (List<com.andmx.workspace.CommitNode>) -> Unit) = workspace.loadCommitGraph(onDone)
    fun loadCommitLog(onDone: (List<String>) -> Unit) = workspace.loadCommitLog(onDone)
    fun remoteProfilesSnapshot() = workspace.remoteProfilesSnapshot()
    fun trustRemote(spec: com.andmx.workspace.RemoteWorkspaceSpec, proof: com.andmx.workspace.HostProof) = workspace.trustRemote(spec, proof)
    fun saveRemoteProfile(spec: com.andmx.workspace.RemoteWorkspaceSpec) = workspace.saveRemoteProfile(spec)
    fun deleteRemoteProfile(id: String) = workspace.deleteRemoteProfile(id)
    fun connectRemote(
        spec: com.andmx.workspace.RemoteWorkspaceSpec,
        onDone: (com.andmx.workspace.RemoteConnectResult) -> Unit,
    ) = workspace.connectRemote(spec, onDone)
    fun listRemoteDir(
        spec: com.andmx.workspace.RemoteWorkspaceSpec,
        path: String,
        onDone: (List<com.andmx.exec.remote.RemoteDirEntry>) -> Unit,
    ) = workspace.listRemoteDir(spec, path, onDone)
    fun openRemoteWorkspace(
        spec: com.andmx.workspace.RemoteWorkspaceSpec,
        remotePath: String,
        onDone: (com.andmx.workspace.RemoteConnectResult) -> Unit,
    ) = workspace.openRemoteWorkspace(spec, remotePath, onDone)
    fun probeRemote(
        spec: com.andmx.workspace.RemoteWorkspaceSpec,
        onDone: (com.andmx.workspace.RemoteProbeResult) -> Unit,
    ) = workspace.probeRemote(spec, onDone)
    fun clearActiveRemote() = workspace.clearActiveRemote()
    fun setActiveRemote(id: String?) = workspace.setActiveRemote(id)
    fun currentRemoteSpec() = workspace.currentRemoteSpec()
    private val workflows = WorkflowPanelState(viewModelScope, _currentConversationId, controller, ::appendLocalAssistant)
    val workflowsOpen get() = workflows.workflowsOpen
    val workflowDefs get() = workflows.workflowDefs
    val workflowRuns get() = workflows.workflowRuns
    val workflowDetail get() = workflows.workflowDetail
    val workflowDetailEvents get() = workflows.workflowDetailEvents
    val workflowOpenHoles get() = workflows.workflowOpenHoles
    val workflowArtifactView get() = workflows.workflowArtifactView
    fun openWorkflows() = workflows.openWorkflows()
    fun refreshWorkflowRuns() = workflows.refreshWorkflowRuns()
    suspend fun workflowStatusLine(runId: String) = workflows.workflowStatusLine(runId)
    fun ensureWorkflowDefs() = workflows.ensureWorkflowDefs()
    fun dismissWorkflows() = workflows.dismissWorkflows()
    fun openWorkflowDetail(runId: String) = workflows.openWorkflowDetail(runId)
    fun dismissWorkflowDetail() = workflows.dismissWorkflowDetail()
    fun openWorkflowArtifact(label: String, path: String) = workflows.openWorkflowArtifact(label, path)
    fun dismissWorkflowArtifact() = workflows.dismissWorkflowArtifact()
    fun cancelWorkflowRun(runId: String) = workflows.cancelWorkflowRun(runId)
    fun resumeWorkflowRun(runId: String) = workflows.resumeWorkflowRun(runId)
    fun handleWorkflowSlash(args: String) = workflows.handleWorkflowSlash(args)
    private val composer = ComposerContext(_skills)
    internal fun attachmentDraft(id: Long) = composer.attachmentDraft(id)
    val contextChips get() = composer.contextChips
    fun addContextChip(chip: ContextChip) = composer.addContextChip(chip)
    fun removeContextChip(id: String) = composer.removeContextChip(id)
    fun addFileContext(path: String) = composer.addFileContext(path)
    fun addMessageSelection(messageId: Long, role: String, content: String) = composer.addMessageSelection(messageId, role, content)
    fun addAgentContext(name: String) = composer.addAgentContext(name)
    fun addPastedText(content: String) = composer.addPastedText(content)
    fun addConversationContext(pick: ConversationPick) = composer.addConversationContext(pick)
    fun addSkillContext(skill: SkillInstaller.InstalledSkill) = composer.addSkillContext(skill)
    fun addSkillByName(name: String, path: String) = composer.addSkillByName(name, path)
    fun addCommandByName(name: String, payload: String = "") = composer.addCommandByName(name, payload)
    private val outbox = MessageQueue(
        viewModelScope, _error, _currentConversationId, controller, repo, _isLoading, compactJobs,
        interruptions, composerConfig, { text, promote -> admitGuide(text, promote) }, ::applyGoalCommand,
    ) { item, owner ->
        runTurn(item.text, item.images, videos = item.videos, owner = owner, input = item)
    }
    val queue get() = outbox.queue
    val queuePaused get() = outbox.queuePaused
    val recoverableQueue get() = outbox.recoverableQueue
    val steeringMessage get() = outbox.steeringMessage
    fun resolveInterrupted(id: Long, restore: Boolean) = outbox.resolveInterrupted(id, restore)
    fun resumeQueue() = outbox.resumeQueue()
    fun removeFromQueue(index: Int) = outbox.removeFromQueue(index)
    fun takeQueuedForEdit(index: Int) = outbox.takeQueuedForEdit(index)
    fun sendQueuedNow(index: Int) = outbox.sendQueuedNow(index)
    fun moveQueued(index: Int, delta: Int) = outbox.moveQueued(index, delta)
    fun recoverPendingQueue() = outbox.recoverPendingQueue()
    fun discardPendingQueue() = outbox.discardPendingQueue()
    private val transcript = ChatTranscript(viewModelScope, _error, tokenUsage, ::refreshContextUsage, outbox::pauseQueue)
    val messages get() = transcript.messages
    val toolCalls get() = transcript.toolCalls
    val reasonings get() = transcript.reasonings
    val liveReasoning get() = transcript.liveReasoning
    val approvals get() = transcript.approvals
    val subAgentItems get() = transcript.subAgentItems
    val goalVerifications get() = transcript.goalVerifications
    val retryStatus get() = transcript.retryStatus
    val liveAssistant get() = transcript.liveAssistant
    val lastTurnMetrics get() = transcript.lastTurnMetrics

    init {
        outbox.start()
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
            settingsStore.settings.collect { followupMode = it.interactionBehavior }
        }
        viewModelScope.launch {
            combine(_currentConversationId, pendingApprovals) { id, requests -> requests[id] }.collect { req ->
                if (req == null || req.conversationId == _currentConversationId.value) transcript.showApproval(req)
            }
        }
        viewModelScope.launch {
            // 确保旧 DataStore provider 已迁移到 Room，Composer 能列出模型
            attempt {
                providerStore.ensureSeeded(settingsStore.legacyProvider())
            }
            // 拉取已安装技能，供 $ 联想；Alpine 未就绪则保持空列表
            attempt {
                val fs = GuestFs(context)
                BuiltinPluginSeeder.ensureSeeded(context, fs)
                val system = PluginSystem(context, fs)
                val local = attempt { skillInstaller.listInstalled() }.getOrDefault(emptyList())
                val pluginSkills = attempt { system.listPluginSkills(includeDisabled = false) }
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
                _skills.value = attempt { skillInstaller.listInstalled() }.getOrDefault(emptyList())
            }
        }
        // 工作区变化时刷新 git 信息（分支指示器）
        viewModelScope.launch {
            projectManager.hostPath.collect {
                workspace.resetGitInfo()
                refreshGitInfo()
            }
        }
    }

    fun sendMessage(text: String, attachments: List<Attachment> = emptyList()) {
        viewModelScope.launch(start = CoroutineStart.UNDISPATCHED) { submitMessage(text, attachments) }
    }

    private suspend fun submitMessage(text: String, attachments: List<Attachment>) {
        val trimmed = text.trim()
        if (trimmed.isEmpty() && contextChips.value.isEmpty() && attachments.isEmpty()) return
        val conversationId = _currentConversationId.value
        if (interruptions.value.any { it.id == conversationId }) {
            _error.value = tr("请先核对中断任务")
            return
        }
        val preparedText = composer.buildMessageWithContext(trimmed, attachments)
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
        val chips = contextChips.value
        val slashText = if (attachments.isEmpty()) {
            when {
                chips.isEmpty() -> trimmed
                chips.singleOrNull()?.kind == ContextChipKind.COMMAND -> withContext.trim()
                else -> ""
            }
        } else ""
        if (slashText.startsWith("/") || slashText.startsWith("／") || slashText.startsWith("、")) {
            val command = "/" + slashText.drop(1)
            if (chips.isNotEmpty()) composer.clear()
            if (handleSlash(command)) return
        }
        val images = resolvedAttachments.mapNotNull { it?.imageDataUrl } +
            attachments.mapNotNull { it.uri.takeIf { uri -> uri.startsWith("data:image") } }
        val videos = resolvedAttachments.mapNotNull { it?.video } + attachments.mapNotNull { it.video }
        composerConfig.value.videoError(videos)?.let {
            _error.value = it
            return
        }
        val pending = QueuedMessage(withContext, images, videos, authored = trimmed.takeIf { it.length <= 4000 }.orEmpty()).identified()
        composer.clear()
        if (compactJob?.isActive == true || outbox.isDispatching(conversationId)) {
            outbox.enqueue(pending)
            return
        }
        if (_isLoading.value || controller.isTurnRunning(_currentConversationId.value)) {
            if (followupMode == "guide" && images.isEmpty() && videos.isEmpty()) {
                admitGuide(withContext, authored = trimmed)
            } else {
                outbox.enqueue(pending)
            }
            return
        }
        val editId = pendingEditMessageId
        pendingEditMessageId = null
        _editingMessageId.value = null
        if (steeringMessage.value != null && queue.value.isNotEmpty()) {
            outbox.steer(null)
        }
        _isLoading.value = true
        runTurn(withContext, images, editMessageId = editId, videos = videos, authored = trimmed)
    }

    /** turnSteer：任务运行中把消息直接注入当前轮。 */
    fun steerCurrentTurn(text: String) {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return
        if (!_isLoading.value) {
            sendMessage(trimmed)
            return
        }
        admitGuide(composer.buildMessageWithContext(trimmed), authored = trimmed)
    }

    private fun admitGuide(withContext: String, promoteAgents: Boolean = false, authored: String = "") {
        composer.clear()
        outbox.steer(withContext)
        viewModelScope.launch {
            val id = _currentConversationId.value
            if (id > 0L) {
                attempt {
                    val row = repo.addMessage(
                        conversationId = id,
                        role = "user",
                        content = withContext,
                    )
                    if (authored.isNotEmpty()) controller.captureGuide(id, authored, row)
                }
                if (promoteAgents) controller.backgroundForegroundAgents(id)
                else controller.injectUserMessage(id, withContext)
            }
        }
    }

    fun cancelSteer() {
        outbox.steer(null)
    }

    internal val openCoordinator = MutableStateFlow(false)
    private val _sideQuestion = MutableStateFlow<SideQuestion?>(null)
    internal val sideQuestion = _sideQuestion.asStateFlow()
    private var sideJob: Job? = null

    internal fun dismissSideQuestion() {
        sideJob?.cancel()
        _sideQuestion.value = null
    }

    private fun askAside(question: String) {
        dismissSideQuestion()
        val id = _currentConversationId.value
        val state = SideQuestion(id, question)
        if (question.isBlank() || id <= 0) {
            _sideQuestion.value = state.copy(busy = false, error = "在已有任务中输入 /btw 和问题，例如 /btw 上次构建为什么失败？")
            return
        }
        _sideQuestion.value = state
        sideJob = viewModelScope.launch {
            val result = attempt {
                controller.sideQuestion(id, question) { answer ->
                    if (isActive) _sideQuestion.value = state.copy(answer = answer)
                }
            }
            ensureActive()
            _sideQuestion.update { it?.copy(busy = false, error = result.exceptionOrNull()?.message) }
        }
    }

    private fun handleSlash(text: String): Boolean {
        when (val cmd = SlashCommands.parse(text)) {
            SlashResult.Coordinate -> {
                viewModelScope.launch {
                    ensureConversationReady()
                    openCoordinator.value = true
                }
                return true
            }
            is SlashResult.Btw -> {
                askAside(cmd.question)
                return true
            }
            SlashResult.Recover -> {
                val id = _currentConversationId.value
                viewModelScope.launch {
                    if (controller.isTurnRunning(id) || _isLoading.value || outbox.isDispatching(id) ||
                        pendingEditMessageId != null || compactJob?.isActive == true) {
                        _error.value = "请先结束当前操作"
                        return@launch
                    }
                    val plan = com.andmx.agent.attempt { repo.recovery(id) }
                    if (_currentConversationId.value != id) return@launch
                    plan.onSuccess { runTurn(it.prompt(), recovery = it) }
                        .onFailure { _error.value = it.message ?: "没有可恢复的任务" }
                }
                return true
            }
            is SlashResult.Route -> {
                viewModelScope.launch {
                    val result = com.andmx.agent.attempt { controller.route(cmd.args) }
                    appendLocalAssistant(result.getOrElse { it.message ?: "路由设置失败" })
                }
                return true
            }
            is SlashResult.Rules -> {
                viewModelScope.launch {
                    val id = ensureConversationReady()
                    val result = com.andmx.agent.attempt { controller.changeTaskNotes(id, cmd.args) }
                    if (id == _currentConversationId.value) appendLocalAssistant(result.getOrElse { it.message ?: "无法更新任务约定" })
                }
                return true
            }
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
            SlashResult.EnterPlan -> {
                enterPlanMode()
                appendLocalAssistant(tr("已切换执行模式：${ExecMode.PLAN.label}"))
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
                            val configured = attempt {
                                com.andmx.mcp.McpServerConfig.parse(settings.mcpServers)
                            }.getOrDefault(emptyList())
                            val connected = controller.mcpStatus.value
                            val body = buildString {
                                if (configured.isEmpty() && connected.isEmpty()) {
                                    appendLine(tr("未配置 MCP 服务器（在设置 → 扩展 → MCP 服务器中添加）。"))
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
                        settingsStore.update { it.copy(locale = normalized) }
                        appendLocalAssistant("界面语言已设为 `$normalized`（重启或重进页面后完全生效）")
                    }
                }
                return true
            }
            is SlashResult.SkillInvoke -> {
                if (cmd.name.isBlank()) {
                    val names = _skills.value.map { it.name }
                    appendLocalAssistant(
                        if (names.isEmpty()) tr("没有已安装的技能（在设置 → 扩展 → 技能中安装）。")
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
                    outbox.enqueue(QueuedMessage(text, goalCommand = true).identified())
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
        val planning = controller.executionMode(id)?.planEnabled == true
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

    internal fun importConversation(uri: android.net.Uri, preview: (TaskArchive) -> Unit) {
        val project = projectManager.hostPath.value ?: projectManager.guestMountPath
        viewModelScope.launch {
            attempt {
                val payload = withContext(Dispatchers.IO) {
                    requireNotNull(context.contentResolver.openInputStream(uri)).use(ConversationFile::read)
                }
                when (payload) {
                    is ConversationTransfer -> switchToConversation(repo.importConversation(project, payload))
                    is TaskArchive -> preview(payload)
                }
            }.onFailure {
                _error.value = tr("无法导入，请检查会话或只读归档的格式和大小。")
            }
        }
    }

    fun sharePortableConversation() {
        val id = currentConversationId.value.takeIf { it > 0L } ?: return
        viewModelScope.launch {
            attempt {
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
                startChooser(intent, tr("会话 JSON"))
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
            attempt {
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
        attempt {
            val chooser = android.content.Intent.createChooser(intent, title)
                .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(chooser)
        }
    }

    private fun appendLocalAssistant(text: String) {
        if (text.isBlank()) return
        val shown = text.lineSequence().joinToString("\n") { com.andmx.ui2.settings.tr(it) }
        if (shown.isBlank()) return
        transcript.append("assistant", shown)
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
        val msg = transcript.messages.value.firstOrNull { it.id == messageId && it.role == "user" }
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
        val conversation = _currentConversationId.value
        viewModelScope.launch {
            val log = buildTurnLog(messageId)
            if (conversation != _currentConversationId.value) return@launch
            if (log.isBlank()) {
                android.widget.Toast.makeText(context, tr("没有可复制的内容"), android.widget.Toast.LENGTH_SHORT).show()
                return@launch
            }
            copyTextToClipboard(log, toast = tr("已复制完整日志"))
        }
    }

    private fun copyTextToClipboard(text: String, toast: String) {
        val cm = context.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
        cm.setPrimaryClip(android.content.ClipData.newPlainText("andmx-log", text))
        android.widget.Toast.makeText(context, toast, android.widget.Toast.LENGTH_SHORT).show()
    }

    private suspend fun buildTurnLog(messageId: Long): String {
        val conversation = _currentConversationId.value
        val messages = transcript.messages.value
        val end = messages.firstOrNull { it.id == messageId }?.sortKey ?: return ""
        val cursor = _olderBefore.value
        val previous = if (cursor != null && messages.none { it.role == "user" && it.sortKey <= end }) {
            repo.promptBefore(conversation, cursor)?.let { readPage(conversation, cursor, untilId = it).first }
        } else null
        if (conversation != _currentConversationId.value) return ""
        val all = previous?.let { it.messages + messages } ?: messages
        val start = all.lastOrNull { it.role == "user" && it.sortKey <= end }?.sortKey ?: 0
        val tools = (previous?.tools.orEmpty() + transcript.toolCalls.value).filter { it.sortKey in start..end }
        return turnLog(
            messageId = messageId,
            messages = all,
            reasonings = previous?.reasonings.orEmpty() + transcript.reasonings.value,
            approvals = transcript.approvals.value,
            subAgents = previous?.agents.orEmpty() + transcript.subAgentItems.value,
            tools = tools.map { tool ->
                tool.deferredOutputId?.let { tool.copy(output = repo.toolOutput(it)) } ?: tool
            },
        )
    }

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
            val live = transcript.messages.value
            val liveIdx = live.indexOfFirst { it.id == messageId }
            if (liveIdx < 0) {
                _error.value = tr("原对话已不包含分叉那条消息")
                return@launch
            }
            val history = attempt { repo.messages(parentId) }.getOrDefault(emptyList())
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
            val parent = attempt { repo.conversation(parentId) }.getOrNull()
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
            attempt { repo.recordSpawnEdge(parentId, childId, status = "branched") }
            switchToConversation(childId)
            android.widget.Toast.makeText(context, tr("已分叉会话"), android.widget.Toast.LENGTH_SHORT).show()
        }
    }

    fun regenerate() {
        val answer = transcript.messages.value.lastOrNull { it.role == "assistant" && !it.isProcess } ?: return
        retryFromAssistant(answer.id)
    }

    fun retryFromAssistant(assistantMessageId: Long) {
        if (_isLoading.value || _restoringConversation.value) return
        val source = _currentConversationId.value
        val messages = transcript.messages.value
        val index = messages.indexOfFirst { it.id == assistantMessageId && it.role == "assistant" }
        if (index < 0) return
        val loadedPrompt = messages.take(index).lastOrNull { it.role == "user" }?.id
        viewModelScope.launch {
            try {
                val promptId = loadedPrompt ?: repo.promptBefore(source, assistantMessageId) ?: return@launch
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
                if (_currentConversationId.value == branch && queue.value.singleOrNull() == input) resumeQueue()
            } catch (e: Exception) {
                ensureActive()
                _error.value = e.message ?: tr("无法生成新版本")
            }
        }
    }

    private suspend fun truncateFromUserMessage(conversationId: Long, messageId: Long) {
        val msgs = transcript.messages.value
        val idx = msgs.indexOfFirst { it.id == messageId && it.role == "user" }
        if (idx < 0) return
        val cut = msgs[idx]
        val cutKey = cut.sortKey

        // rewind/edit 之后旧分支的排队消息和引导消息必须丢弃，不能送进截断后的会话。

        outbox.clearForEdit(conversationId)
        transcript.truncate(idx, cutKey)

        val dbMsgs = attempt { repo.messages(conversationId) }.getOrDefault(emptyList())
        val usersFromEnd = msgs.drop(idx).count { it.role == "user" }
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
                    ?: dbMsgs.filter { it.role == "user" }.asReversed().getOrNull(usersFromEnd - 1)?.id
            }
        }
        if (dbId != null && dbId > 0L) {
            attempt { repo.truncateFrom(conversationId, dbId) }
        }
        attempt { controller.reseedFromDb(conversationId) }
    }

    private fun runTurn(
        text: String,
        images: List<String> = emptyList(),
        editMessageId: Long? = null,
        videos: List<com.andmx.llm.VideoAttachment> = emptyList(),
        owner: Long = _currentConversationId.value,
        input: QueuedMessage? = null,
        authored: String = input?.authored.orEmpty(),
        recovery: com.andmx.data.RecoveryPlan? = null,
    ) {
        viewModelScope.launch {
            val conversationId = owner.takeIf { it > 0 } ?: ensureConversationReady()
            if (conversationId == _currentConversationId.value) {
                _error.value = null
                transcript.resetMetrics()
                _isLoading.value = true
            }
            if (interruptions.value.any { it.id == conversationId }) {
                if (conversationId == _currentConversationId.value) _isLoading.value = false
                return@launch
            }
            if (input == null) {
                val selected = projectManager.hostPath.value ?: projectManager.guestMountPath
                val task = repo.conversation(conversationId)
                if (task == null || task.project != selected &&
                    com.andmx.data.AndmxDatabase.get(context).dao().bindEmptyTask(conversationId, selected) == 0
                ) {
                    if (conversationId == _currentConversationId.value) {
                        _isLoading.value = false
                        _error.value = "请先切回任务所属项目: ${task?.project.orEmpty()}"
                    }
                    return@launch
                }
                repo.setUnreadAt(conversationId, null)
            }
            if (editMessageId != null) {
                truncateFromUserMessage(conversationId, editMessageId)
            }
            if (recovery != null) controller.resumeTurn(conversationId, recovery)
            else controller.launchTurn(conversationId, text, images, videos, input, authored = authored)
        }
    }

    fun turnHandle(id: Long) = controller.turnHandle(id)

    fun stopIfCurrent(id: Long, job: Job?) {
        if (id == _currentConversationId.value && job != null && job === controller.turnHandle(id)) stop()
    }

    fun stop() {
        outbox.pauseQueue(QueuePause.STOPPED)
        transcript.stop()
        val id = _currentConversationId.value
        if (id > 0L) controller.cancelTurn(id)
        _isLoading.value = false
        refreshContextUsage()
    }

    fun refreshContextUsage() {
        contextUsageJob?.cancel()
        contextUsageJob = viewModelScope.launch {
            kotlinx.coroutines.delay(120)
            val id = _currentConversationId.value
            val estimated = if (id > 0L) controller.estimateContextTokens(id) else 0
            _contextTokens.value = if (estimated > 0) estimated else {
                val texts = transcript.messages.value.map { it.content } + transcript.toolCalls.value.map { it.args + (it.output ?: "") }
                com.andmx.agent.TokenEstimate.estimateAll(texts)
            }
            val settings = settingsStore.settings.firstOrNull()
            val providers = providerStore.providers.firstOrNull().orEmpty()
            val provider = providers.firstOrNull { it.id == settings?.activeProviderId }
            val window = provider?.models?.get(settings?.model.orEmpty())?.contextWindow?.takeIf { it > 0 } ?: 128_000
            _contextWindow.value = window
        }
    }

    /** `/compact`：对话里出分隔状态，不把结果伪装成一条助手回复。 */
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
                if (isActive) outbox.drainQueue(id)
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
            attempt { repo.addMessage(conversationId, "compact", label) }
        }
        if (_currentConversationId.value != conversationId) return
        transcript.append("compact", label)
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
            val res = attempt { controller.revertFileChanges(id) }.getOrElse { ensureActive(); _error.value = it.message; return@launch }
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
            val res = attempt { controller.revertFileChange(id, path) }.getOrElse { ensureActive(); _error.value = it.message; return@launch }
            _rewindResult.value = res
            refreshGitInfo()
            if (fileChanges.value.isEmpty()) _fileRewindOpen.value = false
        }
    }

    // ── /fork /rewind /resume ─────────────────────────────────────────────

    private val _rewindPickerOpen = MutableStateFlow(false)
    val rewindPickerOpen: StateFlow<Boolean> = _rewindPickerOpen.asStateFlow()

    /** /rewind 的检查点候选：每条用户消息 = 「回到这轮发送前」。 */
    val rewindCheckpoints: StateFlow<List<ChatMessage>> =
        transcript.messages.map { list -> list.filter { it.role == "user" } }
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

    private fun createWorktreeTask() {
        val project = projectManager.hostPath.value?.takeUnless { projectManager.isRemote }
            ?: run {
                _error.value = tr("请先选择本地 Git 项目。")
                return
            }
        viewModelScope.launch {
            attempt {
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
                    ?: transcript.messages.value.firstOrNull {
                        it.role == "user" && it.id.toString().startsWith(target)
                    }?.id
            }
            if (until == null) {
                appendLocalAssistant("找不到检查点 `$target`。")
                return@launch
            }
            val newId = attempt {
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
            if (!newWorktree) attempt { com.andmx.workspace.ChangeTracker.copy(id, newId) }
            attempt { repo.recordSpawnEdge(id, newId, "completed") }
            attempt {
                repo.addMessage(
                    conversationId = newId,
                    role = "reminder",
                    content = com.andmx.agent.SystemReminder.wrap(
                        com.andmx.agent.SystemReminder.Source.CONVERSATION_FORK,
                        "This conversation was forked from session #$id. The messages above were copied verbatim.",
                    ).trimEnd(),
                )
            }
            attempt {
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
        val cut = transcript.messages.value.firstOrNull { it.id == messageId && it.role == "user" }
            ?: return
        viewModelScope.launch {
            val files = attempt { controller.revertFileChanges(conversationId, promptId = cut.id) }
                .getOrElse { ensureActive(); _error.value = it.message; return@launch }
            if (files.unsafe > 0) {
                _rewindResult.value = files
                _error.value = "部分文件无法安全还原，已保留会话记录"
                return@launch
            }
            attempt { controller.noteConversationRewind(conversationId, cut.content) }
            truncateFromUserMessage(conversationId, messageId)
            attempt {
                controller.injectPersistedReminder(
                    conversationId,
                    com.andmx.agent.SystemReminder.Source.REWIND_NOTICE,
                    "The conversation was rewound to a checkpoint before the user's next message. " +
                        "Messages and tool calls after that point were removed; file changes made " +
                        "after the checkpoint were reverted where possible.",
                )
            }
            val fileNote = when {
                files.reverted == 0 && files.unsafe == 0 -> ""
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
                attempt { controller.compactConversation(id) }
                refreshContextUsage()
                switchModel(g.providerId, g.modelId)
            }
        } else {
            switchModel(g.providerId, g.modelId)
        }
    }

    fun cancelSwitchModel() { _modelSwitchGuard.value = null }


    // ── 配置链写入 ─────────────────────────────────────────────────────────

    fun switchModel(providerId: String, modelId: String) {
        viewModelScope.launch {
            if (providerId.isNotBlank()) providerStore.setPrimary(providerId)
            settingsStore.update { it.copy(activeProviderId = providerId, model = modelId) }
        }
    }

    fun setReasoningEffort(effort: String) {
        viewModelScope.launch {
            settingsStore.update { it.copy(reasoningEffort = effort) }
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
            settingsStore.update { current ->
                val size = if (delta == null) 14 else (current.uiFontSizePx + delta).coerceIn(12, 20)
                current.copy(uiFontSizePx = size)
            }
        }
    }

    fun cycleTheme() {
        viewModelScope.launch {
            settingsStore.update { current ->
                val next = when (current.themeMode) {
                    "light" -> "dark"
                    "dark" -> "system"
                    else -> "light"
                }
                current.copy(themeMode = next)
            }
        }
    }

    fun enterPlanMode() {
        controller.applyExecMode(ExecMode.PLAN, _currentConversationId.value)
    }

    fun exitPlanMode() {
        controller.exitPlan(_currentConversationId.value)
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
        transcript.resolveApproval(request.id, if (allow && !denied) "allowed" else "denied")
    }

    fun resolveUserQuestion(request: ApprovalRequest, answersJson: String) {
        if (request.conversationId != _currentConversationId.value) return
        if (!controller.resolveUserQuestion(request, answersJson)) return
        transcript.resolveApproval(request.id, "allowed", answersJson.take(200))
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
