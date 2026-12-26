package com.andmx.ui2.chat

import com.andmx.ui2.settings.tr
import com.andmx.agent.attempt
import com.andmx.ui2.chat.ChatViewModel.QueuePause
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

internal class ChatTranscript(
    private val viewModelScope: CoroutineScope,
    private val _error: MutableStateFlow<String?>,
    private val tokenUsage: StateFlow<ChatController.TokenUsageUi>,
    private val refreshContextUsage: () -> Unit,
    private val pauseQueue: (QueuePause) -> Unit,
) {
    companion object {
        private const val MAX_LIVE_TOOL_OUTPUT_CHARS = 64_000
    }
    private val _messages = MutableStateFlow<List<ChatMessage>>(emptyList())
    val messages: StateFlow<List<ChatMessage>> = _messages.asStateFlow()

    private val _toolCalls = MutableStateFlow<List<ToolCall>>(emptyList())
    val toolCalls: StateFlow<List<ToolCall>> = _toolCalls.asStateFlow()

    private val _reasonings = MutableStateFlow<List<ReasoningItem>>(emptyList())
    val reasonings: StateFlow<List<ReasoningItem>> = _reasonings.asStateFlow()
    val liveReasoning = StreamingDraft(viewModelScope)
    private val reasoningStream = ReasoningStream(_reasonings, liveReasoning, ::nextProcessSortKey)

    private val _approvals = MutableStateFlow<List<ApprovalItem>>(emptyList())
    val approvals: StateFlow<List<ApprovalItem>> = _approvals.asStateFlow()
    private val _subAgentItems = MutableStateFlow<List<SubAgentItem>>(emptyList())
    val subAgentItems: StateFlow<List<SubAgentItem>> = _subAgentItems.asStateFlow()

    /** Goal 完成度验证时间线。 */
    private val _goalVerifications = MutableStateFlow<List<GoalVerifyItem>>(emptyList())
    val goalVerifications: StateFlow<List<GoalVerifyItem>> = _goalVerifications.asStateFlow()
    private val _retryStatus = MutableStateFlow<String?>(null)
    val retryStatus: StateFlow<String?> = _retryStatus.asStateFlow()
    private var processSortCursor = 0L
    private var streamingMessageId = 0L
    private val currentAssistantText = StringBuilder()
    val liveAssistant = StreamingDraft(viewModelScope)
    // Turn 指标采集（dsh StatsLine 对齐）：每个 turn 的起点/首 token/终点。
    private val _lastTurnMetrics = MutableStateFlow<TurnMetrics.Reading?>(null)
    val lastTurnMetrics: StateFlow<TurnMetrics.Reading?> = _lastTurnMetrics.asStateFlow()
    private var turnStartedAtMs = 0L
    private var turnFirstTokenAtMs = 0L
    private var turnUsageBaselineOutput = 0
    private var turnUsageBaselineTotal = 0
    private var turnEndedAtMs = 0L
    private var turnStepCount = 0
    private fun pruneSubAgentItems(list: List<SubAgentItem>): List<SubAgentItem> {
        if (list.size <= 24) return list
        val live = list.filter { it.state == "RUNNING" || it.state == "WAITING" }
        val done = list.filterNot { it.state == "RUNNING" || it.state == "WAITING" }.takeLast(16)
        return live + done
    }

    private fun annotateProcessMessages(
        messages: List<ChatMessage>,
        tools: List<ToolCall>,
    ): List<ChatMessage> {
        return TurnProcessFolding.markProcessMessages(messages, tools.map { it.sortKey })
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
                reasoningStream.finish()
                if (turnStartedAtMs == 0L) {
                    turnStartedAtMs = event.startedAtMs
                    val usage = tokenUsage.value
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
            is ChatEvent.ReasoningChunk -> reasoningStream.append(event.text)
            is ChatEvent.ReasoningDone -> reasoningStream.finish()
            is ChatEvent.AssistantChunk -> {
                reasoningStream.startAnswer()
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
                reasoningStream.finish()
                val text = event.fullText
                currentAssistantText.release()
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
                // Intermediate process narration stays as its own item.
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
                reasoningStream.finish()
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
                reasoningStream.finish()
                val msgs = _messages.value.toMutableList()
                val streamIndex = msgs.indexOfLast { it.role == "assistant" && it.isStreaming }
                if (streamIndex >= 0) {
                    msgs[streamIndex] = msgs[streamIndex].copy(
                        content = currentAssistantText.toString().ifBlank { msgs[streamIndex].content },
                        isStreaming = false,
                        isProcess = true,
                    )
                    currentAssistantText.release()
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
                reasoningStream.finish()
                val partial = currentAssistantText.toString()
                _messages.value = _messages.value.map { if (it.isStreaming) it.copy(content = partial, isStreaming = false) else it }
                currentAssistantText.release()
                streamingMessageId = 0L
                pauseQueue(QueuePause.ERROR)
            }
            is ChatEvent.Done -> {
                _retryStatus.value = null
                reasoningStream.finish()
                // Turn 指标收口（诚实规则：时间戳不完整则不产出）。
                turnEndedAtMs = System.currentTimeMillis()
                val usage = tokenUsage.value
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
                currentAssistantText.release()
                streamingMessageId = 0L
                refreshContextUsage()
            }
        }
    }

    fun handleSideEvent(event: ChatEvent) {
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

    fun resetStream() {
        _lastTurnMetrics.value = null
        processSortCursor = 0L
        currentAssistantText.release()
        streamingMessageId = 0L
        _messages.value = emptyList()
        _toolCalls.value = emptyList()
        _reasonings.value = emptyList()
        reasoningStream.reset()
        _approvals.value = emptyList()
        _subAgentItems.value = emptyList()
        _goalVerifications.value = emptyList()
        liveAssistant.reset()
        outputFlush?.cancel()
        outputBuffers.clear()
        _retryStatus.value = null
        resetMetrics()
    }

    fun resetMetrics() {
        turnStartedAtMs = 0L
        turnFirstTokenAtMs = 0L
        turnEndedAtMs = 0L
        turnUsageBaselineOutput = 0
        turnUsageBaselineTotal = 0
        turnStepCount = 0
    }

    fun restore(
        msgs: List<ChatMessage>,
        tools: List<ToolCall>,
        subItems: List<SubAgentItem>,
        reasonings: List<ReasoningItem>,
    ) {
        val annotated = annotateProcessMessages(msgs, tools)
        _messages.value = annotated
        _toolCalls.value = tools
        _subAgentItems.value = subItems
        _reasonings.value = reasonings
        processSortCursor = (annotated.maxOfOrNull { it.sortKey } ?: 0L)
            .coerceAtLeast(tools.maxOfOrNull { it.sortKey } ?: 0L)
            .coerceAtLeast(reasonings.maxOfOrNull { it.sortKey } ?: 0L)
    }

    fun prepend(page: HistoryPage) {
        val messages = _messages.value
        val tools = page.tools + _toolCalls.value
        val boundary = messages.firstOrNull { it.role == "user" }?.let(::listOf).orEmpty()
        val earlier = annotateProcessMessages(page.messages + boundary, tools).take(page.messages.size)
        _messages.value = earlier + messages
        _toolCalls.value = tools
        _subAgentItems.value = page.agents + _subAgentItems.value
        _reasonings.value = page.reasonings + _reasonings.value
    }

    fun truncate(idx: Int, cutKey: Long) {
        val msgs = _messages.value
        _messages.value = msgs.take(idx)
        _toolCalls.value = _toolCalls.value.filter { it.sortKey < cutKey }
        _reasonings.value = _reasonings.value.filter { it.sortKey < cutKey }
        _approvals.value = _approvals.value.filter { it.sortKey < cutKey }
        _subAgentItems.value = _subAgentItems.value.filter { it.sortKey < cutKey }
        _goalVerifications.value = _goalVerifications.value.filter { it.sortKey < cutKey }
        reasoningStream.reset()
        currentAssistantText.release()
        streamingMessageId = 0L
        processSortCursor = maxOf(
            _messages.value.maxOfOrNull { it.sortKey } ?: 0L,
            _toolCalls.value.maxOfOrNull { it.sortKey } ?: 0L,
            _reasonings.value.maxOfOrNull { it.sortKey } ?: 0L,
            _approvals.value.maxOfOrNull { it.sortKey } ?: 0L,
            _subAgentItems.value.maxOfOrNull { it.sortKey } ?: 0L,
        )
    }

    fun stop() {
        flushOutputs()
        reasoningStream.finish()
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
        currentAssistantText.release()
    }

    fun append(role: String, content: String) {
        val key = nextProcessSortKey()
        val now = System.currentTimeMillis()
        _messages.value = _messages.value + ChatMessage(
            id = key,
            role = role,
            content = content,
            sortKey = key,
            isProcess = false,
            createdAt = now,
            completedAt = now,
        )
    }

    fun feedback(messageId: Long, next: Int) {
        _messages.value = _messages.value.map {
            if (it.id == messageId) it.copy(feedback = next) else it
        }
    }

    fun showApproval(req: ApprovalRequest?) {
        if (req == null) {
            _approvals.value = _approvals.value.map {
                if (it.status == "pending") it.copy(status = "closed") else it
            }
            return
        }
        val existing = _approvals.value.map {
            if (it.status == "pending" && it.id != req.id) it.copy(status = "closed") else it
        }
        if (existing.any { it.id == req.id }) return
        _approvals.value = existing + ApprovalItem(
            id = req.id,
            toolName = req.toolName,
            summary = req.summary,
            modeLabel = req.modeLabel,
            status = "pending",
            sortKey = req.createdAt,
        )
    }

    fun resolveApproval(id: String, status: String, summary: String? = null) {
        _approvals.value = _approvals.value.map {
            if (it.id == id) it.copy(status = status, summary = summary ?: it.summary) else it
        }
    }
}
