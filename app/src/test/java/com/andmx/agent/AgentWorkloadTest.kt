package com.andmx.agent

import com.andmx.llm.LlmClient
import com.andmx.llm.TokenUsageTracker
import com.andmx.llm.provider.ProviderDefinition
import com.andmx.settings.ProviderSettings
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Test
import java.util.concurrent.TimeUnit

class AgentWorkloadTest {
    @Test fun screenshotLoop() = runBlocking {
        MockWebServer().use { server ->
            server.start()
            val sample = workload(server, 10)
            check(sample["images"]?.jsonPrimitive?.int == 34)
            check(sample["inputTokens"]?.jsonPrimitive?.int == 1100)
            println("ANDMX_WORKLOAD $sample")
        }
    }
}

private suspend fun workload(server: MockWebServer, frames: Int): JsonObject {
    val provider = ProviderDefinition("test", "test", baseUrl = server.url("/").toString().trimEnd('/'), streamMaxRetries = 0)
    val usage = TokenUsageTracker()
    val frame = object : Tool {
        override val name = "Frame"
        override val risk = ToolRisk.READ
        override val description = name
        override val parameters = buildJsonObject {}
        override suspend fun execute(args: JsonObject) =
            ToolResult("capture $args", imageUrls = listOf("data:image/png;base64," + "A".repeat(102400)))
    }
    var approvals = 0
    var manual = 0
    val engine = AgentEngine(listOf(frame), LlmClient(provider, usage), approve = { tool, _ ->
        approvals++
        if (tool.needsApproval) manual++
        ApprovalOutcome.AllowedOnce
    })
    for (index in 0..frames) {
        val delta = if (index == frames) """{"content":"done"}""" else
            """{"tool_calls":[{"index":0,"id":"call_$index","function":{"name":"Frame","arguments":"{\"n\":$index}"}}]}"""
        val stop = if (index == frames) "stop" else "tool_calls"
        val data = """{"choices":[{"delta":$delta,"finish_reason":"$stop"}],"usage":{"prompt_tokens":100,"completion_tokens":10,"prompt_tokens_details":{"cached_tokens":50}}}"""
        server.enqueue(MockResponse().setHeader("Content-Type", "text/event-stream")
            .setHeader("Connection", "close").setBody("data: $data\n\ndata: [DONE]\n\n"))
    }
    var first = 0L
    var calls = 0
    var done = false
    val before = server.requestCount
    val runtime = Runtime.getRuntime()
    var heap = 0L
    val start = System.nanoTime()
    engine.runTurn(ProviderSettings(model = "test"), TurnContext(provider, "test"), "inspect").collect {
        when (it) {
            is AgentEvent.FirstToken -> if (first == 0L) first = System.nanoTime() - start
            is AgentEvent.ToolFinished -> calls++
            is AgentEvent.Assistant -> done = it.text == "done"
            is AgentEvent.Failed -> error(it.message)
            else -> Unit
        }
        heap = maxOf(heap, runtime.totalMemory() - runtime.freeMemory())
    }
    val elapsed = System.nanoTime() - start
    val requests = server.requestCount - before
    check(done && calls == frames && requests == frames + 1 && first > 0)
    var bytes = 0L
    var images = 0
    repeat(requests) {
        val request = requireNotNull(server.takeRequest(1, TimeUnit.SECONDS))
        bytes += request.bodySize
        images += request.body.readUtf8().split("data:image/png").size - 1
    }
    val tokens = usage.sessionUsage.value
    return buildJsonObject {
        put("completed", done)
        put("modelCalls", requests)
        put("toolCalls", calls)
        put("approvalChecks", approvals)
        put("manualInterventions", manual)
        put("inputTokens", tokens.inputTokens)
        put("cachedTokens", tokens.cachedInputTokens)
        put("outputTokens", tokens.outputTokens)
        put("heapSampleMaxBytes", heap)
        put("firstTokenUs", first / 1000)
        put("elapsedUs", elapsed / 1000)
        put("images", images)
        put("requestBytes", bytes)
    }
}

fun main() = runBlocking {
    MockWebServer().use { server ->
        server.start()
        repeat(20) { workload(server, 0) }
        repeat(3) { workload(server, 10) }
        repeat(80) { println(workload(server, 0)) }
        repeat(12) { println(workload(server, 10)) }
    }
}
