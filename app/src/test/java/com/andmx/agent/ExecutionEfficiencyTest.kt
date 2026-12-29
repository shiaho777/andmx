package com.andmx.agent

import com.andmx.collaboration.AgentSnapshot
import com.andmx.collaboration.AgentTarget
import com.andmx.collaboration.assignments
import com.andmx.collaboration.bindGroup
import com.andmx.collaboration.coordinationReport
import com.andmx.collaboration.repeatGroup
import com.andmx.llm.*
import com.andmx.llm.provider.ProviderDefinition
import com.andmx.settings.ProviderSettings
import com.andmx.ui2.chat.settledText
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.flow.toList
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

class ExecutionEfficiencyTest {
    private fun call(id: String, name: String, args: String) =
        ApiToolCall(id, function = ApiFunctionCall(name, args))

    @Test fun sideQuestionSkipsPartialWaves() {
        val calls = listOf(call("a", "Read", "{}"), call("b", "Glob", "{}"))
        val messages = listOf(
            ApiMessage("user", "first task"),
            ApiMessage("assistant", toolCalls = calls),
            ApiMessage("tool", "second", toolCallId = "b", name = "Glob"),
        )
        assertEquals("user: first task", settledText(messages))
        val result = settledText(messages + ApiMessage("tool", "first", toolCallId = "a", name = "Read"))
        assertTrue(result.contains("Glob: second") && result.contains("Read: first"))
        assertTrue(SlashCommands.parse("/btw explain") is SlashResult.Btw)
    }

    @Test fun mergesOnlyAnUnmodifiedPrefix() = runBlocking {
        val start = listOf(ApiMessage("user", "first"), ApiMessage("assistant", "answer"))
        val gate = CompletableDeferred<Unit>()
        val pending = requireNotNull(PreparedSummary.start(start) {
            gate.await()
            ContextCompactor.CompactionResult(listOf(ApiMessage("user", "summary")), 2, "summary", 10, 3)
        })
        val next = start + ApiMessage("user", "additional instruction")
        assertFalse(pending.ready)
        gate.complete(Unit)
        val merged = requireNotNull(pending.merge(next))
        assertEquals(listOf("summary", "additional instruction"), merged.compacted.map { it.content })
        assertNull(pending.merge(listOf(start.first().copy(content = "changed"), start.last())))
        assertNull(pending.merge(start.take(1)))
    }

    @Test fun preparesDuringToolsAndPreservesTheLastWave() = runBlocking {
        val ready = CompletableDeferred<Unit>()
        val summary = object : LlmApi {
            override suspend fun chat(request: ChatRequest): Result<ApiMessage> {
                ready.complete(Unit)
                return Result.success(ApiMessage("assistant", "remember previous work"))
            }
        }
        val tool = object : Tool {
            override val name = "Lookup"
            override val description = name
            override val parameters = buildJsonObject {}
            override suspend fun execute(args: JsonObject): ToolResult {
                kotlinx.coroutines.withTimeout(5000) { ready.await() }
                return ToolResult("fresh tool result")
            }
        }
        val requests = mutableListOf<ChatRequest>()
        val model = object : LlmApi {
            override suspend fun chat(request: ChatRequest): Result<ApiMessage> {
                requests += request
                return Result.success(if (requests.size == 1)
                    ApiMessage("assistant", toolCalls = listOf(call("a", tool.name, "{}")), tokenUsage = TokenUsage(inputTokens = 230000))
                else ApiMessage("assistant", "complete"))
            }
        }
        val compactor = ContextCompactor(summary, autoCompactTokenLimit = 16000)
        val engine = AgentEngine(listOf(tool), model, compactor, approve = { _, _ -> ApprovalOutcome.AllowedOnce })
        engine.seed(List(18) { index ->
            if (index == 17) ApiMessage("assistant", "ok", tokenUsage = TokenUsage(inputTokens = 15100))
            else ApiMessage(if (index % 2 == 0) "user" else "assistant", "word ".repeat(240))
        })
        val provider = ProviderDefinition("test", "test", baseUrl = "http://localhost")
        engine.runTurn(ProviderSettings(model = "test"), TurnContext(provider, "test"), "continue").toList()
        assertTrue(ready.isCompleted)
        assertEquals(2, requests.size)
        val last = requests.last().messages
        assertTrue(last.any { it.content.orEmpty().contains("remember previous work") })
        assertTrue(last.any { it.toolCallId == "a" && it.content.orEmpty().contains("fresh tool result") })
    }

