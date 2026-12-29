package com.andmx.agent

import com.andmx.llm.ApiFunctionCall
import com.andmx.llm.ApiToolCall
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.serialization.json.*

internal class ReadProgram(
    private val parallelism: () -> Int,
    private val dispatch: suspend (ApiToolCall) -> ToolResult,
) : Tool, ExecutionAwareTool {
    override val name = "BatchRead"
    override val shouldDefer = true
    override val risk = ToolRisk.READ
    override val concurrentSafe = false
    override val allowedInPlanMode = true
    override val description = "Read-only program. Map 1-12 independent Read, Glob, Grep or git calls using native inputs. Filter lines by literal contains, then reduce with lines, count or duplicates. git args: status, diff --stat, diff --name-only, log -5 --oneline. Each call checks permissions."
    override val timeoutMs: Long? = null
    override val parameters = Json.parseToJsonElement(
        """{"type":"object","required":["steps"],"properties":{"steps":{"type":"array","minItems":1,"maxItems":12,"items":{"type":"object","required":["tool","input"],"properties":{"tool":{"enum":["Read","Grep","Glob","git"],"type":"string"},"input":{"type":"object"},"contains":{"type":"string"}}}},"reduce":{"type":"string","enum":["lines","count","duplicates"]},"limit":{"type":"integer","minimum":1,"maximum":100}}}""",
    ).jsonObject

    override suspend fun execute(args: JsonObject) = execute("batch", args)

    override suspend fun execute(callId: String, args: JsonObject): ToolResult = coroutineScope {
        val steps = args["steps"] as? JsonArray
        val mode = (args["reduce"] as? JsonPrimitive)?.content ?: if ("reduce" in args) "" else "lines"
        val limit = (args["limit"] as? JsonPrimitive)?.intOrNull ?: if ("limit" in args) 0 else 30
        if (steps == null || steps.size !in 1..12 || limit !in 1..100 || mode !in setOf("lines", "count", "duplicates")) {
            return@coroutineScope ToolResult("Invalid BatchRead program", isError = true)
        }
        val calls = steps.mapIndexed { i, element ->
            val step = element as? JsonObject ?: return@coroutineScope invalid(i)
            val tool = (step["tool"] as? JsonPrimitive)?.content ?: return@coroutineScope invalid(i)
            val input = step["input"] as? JsonObject ?: return@coroutineScope invalid(i)
            val match = (step["contains"] as? JsonPrimitive)?.content ?: if ("contains" in step) return@coroutineScope invalid(i) else ""
            if (!allowed(tool, input) || match.length > 256) return@coroutineScope invalid(i)
            ApiToolCall("$callId.$i", function = ApiFunctionCall(tool, input.toString())) to match
        }
        val seen = LinkedHashMap<String, MutableSet<Int>>()
        var retained = 0
        val report = mutableListOf<String>()
        var failed = 0
        var clipped = false
        for (wave in calls.withIndex().toList().chunked(parallelism().coerceIn(1, 5))) {
            val results = wave.map { (_, call) -> async { dispatch(call.first) } }.awaitAll()
            for ((offset, result) in results.withIndex()) {
                currentCoroutineContext().ensureActive()
                val (index, step) = wave[offset]
                val label = "#${index + 1} ${step.first.function.name}"
                if (result.isError || !result.imageUrls.isNullOrEmpty() || result.videos.isNotEmpty()) {
                    failed++
                    report += "$label error: " + if (result.isError) result.output.take(300) else "Use direct call for media"
                    continue
                }
                val lines = result.output.lineSequence().filter { it.contains(step.second) }
                when (mode) {
                    "count" -> report += "$label: ${lines.count()}"
                    "lines" -> {
                        val selected = lines.take(limit + 1).toList()
                        if (selected.size > limit) clipped = true
                        val text = selected.take(limit).joinToString("\n")
                        if (text.length > 4500) clipped = true
                        report += "$label:\n" + text.take(4500)
                    }
                    else -> {
                        for (line in lines) {
                            val key = line.trim()
                            if (key.isBlank()) continue
                            if (key !in seen) {
                                if (seen.size >= 4000 || retained + key.length > 128000) {
                                    clipped = true
                                    continue
                                }
                                retained += key.length
                            }
                            seen.getOrPut(key) { mutableSetOf() }.add(index + 1)
                        }
                    }
                }
            }
        }
        if (mode == "duplicates") {
            val repeated = seen.entries.filter { it.value.size > 1 }
            if (repeated.size > limit) clipped = true
            report += repeated.take(limit).map { "[${it.value.joinToString()}] ${it.key}" }
        }
        val output = report.joinToString("\n")
        val suffix = if (clipped || output.length > 14000) " (truncated)" else ""
        ToolResult("${calls.size} calls, $failed errors$suffix\n" + output.take(14000), isError = failed > 0)
    }

    private fun invalid(index: Int) = ToolResult("Unsupported BatchRead step ${index + 1}", isError = true)

    companion object {
        private val queries = setOf("status", "diff --stat", "diff --name-only", "log -5 --oneline")
        fun allowed(name: String, input: JsonObject) = when (name) {
            "git" -> input.keys == setOf("args") && (input["args"] as? JsonPrimitive)?.content in queries
            "Read", "Glob", "Grep" -> true
            else -> false
        }
    }
}
