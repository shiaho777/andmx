package com.andmx.agent

import com.andmx.llm.*
import com.andmx.llm.provider.ProviderDefinition
import com.andmx.llm.wire.OpenAiChatAdapter
import com.andmx.llm.wire.WireAdapter
import com.andmx.settings.ProviderSettings
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.*
import java.io.File
import java.net.URI
import kotlin.math.ceil

object LiveAgentEval {
    private data class Case(val id: String, val prompt: String, val expected: String, val tool: String = "")

    private val cases = listOf(
        Case("output", "What does Python print? print(sum([2, 3, 4]))", "9"),
        Case("bound", "Choose the condition that safely indexes a nonempty list of size n for nonnegative i. A: i <= n. B: i < n. Answer A or B.", "B"),
        Case("slice", "Python code: x = [2,4,8,16]; print(x[-2])", "8"),
        Case("review", "Does this Python function return True for zero? def positive(x): return x > 0. Answer yes or no.", "no"),
        Case("inspect", "Use Lookup to read the fixture's port. Return only the port number.", "6729", "Lookup"),
        Case("fix", "Use Save to replace the buggy Python expression a-b with an expression for adding a and b. Then answer done.", "done", "Save"),
    )

    private class Meter : WireAdapter by OpenAiChatAdapter {
        var calls = 0
        var cached = 0
        var reports = 0

        override fun encodeRequest(req: ChatRequest, provider: ProviderDefinition): String {
            calls++
            val messages = req.messages.map {
                if (it.role == "assistant" && it.content == null && !it.toolCalls.isNullOrEmpty()) it.copy(content = "") else it
            }
            val body = Json.parseToJsonElement(OpenAiChatAdapter.encodeRequest(req.copy(temperature = 0.0, messages = messages), provider)).jsonObject
            return buildJsonObject {
                body.forEach { (k, v) -> put(k, v) }
                put("max_tokens", 96)
                putJsonObject("stream_options") { put("include_usage", true) }
            }.toString()
        }

        override suspend fun parseStream(lines: Sequence<String>, onContent: suspend (String) -> Unit,
            onReasoning: suspend (String) -> Unit, onToolCall: suspend (Int, String?, String?, String) -> Unit,
            onUsage: suspend (JsonObject) -> Unit): ApiMessage =
            OpenAiChatAdapter.parseStream(lines, onContent, onReasoning, onToolCall) { usage ->
                reports++
                if ((usage["prompt_tokens_details"] as? JsonObject)?.containsKey("cached_tokens") == true ||
                    usage.containsKey("prompt_cache_hit_tokens")) cached++
                onUsage(usage)
            }
    }

    private val interactive = System.getenv("ANDMX_EVAL_INTERACTIVE") == "1"
    private val model = System.getenv("ANDMX_EVAL_MODEL") ?: "default_model"
    private val source by lazy {
        val url = URI(requireNotNull(System.getenv("ANDMX_EVAL_URL")) { "Set ANDMX_EVAL_URL to a Chat Completions API base URL" })
        require(url.host != null && url.userInfo == null && url.query == null && url.fragment == null &&
            (url.scheme == "https" || url.scheme == "http" && url.host in setOf("localhost", "127.0.0.1")))
        ProviderDefinition("eval", "eval", baseUrl = url.toString(), apiKey = System.getenv("ANDMX_EVAL_KEY").orEmpty(),
            streamMaxRetries = 0, streamIdleTimeoutMs = 30000)
    }
    private val rates = System.getenv("ANDMX_EVAL_USD_PER_MILLION")?.split(',')?.map { it.toDouble() }?.also {
        require(it.size == 3 && it.all { value -> value.isFinite() && value >= 0 })
    }

