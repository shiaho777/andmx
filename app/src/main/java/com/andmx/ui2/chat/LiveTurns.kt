package com.andmx.ui2.chat

import kotlinx.coroutines.channels.Channel

internal class LiveTurns {
    private val turns = mutableMapOf<Long, Turn>()
    private val observers = mutableMapOf<Long, MutableSet<LiveEventBuffer>>()
    private var revision = 0L

    private class Turn(val prompt: ChatEvent.UserMessage) {
        val events = mutableListOf<ChatEvent>(prompt)
        val text = StringBuilder()
        val reasoning = StringBuilder()
        val agents = mutableMapOf<String, StringBuilder>()
        val outputs = mutableMapOf<String, StringBuilder>()

        fun add(event: ChatEvent) {
            when (event) {
                is ChatEvent.AssistantChunk -> text.append(event.text)
                is ChatEvent.ReasoningChunk -> reasoning.append(event.text)
                is ChatEvent.ToolOutputDelta -> {
                    val log = outputs.getOrPut(event.id) { StringBuilder() }
                    log.append(event.text)
                    if (log.length > 64000) log.delete(0, log.length - 64000)
                }
                is ChatEvent.SubAgentDelta -> {
                    val result = agents.getOrPut(event.agentId) { StringBuilder() }
                    result.append(event.text)
                    if (result.length > 8000) result.delete(0, result.length - 4000)
                }
                is ChatEvent.SubAgentCompleted -> {
                    agents.remove(event.agentId)
                    events.add(event)
                }
                is ChatEvent.SubAgentFailed -> {
                    agents.remove(event.agentId)
                    events.add(event)
                }
                is ChatEvent.ToolCallArgsDelta -> Unit
                else -> {
                    if (event is ChatEvent.ToolCallStarted && text.isNotEmpty()) {
                        events.add(ChatEvent.AssistantChunk(text.toString()))
                        text.release()
                    }
                    if (event is ChatEvent.AssistantComplete) text.release()
                    if (event is ChatEvent.ReasoningDone) {
                        events.add(ChatEvent.ReasoningChunk(reasoning.toString()))
                        reasoning.release()
                    }
                    if (event is ChatEvent.ToolCallFinished) outputs.remove(event.id)
                    events.add(event)
                }
            }
        }

        fun snapshot() = buildList {
            addAll(events)
            if (reasoning.isNotEmpty()) add(ChatEvent.ReasoningChunk(reasoning.toString()))
            if (text.isNotEmpty()) add(ChatEvent.AssistantChunk(text.toString()))
            agents.forEach { (id, value) -> add(ChatEvent.SubAgentDelta(id, value.takeLast(4000).toString())) }
            outputs.forEach { (id, value) -> add(ChatEvent.ToolOutputDelta(id, value.toString())) }
        }
    }

    @Synchronized fun publish(id: Long, event: ChatEvent) {
        if (event is ChatEvent.UserMessage) {
            turns[id] = Turn(event)
            revision++
        } else turns[id]?.add(event)
        observers[id]?.forEach { it.offer(event) }
    }

    @Synchronized fun finish(id: Long) {
        if (turns.remove(id) != null) revision++
    }

    @Synchronized fun before(id: Long) = turns[id]?.prompt?.promptId ?: Long.MAX_VALUE

    @Synchronized fun revision() = revision

    @Synchronized fun attach(id: Long, expected: Long, channel: LiveEventBuffer): List<ChatEvent>? {
        if (revision != expected) return null
        observers.getOrPut(id) { mutableSetOf() }.add(channel)
        return turns[id]?.snapshot().orEmpty()
    }

    @Synchronized fun detach(id: Long, channel: LiveEventBuffer) {
        observers[id]?.let { if (it.remove(channel) && it.isEmpty()) observers.remove(id) }
        channel.cancel()
    }
}

internal class LiveEventBuffer {
    val ready = Channel<Unit>(Channel.CONFLATED)
    private var pending = ArrayList<ChatEvent>()
    private var delta: ChatEvent? = null
    private val text = StringBuilder()

    @Synchronized fun offer(event: ChatEvent) {
        val last = delta
        val part = when (event) {
            is ChatEvent.AssistantChunk -> event.text
            is ChatEvent.ReasoningChunk -> event.text
            is ChatEvent.ToolOutputDelta -> event.text
            is ChatEvent.SubAgentDelta -> event.text
            else -> null
        }
        if (part == null) {
            flush()
            val prev = pending.lastOrNull()
            if (prev is ChatEvent.ToolCallArgsDelta && event is ChatEvent.ToolCallArgsDelta &&
                prev.index == event.index && prev.id == event.id && prev.name == event.name
            ) pending.removeAt(pending.lastIndex)
            pending.add(event)
        } else {
            if (last?.javaClass != event.javaClass ||
                (last is ChatEvent.ToolOutputDelta && event is ChatEvent.ToolOutputDelta && last.id != event.id) ||
                (last is ChatEvent.SubAgentDelta && event is ChatEvent.SubAgentDelta && last.agentId != event.agentId)
            ) flush()
            delta = event
            text.append(part)
        }
        ready.trySend(Unit)
    }

    private fun flush() {
        val event = delta ?: return
        pending.add(when (event) {
            is ChatEvent.AssistantChunk -> event.copy(text = text.toString())
            is ChatEvent.ReasoningChunk -> event.copy(text = text.toString())
            is ChatEvent.ToolOutputDelta -> event.copy(text = text.toString())
            is ChatEvent.SubAgentDelta -> event.copy(text = text.toString())
            else -> error("Unexpected stream event")
        })
        delta = null
        text.release()
    }

    @Synchronized fun drain(): List<ChatEvent> {
        flush()
        return pending.also { pending = ArrayList() }
    }

    fun cancel() = ready.cancel()
}

internal fun StringBuilder.release() {
    clear()
    if (capacity() > 65536) trimToSize()
}
