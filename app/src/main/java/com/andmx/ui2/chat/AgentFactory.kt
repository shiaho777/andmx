package com.andmx.ui2.chat

import com.andmx.agent.AgentEngine
import com.andmx.agent.AndroidUsePolicy
import com.andmx.agent.GoalToolState
import com.andmx.agent.ModelCallTrace
import com.andmx.agent.Tool
import com.andmx.agent.TracedLlm
import com.andmx.agent.TurnContext
import com.andmx.agent.WebFetchPolicy
import com.andmx.agent.attempt
import com.andmx.agent.hooks.HookSystem
import com.andmx.agent.multi.SubAgentOrchestrator
import com.andmx.agent.runtime.PlanModeState
import com.andmx.agent.runtime.TodoState
import com.andmx.llm.LlmClient
import com.andmx.llm.provider.ProviderDefinition
import com.andmx.settings.ProviderSettings
import com.andmx.workspace.WorkspaceAccess

internal class AgentFactory(
    private val sessionControl: SessionControl,
    private val effectiveExecMode: (Long) -> ExecMode,
    private val access: WorkspaceAccess,
    private val approvals: ApprovalCoordinator,
    private val persistence: ConversationPersistence,
    private val contexts: ContextManager,
    private val runtimeTools: () -> List<Tool>,
    private val injectUserMessage: (Long, String) -> Unit,
    private val resolveSubAgentRun: suspend (String, ProviderDefinition, Long) -> Pair<com.andmx.llm.LlmApi, TurnContext>,
) {
    fun create(
        conversationId: Long,
        provider: ProviderDefinition,
        settings: ProviderSettings,
        tools: List<Tool>,
        goalState: GoalToolState,
        todoState: TodoState,
        planModeState: PlanModeState,
        hookSystem: HookSystem,
        toolSearchRegistry: com.andmx.agent.ToolSearchRegistry,
        systemBlocks: List<String>,
        metaUser: String,
    ): AgentEngine {
        val client = TracedLlm(LlmClient(provider, persistence.trackerFor(conversationId)), ModelCallTrace.Source.MAIN)
        val engine = AgentEngine(
            tools = tools,
            client = client,
            systemPromptBlocks = systemBlocks,
            hooks = hookSystem,
            goalState = goalState,
            readFileState = sessionControl.readFileStates.getOrPut(conversationId) { com.andmx.agent.ReadFileState() },
            shellEnvProvider = { access.guestCwd() },
            planFileReminderProvider = { persistence.planFileReminderBody(conversationId) },
            approve = { tool, args ->
                val liveMode = effectiveExecMode(conversationId)
                approvals.approveTool(conversationId, liveMode, tool, args)
            },
            hiddenTools = {
                com.andmx.agent.TurnToolGate.hidden(
                    automation = sessionControl.automationTurnIds.contains(conversationId),
                    offPeak = sessionControl.offPeakTurnIds.contains(conversationId),
                ) + (if (WebFetchPolicy.browserEnabled) emptySet() else WebFetchPolicy.toolNames) +
                    (if (AndroidUsePolicy.enabled) emptySet() else setOf(AndroidUsePolicy.TOOL))
            },
            sessionEvents = { type, payload ->
                val trace = persistence.sessionTraces.computeIfAbsent(conversationId) {
                    java.util.UUID.randomUUID().toString()
                }
                persistence.sessionEventStore.append(conversationId, trace, type, payload)
            },
            toolSearch = toolSearchRegistry,
            runtimeTools = runtimeTools,
        )
        engine.addTools(toolSearchRegistry.controlTools())
        engine.installReadProgram()
        engine.setMetaUserContext(metaUser)
        engine.setTodoItemsProvider { contexts.todoItemsJson(todoState) }
        engine.setPlanModeProvider {
            (sessionControl.sessions[conversationId]?.approvalMode ?: planModeState.mode).collaboration ==
                com.andmx.agent.permission.CollaborationMode.PLAN
        }
        return engine
    }

    fun attachSubagents(
        conversationId: Long,
        engine: AgentEngine,
        provider: ProviderDefinition,
        settings: ProviderSettings,
        toolSearchRegistry: com.andmx.agent.ToolSearchRegistry,
        dynamicWorkflowEnabled: Boolean,
        delegateTools: (SubAgentOrchestrator, Long) -> List<Tool>,
        toolsFactory: () -> List<Tool>,
    ): SubAgentOrchestrator {
        val client = TracedLlm(LlmClient(provider, persistence.trackerFor(conversationId)), ModelCallTrace.Source.SUBAGENT)
        val orch = SubAgentOrchestrator(
            toolsFactory = { toolsFactory().filterNot { it.name in delegationTools } },
            settings = settings,
            client = client,
            turnProvider = { TurnContext(provider, settings.model) },
            parentHistoryProvider = { engine.snapshotHistory() },
            taskNotes = engine::notesForTurn,

            resolveRun = { modelSpec ->
                resolveSubAgentRun(modelSpec, provider, conversationId)
            },
            agentsMdProvider = {
                attempt { access.loadAgentsMdFragment() }.getOrDefault("")
            },
            coordinatorMessageSink = { fromId, msg ->
                injectUserMessage(
                    conversationId,
                    "<agent-message from=\"${escXmlAttr(fromId)}\">$msg</agent-message>",
                )
            },
            dynamicWorkflowEnabled = dynamicWorkflowEnabled,
            approveTool = { permissionMode, tool, args ->
                approvals.approveSubagentTool(conversationId, permissionMode, tool, args)
            },
            toolSearch = toolSearchRegistry,
        )
        engine.addTools(listOf(orch.createSubAgentTool(), orch.createMultiAgentTool()) + delegateTools(orch, conversationId))
        return orch
    }

    private val delegationTools = setOf("spawn_agent", "Agent", "multi_agent", "Task", "TaskOutput", "TaskStop")

    private fun escXmlAttr(s: String): String =
        s.replace("&", "&amp;").replace("\"", "&quot;").replace("<", "&lt;").replace(">", "&gt;")
}