    private suspend fun run(sample: Case): JsonObject {
        val meter = Meter()
        val usage = TokenUsageTracker()
        var saved = ""
        var executed = 0
        var approvals = 0
        var manual = 0
        var calls = 0
        val fixture = object : Tool {
            override val name = sample.tool
            override val description = if (name == "Save") "Save Python expression in fixture" else "Read fixture port"
            override val risk = if (name == "Save") ToolRisk.EXECUTE else ToolRisk.READ
            override val parameters = buildJsonObject {
                put("type", "object")
                putJsonObject("properties") {
                    if (name == "Save") putJsonObject("expression") { put("type", "string") }
                }
                if (name == "Save") putJsonArray("required") { add("expression") }
            }
            override suspend fun execute(args: JsonObject): ToolResult {
                executed++
                if (name == "Lookup") return ToolResult("port=6729")
                saved = args["expression"]?.jsonPrimitive?.content.orEmpty().replace(" ", "")
                return ToolResult("saved")
            }
        }
        val engine = AgentEngine(if (sample.tool.isBlank()) emptyList() else listOf(fixture),
            LlmClient(source, usage, meter), maxSteps = 4, systemPrompt = "Return only the requested answer, no explanations.",
            approve = { tool, _ ->
                when {
                    !tool.needsApproval -> ApprovalOutcome.AllowedOnce
                    !interactive -> {
                        approvals++
                        ApprovalOutcome.AllowedOnce
                    }
                    else -> {
                        print("Allow one in-memory fixture update for " + sample.id + "? [y/N] ")
                        System.out.flush()
                        val reply = readLine()
                        if (reply != null) manual++
                        if (reply.equals("y", true)) ApprovalOutcome.AllowedOnce else ApprovalOutcome.Rejected()
                    }
                }
            })
        val runtime = Runtime.getRuntime()
        var heap = 0L
        var first = 0L
        var done = false
        var answer = ""
        val start = System.nanoTime()
        val completed = withTimeoutOrNull(60000) {
            engine.runTurn(ProviderSettings(model = model), TurnContext(source, model), sample.prompt).collect {
                when (it) {
                    is AgentEvent.FirstToken -> if (first == 0L) first = System.nanoTime() - start
                    is AgentEvent.ToolFinished -> calls++
                    is AgentEvent.Assistant -> answer = it.text.trim().trim('`', '.', ' ', '\n')
                    is AgentEvent.Done -> done = true
                    else -> Unit
                }
                heap = maxOf(heap, runtime.totalMemory() - runtime.freeMemory())
            }
            done
        } == true
        val elapsed = System.nanoTime() - start
        val tokens = usage.sessionUsage.value
        val reported = meter.reports == meter.calls && meter.calls > 0
        val hasCache = reported && meter.cached == meter.calls
        val normalized = answer.replaceFirst(Regex("""(?i)^(?:the )?(?:requested )?answer(?: is)?\s*:\s*"""), "")
            .removeSurrounding("**").trim().trim('`')
        val valid = completed && when (sample.tool) {
            "Save" -> executed == 1 && saved in setOf("a+b", "b+a")
            "Lookup" -> executed > 0
            else -> true
        }
        return buildJsonObject {
            put("task", sample.id)
            put("completed", completed)
            put("exact", valid && answer.equals(sample.expected, true))
            put("solved", valid && normalized.equals(sample.expected, true))
            put("modelCalls", meter.calls)
            put("toolCalls", calls)
            put("executed", executed)
            put("approvalPromptsSimulated", approvals)
            put("manualInterventions", manual)
            put("inputTokens", tokens.inputTokens.takeIf { reported })
            put("outputTokens", tokens.outputTokens.takeIf { reported })
            put("cachedTokens", tokens.cachedInputTokens.takeIf { hasCache })
            put("costUsd", rates?.takeIf { reported && (hasCache || it[0] == it[1]) }?.let {
                ((tokens.inputTokens - tokens.cachedInputTokens) * it[0] + tokens.cachedInputTokens * it[1] + tokens.outputTokens * it[2]) / 1e6
            })
            put("firstTokenUs", (first / 1000).takeIf { first > 0 })
            put("elapsedUs", elapsed / 1000)
            put("heapSampleMaxBytes", heap)
        }
    }

    @JvmStatic fun main(args: Array<String>) = runBlocking<Unit> {
        if (args.contentEquals(arrayOf("stdio"))) {
            require(!interactive)
            while (true) println(run(cases[readLine()?.toInt() ?: break]))
            return@runBlocking
        }
        val rounds = (System.getenv("ANDMX_EVAL_ROUNDS") ?: "1").toInt()
        require(rounds in 1..20)
        val rows = List(rounds) { cases.map { run(it) } }.flatten()
        fun metrics(key: String) = rows.mapNotNull { it.getValue(key).jsonPrimitive.doubleOrNull }.sorted()
        val report = buildJsonObject {
            put("model", model)
            put("attempts", rows.size)
            put("solved", rows.count { it.getValue("solved").jsonPrimitive.boolean })
            put("firstPassRate", rows.take(cases.size).count { it.getValue("solved").jsonPrimitive.boolean }.toDouble() / cases.size)
            for (key in listOf("elapsedUs", "firstTokenUs")) {
                val values = metrics(key)
                for (p in listOf(50, 95)) put(key + "P" + p, values.getOrNull(ceil(p * values.size / 100.0).toInt() - 1))
            }
            for (key in listOf("costUsd", "inputTokens", "outputTokens", "cachedTokens", "modelCalls", "toolCalls", "approvalPromptsSimulated", "manualInterventions")) {
                put(key, metrics(key).takeIf { it.size == rows.size }?.sum())
            }
            put("heapSampleMaxBytes", metrics("heapSampleMaxBytes").maxOrNull())
            put("samples", JsonArray(rows))
        }
        val file = File("build/quality/live-agent-eval.json")
        requireNotNull(file.parentFile).mkdirs()
        file.writeText(Json { prettyPrint = true }.encodeToString(JsonObject.serializer(), report))
        println("Solved " + report["solved"] + "/" + rows.size + "  " + file.absolutePath)
    }
}
