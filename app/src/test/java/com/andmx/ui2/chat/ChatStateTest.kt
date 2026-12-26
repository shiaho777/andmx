package com.andmx.ui2.chat

import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

class ChatStateTest {
    @Test fun queueProtectionExpiresWithItsOwner() {
        val sessions = SessionControl()
        val a = Job()
        val b = Job()
        sessions.trackQueues(a) { setOf(1L, 2L) }
        sessions.trackQueues(b) { setOf(2L) }
        assertTrue("queued" in sessions.protectedFacts(1L))
        a.cancel()
        assertFalse("queued" in sessions.protectedFacts(1L))
        assertTrue("queued" in sessions.protectedFacts(2L))
        b.cancel()
        assertFalse("queued" in sessions.protectedFacts(2L))
    }

    @Test fun transcriptResetDiscardsPendingOutputAndRetryNotice() = runTest {
        val transcript = ChatTranscript(this, MutableStateFlow(null), MutableStateFlow(ChatController.TokenUsageUi()), {}, {})
        transcript.handleSideEvent(ChatEvent.UserMessage("first"))
        transcript.handleSideEvent(ChatEvent.ToolCallStarted("t", "Bash", "{}"))
        transcript.handleSideEvent(ChatEvent.ToolOutputDelta("t", "from first"))
        transcript.handleSideEvent(ChatEvent.Retrying(1, 3, 500))
        assertNotNull(transcript.retryStatus.value)
        transcript.resetStream()
        transcript.handleSideEvent(ChatEvent.ToolCallStarted("t", "Bash", "{}"))
        testScheduler.advanceUntilIdle()
        assertNull(transcript.retryStatus.value)
        assertTrue(transcript.messages.value.none { it.content == "first" })
        assertTrue(transcript.toolCalls.value.single().output.isNullOrEmpty())
    }

    @Test fun draftReferencesAreScopedToConversation() {
        val composer = ComposerContext(MutableStateFlow(emptyList()))
        composer.addFileContext("first.txt")
        composer.switchDraft(1L, 2L)
        assertEquals("hello", composer.buildMessageWithContext("hello"))
        composer.addFileContext("second.txt")
        composer.switchDraft(2L, 1L)
        assertEquals("first.txt", composer.contextChips.value.single().payload)
    }
}
