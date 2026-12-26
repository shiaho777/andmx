package com.andmx.ui2.chat

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

class ReasoningStreamTest {
    private val rows = MutableStateFlow<List<ReasoningItem>>(emptyList())
    private var key = 100L

    @Test fun interleavedDeltasKeepOneCardAndStopTimingAtFirstAnswer() = runTest {
        val stream = ReasoningStream(rows, StreamingDraft(this)) { key++ }
        stream.append("first")
        val id = rows.value.single().id
        stream.startAnswer(450)
        val answer = ChatMessage(id = key++, role = "assistant", content = "42")
        stream.append(" second")
        stream.startAnswer(3000)
        assertFalse(rows.value.single().isStreaming)
        stream.finish(3450)
        val card = rows.value.single()
        assertEquals(id, card.id)
        assertEquals("first second", card.content)
        assertEquals(350L, card.durationMs)
        val timeline = buildTimeline(listOf(answer), emptyList(), reasonings = rows.value)
        assertEquals(listOf(TimelineItem.Reasoning(card), TimelineItem.Message(answer)), timeline)
    }

    @Test fun lateReasoningPrecedesAnswerWithoutInventingDuration() = runTest {
        val stream = ReasoningStream(rows, StreamingDraft(this)) { key++ }
        stream.startAnswer(100)
        val answerKey = key++
        stream.append("late")
        assertEquals(emptyList<ReasoningItem>(), rows.value)
        stream.finish(3100)
        val card = rows.value.single()
        assertEquals(answerKey - 1, card.sortKey)
        assertEquals("late", card.content)
        assertNull(card.durationMs)
        assertFalse(card.isStreaming)
    }

    @Test fun separateStepsKeepSeparateCardsAndIgnoreEmptyStreams() = runTest {
        val stream = ReasoningStream(rows, StreamingDraft(this)) { key++ }
        stream.append("one")
        stream.finish(150)
        stream.startAnswer(200)
        stream.finish(250)
        stream.append(" ")
        stream.finish(300)
        stream.append("two")
        stream.finish(350)
        assertEquals(listOf("one", "two"), rows.value.map { it.content })
    }
}
