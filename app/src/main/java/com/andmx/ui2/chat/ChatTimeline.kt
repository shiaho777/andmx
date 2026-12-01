package com.andmx.ui2.chat

import com.andmx.agent.ToolArgs
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow

sealed class TimelineItem {
    abstract val sortKey: Long
    abstract val stableId: String

    data class Message(
        val message: ChatMessage,
        override val sortKey: Long = message.sortKey,
    ) : TimelineItem() {
        override val stableId: String = "m-${message.id}"
    }

    data class Reasoning(
        val item: ReasoningItem,
        override val sortKey: Long = item.sortKey,
    ) : TimelineItem() {
        override val stableId: String = "r-${item.id}"
    }

    data class Tool(
        val tool: ToolCall,
        override val sortKey: Long,
    ) : TimelineItem() {
        override val stableId: String = "t-${tool.id}"
    }

    data class ToolGroup(
        val tools: List<ToolCall>,
        override val sortKey: Long,
    ) : TimelineItem() {
        override val stableId: String = "tg-${tools.firstOrNull()?.id ?: sortKey}"
    }

    data class Approval(
        val item: ApprovalItem,
        override val sortKey: Long = item.sortKey,
    ) : TimelineItem() {
        override val stableId: String = "a-${item.id}"
    }

    data class SubAgent(
        val agent: SubAgentItem,
        override val sortKey: Long = agent.sortKey,
    ) : TimelineItem() {
        override val stableId: String = "s-${agent.id}"
    }

    data class Working(
        override val sortKey: Long = Long.MAX_VALUE - 1,
    ) : TimelineItem() {
        override val stableId: String = "working"
    }

    /** Turn 过程折叠摘要行（dsh web turn-process 对齐）。 */
    data class TurnProcess(
        val fold: TurnProcessFolding.Fold,
    ) : TimelineItem() {
        override val sortKey: Long = fold.sortKey
        override val stableId: String = "turn-process-${fold.sortKey}"
    }

    /** Goal 完成度验证行（ZCode goalVerifier 时间线对齐）。 */
    data class GoalVerify(
        val item: GoalVerifyItem,
    ) : TimelineItem() {
        override val sortKey: Long = item.sortKey
        override val stableId: String = "gv-${item.sortKey}-${item.iteration}"
    }
}

data class SubAgentItem(
    val id: String,
    val task: String,
    val state: String,
    val result: String = "",
    val activities: List<String> = emptyList(),
    val sortKey: Long = System.currentTimeMillis(),
)

fun buildTimeline(
    messages: List<ChatMessage>,
    tools: List<ToolCall>,
    approvals: List<ApprovalItem> = emptyList(),
    subAgents: List<SubAgentItem> = emptyList(),
    reasonings: List<ReasoningItem> = emptyList(),
    goalVerifications: List<GoalVerifyItem> = emptyList(),
    showWorking: Boolean = false,
    groupExplore: Boolean = true,
    groupTerminal: Boolean = true,
    groupChanges: Boolean = false,
): List<TimelineItem> {
    val raw = ArrayList<TimelineItem>(messages.size + tools.size + approvals.size + subAgents.size + reasonings.size + goalVerifications.size + 1)
    messages.forEach { raw += TimelineItem.Message(it) }
    reasonings.forEach { r -> raw += TimelineItem.Reasoning(r) }
    goalVerifications.forEach { raw += TimelineItem.GoalVerify(it) }
    tools.forEach { t ->
        val key = t.sortKey.takeIf { it > 0L } ?: t.id.hashCode().toLong().and(0x7fffffffL)
        raw += TimelineItem.Tool(t, key)
    }
    approvals.forEach { a -> raw += TimelineItem.Approval(a) }
    subAgents.forEach { s -> raw += TimelineItem.SubAgent(s) }
    val ordered = raw.sortedWith(compareBy<TimelineItem> { it.sortKey }.thenBy { it.stableId })
    val grouped = ArrayList<TimelineItem>(ordered.size)
    var i = 0
    while (i < ordered.size) {
        val item = ordered[i]
        if (item is TimelineItem.Tool && shouldDropTool(item.tool)) {
            i++
            continue
        }
        val kind = if (item is TimelineItem.Tool) enabledGroupKind(item.tool, groupExplore, groupTerminal, groupChanges) else null
        if (item is TimelineItem.Tool && kind != null) {
            val batch = mutableListOf(item.tool)
            var j = i + 1
            while (j < ordered.size) {
                val next = ordered[j]
                if (next is TimelineItem.Tool &&
                    enabledGroupKind(next.tool, groupExplore, groupTerminal, groupChanges) == kind
                ) {
                    batch += next.tool
                    j++
                } else break
            }
            if (batch.size >= 2) {
                grouped += TimelineItem.ToolGroup(batch, batch.minOf { it.sortKey })
            } else {
                grouped += item
            }
            i = j
        } else {
            grouped += item
            i++
        }
    }
    if (showWorking) {
        grouped += TimelineItem.Working()
    }
    return grouped
}

