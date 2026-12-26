package com.andmx.ui2.chat

import kotlinx.coroutines.flow.MutableStateFlow

internal class ReasoningStream(
    private val rows: MutableStateFlow<List<ReasoningItem>>,
    private val draft: StreamingDraft,
    private val nextKey: () -> Long,
) {
    private var current: ReasoningItem? = null
    private val text = StringBuilder()

    private fun row(): ReasoningItem {
        current?.let { return it }
        val key = nextKey()
        return ReasoningItem("think-$key", "", sortKey = key).also { current = it }
    }

    fun append(delta: String) {
        if (delta.isEmpty()) return
        val item = row()
        if (item.isStreaming && text.isEmpty()) rows.value += item
        text.append(delta)
        if (item.isStreaming) draft.publish(item.id, text)
    }

    fun startAnswer(now: Long = System.currentTimeMillis()) {
        val item = row()
        if (!item.isStreaming) return
        current = item.copy(
            isStreaming = false,
            durationMs = if (text.isBlank()) null else (now - item.sortKey).coerceAtLeast(0L),
        )
        commit()
    }

    fun finish(now: Long = System.currentTimeMillis()) {
        val item = current ?: return
        if (item.isStreaming) startAnswer(now) else commit()
        reset()
    }

    private fun commit() {
        val item = current ?: return
        if (text.length == item.content.length) return
        val existing = rows.value
        if (text.isBlank()) {
            rows.value = existing.filterNot { it.id == item.id }
            return
        }
        val completed = item.copy(content = text.toString())
        current = completed
        val index = existing.indexOfLast { it.id == item.id }
        rows.value = if (index < 0) existing + completed else existing.toMutableList().apply { set(index, completed) }
    }

    fun reset() {
        current = null
        text.release()
        draft.reset()
    }
}
