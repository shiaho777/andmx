package com.andmx.agent.workflow.dynamic

import android.content.Context
import android.util.Log
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebView
import com.andmx.agent.workflow.WorkflowWebView
import com.andmx.agent.workflow.WorkflowArtifact
import com.andmx.agent.workflow.WorkflowFailure
import com.andmx.agent.workflow.WorkflowGraph
import com.andmx.agent.workflow.WorkflowGraphEdge
import com.andmx.agent.workflow.WorkflowGraphNode
import com.andmx.agent.workflow.WorkflowNodeStatus
import com.andmx.agent.workflow.WorkflowPresetArtifact
import com.andmx.agent.workflow.WorkflowReportItem
import com.andmx.agent.workflow.WorkflowRunSnapshot
import com.andmx.agent.workflow.WorkflowRunStatus
import com.andmx.agent.workflow.WorkflowStrategy
import com.andmx.agent.workflow.script.WorkflowAnalysis
import com.andmx.agent.workflow.script.WorkflowScriptAnalyzer
import com.andmx.data.WorkflowJournalStore
import com.andmx.data.WorkflowStore
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.json.JSONObject
import java.security.MessageDigest
import java.time.Instant
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

data class DynamicAskRequest(
    val runId: String,
    val requestId: String,
    val sessionId: String,
    val siteId: String,
    val ordinal: Int,
    val instructions: String,
    val typed: Boolean,
    val schemaJson: String?,
    val conversationId: Long,
    val personaJson: String? = null,
    val seedJson: String? = null,
    val subagentModel: String? = null,
)

sealed interface DynamicAskResult {
    data class Text(val text: String) : DynamicAskResult
    data class Submit(val valueJson: String) : DynamicAskResult
    data class Fail(val message: String) : DynamicAskResult
}

sealed interface SnippetEvalOutcome {
    data class Diagnostics(
        val diagnostics: List<com.andmx.agent.workflow.script.CompileDiagnostic>,
    ) : SnippetEvalOutcome

    data class Completed(
        val artifact: kotlinx.serialization.json.JsonElement?,
        val logs: List<String>,
        val logsTruncated: Boolean,
    ) : SnippetEvalOutcome

    data class Failed(
        val code: String,
        val message: String,
        val logs: List<String>,
        val logsTruncated: Boolean,
    ) : SnippetEvalOutcome
}

