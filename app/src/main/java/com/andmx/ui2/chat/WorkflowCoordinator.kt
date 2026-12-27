package com.andmx.ui2.chat

import android.content.Context
import com.andmx.agent.AgentEngine
import com.andmx.agent.AgentEvent
import com.andmx.agent.ApprovalOutcome
import com.andmx.agent.ModelCallTrace
import com.andmx.agent.Tool
import com.andmx.agent.ToolRisk
import com.andmx.agent.TracedLlm
import com.andmx.agent.TurnContext
import com.andmx.agent.attempt
import com.andmx.agent.runtime.AskUserQuestionParser
import com.andmx.agent.workflow.dynamic.DynamicAskRequest
import com.andmx.agent.workflow.dynamic.DynamicAskResult
import com.andmx.agent.workflow.dynamic.DynamicWorkflowHost
import com.andmx.agent.workflow.dynamic.DynamicWorkflowRunner
import com.andmx.data.WorkflowJournalStore
import com.andmx.exec.files.GuestFs
import com.andmx.llm.LlmClient
import com.andmx.llm.provider.ProviderDefinition
import com.andmx.settings.ProviderStore
import com.andmx.settings.SettingsStore
import com.andmx.ui2.settings.tr
import com.andmx.workspace.WorkspaceAccess
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

