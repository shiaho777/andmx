package com.andmx.agent

import com.andmx.llm.ApiMessage
import com.andmx.llm.ApiToolCall
import com.andmx.llm.ApiFunctionCall
import com.andmx.llm.ChatRequest
import com.andmx.llm.LlmApi
import com.andmx.llm.provider.ProviderDefinition
import com.andmx.settings.ProviderSettings
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

class LongContextTest {
    private val turn = TurnContext(ProviderDefinition(id = "test", name = "test", baseUrl = "http://x", apiKey = "x"), "test")
    private val history = listOf(ApiMessage(role = "system", content = "rules")) +
        List(74) { ApiMessage(role = "user", content = "request-$it;") }
    private class Model(val fail: Int = 0, val cancel: Boolean = false) : LlmApi {
        val prompts = mutableListOf<String>()
        override suspend fun chat(request: ChatRequest): Result<ApiMessage> {
            prompts.add(request.messages.last().content!!)
            if (prompts.size == fail) {
                if (cancel) return Result.failure(CancellationException())
                return Result.success(ApiMessage(role = "assistant", content = "<summary> </summary>"))
            }
            return Result.success(ApiMessage(role = "assistant", content = "rolling-${prompts.size}"))
        }
    }

    @Test fun everySegmentContributesAndTailIsUnchanged() = runTest {
        val model = Model()
        val result = ContextCompactor(model).compact(history, ProviderSettings(), turn, "keep paths")!!
        assertEquals(66, result.removedCount)
        assertEquals(3, model.prompts.size)
        repeat(66) { i -> assertTrue(model.prompts[i / 30].contains("request-$i;")) }
        assertTrue(model.prompts[1].contains("rolling-1"))
        assertTrue(model.prompts[2].contains("rolling-2"))
        assertTrue(model.prompts.all { it.contains("keep paths") })
        assertTrue(result.summary.contains("request-0;"))
        assertEquals(history.first(), result.compacted.first())
        assertEquals(history.takeLast(8), result.compacted.takeLast(8))
    }

    @Test fun failedSegmentDoesNotCommitAndCancellationEscapes() = runTest {
        val compactor = ContextCompactor(Model(2))
        assertNull(compactor.compact(history, ProviderSettings(), turn))
        assertTrue(compactor.compactionEvents.value.isEmpty())
        val cancelled = runCatching { ContextCompactor(Model(2, true)).createCheckpoint(history, turn) }
        assertTrue(cancelled.exceptionOrNull() is CancellationException)
    }

    @Test fun replayRestoresPreservedMessagesAndToolPairs() = runTest {
        val pair = listOf(
            ApiMessage(role = "assistant", toolCalls = listOf(ApiToolCall(id = "t", function = ApiFunctionCall("Read", "{}")))),
            ApiMessage(role = "tool", toolCallId = "t", content = "proof"),
        )
        val input = history + pair
        val model = Model()
        val result = ContextCompactor(model).compact(input, ProviderSettings(), turn)!!
        val dir = kotlin.io.path.createTempDirectory().toFile()
        try {
            val store = com.andmx.data.session.SessionEventStore(dir)
            val engine = AgentEngine(tools = emptyList(), client = model)
            store.append(1, "trace", com.andmx.data.session.SessionEventType.COMPACT_BOUNDARY, engine.compactionBoundary(result))
            val restored = com.andmx.data.session.SessionEventStore(dir).replayMessages(1)
            assertEquals(result.summary, restored.first().content)
            assertEquals(input.takeLast(8), restored.drop(1))
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test fun checkpointKeepsToolCallAndResultTogether() = runTest {
        val pair = listOf(
            ApiMessage(role = "assistant", toolCalls = listOf(ApiToolCall(id = "a", function = ApiFunctionCall("Read", "{}")))),
            ApiMessage(role = "tool", toolCallId = "a", content = "proof"),
        )
        val model = Model()
        val messages = history.take(30) + pair + history.takeLast(5)
        assertTrue(ContextCompactor(model).createCheckpoint(messages, turn)!!.isCheckpoint)
        assertTrue(model.prompts.first().contains("Read("))
        assertTrue(model.prompts.first().contains("proof"))
        assertTrue(model.prompts.last().contains("request-73;"))
    }
}