fun decodeSnippetResult(raw: String): SnippetEvalOutcome {
    val obj = runCatching { Json.parseToJsonElement(raw) as? kotlinx.serialization.json.JsonObject }.getOrNull()
        ?: return SnippetEvalOutcome.Failed("DriverError", "snippet runner returned an unreadable result", emptyList(), false)
    val logs = (obj["logs"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }.orEmpty()
    val truncated = (obj["logsTruncated"] as? JsonPrimitive)?.contentOrNull == "true"
    if ((obj["kind"] as? JsonPrimitive)?.contentOrNull == "completed") {
        return SnippetEvalOutcome.Completed(obj["artifact"], logs, truncated)
    }
    val error = obj["error"] as? kotlinx.serialization.json.JsonObject
    return SnippetEvalOutcome.Failed(
        code = (error?.get("code") as? JsonPrimitive)?.contentOrNull ?: "DriverError",
        message = (error?.get("message") as? JsonPrimitive)?.contentOrNull ?: "snippet evaluation failed",
        logs = logs,
        logsTruncated = truncated,
    )
}

internal object DynamicWorkflowBridgeSecurity {
    private val WORLD_READ_OPS = setOf(
        "read", "glob", "grep", "git-changed-files", "git-diff", "git-status", "git-log", "run",
    )
    private val RUN_ID = Regex("[A-Za-z0-9._:-]{1,128}")

    fun isAllowedWorldReadOp(op: String): Boolean = op in WORLD_READ_OPS

    fun isSafeRunId(runId: String): Boolean = RUN_ID.matches(runId)

    private fun escapesBase(raw: String, normalizedBase: String): Boolean {
        val clean = raw.replace('\\', '/')
        val baseParts = normalizedBase.split('/').filter { it.isNotEmpty() }
        val stack = ArrayDeque<String>()
        val absolute = clean.startsWith("/")
        if (!absolute) stack.addAll(baseParts)
        clean.split('/').forEach { part ->
            when (part) {
                "", "." -> Unit
                ".." -> if (stack.isNotEmpty()) stack.removeLast()
                else -> stack.addLast(part)
            }
        }
        if (absolute) return false
        if (stack.size < baseParts.size) return true
        return baseParts.indices.any { stack[it] != baseParts[it] }
    }

    fun normalizeWorldReadArgs(op: String, argsJson: String, cwd: String): String? {
        if (!isAllowedWorldReadOp(op)) return null
        val array = runCatching {
            kotlinx.serialization.json.Json.parseToJsonElement(argsJson) as? JsonArray
        }.getOrNull() ?: JsonArray(emptyList())
        val elements = mutableListOf<kotlinx.serialization.json.JsonElement>()
        array.forEachIndexed { index, element ->
            if (op == "read" && index == 0 && element is JsonPrimitive && element.isString) {
                val raw = element.content.trim()
                if (raw.isEmpty()) {
                    elements.add(element)
                    return@forEachIndexed
                }
                val base = cwd.trim().ifBlank { com.andmx.workspace.GuestPaths.DEFAULT_RELATIVE_BASE }
                val normalizedBase = com.andmx.workspace.GuestPaths.normalize(base)
                if (escapesBase(raw, normalizedBase)) return null
                val normalized = com.andmx.workspace.GuestPaths.normalize(raw, normalizedBase)
                elements.add(JsonPrimitive(normalized))
            } else {
                elements.add(element)
            }
        }
        return JsonArray(elements).toString()
    }
}

@OptIn(kotlinx.serialization.ExperimentalSerializationApi::class)
private val artifactJson = Json { prettyPrint = true; prettyPrintIndent = "  " }

fun serializeWorkflowArtifact(value: kotlinx.serialization.json.JsonElement?): String? = when {
    value == null -> null
    value is JsonPrimitive && value.isString -> value.content
    else -> artifactJson.encodeToString(kotlinx.serialization.json.JsonElement.serializer(), value)
}

interface DynamicWorkflowHost {
    suspend fun createActor(
        runId: String,
        siteId: String,
        ordinal: Int,
        personaJson: String,
        seedJson: String,
    ): String
    suspend fun ask(request: DynamicAskRequest): DynamicAskResult
    suspend fun continueAsk(request: DynamicAskRequest, verdictJson: String): DynamicAskResult
    fun cancelAsk(requestId: String)
    suspend fun worldRead(op: String, argsJson: String): String
    suspend fun publishArtifact(runId: String, requestJson: String): String
    fun actorMessageCount(sessionId: String): Int = 0

    /** 子代理即将执行改写型工具：关闭 amend 导入缓存，避免复用陈旧结果。 */
    suspend fun markMutating(runId: String, siteId: String, ordinal: Int) {}
}

/**
 * WebView-hosted dynamic-workflow script runner.
 *
 * JS owns the engine and the cell realm; Kotlin owns durable journal writes,
 * actor turns, world reads and artifact publishing. The JS bridge is
 * asynchronous except `saveJournal`, which is deliberately synchronous so every
 * journal mutation survives process death.
 */
class DynamicWorkflowRunner(
    private val context: Context,
    private val analyzer: WorkflowScriptAnalyzer,
    private val host: DynamicWorkflowHost,
    private val runStore: WorkflowStore,
    private val journalStore: WorkflowJournalStore,
    private val scope: CoroutineScope,
) {
    private val json = Json { ignoreUnknownKeys = true; explicitNulls = false }
    @Volatile private var bridge: Bridge? = null
    @get:androidx.annotation.VisibleForTesting
    internal val rendererView: WebView? get() = bridge?.page?.view
    private val lock = kotlinx.coroutines.sync.Mutex()
    private val snapshotLock = Mutex()

    suspend fun start(
        script: String,
        cwd: String,
        conversationId: Long,
        runIdOverride: String? = null,
        resumedFrom: String? = null,
        importJournalFrom: String? = null,
        subagentModel: String? = null,
        maxConcurrency: Int? = null,
    ): Pair<String?, String?> {
        val analysis = runCatching { analyzer.analyze(script) }.getOrElse {
            return null to (it.message ?: "workflow analysis failed")
        }
        if (!analysis.ok) {
            return null to analysis.diagnostics.joinToString("\n") { it.render() }
        }
        val lowered = loweredOf(analysis) ?: return null to "workflow analysis did not produce a lowered body"
        val runId = runIdOverride
            ?: "dwf_${UUID.randomUUID().toString().replace("-", "").take(12)}"
        val now = Instant.now().toString()
        val snapshot = WorkflowRunSnapshot(
            artifacts = emptyList(),
            createdAt = now,
            cwd = cwd,
            graph = analysis.siteGraph?.let { site ->
                WorkflowGraph(
                    edges = site.edges.map { WorkflowGraphEdge(from = it.from, to = it.to) },
                    nodes = site.nodes.map { node ->
                        WorkflowGraphNode(
                            id = node.id,
                            kind = node.kind,
                            title = node.label,
                            status = WorkflowNodeStatus.pending,
                        )
                    },
                )
            } ?: WorkflowGraph(edges = emptyList(), nodes = emptyList()),
            kind = KIND,
            maxConcurrency = maxConcurrency,
            phaseOrder = emptyList(),
            phases = emptyList(),
            runId = runId,
            resumedFrom = resumedFrom,
            status = WorkflowRunStatus.running,
            strategy = WorkflowStrategy.DEFAULT,
            subagentModel = subagentModel,
            task = script.lineSequence().firstOrNull()?.trim()?.take(200).orEmpty().ifBlank { "dynamic workflow" },
            updatedAt = now,
            definitionId = KIND,
        )
        runStore.writeRunRow(snapshot, conversationId)
        val importedJournals = importJournalFrom?.let { loadJournalChain(it) }
        val config = configJson(
            runId = runId,
            analysis = analysis,
            script = script,
            cwd = cwd,
            lowered = lowered,
            journalJson = null,
            conversationId = conversationId,
            resumedFrom = resumedFrom,
            importedJournals = importedJournals,
            maxConcurrency = maxConcurrency,
        )
        val error = launch(runId, cwd, config)
        return if (error == null) runId to null else {
            updateSnapshot(runId) { it.copy(status = WorkflowRunStatus.failed, updatedAt = Instant.now().toString()) }
            null to error
        }
    }

    suspend fun resume(runId: String): Pair<Boolean, String?> {
        val existing = runStore.readSnapshot(runId)
        if (existing?.pauseReason == "superseded") {
            val by = existing.supersededBy?.let { " by $it" }.orEmpty()
            return false to "Workflow run $runId was superseded$by; resume the successor instead."
        }
        val journal = journalStore.load(runId) ?: return false to "No journal for workflow run $runId."
        val record = runCatching {
            json.parseToJsonElement(journal).jsonObject["runs"]?.jsonArray?.firstOrNull()?.jsonObject
        }.getOrNull() ?: return false to "Workflow journal for $runId is malformed."
        val script = record["scriptText"]?.jsonPrimitive?.contentOrNull.orEmpty()
        if (script.isBlank()) return false to "Workflow run $runId has no script text to resume."
        val cwd = record["cwd"]?.jsonPrimitive?.contentOrNull.orEmpty()
        val analysis = runCatching { analyzer.analyze(script) }.getOrElse {
            return false to (it.message ?: "workflow analysis failed")
        }
        if (!analysis.ok) return false to "Workflow script no longer compiles."
        val lowered = loweredOf(analysis) ?: return false to "workflow analysis did not produce a lowered body"
        val config = configJson(
            runId = runId,
            analysis = analysis,
            script = script,
            cwd = cwd,
            lowered = lowered,
            journalJson = journal,
            conversationId = runStore.conversationId(runId),
            maxConcurrency = existing?.maxConcurrency,
        )
        snapshotLock.withLock {
            val current = runStore.readSnapshot(runId) ?: return false to "Workflow run $runId is missing."
            if (current.pauseReason == "superseded") return false to "Workflow run $runId was superseded."
            runStore.writeSnapshot(current.copy(
                status = WorkflowRunStatus.running, updatedAt = Instant.now().toString(),
                completedAt = null, failure = null, pauseReason = null,
            ))
        }
        val error = launch(runId, cwd, config)
        if (error != null) pauseAfterExit(runId)
        return if (error == null) true to null else false to error
    }

    suspend fun evalSnippet(code: String, cwd: String, timeoutMs: Long): SnippetEvalOutcome {
        val prepared = analyzer.prepareSnippet(code)
        if (!prepared.ok) return SnippetEvalOutcome.Diagnostics(prepared.diagnostics)
        val lowered = prepared.lowered
            ?: return SnippetEvalOutcome.Failed("DriverError", "snippet compilation did not produce a lowered body", emptyList(), false)
        val renderer = ensureRenderer()
            ?: return SnippetEvalOutcome.Failed("DriverError", "dynamic workflow WebView is unavailable", emptyList(), false)
        val runId = "dwfeval-${UUID.randomUUID()}"
        val settled = CompletableDeferred<String>()
        try {
            val config = buildJsonObject {
                put("runId", runId)
                put("lowered", lowered)
                put("cwd", cwd)
                put("timeoutMs", timeoutMs)
            }.toString()
            withContext(Dispatchers.Main.immediate) {
                renderer.pendingSnippets[runId] = settled
                if (renderer.page.closed) {
                    return@withContext renderer.snippetFailed(runId, RENDERER_LOST)
                }
                renderer.runCwds[runId] = cwd
                renderer.page.send(
                    "window.__DWF_RUNNER.evalSnippet(${JSONObject.quote(config)})" +
                        ".catch(function(e){ __andmx.snippetFailed(${JSONObject.quote(runId)}, String((e&&e.message)||e)); })",
                )
            }
            val raw = kotlinx.coroutines.withTimeoutOrNull(timeoutMs + SNIPPET_SETTLE_GRACE_MS) { settled.await() }
                ?: return SnippetEvalOutcome.Failed(
                    "Timeout",
                    "snippet evaluation did not settle within ${timeoutMs}ms",
                    emptyList(),
                    false,
                )
            return decodeSnippetResult(raw)
        } finally {
            renderer.pendingSnippets.remove(runId)
            renderer.runCwds.remove(runId)
            if (!settled.isCompleted) renderer.postJs("cancel", runId)
        }
    }

    suspend fun cancel(runId: String) {
        withContext(Dispatchers.Main.immediate) {
            bridge?.page?.send("window.__DWF_RUNNER && window.__DWF_RUNNER.cancel(${JSONObject.quote(runId)})")
        }
    }

    suspend fun supersede(runId: String, byRunId: String): Boolean {
        val renderer = ensureRenderer()
        val stopped = if (renderer == null) {
            false
        } else {
            val raw = renderer.page.evaluate(
                "String(window.__DWF_RUNNER.stop(" +
                    "${JSONObject.quote(runId)},${JSONObject.quote("superseded")},${JSONObject.quote(byRunId)}))",
            )
            raw?.contains("true") == true
        }
        if (!stopped) {
            val current = runStore.readSnapshot(runId) ?: return false
            if (current.status == WorkflowRunStatus.running ||
                current.status == WorkflowRunStatus.paused ||
                current.status == WorkflowRunStatus.pending
            ) {
                val now = Instant.now().toString()
                runStore.writeSnapshot(
                    current.copy(
                        status = WorkflowRunStatus.cancelled,
                        updatedAt = now,
                        completedAt = now,
                        pauseReason = "superseded",
                        supersededBy = byRunId,
                        failure = null,
                    ),
                )
            }
        }
        return true
    }

    suspend fun markMutating(runId: String, siteId: String, ordinal: Int): Boolean {
        val renderer = ensureRenderer() ?: return false
        val raw = renderer.page.evaluate(
            "String(window.__DWF_RUNNER.markMutating(" +
                "${JSONObject.quote(runId)},${JSONObject.quote(siteId)},$ordinal))",
        )
        return raw?.contains("true") == true
    }

    suspend fun fillHole(runId: String, fillJson: String): Pair<Boolean, String?> {
        val renderer = ensureRenderer() ?: return false to "dynamic workflow WebView is unavailable"
        val raw = renderer.page.evaluate(
            "JSON.stringify(window.__DWF_RUNNER.fillHole(" +
                "${JSONObject.quote(runId)},${JSONObject.quote(fillJson)}))",
        ) ?: return false to "fill hole returned no result"
        val text = runCatching { org.json.JSONTokener(raw).nextValue() as? String }.getOrNull() ?: raw
        val obj = runCatching { json.parseToJsonElement(text).jsonObject }.getOrNull()
            ?: return false to "fill hole returned malformed JSON"
        val ok = obj["ok"]?.jsonPrimitive?.contentOrNull == "true"
        val reason = obj["reason"]?.jsonPrimitive?.contentOrNull
        return ok to reason
    }

    suspend fun openHoles(runId: String): String {
        val renderer = ensureRenderer() ?: return "[]"
        val raw = renderer.page.evaluate(
            "JSON.stringify(window.__DWF_RUNNER.openHoles(${JSONObject.quote(runId)}))",
        ) ?: return "[]"
        return runCatching { org.json.JSONTokener(raw).nextValue() as? String }.getOrNull() ?: raw
    }

    suspend fun close() {
        withContext(Dispatchers.Main.immediate) {
            bridge?.disconnect()
        }
    }

    private suspend fun launch(runId: String, cwd: String, config: String): String? {
        val renderer = ensureRenderer() ?: return "dynamic workflow WebView is unavailable"
        return withContext(Dispatchers.Main.immediate) {
            if (renderer.page.closed) return@withContext RENDERER_LOST
            renderer.runCwds[runId] = cwd
            renderer.page.send(
                "window.__DWF_RUNNER.start(${JSONObject.quote(config)})" +
                    ".catch(function(e){ __andmx.log(String((e&&e.stack)||e)); })",
            )
            null
        }
    }

    private suspend fun ensureRenderer(): Bridge? = lock.withLock {
        withContext(Dispatchers.Main.immediate) {
            val renderer = bridge ?: runCatching { Bridge() }.getOrElse {
                Log.e("DynamicWorkflowRunner", "Cannot create workflow WebView", it)
                return@withContext null
            }.also { bridge = it }
            val page = renderer.page
            if (page.ready) return@withContext renderer
            page.view.loadUrl(ASSET_URL)
            val deadline = android.os.SystemClock.elapsedRealtime() + READY_TIMEOUT_MS
            while (!page.closed && android.os.SystemClock.elapsedRealtime() < deadline) {
                val probe = page.evaluate("typeof window.__DWF_RUNNER")
                if (probe != null && probe.contains("object") && !page.closed) {
                    page.ready = true
                    return@withContext renderer
                }
                if (!page.closed) delay(50)
            }
            renderer.disconnect()
            null
        }
    }

    private suspend fun pauseAfterExit(runId: String) {
        snapshotLock.withLock {
            val current = runStore.readSnapshot(runId) ?: return
            if (current.status != WorkflowRunStatus.running) return
            val saved = journalStore.load(runId) != null
            val now = Instant.now().toString()
            runStore.writeSnapshot(current.copy(
                status = if (saved) WorkflowRunStatus.paused else WorkflowRunStatus.failed,
                pauseReason = if (saved) "renderer_gone" else null,
                updatedAt = now,
                completedAt = if (saved) null else now,
                failure = WorkflowFailure(
                    kind = if (saved) "interrupted" else "workflow",
                    code = "renderer_gone", message = RENDERER_LOST, recoverable = saved, retryable = saved,
                ),
            ))
        }
    }

    private fun configJson(
        runId: String,
        analysis: WorkflowAnalysis,
        script: String,
        cwd: String,
        lowered: String,
        journalJson: String?,
        conversationId: Long,
        resumedFrom: String? = null,
        importedJournals: List<String>? = null,
        maxConcurrency: Int? = null,
    ): String {
        val raw = analysis.raw
        val askSpecs = raw["askSpecs"] as? JsonArray ?: JsonArray(emptyList())
        val sitePhases = raw["sitePhases"] as? JsonArray ?: JsonArray(emptyList())
        return buildJsonObject {
            put("runId", runId)
            put("lowered", lowered)
            put("scriptText", script)
            put("cwd", cwd)
            put("askSpecs", askSpecs)
            put("sitePhases", sitePhases)
            put("caps", buildJsonObject { put("maxConcurrency", maxConcurrency ?: DEFAULT_MAX_CONCURRENCY) })
            put("scriptHash", sha256(script))
            put("conversationId", conversationId)
            resumedFrom?.let { put("resumedFrom", it) }
            importedJournals?.takeIf { it.isNotEmpty() }?.let {
                put("importedJournals", JsonArray(it.map { text -> JsonPrimitive(text) }))
            }
            journalJson?.let { put("journalJson", it) }
        }.toString()
    }

    private fun loweredOf(analysis: WorkflowAnalysis): String? =
        ((analysis.raw["lowered"] as? JsonObject)?.get("code") as? JsonPrimitive)
            ?.contentOrNull
            ?.takeIf { it.isNotBlank() }

    private fun sha256(text: String): String =
        MessageDigest.getInstance("SHA-256").digest(text.toByteArray())
            .joinToString("") { (it.toInt() and 0xff).toString(16).padStart(2, '0') }

    private fun updateSnapshot(runId: String, transform: (WorkflowRunSnapshot) -> WorkflowRunSnapshot) {
        scope.launch {
            snapshotLock.withLock {
                val current = runStore.readSnapshot(runId) ?: return@withLock
                runStore.writeSnapshot(transform(current))
            }
        }
    }

    private fun appendEvent(runId: String, type: String, message: String?) {
        scope.launch {
            runCatching {
                runStore.appendEvent(
                    com.andmx.agent.workflow.WorkflowEvent(
                        kind = KIND,
                        message = message,
                        runId = runId,
                        timestamp = Instant.now().toString(),
                        type = type,
                    ),
                )
            }
        }
    }

    private fun askResultJson(result: DynamicAskResult): String = when (result) {
        is DynamicAskResult.Text -> buildJsonObject {
            put("kind", "text")
            put("value", result.text)
        }.toString()
        is DynamicAskResult.Submit -> buildJsonObject {
            put("kind", "submit")
            put("value", json.parseToJsonElement(result.valueJson))
        }.toString()
        is DynamicAskResult.Fail -> buildJsonObject {
            put("kind", "fail")
            put("error", result.message)
        }.toString()
    }

    private fun settlementStatus(status: String, stopReason: String?): WorkflowRunStatus = when (status) {
        "completed" -> WorkflowRunStatus.completed
        "errored" -> WorkflowRunStatus.failed
        "stopped" -> if (stopReason == "user" || stopReason == "model" || stopReason == "superseded") {
            WorkflowRunStatus.cancelled
        } else {
            WorkflowRunStatus.paused
        }
        else -> WorkflowRunStatus.running
    }

    private fun noteDashboardEvent(runId: String, type: String, event: JsonObject) {
        when (type) {
            "report" -> {
                val artifactId = event["artifactId"]?.jsonPrimitive?.contentOrNull
                    ?.takeIf { it.isNotBlank() } ?: return
                val item = event["item"] ?: return
                val instance = event["instance"] as? JsonObject
                val ordinal = instance?.get("ordinal")?.jsonPrimitive?.contentOrNull?.toIntOrNull() ?: 0
                val siteId = instance?.get("siteId")?.jsonPrimitive?.contentOrNull.orEmpty()
                val report = WorkflowReportItem(
                    artifactId = artifactId,
                    itemJson = item.toString(),
                    ordinal = ordinal,
                    siteId = siteId,
                )
                scope.launch {
                    snapshotLock.withLock {
                        val current = runStore.readSnapshot(runId) ?: return@withLock
                        if (current.reports.any {
                                it.artifactId == artifactId &&
                                    it.siteId == siteId &&
                                    it.ordinal == ordinal
                            }
                        ) {
                            return@withLock
                        }
                        runStore.writeSnapshot(
                            current.copy(
                                reports = current.reports + report,
                                updatedAt = Instant.now().toString(),
                            ),
                        )
                    }
                }
            }
            "artifact-published" -> {
                val record = event["artifact"] as? JsonObject ?: return
                val preset = presetFromRecord(record) ?: return
                scope.launch {
                    snapshotLock.withLock {
                        val current = runStore.readSnapshot(runId) ?: return@withLock
                        if (current.presets.any { it.id == preset.id }) return@withLock
                        runStore.writeSnapshot(
                            current.copy(
                                presets = current.presets + preset,
                                updatedAt = Instant.now().toString(),
                            ),
                        )
                    }
                }
            }
        }
    }

    private fun presetFromRecord(record: JsonObject): WorkflowPresetArtifact? {
        val id = record["id"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
            ?: return null
        val kind = record["kind"]?.jsonPrimitive?.contentOrNull.orEmpty()
        if (kind !in PRESET_KINDS) return null
        return WorkflowPresetArtifact(
            description = record["description"]?.jsonPrimitive?.contentOrNull,
            id = id,
            kind = kind,
            specJson = record["spec"]?.toString() ?: "{}",
            title = record["title"]?.jsonPrimitive?.contentOrNull,
        )
    }

    private suspend fun journalDashboard(
        runId: String,
    ): Pair<List<WorkflowReportItem>, List<WorkflowPresetArtifact>> {
        val text = journalStore.load(runId) ?: return emptyList<WorkflowReportItem>() to emptyList()
        return runCatching {
            val root = json.parseToJsonElement(text).jsonObject
            val reports = (root["nodes"]?.jsonArray ?: JsonArray(emptyList()))
                .flatMap { bucket ->
                    val entries = bucket.jsonArray.getOrNull(1)?.jsonArray ?: return@flatMap emptyList()
                    entries.mapNotNull { entry ->
                        val pair = entry as? JsonArray ?: return@mapNotNull null
                        val node = pair.getOrNull(1)?.jsonObject ?: return@mapNotNull null
                        if (node["kind"]?.jsonPrimitive?.contentOrNull != "report") return@mapNotNull null
                        val artifactId = node["artifactId"]?.jsonPrimitive?.contentOrNull
                            ?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
                        val item = node["result"] ?: return@mapNotNull null
                        WorkflowReportItem(
                            artifactId = artifactId,
                            itemJson = item.toString(),
                            ordinal = node["ordinal"]?.jsonPrimitive?.contentOrNull?.toIntOrNull() ?: 0,
                            siteId = node["siteId"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                        )
                    }
                }
            val presets = (root["events"]?.jsonArray ?: JsonArray(emptyList()))
                .flatMap { bucket ->
                    val entries = bucket.jsonArray.getOrNull(1)?.jsonArray ?: return@flatMap emptyList()
                    entries.mapNotNull { entry ->
                        val event = entry.jsonObject["event"]?.jsonObject ?: return@mapNotNull null
                        if (event["type"]?.jsonPrimitive?.contentOrNull != "artifact-published") {
                            return@mapNotNull null
                        }
                        (event["artifact"] as? JsonObject)?.let(::presetFromRecord)
                    }
                }
            reports to presets.distinctBy { it.id }
        }.getOrDefault(emptyList<WorkflowReportItem>() to emptyList())
    }

    private fun noteGraphEvent(runId: String, type: String, event: JsonObject) {
        val instance = event["instance"] as? JsonObject ?: return
        val siteId = instance["siteId"]?.jsonPrimitive?.contentOrNull ?: return
        val outcome = event["outcome"]?.jsonPrimitive?.contentOrNull
        val status = when (type) {
            "node-queued", "node-dispatched", "node-executing" -> WorkflowNodeStatus.active
            "node-settled" -> when (outcome) {
                "ok" -> WorkflowNodeStatus.completed
                "failed" -> WorkflowNodeStatus.failed
                "cancelled" -> WorkflowNodeStatus.cancelled
                else -> null
            }
            else -> null
        } ?: return
        val error = event["error"]
            ?.let { (it as? JsonObject)?.get("message")?.jsonPrimitive?.contentOrNull }
        updateSnapshot(runId) { snapshot ->
            if (status == WorkflowNodeStatus.active &&
                snapshot.status != WorkflowRunStatus.running &&
                snapshot.status != WorkflowRunStatus.pending
            ) {
                return@updateSnapshot snapshot
            }
            if (snapshot.graph.nodes.none { it.id == siteId }) {
                snapshot
            } else {
                snapshot.copy(
                    graph = snapshot.graph.copy(
                        nodes = snapshot.graph.nodes.map { node ->
                            if (node.id != siteId) {
                                node
                            } else {
                                node.copy(
                                    status = status,
                                    error = if (status == WorkflowNodeStatus.failed) error else node.error,
                                )
                            }
                        },
                    ),
                )
            }
        }
    }

    private fun settledGraph(
        graph: WorkflowGraph,
        status: WorkflowRunStatus,
    ): WorkflowGraph {
        val terminal = when (status) {
            WorkflowRunStatus.completed -> WorkflowNodeStatus.completed
            WorkflowRunStatus.failed -> WorkflowNodeStatus.failed
            WorkflowRunStatus.cancelled -> WorkflowNodeStatus.cancelled
            else -> return graph
        }
        return graph.copy(
            nodes = graph.nodes.map { node ->
                when (node.status) {
                    WorkflowNodeStatus.pending -> node.copy(status = WorkflowNodeStatus.skipped)
                    WorkflowNodeStatus.active -> node.copy(status = terminal)
                    else -> node
                }
            },
        )
    }

    private inner class Bridge {
        val runCwds = ConcurrentHashMap<String, String>()
        val pendingSnippets = ConcurrentHashMap<String, CompletableDeferred<String>>()
        val pendingAsks = ConcurrentHashMap<String, DynamicAskRequest>()
        val actorPersonas = ConcurrentHashMap<String, String>()
        val page = WorkflowWebView(context) { disconnect() }
        private val requests = CoroutineScope(scope.coroutineContext + SupervisorJob(scope.coroutineContext[Job]))

        init {
            page.view.webChromeClient = object : WebChromeClient() {
                override fun onConsoleMessage(message: android.webkit.ConsoleMessage): Boolean {
                    Log.d("DynamicWorkflowRunner", "${message.message()} @${message.sourceId()}:${message.lineNumber()}")
                    return true
                }
            }
            page.view.addJavascriptInterface(this, "__andmx")
        }

        fun disconnect() {
            if (bridge !== this) return
            bridge = null
            page.close()
            requests.cancel()
            pendingAsks.keys.forEach { host.cancelAsk(it) }
            pendingAsks.clear()
            pendingSnippets.keys.forEach { snippetFailed(it, RENDERER_LOST) }
            runCwds.keys.forEach { runId ->
                if (runId !in pendingSnippets.keys) scope.launch { pauseAfterExit(runId) }
            }
            runCwds.clear()
            actorPersonas.clear()
        }

        fun postJs(method: String, vararg args: String) {
            postJsRaw(method, *args.map { JSONObject.quote(it) }.toTypedArray())
        }

        private fun postJsRaw(method: String, vararg args: String) {
            requests.launch(Dispatchers.Main) {
                page.send("window.__DWF_RUNNER && window.__DWF_RUNNER.$method(${args.joinToString(",")})")
            }
        }

        @JavascriptInterface
        fun saveJournal(runId: String, journal: String) {
            if (page.closed || !DynamicWorkflowBridgeSecurity.isSafeRunId(runId)) return
            runCatching { journalStore.saveBlocking(runId, journal) }
        }

        @JavascriptInterface
        fun emit(runId: String, eventJson: String) {
            if (page.closed || !DynamicWorkflowBridgeSecurity.isSafeRunId(runId)) return
            val event = runCatching { json.parseToJsonElement(eventJson).jsonObject }.getOrNull()
            val type = event?.get("type")?.jsonPrimitive?.contentOrNull.orEmpty().ifBlank { "event" }
            val message = event?.get("message")?.jsonPrimitive?.contentOrNull
            appendEvent(runId, type, message)
            event?.let {
                noteGraphEvent(runId, type, it)
                noteDashboardEvent(runId, type, it)
            }
        }

        @JavascriptInterface
        fun createActor(
            runId: String,
            siteId: String,
            ordinal: Int,
            personaJson: String,
            seedJson: String,
        ) {
            if (page.closed || !DynamicWorkflowBridgeSecurity.isSafeRunId(runId)) return
            actorPersonas["session:$runId:$siteId@$ordinal"] = personaJson
            requests.launch {
                runCatching { host.createActor(runId, siteId, ordinal, personaJson, seedJson) }
            }
        }

        @JavascriptInterface
        fun actorMessageCount(sessionId: String): Int = host.actorMessageCount(sessionId)

        @JavascriptInterface
        fun startAsk(runId: String, requestId: String, requestJson: String) {
            if (page.closed || !DynamicWorkflowBridgeSecurity.isSafeRunId(runId)) return
            requests.launch {
                val request = parseAsk(runId, requestId, requestJson) ?: return@launch
                pendingAsks[requestId] = request
                val result = runCatching { host.ask(request) }
                    .getOrElse { DynamicAskResult.Fail(it.message ?: "agent failed") }
                postJs("askResult", requestId, askResultJson(result))
            }
        }

        @JavascriptInterface
        fun continueAsk(requestId: String, verdictJson: String) {
            val request = pendingAsks[requestId] ?: return
            requests.launch {
                val result = runCatching { host.continueAsk(request, verdictJson) }
                    .getOrElse { DynamicAskResult.Fail(it.message ?: "agent failed") }
                postJs("askResult", requestId, askResultJson(result))
            }
        }

        @JavascriptInterface
        fun cancelAsk(requestId: String) {
            if (!page.closed && pendingAsks.remove(requestId) != null) host.cancelAsk(requestId)
        }

        @JavascriptInterface
        fun worldRead(requestId: String, op: String, argsJson: String) {
            val cwd = runCwds.entries.firstOrNull { requestId.startsWith("${it.key}:") }?.value.orEmpty()
            val normalizedArgs = DynamicWorkflowBridgeSecurity.normalizeWorldReadArgs(op, argsJson, cwd)
            if (normalizedArgs == null) {
                postJsRaw(
                    "worldResult",
                    JSONObject.quote(requestId),
                    "false",
                    JSONObject.quote("null"),
                    JSONObject.quote("world read rejected: $op"),
                )
                return
            }
            requests.launch {
                val result = runCatching { host.worldRead(op, normalizedArgs) }
                result.onSuccess {
                    postJsRaw(
                        "worldResult",
                        JSONObject.quote(requestId),
                        "true",
                        JSONObject.quote(it),
                        "null",
                    )
                }.onFailure {
                    postJsRaw(
                        "worldResult",
                        JSONObject.quote(requestId),
                        "false",
                        JSONObject.quote("null"),
                        JSONObject.quote(it.message ?: "world read failed"),
                    )
                }
            }
        }

        @JavascriptInterface
        fun publishArtifact(requestId: String, requestJson: String) {
            requests.launch {
                val parsed = runCatching { json.parseToJsonElement(requestJson).jsonObject }.getOrNull()
                val runId = parsed?.get("runId")?.jsonPrimitive?.contentOrNull.orEmpty()
                if (!DynamicWorkflowBridgeSecurity.isSafeRunId(runId)) {
                    postJsRaw(
                        "artifactResult",
                        JSONObject.quote(requestId),
                        "false",
                        JSONObject.quote("null"),
                        JSONObject.quote("invalid run id"),
                    )
                    return@launch
                }
                val request = parsed?.get("request")?.toString() ?: requestJson
                val result = runCatching { host.publishArtifact(runId, request) }
                result.onSuccess { recordJson ->
                    recordArtifact(runId, recordJson)
                    postJsRaw(
                        "artifactResult",
                        JSONObject.quote(requestId),
                        "true",
                        JSONObject.quote(recordJson),
                        "null",
                    )
                }.onFailure {
                    postJsRaw(
                        "artifactResult",
                        JSONObject.quote(requestId),
                        "false",
                        JSONObject.quote("null"),
                        JSONObject.quote(it.message ?: "artifact publish failed"),
                    )
                }
            }
        }

        @JavascriptInterface
        fun settled(runId: String, settlementJson: String) {
            if (page.closed || !DynamicWorkflowBridgeSecurity.isSafeRunId(runId)) return
            if (runCwds.remove(runId) == null) return
            pendingAsks.entries.removeAll { it.value.runId == runId }
            actorPersonas.keys.removeAll { it.startsWith("session:$runId:") }
            val settlement = runCatching { json.parseToJsonElement(settlementJson).jsonObject }.getOrNull()
            val statusText = settlement?.get("status")?.jsonPrimitive?.contentOrNull.orEmpty()
            val stopReason = settlement?.get("reason")?.jsonPrimitive?.contentOrNull
                ?: settlement?.get("stopReason")?.jsonPrimitive?.contentOrNull
            val status = settlementStatus(statusText, stopReason)
            val failureMessage = if (
                statusText == "stopped" &&
                (stopReason == "user" || stopReason == "model" || stopReason == "superseded")
            ) {
                null
            } else {
                settlement?.get("error")
                    ?.let { (it as? JsonObject)?.get("message")?.jsonPrimitive?.contentOrNull }
                    ?: stopReason
            }
            val supersededBy = settlement?.get("supersededBy")?.jsonPrimitive?.contentOrNull
            val resultJson = settlement?.get("artifact")
                ?.takeIf { it !is kotlinx.serialization.json.JsonNull }
                ?.toString()
                ?.take(64_000)
            scope.launch {
                snapshotLock.withLock {
                    val current = runStore.readSnapshot(runId) ?: return@withLock
                    val journalArtifacts = journalArtifacts(runId)
                    val (journalReports, journalPresets) = journalDashboard(runId)
                    val merged = (current.artifacts + journalArtifacts).distinctBy { it.path to it.label }
                    runStore.writeSnapshot(
                        current.copy(
                            artifacts = merged,
                            presets = (current.presets + journalPresets).distinctBy { it.id },
                            reports = (current.reports + journalReports)
                                .distinctBy { Triple(it.artifactId, it.siteId, it.ordinal) },
                            status = status,
                            updatedAt = Instant.now().toString(),
                            completedAt = if (status == WorkflowRunStatus.running) null else Instant.now().toString(),
                            resultJson = resultJson ?: current.resultJson,
                            supersededBy = supersededBy ?: current.supersededBy,
                            pauseReason = if (stopReason == "superseded") "superseded" else current.pauseReason,
                            graph = settledGraph(current.graph, status),
                            failure = failureMessage?.let {
                                WorkflowFailure(
                                    kind = if (status == WorkflowRunStatus.failed) "workflow" else "interrupted",
                                    message = it,
                                    recoverable = status == WorkflowRunStatus.paused,
                                    retryable = status == WorkflowRunStatus.paused,
                                )
                            },
                        ),
                    )
                }
            }
        }

        @JavascriptInterface
        fun snippetSettled(runId: String, resultJson: String) {
            pendingSnippets[runId]?.complete(resultJson)
        }

        @JavascriptInterface
        fun snippetFailed(runId: String, message: String) {
            pendingSnippets[runId]?.complete(
                buildJsonObject {
                    put("kind", "failed")
                    put(
                        "error",
                        buildJsonObject {
                            put("code", "DriverError")
                            put("message", message)
                        },
                    )
                }.toString(),
            )
        }

        @JavascriptInterface
        fun log(message: String) {
            android.util.Log.i("DynamicWorkflowRunner", message.take(4_000))
        }
    }

    private suspend fun loadJournalChain(runId: String, limit: Int = 8): List<String> {
        val chain = mutableListOf<String>()
        val seen = mutableSetOf<String>()
        var current: String? = runId
        while (current != null && chain.size < limit && seen.add(current)) {
            val text = journalStore.load(current) ?: break
            chain += text
            current = runCatching {
                json.parseToJsonElement(text).jsonObject["runs"]?.jsonArray
                    ?.firstOrNull()?.jsonObject
                    ?.get("resumedFrom")?.jsonPrimitive?.contentOrNull
            }.getOrNull()
        }
        return chain
    }

    private fun recordArtifact(runId: String, recordJson: String) {
        val obj = runCatching { json.parseToJsonElement(recordJson).jsonObject }.getOrNull() ?: return
        val artifact = artifactFromRecord(obj) ?: return
        scope.launch {
            snapshotLock.withLock {
                val current = runStore.readSnapshot(runId) ?: return@withLock
                if (current.artifacts.any { it.path == artifact.path && it.label == artifact.label }) {
                    return@withLock
                }
                runStore.writeSnapshot(
                    current.copy(
                        artifacts = current.artifacts + artifact,
                        updatedAt = Instant.now().toString(),
                    ),
                )
            }
        }
    }

    private suspend fun journalArtifacts(runId: String): List<WorkflowArtifact> {
        val text = journalStore.load(runId) ?: return emptyList()
        return runCatching {
            val buckets = json.parseToJsonElement(text).jsonObject["events"]?.jsonArray
                ?: return@runCatching emptyList()
            buckets.flatMap { bucket ->
                val stored = bucket.jsonArray.getOrNull(1)?.jsonArray ?: return@flatMap emptyList()
                stored.mapNotNull { entry ->
                    val event = entry.jsonObject["event"]?.jsonObject ?: return@mapNotNull null
                    if (event["type"]?.jsonPrimitive?.contentOrNull != "artifact-published") {
                        return@mapNotNull null
                    }
                    (event["artifact"] as? JsonObject)?.let(::artifactFromRecord)
                }
            }
        }.getOrDefault(emptyList())
    }

    private fun artifactFromRecord(record: JsonObject): WorkflowArtifact? {
        val id = record["id"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
            ?: return null
        val version = record["version"]?.jsonPrimitive?.contentOrNull?.toIntOrNull() ?: 1
        val kind = record["kind"]?.jsonPrimitive?.contentOrNull.orEmpty()
        val contentType = record["contentType"]?.jsonPrimitive?.contentOrNull
            ?: when (kind) {
                "markdown" -> "text/markdown"
                "file" -> "application/octet-stream"
                else -> "application/json"
            }
        val path = record["uri"]?.jsonPrimitive?.contentOrNull
            ?: record["sourcePath"]?.jsonPrimitive?.contentOrNull
            ?: ""
        val publishedAt = record["publishedAt"]?.jsonPrimitive?.contentOrNull?.toLongOrNull()
        val createdAt = publishedAt?.let { Instant.ofEpochMilli(it).toString() }
            ?: Instant.now().toString()
        val title = record["title"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
        val label = title ?: if (path.isNotBlank()) "$id v$version" else "$id · $kind v$version"
        return WorkflowArtifact(
            contentType = contentType,
            createdAt = createdAt,
            label = label,
            path = path,
            phase = record["siteId"]?.jsonPrimitive?.contentOrNull,
        )
    }

    private suspend fun Bridge.parseAsk(runId: String, requestId: String, requestJson: String): DynamicAskRequest? =
        runCatching {
            val obj = json.parseToJsonElement(requestJson).jsonObject
            val siteId = obj["siteId"]?.jsonPrimitive?.contentOrNull.orEmpty()
            val ordinal = obj["ordinal"]?.jsonPrimitive?.contentOrNull?.toIntOrNull() ?: 1
            val sessionId = obj["sessionId"]?.jsonPrimitive?.contentOrNull.orEmpty()
            DynamicAskRequest(
                subagentModel = runStore.readSnapshot(runId)?.subagentModel,
                runId = runId,
                requestId = requestId,
                sessionId = sessionId,
                siteId = siteId,
                ordinal = ordinal,
                instructions = obj["instructions"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                typed = obj["typed"]?.jsonPrimitive?.contentOrNull == "true",
                schemaJson = obj["schema"]?.toString(),
                conversationId = obj["conversationId"]?.jsonPrimitive?.contentOrNull?.toLongOrNull() ?: 0L,
                personaJson = actorPersonas[sessionId],
                seedJson = obj["seedJson"]?.jsonPrimitive?.contentOrNull,
            )
        }.getOrNull()

    companion object {
        private const val RENDERER_LOST = "Workflow WebView renderer exited"
        const val DEFAULT_MAX_CONCURRENCY = 4
        const val SNIPPET_SETTLE_GRACE_MS = 30_000L
        const val KIND = "dynamic"
        const val ASSET_URL = "file:///android_asset/dwf/runner.html"
        const val READY_TIMEOUT_MS = 20_000L
        private val PRESET_KINDS = setOf("chart", "table", "metrics", "board")
    }
}