internal class WorkflowCoordinator(
    private val context: Context,
    private val controllerScope: CoroutineScope,
    private val sessionControl: SessionControl,
    private val settingsStore: SettingsStore,
    private val providerStore: ProviderStore,
    private val guestFs: GuestFs,
    private val effectiveExecMode: (Long) -> ExecMode,
    private val notifyIfBackground: suspend (Long, String, String) -> Unit,
    private val access: WorkspaceAccess,
    private val workspace: WorkspaceCoordinator,
    private val persistence: ConversationPersistence,
    private val approvals: ApprovalCoordinator,
    private val workflowAnalyzer: com.andmx.agent.workflow.script.MemoizedWorkflowScriptAnalyzer,
    private val resolveSubAgentRun: suspend (String, ProviderDefinition, Long) -> Pair<com.andmx.llm.LlmApi, TurnContext>,
    private val actorTools: (Long) -> List<Tool>,
) {
    private val sessions get() = sessionControl.sessions
    private val workflowStore = com.andmx.data.WorkflowStore(context, guestFs)
    val workflowService = com.andmx.agent.workflow.WorkflowService(
        scope = controllerScope,
        store = workflowStore,
        actorRunner = { input -> runWorkflowActor(input) },
    )
    private val workflowJournalStore = WorkflowJournalStore(context)
    private val workflowActorStore = com.andmx.data.WorkflowActorStore(context)
    private val dynamicActorHistoryCache get() = sessionControl.dynamicActorHistoryCache
    private val dynamicActorCounts get() = sessionControl.dynamicActorCounts
    val workflowEscalations = com.andmx.agent.workflow.dynamic.WorkflowEscalationRegistry()
    private val dynamicActorJson = kotlinx.serialization.json.Json { ignoreUnknownKeys = true }
    private val dynamicActorHistorySerializer =
        kotlinx.serialization.builtins.ListSerializer(com.andmx.llm.ApiMessage.serializer())
    private val dynamicAskJobs get() = sessionControl.dynamicAskJobs
    private val dynamicActorPersonas get() = sessionControl.dynamicActorPersonas
    private val dynamicWorkflowHost = object : DynamicWorkflowHost {
        override suspend fun createActor(
            runId: String,
            siteId: String,
            ordinal: Int,
            personaJson: String,
            seedJson: String,
        ): String {
            val sessionId = "session:$runId:$siteId@$ordinal"
            dynamicActorPersonas[sessionId] = personaJson
            return sessionId
        }

        override fun actorMessageCount(sessionId: String): Int =
            dynamicActorCounts[sessionId] ?: 0

        override suspend fun ask(request: DynamicAskRequest): DynamicAskResult {
            val job = kotlin.coroutines.coroutineContext[kotlinx.coroutines.Job]
            if (job != null) dynamicAskJobs[request.requestId] = job
            return try {
                runDynamicAsk(request, continuation = null)
            } finally {
                if (job != null) dynamicAskJobs.remove(request.requestId, job)
            }
        }

        override suspend fun continueAsk(
            request: DynamicAskRequest,
            verdictJson: String,
        ): DynamicAskResult {
            val job = kotlin.coroutines.coroutineContext[kotlinx.coroutines.Job]
            if (job != null) dynamicAskJobs[request.requestId] = job
            return try {
                runDynamicAsk(request, continuation = verdictJson)
            } finally {
                if (job != null) dynamicAskJobs.remove(request.requestId, job)
            }
        }

        override fun cancelAsk(requestId: String) {
            dynamicAskJobs.remove(requestId)?.cancel()
        }

        override suspend fun worldRead(op: String, argsJson: String): String =
            dynamicWorldRead(op, argsJson)

        override suspend fun publishArtifact(runId: String, requestJson: String): String =
            dynamicPublishArtifact(runId, requestJson)

        override suspend fun markMutating(runId: String, siteId: String, ordinal: Int) {
            attempt { dynamicWorkflowRunner.markMutating(runId, siteId, ordinal) }
        }
    }
    val dynamicWorkflowRunner: DynamicWorkflowRunner by lazy {
        DynamicWorkflowRunner(
            context = context,
            analyzer = workflowAnalyzer,
            host = dynamicWorkflowHost,
            runStore = workflowStore,
            journalStore = workflowJournalStore,
            scope = controllerScope,
        )
    }

    private suspend fun runWorkflowActor(
        input: com.andmx.agent.workflow.WorkflowAgentInput,
    ): com.andmx.agent.workflow.WorkflowAgentResult {
        val convId = workflowStore.runConversationId(input.runId)
        return workspace.runInTaskWorkspace(convId) { executeWorkflowActor(input, convId) }
    }

    private suspend fun executeWorkflowActor(
        input: com.andmx.agent.workflow.WorkflowAgentInput,
        convId: Long,
    ): com.andmx.agent.workflow.WorkflowAgentResult {
        val settings = settingsStore.settings.firstOrNull()
            ?: return com.andmx.agent.workflow.WorkflowAgentResult("settings unavailable")
        val providers = providerStore.providers.firstOrNull().orEmpty()
        val provider = providers.firstOrNull { it.id == settings.activeProviderId && it.enabled }
            ?: providerStore.primary.firstOrNull()
            ?: return com.andmx.agent.workflow.WorkflowAgentResult("no provider")
        val client = TracedLlm(LlmClient(provider, persistence.trackerFor(convId)), ModelCallTrace.Source.WORKFLOW)
        input.onChildSessionStarted?.invoke("wf_actor_${input.activityId}", settings.model)
        val submitSlot = java.util.concurrent.atomic.AtomicReference<String?>(null)
        val tools = actorTools(convId) + listOf(
            com.andmx.agent.workflow.SubmitResultTool(submitSlot),
            com.andmx.agent.workflow.EscalateTool { question, ctx ->
                askWorkflowEscalation(convId, input, question, ctx)
            },
        )
        val systemPrompt = buildString {
            append("You are a workflow actor running inside an AndMX workflow.\n")
            append("Run: ${input.runId} | phase: ${input.phase}")
            input.node?.let { append(" | node: ${it.id}") }
            input.collection?.let { append(" | collection: ${it.collectionId}") }
            append("\nDo not create, amend, or resume workflows — you are inside one.")
            append("\nReturn your result as the final assistant message, or call submit_result for structured output.")
        }
        val engine = AgentEngine(
            tools = tools,
            client = client,
            systemPrompt = systemPrompt,
            approve = { tool, args ->
                if (convId > 0L) {
                    val mode = effectiveExecMode(convId)
                    approvals.approveTool(convId, mode, tool, args)
                } else {
                    ApprovalOutcome.Rejected("Workflow run has no conversation to approve tools")
                }
            },
        )
        var finalText = ""
        var failure: String? = null
        try {
            engine.runTurn(settings, TurnContext(provider, settings.model), input.prompt)
                .collect { ev ->
                    when (ev) {
                        is AgentEvent.Assistant -> finalText = ev.text
                        is AgentEvent.Failed -> failure = ev.message
                        else -> {}
                    }
                }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            failure = e.message
        }
        failure?.let { throw IllegalStateException(it) }
        return com.andmx.agent.workflow.WorkflowAgentResult(
            response = submitSlot.get() ?: finalText,
            sessionId = "wf_actor_${input.activityId}",
            model = settings.model,
        )
    }

    private fun shellQuote(value: String): String =
        "'" + value.replace("'", "'\"'\"'") + "'"

    private suspend fun runDynamicAsk(
        request: DynamicAskRequest,
        continuation: String?,
    ): DynamicAskResult {
        return workspace.runInTaskWorkspace(request.conversationId) { executeDynamicAsk(request, continuation) }
    }

    private suspend fun executeDynamicAsk(request: DynamicAskRequest, continuation: String?): DynamicAskResult {
        val convId = request.conversationId
        val settings = settingsStore.settings.firstOrNull()
            ?: return DynamicAskResult.Fail("settings unavailable")
        val providers = providerStore.providers.firstOrNull().orEmpty()
        val provider = providers.firstOrNull { it.id == settings.activeProviderId && it.enabled }
            ?: providerStore.primary.firstOrNull()
            ?: return DynamicAskResult.Fail("no provider")
        val (client, turnContext) =
            if (com.andmx.agent.multi.SubagentModelCatalog.isInherit(request.subagentModel)) {
                TracedLlm(
                    LlmClient(provider, persistence.trackerFor(convId)),
                    ModelCallTrace.Source.WORKFLOW,
                ) to TurnContext(provider, settings.model)
            } else {
                resolveSubAgentRun(request.subagentModel.orEmpty(), provider, convId)
            }
        val persona = attempt {
            Json.parseToJsonElement(
                request.personaJson ?: dynamicActorPersonas[request.sessionId].orEmpty(),
            ).jsonObject
        }.getOrNull()
        val personaName = persona?.get("name")?.jsonPrimitive?.contentOrNull.orEmpty()
        val personaSystem = persona?.get("system")?.jsonPrimitive?.contentOrNull.orEmpty()
        val submitSlot = java.util.concurrent.atomic.AtomicReference<String?>(null)
        val tools = actorTools(convId).toMutableList().apply {
            if (request.typed || request.schemaJson != null) add(com.andmx.agent.workflow.SubmitResultTool(submitSlot))
            val escalationCount = java.util.concurrent.atomic.AtomicInteger(0)
            add(
                com.andmx.agent.workflow.EscalateTool { question, ctx ->
                    if (escalationCount.incrementAndGet() > com.andmx.agent.workflow.dynamic.MAX_ESCALATIONS_PER_ASK) {
                        return@EscalateTool com.andmx.agent.workflow.dynamic.ESCALATION_BUDGET_EXHAUSTED
                    }
                    escalateDynamicQuestion(request, personaName, question, ctx)
                },
            )
        }
        val systemPrompt = buildString {
            append("You are a dynamic-workflow actor.\n")
            append("Run: ").append(request.runId)
            if (personaName.isNotBlank()) append(" | actor: ").append(personaName)
            append("\nWork on the instructions from the coordinator.")
            if (personaSystem.isNotBlank()) append("\n\n").append(personaSystem)
            if (request.typed) {
                append("\n\nThis is a typed ask. Call submit_result with a JSON value matching the schema.")
                request.schemaJson?.let { append("\nSchema: ").append(it.take(4_000)) }
            } else {
                append("\nReturn the result as your final assistant message.")
            }
            if (!continuation.isNullOrBlank()) {
                append("\n\nA previous submission was rejected. Fix it and submit again.\n")
                append(continuation.take(4_000))
            }
        }
        val engine = AgentEngine(
            tools = tools,
            client = client,
            systemPrompt = systemPrompt,
            maxSteps = 24,
            approve = { tool, args ->
                if (tool.risk == ToolRisk.WRITE || tool.risk == ToolRisk.EXECUTE) {
                    dynamicWorkflowHost.markMutating(request.runId, request.siteId, request.ordinal)
                }
                val mode = effectiveExecMode(convId)
                approvals.approveTool(convId, mode, tool, args)
            },
        )
        loadDynamicActorHistory(request).takeIf { it.isNotEmpty() }?.let(engine::seed)
        var finalText = ""
        var failure: String? = null
        try {
            engine.runTurn(settings, turnContext, request.instructions)
                .collect { ev ->
                    when (ev) {
                        is AgentEvent.Assistant -> finalText = ev.text
                        is AgentEvent.Failed -> failure = ev.message
                        else -> {}
                    }
                }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            failure = e.message
        }
        failure?.let { return DynamicAskResult.Fail(it) }
        saveDynamicActorHistory(request, engine)
        val submitted = submitSlot.get()
        if (submitted != null) return DynamicAskResult.Submit(submitted)
        if (request.typed) return DynamicAskResult.Fail("typed ask ended without submit_result")
        return DynamicAskResult.Text(finalText)
    }

    private suspend fun loadDynamicActorHistory(
        request: DynamicAskRequest,
    ): List<com.andmx.llm.ApiMessage> {
        if (request.sessionId.isBlank()) return emptyList()
        val direct = readActorHistory(request.sessionId)
        if (direct.isNotEmpty()) return direct
        val seed = parseActorSeed(request.seedJson) ?: return emptyList()
        val source = readActorHistory(seed.first)
        if (source.isEmpty() || seed.second <= 0) return emptyList()
        val prefix = com.andmx.agent.workflow.dynamic.DynamicActorHistory.copyPrefix(
            source,
            seed.second,
        )
        if (prefix.isEmpty()) return emptyList()
        val raw = attempt {
            dynamicActorJson.encodeToString(dynamicActorHistorySerializer, prefix)
        }.getOrNull() ?: return emptyList()
        dynamicActorHistoryCache[request.sessionId] = raw
        dynamicActorCounts[request.sessionId] = prefix.size
        attempt { workflowActorStore.save(request.sessionId, request.runId, raw) }
        return prefix
    }

    private suspend fun readActorHistory(sessionId: String): List<com.andmx.llm.ApiMessage> {
        if (sessionId.isBlank()) return emptyList()
        val raw = dynamicActorHistoryCache[sessionId]
            ?: workflowActorStore.load(sessionId)?.also { dynamicActorHistoryCache[sessionId] = it }
            ?: return emptyList()
        return attempt {
            dynamicActorJson.decodeFromString(dynamicActorHistorySerializer, raw)
        }.getOrDefault(emptyList())
    }

    private fun parseActorSeed(seedJson: String?): Pair<String, Int>? {
        if (seedJson.isNullOrBlank() || seedJson == "null") return null
        return attempt {
            val obj = Json.parseToJsonElement(seedJson).jsonObject
            val source = obj["sourceSessionId"]?.jsonPrimitive?.contentOrNull
                ?.takeIf { it.isNotBlank() }
                ?: return null
            source to (obj["messageCount"]?.jsonPrimitive?.contentOrNull?.toIntOrNull() ?: 0)
        }.getOrNull()
    }

    private suspend fun saveDynamicActorHistory(request: DynamicAskRequest, engine: AgentEngine) {
        if (request.sessionId.isBlank()) return
        val snapshot = com.andmx.agent.workflow.dynamic.DynamicActorHistory.snapshot(
            engine.snapshotHistory(),
        )
        if (snapshot.isEmpty()) return
        val raw = attempt {
            dynamicActorJson.encodeToString(dynamicActorHistorySerializer, snapshot)
        }.getOrNull() ?: return
        dynamicActorHistoryCache[request.sessionId] = raw
        dynamicActorCounts[request.sessionId] = snapshot.size
        attempt { workflowActorStore.save(request.sessionId, request.runId, raw) }
    }

    private suspend fun dynamicWorldRead(op: String, argsJson: String): String {
        val args = attempt { Json.parseToJsonElement(argsJson).jsonArray }.getOrDefault(JsonArray(emptyList()))
        fun arg(index: Int): String =
            (args.getOrNull(index) as? JsonPrimitive)?.contentOrNull.orEmpty()
        fun argInt(index: Int, fallback: Int): Int =
            (args.getOrNull(index) as? JsonPrimitive)?.contentOrNull?.toIntOrNull() ?: fallback
        val cwd = access.guestCwd()
        return when (op) {
            "read" -> {
                val path = arg(0).ifBlank { return JsonPrimitive("").toString() }
                JsonPrimitive(access.readText(path, limit = 512 * 1024)).toString()
            }
            "glob" -> {
                val pattern = arg(0).ifBlank { return JsonArray(emptyList()).toString() }
                val matcher = attempt {
                    java.nio.file.FileSystems.getDefault().getPathMatcher("glob:$pattern")
                }.getOrNull()
                val base = access.hostFile(cwd) ?: return JsonArray(emptyList()).toString()
                val rootPath = base.toPath()
                val out = mutableListOf<String>()
                java.nio.file.Files.walk(rootPath).use { stream ->
                    stream.filter { java.nio.file.Files.isRegularFile(it) }
                        .forEach { path ->
                            if (out.size >= 2_000) return@forEach
                            val rel = rootPath.relativize(path).toString().replace('\\', '/')
                            if (matcher == null || matcher.matches(java.nio.file.Paths.get(rel)) ||
                                matcher.matches(path.fileName)
                            ) {
                                out += rel
                            }
                        }
                }
                buildJsonArray { out.sorted().forEach { add(JsonPrimitive(it)) } }.toString()
            }
            "grep" -> {
                val pattern = arg(0)
                if (pattern.isBlank()) return JsonArray(emptyList()).toString()
                val regex = attempt { Regex(pattern) }.getOrElse {
                    throw IllegalArgumentException("invalid grep pattern: ${it.message}")
                }
                val glob = arg(1).takeIf { it.isNotBlank() }
                val matcher = glob?.let {
                    attempt { java.nio.file.FileSystems.getDefault().getPathMatcher("glob:$it") }.getOrNull()
                }
                val base = access.hostFile(cwd) ?: return JsonArray(emptyList()).toString()
                val rootPath = base.toPath()
                val out = mutableListOf<JsonObject>()
                var bytes = 0
                java.nio.file.Files.walk(rootPath).use { stream ->
                    stream.filter { java.nio.file.Files.isRegularFile(it) }.forEach { path ->
                        if (out.size >= 2_000 || bytes > 256 * 1024) return@forEach
                        val rel = rootPath.relativize(path).toString().replace('\\', '/')
                        if (matcher != null && !matcher.matches(java.nio.file.Paths.get(rel)) &&
                            !matcher.matches(path.fileName)
                        ) {
                            return@forEach
                        }
                        if (java.nio.file.Files.size(path) > 512 * 1024) return@forEach
                        val text = attempt { path.toFile().readText() }.getOrNull() ?: return@forEach
                        text.lineSequence().forEachIndexed { index, line ->
                            if (regex.containsMatchIn(line)) {
                                out += buildJsonObject {
                                    put("path", rel)
                                    put("line", index + 1)
                                    put("text", line)
                                }
                                bytes += line.length + rel.length + 24
                            }
                        }
                    }
                }
                buildJsonArray { out.forEach { add(it) } }.toString()
            }
            "git-changed-files" -> {
                val base = arg(0).takeIf { it.isNotBlank() }
                val diff = access.executeShell(
                    if (base == null) "git diff --name-only" else "git diff --name-only ${shellQuote(base)}",
                    cwd = cwd,
                ).stdout
                val untracked = access.executeShell(
                    "git ls-files --others --exclude-standard",
                    cwd = cwd,
                ).stdout
                val paths = (diff.lineSequence() + untracked.lineSequence())
                    .map { it.trim() }
                    .filter { it.isNotBlank() }
                    .distinct()
                    .sorted()
                    .toList()
                buildJsonArray { paths.forEach { add(JsonPrimitive(it)) } }.toString()
            }
            "git-diff" -> {
                val base = arg(0).takeIf { it.isNotBlank() }
                val path = arg(1).takeIf { it.isNotBlank() }
                val cmd = buildString {
                    append("git diff --no-color")
                    if (base != null) append(' ').append(shellQuote(base))
                    if (path != null) append(" -- ").append(shellQuote(path))
                }
                JsonPrimitive(access.executeShell(cmd, cwd = cwd).stdout.take(512 * 1024)).toString()
            }
            "git-status" -> {
                val raw = access.executeShell("git status --porcelain=v1 -b", cwd = cwd)
                if (raw.exitCode != 0) return JsonObject(emptyMap()).toString()
                val lines = raw.stdout.lineSequence().toList()
                val branch = lines.firstOrNull { it.startsWith("## ") }
                    ?.removePrefix("## ")
                    ?.substringBefore("...")
                    ?.substringBefore(' ')
                    ?.takeIf { it.isNotBlank() && !it.startsWith("HEAD") }
                val staged = mutableListOf<String>()
                val unstaged = mutableListOf<String>()
                val untracked = mutableListOf<String>()
                lines.drop(1).forEach { line ->
                    if (line.length < 3) return@forEach
                    val x = line[0]
                    val y = line[1]
                    val path = line.substring(3).trim()
                    when {
                        x == '?' && y == '?' -> untracked += path
                        else -> {
                            if (x != ' ') staged += path
                            if (y != ' ') unstaged += path
                        }
                    }
                }
                buildJsonObject {
                    branch?.let { put("branch", it) }
                    put("clean", staged.isEmpty() && unstaged.isEmpty() && untracked.isEmpty())
                    put("staged", buildJsonArray { staged.forEach { add(JsonPrimitive(it)) } })
                    put("unstaged", buildJsonArray { unstaged.forEach { add(JsonPrimitive(it)) } })
                    put("untracked", buildJsonArray { untracked.forEach { add(JsonPrimitive(it)) } })
                }.toString()
            }
            "git-log" -> {
                val count = argInt(0, 20).coerceIn(1, 100)
                val raw = access.executeShell(
                    "git log -n $count --pretty=format:%H%x1f%s%x1f%an%x1f%aI",
                    cwd = cwd,
                )
                val commits = raw.stdout.lineSequence().mapNotNull { line ->
                    val parts = line.split('\u001f')
                    if (parts.size < 4) null else buildJsonObject {
                        put("hash", parts[0])
                        put("subject", parts[1])
                        put("author", parts[2])
                        put("date", parts[3])
                    }
                }.toList()
                buildJsonArray { commits.forEach { add(it) } }.toString()
            }
            "run" -> {
                val command = arg(0)
                if (command.isBlank()) throw IllegalArgumentException("world.run requires a command")
                val argv = (args.getOrNull(1) as? JsonArray)
                    ?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
                    .orEmpty()
                val full = (listOf(command) + argv).joinToString(" ") { shellQuote(it) }
                val timeout = (args.getOrNull(2) as? JsonObject)
                    ?.get("timeoutMs")?.jsonPrimitive?.contentOrNull?.toLongOrNull()
                val result = kotlinx.coroutines.withTimeoutOrNull(
                    (timeout ?: 120_000L).coerceIn(1_000L, 600_000L),
                ) {
                    access.executeShell(full, cwd = cwd)
                } ?: return buildJsonObject {
                    put("exitCode", 124)
                    put("stdout", "")
                    put("stderr", "world.run timed out")
                }.toString()
                buildJsonObject {
                    put("exitCode", result.exitCode)
                    put("stdout", result.stdout.take(256 * 1024))
                    put("stderr", result.stderr.take(256 * 1024))
                }.toString()
            }
            else -> throw IllegalArgumentException("unsupported world read: $op")
        }
    }

    private suspend fun dynamicPublishArtifact(runId: String, requestJson: String): String {
        val request = attempt { Json.parseToJsonElement(requestJson).jsonObject }.getOrElse {
            throw IllegalArgumentException("invalid artifact request: ${it.message}")
        }
        val id = request["id"]?.jsonPrimitive?.contentOrNull.orEmpty().ifBlank { "artifact" }
        val op = request["op"]?.jsonPrimitive?.contentOrNull.orEmpty().ifBlank { "markdown" }
        val version = request["version"]?.jsonPrimitive?.contentOrNull?.toIntOrNull() ?: 1
        val sourcePath = request["path"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
        val content = request["content"]?.jsonPrimitive?.contentOrNull
            ?: sourcePath?.let { access.readText(it) }
            ?: ""
        val suffix = when (op) {
            "markdown" -> ".md"
            "file" -> sourcePath?.substringAfterLast('.', "")?.takeIf { it.isNotBlank() }?.let { ".$it" } ?: ".bin"
            else -> ".bin"
        }
        val relative = "artifacts/$id-v$version$suffix".replace("..", "_")
        val stored = workflowStore.writeArtifact(runId, relative, content)
        val contentType = when {
            op == "markdown" -> "text/markdown"
            suffix == ".txt" -> "text/plain"
            suffix == ".json" -> "application/json"
            else -> "application/octet-stream"
        }
        return buildJsonObject {
            put("id", id)
            put("kind", op)
            put("version", version)
            put("contentType", contentType)
            put("bytes", content.toByteArray().size)
            put("uri", stored)
            sourcePath?.let { put("sourcePath", it) }
            put("publishedAt", System.currentTimeMillis())
        }.toString()
    }

    private suspend fun escalateDynamicQuestion(
        request: DynamicAskRequest,
        personaName: String,
        question: String,
        context: String,
    ): String {
        val convId = request.conversationId
        val engine = sessions[convId]?.engine
        val turnJob = sessionControl.activeTurnJob(convId)
        val askUser: suspend () -> String = {
            askWorkflowEscalation(
                convId,
                com.andmx.agent.workflow.WorkflowAgentInput(
                    activityId = request.requestId,
                    phase = "dynamic",
                    prompt = request.instructions,
                    runId = request.runId,
                    task = request.instructions,
                ),
                question,
                context,
            )
        }
        if (engine == null || turnJob == null) return askUser()
        val qid = workflowEscalations.mintQuestionId(request.runId)
        val actorRef = "${request.siteId}#${request.ordinal}"
        val actorName = personaName.takeIf { it.isNotEmpty() }
        val normalizedContext = context.trim().takeIf { it.isNotEmpty() }
        val answer = CompletableDeferred<String>()
        workflowEscalations.park(
            com.andmx.agent.workflow.dynamic.PendingWorkflowQuestion(
                qid = qid,
                runId = request.runId,
                actor = actorRef,
                actorName = actorName,
                question = question,
                context = normalizedContext,
                askedAt = System.currentTimeMillis(),
            ),
        ) { answer.complete(it) }
        engine.injectSystemReminder(
            com.andmx.agent.SystemReminder.Source.QUEUED_SYSTEM_NOTIFICATION,
            com.andmx.agent.workflow.dynamic.formatWorkflowEscalationNotification(
                runLabel = request.runId,
                runId = request.runId,
                qid = qid,
                actor = actorName ?: actorRef,
                question = question,
                context = normalizedContext,
            ),
        )
        val turnEnded = CompletableDeferred<Unit>()
        val handle = turnJob.invokeOnCompletion { turnEnded.complete(Unit) }
        return try {
            kotlinx.coroutines.selects.select<String?> {
                answer.onAwait { it }
                turnEnded.onAwait { null }
            } ?: run {
                if (workflowEscalations.withdraw(qid)) askUser() else answer.await()
            }
        } finally {
            handle.dispose()
            workflowEscalations.withdraw(qid)
        }
    }

    private suspend fun askWorkflowEscalation(
        conversationId: Long,
        input: com.andmx.agent.workflow.WorkflowAgentInput,
        question: String,
        context: String,
    ): String {
        val session = sessions[conversationId]
            ?: return com.andmx.agent.workflow.EscalateTool.DEFERRED
        return session.interactionLock.withLock {
            val deferred = sessionControl.beginWorkflowEscalationApproval(session, input.runId, question)
            try {
                notifyIfBackground(conversationId, tr("工作流等待确认"), question)
                val (answers, _) = AskUserQuestionParser.parseAnswersJson(deferred.await())
                answers.values.firstOrNull()?.jsonPrimitive?.contentOrNull
                    ?: com.andmx.agent.workflow.EscalateTool.DEFERRED
            } finally {
                sessionControl.cancelSessionApproval(session)
            }
        }
    }
}