private fun enabledGroupKind(
    tool: ToolCall,
    groupExplore: Boolean,
    groupTerminal: Boolean,
    groupChanges: Boolean,
): ZCodeToolGroup.Class? {
    val kind = ZCodeToolGroup.classify(tool) ?: return null
    return when (kind) {
        ZCodeToolGroup.Class.EXPLORE -> kind.takeIf { groupExplore }
        ZCodeToolGroup.Class.EXECUTE -> kind.takeIf { groupTerminal }
        ZCodeToolGroup.Class.CHANGES -> kind.takeIf { groupChanges }
    }
}

fun firstReasoningPerTurn(messages: List<ChatMessage>, reasonings: List<ReasoningItem>): List<ReasoningItem> {
    if (reasonings.isEmpty()) return reasonings
    val userKeys = messages.filter { it.role == "user" }.map { it.sortKey }.sorted()
    val kept = LinkedHashMap<Long, ReasoningItem>()
    for (item in reasonings.sortedBy { it.sortKey }) {
        val turn = userKeys.lastOrNull { it <= item.sortKey } ?: Long.MIN_VALUE
        if (turn !in kept) kept[turn] = item
    }
    return kept.values.toList()
}

/**
 * 已成功的 agent 调用不渲染通用工具卡——SubAgentTimelineCard（task/state/result）
 * 已覆盖其信息；被拒/失败的调用保留卡片以留下拒绝痕迹。
 */
private fun shouldDropTool(tool: ToolCall): Boolean =
    !tool.isRunning && !tool.isError && ToolArgs.canonical(tool.name) == "agent"

object ChatActionBus {
    sealed class Action {
        data class OpenFile(
            val path: String,
            val review: com.andmx.ui2.files.FileReviewAnchor? = null,
            val addContext: Boolean = true,
        ) : Action()
        data class ReviewFileChange(val path: String) : Action()
        data object OpenTerminal : Action()
        data object OpenSessionImport : Action()
        data class OpenUrl(val url: String) : Action()
        data object OpenModelMenu : Action()
        data object OpenSettings : Action()
        data object OpenSkillsSettings : Action()
        data object OpenPluginsSettings : Action()
        data object OpenSearch : Action()
        data object OpenDrawer : Action()
    }

    private val _actions = MutableSharedFlow<Action>(extraBufferCapacity = 8)
    val actions: SharedFlow<Action> = _actions.asSharedFlow()

    fun openFile(path: String, addContext: Boolean = true) {
        if (path.isNotBlank()) _actions.tryEmit(Action.OpenFile(path, addContext = addContext))
    }

    fun reviewFileChange(path: String) = _actions.tryEmit(Action.ReviewFileChange(path))

    fun openCodeReview(comment: AssistantCodeComment) {
        if (comment.file.isBlank()) return
        _actions.tryEmit(
            Action.OpenFile(
                path = comment.file,
                review = com.andmx.ui2.files.FileReviewAnchor(
                    path = comment.file,
                    startLine = comment.startLine,
                    endLine = comment.endLine,
                    title = comment.displayTitle,
                    body = comment.body,
                    priority = comment.priority,
                ),
            ),
        )
    }

    fun openSessionImport() = _actions.tryEmit(Action.OpenSessionImport)

    fun openDrawer() = _actions.tryEmit(Action.OpenDrawer)

    fun openTerminal() {
        _actions.tryEmit(Action.OpenTerminal)
    }

    fun openUrl(url: String) {
        if (url.isNotBlank()) _actions.tryEmit(Action.OpenUrl(url))
    }

    fun openModelMenu() = _actions.tryEmit(Action.OpenModelMenu)

    fun openSettings() {
        _actions.tryEmit(Action.OpenSettings)
    }

    fun openSkillsSettings() {
        _actions.tryEmit(Action.OpenSkillsSettings)
    }

    fun openPluginsSettings() {
        _actions.tryEmit(Action.OpenPluginsSettings)
    }

    fun openSearch() {
        _actions.tryEmit(Action.OpenSearch)
    }
}
