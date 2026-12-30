package com.andmx.agent

import com.andmx.collaboration.*
import com.andmx.data.TaskNotes
import com.andmx.llm.*
import com.andmx.llm.provider.ModelDefinition
import com.andmx.llm.provider.ProviderDefinition
import com.andmx.settings.ProviderSettings
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

class RuntimeContinuityTest {
    private val provider = ProviderDefinition("p", "Test", baseUrl = "https://invalid", apiKeyRequired = false,
        models = mapOf("main" to ModelDefinition(contextWindow = 8192), "tiny-fast" to ModelDefinition(contextWindow = 1024),
            "mini" to ModelDefinition(contextWindow = 8192), "coder" to ModelDefinition(contextWindow = 8192)))
    private val settings = ProviderSettings(activeProviderId = "p", model = "main")

    @Test fun tentativeNotesHaveProvenanceAndRequireExplicitReplacement() {
        val manual = TaskNotes.update("", "rule 保留所有入口").first
        val proposed = TaskNotes.capture(manual, "纠正，保留设置入口。必须兼容旧版本。缺少测试数据。待确认发版时间", 3, 4)
        assertEquals(listOf("rule", "correct", "rule", "gap", "question"), TaskNotes.read(proposed).map { it.kind })
        assertTrue(TaskNotes.read(proposed).drop(1).all { it.suggested && it.sourceMessage == 4L })
        assertEquals(proposed, TaskNotes.capture(proposed, "必须兼容旧版本", 3, 5))
        assertEquals(proposed, TaskNotes.capture(proposed, "必须保留密码", 3, 6))
        assertEquals(TaskNotes.read(manual), TaskNotes.read(TaskNotes.beforeFork(proposed, 3, 4)))
        val confirmed = TaskNotes.update(proposed, "confirm 2 1").first
        assertFalse(TaskNotes.render(confirmed).contains("保留所有入口"))
        assertTrue(TaskNotes.render(confirmed, true).contains("保留所有入口"))
        assertFalse(TaskNotes.read(confirmed)[1].suggested)
    }

    @Test fun routingRespectsPinsProviderAndCapacity() {
        assertNull(RoleRouting.from(settings))
        val routes = RoleRouting("p", "main", auto = true)
        assertEquals("mini", routes.select(provider, RoleRouting.classify("查找相关入口")))
        assertEquals("coder", routes.select(provider, RoleRouting.classify("查找并修复问题")))
        assertEquals("main", routes.select(provider.copy(id = "other"), "review"))
        assertTrue(runCatching { routes.change(provider, "side tiny-fast") }.isFailure)
        val fixed = settings.copy(modelRoutes = routes.change(provider, "review main").encode())
        assertEquals("main", RoleRouting.from(fixed)?.select(provider, "review"))
        assertNull(RoleRouting.from(fixed.copy(model = "mini")))
        assertEquals("", routes.change(provider, "off").encode())
    }

    @Test fun dependentReviewIsBoundToItsOwnProjectAndEvidence() {
        val local = AgentTarget(location = "本机", project = "/a", backend = "AndMX")
        val items = scheduleGroup(bindGroup(assignments(local, null, "task", false, false), 9, "tests"),
            settings, listOf(provider))
        val lead = items.first()
        val peer = items.last()
        assertTrue(lead.readyForDispatch(items))
        assertFalse(peer.readyForDispatch(items))
        val done = lead.copy(snapshot = AgentSnapshot(phase = "done", text = "done", deliveries = listOf("file.kt")))
        assertFalse(peer.readyForDispatch(listOf(done.copy(question = "wait"))))
        assertFalse(peer.readyForDispatch(listOf(done.copy(group = "other"))))
        assertFalse(peer.readyForDispatch(listOf(done.copy(target = local.copy(project = "/b")))))
        assertTrue(peer.readyForDispatch(listOf(done)))
        assertTrue(peer.review && peer.brief(listOf(done)).contains("file.kt"))
        assertTrue(coordinationReport(listOf(done, peer), 9).contains("file.kt"))
        assertEquals(listOf(done, peer), wire.decodeFromString<List<Assignment>>(wire.encodeToString(listOf(done, peer))))
    }

    @Test fun programStateIsBounded() {
        val state = ProgramState().changed("a", "return 1", buildJsonObject { put("n", 1) })
        assertEquals("return 1", Json.decodeFromString<ProgramState>(Json.encodeToString(state)).scripts["a"])
        assertTrue(state.changed("a", null, state.values).scripts.isEmpty())
        assertTrue(runCatching { state.changed("b", "a".repeat(65536), state.values) }.isFailure)
    }

