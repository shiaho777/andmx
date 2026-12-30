package com.andmx.agent

import android.content.Context
import androidx.room.withTransaction
import com.andmx.agent.workflow.WorkflowWebView
import com.andmx.data.AgentStateEntity
import com.andmx.data.AndmxDatabase
import com.andmx.llm.ApiFunctionCall
import com.andmx.llm.ApiToolCall
import kotlinx.coroutines.*
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.*

@Serializable
internal data class ProgramState(
    val scripts: Map<String, String> = emptyMap(),
    val values: JsonObject = JsonObject(emptyMap()),
) {
    fun changed(key: String?, source: String?, next: JsonObject): ProgramState {
        require(next.size <= 24 && next.keys.all { valid.matches(it) } && next.toString().length <= 65536)
        val saved = when {
            key == null -> scripts
            !valid.matches(key) -> error("Invalid script name")
            source == null -> scripts - key
            else -> scripts + (key to source)
        }
        require(saved.size <= 12 && saved.values.sumOf { it.length } <= 65536)
        return ProgramState(saved, next)
    }

    companion object {
        private val valid = Regex("[a-zA-Z0-9_-]{1,40}")
        const val SLOT = "program"
    }
}

internal class ProgramTool(
    private val context: Context,
    private val conversation: Long,
    private val dispatch: suspend (ApiToolCall) -> ToolResult,
) : Tool, ExecutionAwareTool {
    override val name = "run_code"
    override val risk = ToolRisk.EXECUTE
    override val alwaysAsk = true
    override val concurrentSafe = false
    override val shouldDefer = true
    override val timeoutMs = 90_000L
    override val description = "Isolated async JS body. Return JSON. await tool(name,input) returns text or throws. Read, Glob, Grep, git (status, diff --stat, diff --name-only, log -5 --oneline); WebFetch requires web=true and ToolSearch. Each call checked. Up to 24 calls, Promise.all allowed. input is your JSON. store(key,value), load(key) persist in this conversation on success, store(key) deletes. code with save names a reusable script; run executes it. list or forget scripts. Never store secrets."
    override val parameters = Json.parseToJsonElement(
        """{"type":"object","properties":{"code":{"type":"string","maxLength":16000},"input":{"type":"object"},"web":{"type":"boolean"},"save":{"type":"string"},"run":{"type":"string"},"list":{"type":"boolean"},"forget":{"type":"string"}}}"""
    ).jsonObject

    override suspend fun execute(args: JsonObject) = execute("program", args)

    override suspend fun execute(callId: String, args: JsonObject): ToolResult {
        fun field(key: String) = (args[key] as? JsonPrimitive)?.contentOrNull
        val db = AndmxDatabase.get(context)
        val dao = db.dao()
        val raw = dao.agentState(conversation, ProgramState.SLOT)
        val state = raw?.let { Json.decodeFromString<ProgramState>(it) } ?: ProgramState()
        suspend fun commit(next: ProgramState) {
            if (next == state) return
            db.withTransaction {
                check(raw == dao.agentState(conversation, ProgramState.SLOT)) { "Session state changed" }
                dao.saveAgentState(AgentStateEntity(conversation, ProgramState.SLOT, Json.encodeToString(next)))
            }
        }
        val list = field("list") == "true"
        require("save" !in args || "code" in args)
        require(listOf(list, "forget" in args, "run" in args, "code" in args).count { it } == 1)
        if (list) return ToolResult("scripts=" + state.scripts.keys.sorted() + " keys=" + state.values.keys.sorted())
        field("forget")?.let {
            require(it in state.scripts)
            commit(state.changed(it, null, state.values))
            return ToolResult("Removed $it")
        }
        val source = field("code") ?: field("run")?.let { state.scripts[it] } ?: return ToolResult("Unknown script", isError = true)
        require(source.isNotBlank() && source.length <= 16000)
        val input = args["input"] as? JsonObject ?: JsonObject(emptyMap())
        require(input.toString().length <= 16384)
        val driver = withContext(Dispatchers.IO) { context.assets.open("agent/program.js").bufferedReader().use { it.readText() } }
        var worker: WorkflowWebView? = null
        try {
            val vm = withContext(Dispatchers.Main.immediate) {
                WorkflowWebView(context) {}.also {
                    worker = it
                    it.view.settings.allowFileAccess = false
                    it.view.loadDataWithBaseURL(
                        "https://${java.util.UUID.randomUUID()}.invalid/",
                        """<!doctype html><meta http-equiv="Content-Security-Policy" content="default-src 'none'; worker-src blob:; script-src 'unsafe-eval'; connect-src 'none'"><body id="program">""",
                        "text/html", "utf-8", null,
                    )
                }
            }
            withTimeout(5000) {
                while (vm.evaluate("document.body?.id === 'program'") != "true") {
                    check(!vm.closed) { "Worker closed during startup" }
                    delay(12)
                }
            }
            val code = JsonPrimitive(source)
            check(vm.evaluate("$driver($code,$input," + state.values + ")") == "true") { "Worker unavailable" }
            var replies = "[]"
            val ids = mutableSetOf<Int>()
            val width = com.andmx.android.Workbench.current.effective.tools.coerceIn(1, 5)
            while (true) {
                currentCoroutineContext().ensureActive()
                val rawBatch = vm.evaluate("window.pollProgram($replies)") ?: error("Worker closed")
                replies = "[]"
                if (rawBatch == "[]") {
                    delay(12)
                    continue
                }
                val batch = Json.parseToJsonElement(rawBatch).jsonArray.map { it.jsonObject }
                val end = batch.singleOrNull()
                if (end != null && end["error"] != null) return ToolResult(end.getValue("error").jsonPrimitive.content, isError = true)
                if (end != null && end["done"]?.jsonPrimitive?.booleanOrNull == true) {
                    val output = end.getValue("output").toString()
                    require(output.length <= 16000) { "Reduce the result to 16000 characters" }
                    commit(state.changed(field("save"), source, end.getValue("state").jsonObject))
                    return ToolResult(output)
                }
                require(batch.isNotEmpty() && ids.size + batch.size <= 24)
                val steps = batch.map {
                    val id = it.getValue("id").jsonPrimitive.int
                    val name = it.getValue("name").jsonPrimitive.content
                    val arguments = it.getValue("input").jsonObject
                    require(id in 1..24 && ids.add(id))
                    require(ReadProgram.allowed(name, arguments) || name == "WebFetch" && field("web") == "true") { "Unsupported program operation" }
                    id to ApiToolCall("$callId.$id", function = ApiFunctionCall(name, arguments.toString()))
                }
                val answers = steps.chunked(width).flatMap { wave ->
                    coroutineScope {
                        wave.map { (id, call) -> async {
                            val result = dispatch(call)
                            val media = !result.imageUrls.isNullOrEmpty() || result.videos.isNotEmpty()
                            buildJsonObject {
                                put("id", id)
                                put("error", result.isError || media || result.output.length > 64000)
                                put("output", if (media || result.output.length > 64000) "Use narrower text queries" else result.output)
                            }
                        } }.awaitAll()
                    }
                }
                replies = JsonArray(answers).toString()
                require(replies.length <= 512000) { "Reduce the number of results or read smaller ranges" }
            }
        } finally {
            withContext(NonCancellable + Dispatchers.Main.immediate) { worker?.close() }
        }
    }
}