    @Test fun programValidatesBeforeDispatchAndFiltersLocally() = runBlocking {
        val calls = mutableListOf<String>()
        val program = ReadProgram({ 2 }) {
            calls += it.function.name
            ToolResult("red\nblue\nunique-${it.id}")
        }
        fun input(body: String) = Json.parseToJsonElement(body).jsonObject
        val valid = """{"steps":[{"tool":"Read","input":{},"contains":"blue"},{"tool":"Grep","input":{}}],"reduce":"duplicates"}"""
        val invalid = valid.replace("Grep", "Write")
        assertTrue(program.execute(input(invalid)).isError)
        assertTrue(calls.isEmpty())
        assertFalse(ReadProgram.allowed("git", input("""{"args":"status; echo bad"}""")))
        assertFalse(ReadProgram.allowed("git", input("""{"args":"status","cwd":"/"}""")))
        val report = program.execute(input(valid))
        assertFalse(report.isError)
        assertTrue(report.output.contains("[1, 2] blue"))
        assertFalse(report.output.contains("red"))
        assertEquals(listOf("Read", "Grep"), calls)
    }

    @Test fun programUsesRealApprovalGateAndKeepsNotes() = runBlocking {
        val requests = mutableListOf<ChatRequest>()
        val model = object : LlmApi {
            override suspend fun chat(request: ChatRequest): Result<ApiMessage> {
                requests += request
                val input = """{"steps":[{"tool":"Read","input":{"file_path":"private"}}]}"""
                return Result.success(if (requests.size == 1)
                    ApiMessage("assistant", toolCalls = listOf(call("step", "BatchRead", input)))
                else ApiMessage("assistant", "stopped"))
            }
        }
        val blocked = object : Tool {
            override val name = "Read"
            override val risk = ToolRisk.READ
            override val description = name
            override val parameters = buildJsonObject {}
            override suspend fun execute(args: JsonObject): ToolResult = throw AssertionError("must not run")
        }
        val checks = mutableListOf<String>()
        val engine = AgentEngine(listOf(blocked), model, approve = { tool, _ ->
            checks += tool.name
            if (tool.name == "Read") ApprovalOutcome.Rejected("blocked") else ApprovalOutcome.AllowedOnce
        })
        engine.installReadProgram()
        engine.taskNotes = "keep both variants"
        val provider = ProviderDefinition("test", "test", baseUrl = "http://localhost")
        val events = engine.runTurn(ProviderSettings(model = "test"), TurnContext(provider, "test"), "inspect").toList()
        assertEquals(listOf("BatchRead", "Read"), checks)
        assertTrue(events.filterIsInstance<AgentEvent.ToolFinished>().single().isError)
        assertEquals(2, requests.size)
        assertTrue(requests.all { r -> r.messages.any { it.content.orEmpty().contains("keep both variants") } })
        assertTrue(engine.snapshotHistory().none { it.content.orEmpty().contains("keep both variants") })
    }

    @Test fun reuseIsScopedAndDoesNotReplayOldResults() {
        val local = AgentTarget(location = "here", project = "alpha", backend = "AndMX", provider = "a", model = "fast")
        val remote = AgentTarget("ssh", "server", "beta", "MiniMax Code", "pin", "old")
        val group = bindGroup(assignments(local, remote, "code", false, false), 9L, "build")
        val completed = group.map { it.copy(snapshot = AgentSnapshot("done", text = "earlier answer"), accepted = true) }
        val next = repeatGroup(completed, "new job", "unit tests")
        assertTrue(next.all { it.leader == 9L && !it.started && !it.accepted && it.target.resume.isEmpty() })
        assertEquals("fast", next.first().target.model)
        assertEquals("pin", next.last().target.fingerprint)
        assertEquals(next.first().id, next.last().after)
        assertFalse(next.last().unlocked(next))
        assertTrue(next.first().prompt.contains("unit tests"))
        assertFalse(next.first().prompt.contains("code"))
        assertFalse(coordinationReport(completed, 4L).contains("earlier answer"))
        assertTrue(coordinationReport(completed, 9L).contains("earlier answer"))
    }
}
