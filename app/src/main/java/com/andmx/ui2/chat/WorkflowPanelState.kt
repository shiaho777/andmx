package com.andmx.ui2.chat

import com.andmx.agent.attempt
import com.andmx.ui2.chat.ChatViewModel.WorkflowArtifactView
import com.andmx.ui2.chat.ChatViewModel.WorkflowOpenHole
import com.andmx.ui2.settings.tr
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

internal class WorkflowPanelState(
    private val viewModelScope: CoroutineScope,
    private val _currentConversationId: StateFlow<Long>,
    private val controller: ChatController,
    private val appendLocalAssistant: (String) -> Unit,
) {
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
        val array = attempt {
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
}