    @Test fun networkLossContinuesTextOnceAndNeverExecutesPartialCalls() = runBlocking {
        for (kind in listOf("text", "tool", "twice")) {
            val sent = mutableListOf<ChatRequest>()
            val client = object : LlmApi {
                override val managesRetries = true
                override suspend fun chat(request: ChatRequest): Result<ApiMessage> = error("stream only")
                override fun chatStream(request: ChatRequest) = flow {
                    sent += request
                    if (sent.size == 1 || kind == "twice") {
                        emit(LlmStreamEvent.Content("fragment"))
                        if (kind == "tool") emit(LlmStreamEvent.ToolCallDelta(0, "one", "Edit", "{"))
                        throw java.io.IOException("connection reset")
                    }
                    emit(LlmStreamEvent.Content("complete"))
                    emit(LlmStreamEvent.Completed(ApiMessage("assistant", "complete")))
                }
            }
            val engine = AgentEngine(emptyList(), client)
            engine.networkReady = { true }
            val events = engine.runTurn(settings, TurnContext(provider, "main"), "task").toList()
            assertFalse(events.any { it is AgentEvent.ToolStarted })
            assertEquals(events.toString(), kind != "text", events.any { it is AgentEvent.Failed })
            assertEquals(if (kind == "tool") 1 else 2, sent.size)
            if (kind != "tool") {
                assertEquals(OutputTokenContinuation.NETWORK_PROMPT, sent.last().messages.last().content)
                assertTrue(sent.last().messages.any { it.content == "fragment" })
            }
        }
    }

    @Test fun interruptedReplyCannotReplayPriorWriteOrRunTruncatedArguments() = runBlocking {
        var writes = 0
        val write = object : Tool {
            override val name = "Write"
            override val parameters = buildJsonObject {}
            override val description = name
            override suspend fun execute(args: JsonObject): ToolResult { writes++; return ToolResult("ok") }
        }
        var calls = 0
        val client = object : LlmApi {
            override suspend fun chat(request: ChatRequest): Result<ApiMessage> = error("stream only")
            override fun chatStream(request: ChatRequest) = flow {
                when (++calls) {
                    1, 3 -> emit(LlmStreamEvent.Completed(ApiMessage("assistant",
                        toolCalls = listOf(ApiToolCall("call$calls", function = ApiFunctionCall("Write", "{}"))))))
                    2 -> {
                        emit(LlmStreamEvent.Content("step"))
                        throw java.io.IOException("reset")
                    }
                    else -> emit(LlmStreamEvent.Completed(ApiMessage("assistant", finishReason = "length",
                        toolCalls = listOf(ApiToolCall("partial", function = ApiFunctionCall("Write", "{"))))))
                }
            }
        }
        val engine = AgentEngine(listOf(write), client, maxSteps = 5)
        engine.networkReady = { true }
        val events = engine.runTurn(settings, TurnContext(provider, "main"), "task").toList()
        assertEquals(4, calls)
        assertEquals(1, writes)
        assertTrue(events.filterIsInstance<AgentEvent.ToolFinished>().last().isError)
        assertTrue(events.any { it is AgentEvent.Failed })
    }

    @Test fun verifierRejectsMutationEvenIfTheModelInventsACall() = runBlocking {
        var writes = 0
        val write = object : Tool {
            override val name = "Write"
            override val parameters = buildJsonObject {}
            override val description = name
            override suspend fun execute(args: JsonObject): ToolResult { writes++; return ToolResult("ok") }
        }
        var count = 0
        val client = object : LlmApi {
            override suspend fun chat(request: ChatRequest): Result<ApiMessage> {
                assertTrue(request.tools.isNullOrEmpty())
                return Result.success(if (++count == 1) ApiMessage("assistant",
                    toolCalls = listOf(ApiToolCall("one", function = ApiFunctionCall("Write", "{}"))))
                else ApiMessage("assistant", "verified"))
            }
        }
        val engine = AgentEngine(listOf(write), client)
        engine.reviewOnly = true
        val events = engine.runTurn(settings, TurnContext(provider, "main"), "review").toList()
        assertTrue(events.toString(), events.any { it is AgentEvent.ToolFinished && it.isError })
        assertEquals(0, writes)
    }
}
