package com.andmx.ui2.chat

import com.andmx.agent.DeviceInputPrivacy
import com.andmx.ui2.markdown.streamingParagraph
import com.andmx.computeruse.sensitiveControl
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test

class TurnRecoveryTest {
    @Test fun streamBurstsPreserveToolOrderAndFullText() {
        val buffer = LiveEventBuffer()
        repeat(20000) { buffer.offer(ChatEvent.AssistantChunk("好")) }
        buffer.offer(ChatEvent.ToolOutputDelta("a", "1"))
        buffer.offer(ChatEvent.ToolOutputDelta("a", "2"))
        buffer.offer(ChatEvent.ToolOutputDelta("b", "3"))
        buffer.offer(ChatEvent.ReasoningChunk("4"))
        buffer.offer(ChatEvent.ReasoningDone)
        buffer.offer(ChatEvent.AssistantChunk("5"))
        assertEquals(listOf(
            ChatEvent.AssistantChunk("好".repeat(20000)), ChatEvent.ToolOutputDelta("a", "12"),
            ChatEvent.ToolOutputDelta("b", "3"), ChatEvent.ReasoningChunk("4"),
            ChatEvent.ReasoningDone, ChatEvent.AssistantChunk("5"),
        ), buffer.drain())
        assertTrue(buffer.ready.tryReceive().isSuccess)
        assertTrue(buffer.ready.tryReceive().isFailure)
    }

    @Test fun queueIdentitySurvivesPersistenceAndSeparatesIdenticalPrompts() {
        val item = QueuedMessage("same", listOf("image")).identified()
        assertNotEquals(item.requestId, QueuedMessage("same", listOf("image")).identified().requestId)
        assertEquals(item, QueuedMessage.decode(Json.encodeToString(listOf(item))).single().identified())
        assertTrue(QueuedMessage.decode("""["old"]""").single().identified().requestId.isNotBlank())
    }

    @Test fun historyAndDraftJoinExactlyOnceAcrossSwitches() {
        val live = LiveTurns()
        val channel = LiveEventBuffer()
        val stale = live.revision()
        val user = ChatEvent.UserMessage("prompt", promptId = 9)
        live.publish(2, user)
        assertNull(live.attach(2, stale, channel))
        live.publish(2, ChatEvent.ToolCallStarted("t", "Read", "{}"))
        live.publish(2, ChatEvent.ToolOutputDelta("t", "part"))
        live.publish(2, ChatEvent.ToolCallFinished("t", "done", false))
        live.publish(2, ChatEvent.AssistantChunk("A"))
        live.publish(2, ChatEvent.AssistantChunk("B"))
        val seed = live.attach(2, live.revision(), channel)!!
        assertEquals(user, seed.first())
        assertEquals(1, seed.filterIsInstance<ChatEvent.ToolCallFinished>().size)
        assertTrue(seed.none { it is ChatEvent.ToolOutputDelta })
        assertEquals(ChatEvent.AssistantChunk("AB"), seed.last())
        live.publish(3, ChatEvent.AssistantChunk("foreign"))
        live.publish(2, ChatEvent.AssistantComplete("ABC"))
        assertEquals(ChatEvent.AssistantComplete("ABC"), channel.drain().single())
        assertTrue(channel.drain().isEmpty())
        live.detach(2, channel)
        live.finish(2)
        assertTrue(live.attach(2, live.revision(), LiveEventBuffer()).orEmpty().isEmpty())
    }

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    @Test fun longDraftPublishesLatestFrameWithoutLeakingIntoNextTurn() = runTest {
        val draft = StreamingDraft(this)
        val text = StringBuilder("start")
        draft.publish("one", text)
        repeat(20000) { text.append("字"); draft.publish("one", text) }
        assertEquals("start", draft.frame.value.second)
        advanceUntilIdle()
        assertEquals(text.toString(), draft.frame.value.second)
        draft.publish("one", text.append("late"))
        draft.publish("two", StringBuilder("next"))
        advanceUntilIdle()
        assertEquals("two" to "next", draft.frame.value)
    }

    @Test fun draftFormattingKeepsIncompleteLinksInactive() {
        assertEquals("see docs", streamingParagraph("see [docs](https://exam"))
        assertEquals("alt", streamingParagraph("![alt](https://host/"))
        assertEquals("**draft**", streamingParagraph("**draft"))
        assertEquals("`**`", streamingParagraph("`**"))
        val complete = """\**literal [docs](https://host/a(b))"""
        assertEquals(complete, streamingParagraph(complete))
    }

    @Test fun deviceInputNeverAppearsInToolPreviews() {
        val raw = """{"action":"type","text":"fixture-secret"}"""
        val nested = """{"name":"computer","input":$raw}"""
        for (name in listOf("computer", "android_ui_type_text")) {
            assertFalse(DeviceInputPrivacy.preview(name, raw).contains("fixture-secret"))
            assertEquals("", DeviceInputPrivacy.preview(name, raw.dropLast(1), true))
        }
        assertFalse(DeviceInputPrivacy.preview("DeferredToolCall", nested).contains("fixture-secret"))
        assertEquals(raw, DeviceInputPrivacy.preview("Read", raw))
        assertTrue(sensitiveControl(true, false, ""))
        assertTrue(sensitiveControl(false, true, "验证码"))
        assertTrue(sensitiveControl(false, false, "Confirm payment"))
        assertFalse(sensitiveControl(false, true, "Search files"))
    }
}
