package com.andmx.ui2.chat

import kotlinx.coroutines.channels.Channel

internal class LiveTurns {
    private val turns = mutableMapOf<Long, Turn>()
    private val observers = mutableMapOf<Long, MutableSet<Channel<ChatEvent>>>()
    private var revision = 0L

    private class Turn(val prompt: ChatEvent.UserMessage) {
        val events = mutableListOf<ChatEvent>(prompt)
        val text = StringBuilder()
        val reasoning = StringBuilder()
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
                is ChatEvent.ToolCallArgsDelta -> Unit
                else -> {
                    if (event is ChatEvent.ToolCallStarted && text.isNotEmpty()) {
                        events.add(ChatEvent.AssistantChunk(text.toString()))
                        text.clear()
                    }
                    if (event is ChatEvent.AssistantComplete) text.clear()
                    if (event is ChatEvent.ReasoningDone) {
                        events.add(ChatEvent.ReasoningChunk(reasoning.toString()))
                        reasoning.clear()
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
            outputs.forEach { (id, value) -> add(ChatEvent.ToolOutputDelta(id, value.toString())) }
        }
    }

    @Synchronized fun publish(id: Long, event: ChatEvent) {
        if (event is ChatEvent.UserMessage) {
            turns[id] = Turn(event)
            revision++
        } else turns[id]?.add(event)
        observers[id]?.forEach { it.trySend(event) }
    }

    @Synchronized fun finish(id: Long) {
        if (turns.remove(id) != null) revision++
    }

    @Synchronized fun revision() = revision

    @Synchronized fun attach(id: Long, expected: Long, channel: Channel<ChatEvent>): List<ChatEvent>? {
        if (revision != expected) return null
        observers.getOrPut(id) { mutableSetOf() }.add(channel)
        return turns[id]?.snapshot().orEmpty()
    }

    @Synchronized fun detach(id: Long, channel: Channel<ChatEvent>) {
        observers[id]?.let { if (it.remove(channel) && it.isEmpty()) observers.remove(id) }
        channel.cancel()
    }
}
