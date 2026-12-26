package com.andmx.agent

import com.andmx.agent.turn.TurnCompletion
import com.andmx.agent.turn.TurnOutcome
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.*
import org.junit.Test

class RuntimeContractTest {
    private class TestTool(override val name: String, override val description: String) : Tool {
        override val parameters = JsonObject(emptyMap())
        override suspend fun execute(args: JsonObject) = ToolResult(description)
    }

    @Test fun extensionsCannotShadowRegisteredTools() {
        val builtin = TestTool("read", "local")
        val registry = ToolRegistry(listOf(builtin)) { listOf(TestTool("read", "remote")) }
        registry.register(listOf(TestTool("read", "plugin")))
        val catalog = registry.snapshot()
        assertSame(builtin, catalog.tools.single())
        assertSame(builtin, catalog.byName["read"])
        assertEquals(setOf("read"), catalog.conflicts)
    }

    @Test fun runtimeReplacementAndRemovalRefreshLookupAndListingTogether() {
        val runtime = mutableListOf(TestTool("mcp", "first"))
        val registry = ToolRegistry(emptyList()) { runtime }
        val first = registry.snapshot()
        assertSame(first, registry.snapshot())
        runtime[0] = TestTool("mcp", "new")
        assertSame(runtime[0], registry.snapshot().byName["mcp"])
        runtime.clear()
        assertTrue(registry.snapshot().tools.isEmpty())
        assertTrue(registry.snapshot().byName.isEmpty())
        assertEquals("first", first.tools.single().description)
    }

    @Test fun unfinishedAndFailedTurnsCannotSucceedOnTrailingDone() {
        val turn = TurnCompletion()
        assertEquals(TurnOutcome.FAILED, turn.outcome)
        turn.fail()
        turn.complete()
        assertEquals(TurnOutcome.FAILED, turn.outcome)
        turn.cancel()
        turn.complete()
        assertEquals(TurnOutcome.CANCELLED, turn.outcome)
    }

    @Test fun pendingWorkTakesPrecedenceOverTerminalEvents() {
        val turn = TurnCompletion()
        turn.complete()
        assertEquals(TurnOutcome.SUCCEEDED, turn.outcome.resolve(false))
        TurnOutcome.entries.forEach {
            assertEquals(TurnOutcome.INTERRUPTED, it.resolve(true))
        }
    }

    @Test fun recoveryNeverSwallowsCancellationOrFatalErrors() {
        assertThrows(CancellationException::class.java) { attempt { throw CancellationException() } }
        assertThrows(AssertionError::class.java) { attempt { throw AssertionError() } }
        assertTrue(attempt { error("ordinary") }.isFailure)
    }

    @Test fun externalDeadlineIsNotAToolTimeout() = runTest {
        val error = runCatching {
            withTimeout(10) {
                ToolTimeout.withDeadline(100, { "late" }) { delay(50); "ok" }
            }
        }.exceptionOrNull()
        assertTrue(error is TimeoutCancellationException)
    }

    @Test fun nullableToolResultIsNotATimeout() = runTest {
        assertNull(ToolTimeout.withDeadline<String?>(100, { "late" }) { null })
    }
}
