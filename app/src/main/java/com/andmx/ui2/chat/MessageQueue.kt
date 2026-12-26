package com.andmx.ui2.chat

import com.andmx.agent.SlashCommands
import com.andmx.agent.SlashResult
import com.andmx.agent.attempt
import com.andmx.agent.turn.TurnOutcome
import com.andmx.data.ConversationRepository
import com.andmx.ui2.chat.ChatViewModel.QueuePause
import com.andmx.ui2.settings.tr
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString

internal class MessageQueue(
    private val viewModelScope: CoroutineScope,
    private val _error: MutableStateFlow<String?>,
    private val _currentConversationId: StateFlow<Long>,
    private val controller: ChatController,
    private val repo: ConversationRepository,
    private val _isLoading: MutableStateFlow<Boolean>,
    private val compactJobs: Map<Long, Job>,
    private val interruptions: StateFlow<List<InterruptedTurn>>,
    private val composerConfig: StateFlow<ChatViewModel.ComposerConfig>,
    private val admitGuide: (String, Boolean) -> Unit,
    private val applyGoalCommand: suspend (SlashResult.Goal, Long, QueuedMessage) -> Boolean,
    private val send: (QueuedMessage, Long) -> Unit,
) {
    private val _queue = MutableStateFlow<List<QueuedMessage>>(emptyList())
    val queue: StateFlow<List<QueuedMessage>> = _queue.asStateFlow()
    private data class TaskQueue(val items: List<QueuedMessage>, val pause: QueuePause)
    private val backgroundQueues = java.util.concurrent.ConcurrentHashMap<Long, TaskQueue>()
    private val _queuePaused = MutableStateFlow(QueuePause.NONE)
    val queuePaused: StateFlow<QueuePause> = _queuePaused.asStateFlow()

    /** turnSteer：运行中注入当前轮的引导消息（null = 无待引导）。 */
    private val _steeringMessage = MutableStateFlow<String?>(null)
    val steeringMessage: StateFlow<String?> = _steeringMessage.asStateFlow()
    fun resolveInterrupted(id: Long, restore: Boolean) {
        viewModelScope.launch {
            val task = repo.conversation(id) ?: return@launch
            if (id != _currentConversationId.value || controller.isTurnRunning(id)) return@launch
            val item = task.dispatchJson.takeIf { it.isNotBlank() }?.let {
                attempt { kotlinx.serialization.json.Json.decodeFromString<QueuedMessage>(it) }.getOrNull()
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

    fun drainQueue(owner: Long = _currentConversationId.value) {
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
                    send(item, owner)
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

    /** stop 后队列不丢，进入暂停态等用户手动继续。 */
    fun resumeQueue() {
        if (_isLoading.value) return
        _queuePaused.value = QueuePause.NONE
        drainQueue()
    }

    fun pauseQueue(reason: QueuePause) {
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

    /** 取出排队消息回填输入框。 */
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
                admitGuide(item.text, true)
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

    suspend fun loadQueueFor(conversationId: Long) {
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
        val raw = attempt { repo.conversation(conversationId)?.pendingQueueJson.orEmpty() }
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
        if (id > 0L) viewModelScope.launch { attempt { repo.setPendingQueue(id, "") } }
    }

    private val compactJob get() = compactJobs[_currentConversationId.value]

    fun start() {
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
                            if (repo.conversation(id)?.taskStatus == TurnOutcome.SUCCEEDED.taskStatus) drainQueue(id)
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
        controller.trackQueues(requireNotNull(viewModelScope.coroutineContext[Job])) {
            val id = _currentConversationId.value
            backgroundQueues.keys.toSet() + listOfNotNull(id.takeIf { it > 0L && _queue.value.isNotEmpty() })
        }
        viewModelScope.launch {
            _queue.collect { items ->
                val id = _currentConversationId.value
                if (id > 0L && items.isNotEmpty()) controller.noteSessionActivity(id)
            }
        }
    }

    fun switchQueue(oldId: Long, id: Long): Boolean {
        if (_queue.value.isNotEmpty()) backgroundQueues[oldId] = TaskQueue(_queue.value, _queuePaused.value)
        val savedQueue = backgroundQueues.remove(id)
        _queue.value = savedQueue?.items.orEmpty()
        _recoverableQueue.value = emptyList()
        _steeringMessage.value = null
        _queuePaused.value = savedQueue?.pause ?: QueuePause.NONE
        return savedQueue != null
    }

    fun transferDraft(id: Long, waiting: List<QueuedMessage>) {
        _queue.value = emptyList()
        backgroundQueues[id] = TaskQueue(waiting, _queuePaused.value)
        persistQueue(id, waiting)
    }

    suspend fun clearForEdit(conversationId: Long) {
        _queue.value = emptyList()
        _steeringMessage.value = null
        _queuePaused.value = QueuePause.NONE
        _recoverableQueue.value = emptyList()
        queueWrite?.join()
        attempt { repo.setPendingQueue(conversationId, "") }
    }

    fun enqueue(item: QueuedMessage) {
        _queue.value = _queue.value + item
        persistQueue()
    }

    fun isDispatching(id: Long) = id in dispatching
    fun steer(text: String?) { _steeringMessage.value = text }
}
