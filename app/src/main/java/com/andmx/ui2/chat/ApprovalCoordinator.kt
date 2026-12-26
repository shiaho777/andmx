package com.andmx.ui2.chat

import android.content.Context
import com.andmx.agent.ApprovalOutcome
import com.andmx.agent.Tool
import com.andmx.agent.attempt
import com.andmx.agent.hooks.HookSystem
import com.andmx.ui2.settings.tr
import com.andmx.workspace.ProjectManager
import com.andmx.workspace.WorkspaceAccess
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonPrimitive

internal class ApprovalCoordinator(
    private val context: Context,
    private val controllerScope: CoroutineScope,
    private val sessionControl: SessionControl,
    private val projectManager: ProjectManager,
    private val access: WorkspaceAccess,
    private val effectiveExecMode: (Long) -> ExecMode,
    private val notifyIfBackground: suspend (Long, String, String) -> Unit,
    private val hooks: () -> HookSystem,
) {
    private val sessions get() = sessionControl.sessions
    private val hookSystem get() = hooks()
    val approvalRuleStore = com.andmx.agent.ApprovalRuleStore(context)
    /**
     * 带作用域的审批：本会话允许/拒绝会为该会话登记一条 grant/deny 规则，
     * 后续相同 (tool, key) 的请求不再弹窗；PROJECT_ALLOW 额外写入持久存储，跨会话生效。
     */
    fun resolveApproval(
        request: ApprovalRequest,
        allow: Boolean,
        scope: ApprovalScope = ApprovalScope.ONCE,
        suggestion: com.andmx.agent.permission.PermissionSuggestion? = null,
    ): Boolean {
        if (suggestion != null && (suggestion !in request.suggestions || request.projectKey == null)) return false
        return sessionControl.resolveApprovalScoped(
            request,
            allow,
            scope,
            persistProjectRule = { toolCanonical, ruleKey, behavior ->
                request.projectKey?.let { approvalRuleStore.add(it, toolCanonical, ruleKey, behavior) }
            },
            persistGrants = { persistPermissionGrants(it) },
            onAcceptedSuggestion = suggestion?.let {
                {
                    approvalRuleStore.add(
                        requireNotNull(request.projectKey),
                        it.toolCanonical,
                        it.ruleKey,
                        com.andmx.agent.ApprovalRuleStore.RuleBehavior.ALLOW,
                    )
                }
            },
        )
    }

    /** 当前项目键（本地 hostPath / 远程 workspaceUri），持久规则按此隔离。 */
    fun projectKey(): String =
        com.andmx.agent.ApprovalRuleStore.projectKeyOf(projectManager.hostPath.value)

    fun resolveUserQuestion(request: ApprovalRequest, answersJson: String) =
        sessionControl.resolveUserQuestion(request, answersJson)

    suspend fun restorePermissionGrants(conversationId: Long): com.andmx.agent.permission.PermissionService {
        val service = com.andmx.agent.permission.PermissionService()
        val raw = attempt {
            com.andmx.data.AndmxDatabase.get(context).dao()
                .getConversation(conversationId)?.permissionGrantsJson.orEmpty()
        }.getOrDefault("")
        service.restoreSessionGrants(com.andmx.agent.permission.PermissionGrantsCodec.decode(raw))
        return service
    }

    private fun persistPermissionGrants(conversationId: Long) {
        val session = sessions[conversationId] ?: return
        val json = com.andmx.agent.permission.PermissionGrantsCodec.encode(
            session.permissions.sessionGrants(),
        )
        controllerScope.launch {
            attempt {
                com.andmx.data.AndmxDatabase.get(context).dao()
                    .setPermissionGrants(conversationId, json)
            }
        }
    }

    suspend fun approveTool(
        conversationId: Long,
        mode: ExecMode,
        tool: Tool,
        args: JsonObject,
    ): ApprovalOutcome = approveToolWith(
        conversationId = conversationId,
        collaboration = mode.collaboration,
        labelMode = mode,
        tool = tool,
        args = args,
    )

    /**
     * 子代理/工作流 actor 的审批入口：显式 permissionMode 覆盖父会话模式，
     * 但父会话处于 Plan 时始终强制 Plan，避免子代理绕过只读约束。
     */
    suspend fun approveSubagentTool(
        conversationId: Long,
        permissionMode: String,
        tool: Tool,
        args: JsonObject,
    ): ApprovalOutcome {
        val parentMode = effectiveExecMode(conversationId)
        val parentPlan = parentMode.collaboration == com.andmx.agent.permission.CollaborationMode.PLAN
        val declared = com.andmx.agent.permission.CollaborationMode.fromSubagentPermissionMode(permissionMode)
        val collaboration = when {
            parentPlan -> com.andmx.agent.permission.CollaborationMode.PLAN
            declared != null -> declared
            else -> parentMode.collaboration
        }
        val labelMode = when (collaboration) {
            com.andmx.agent.permission.CollaborationMode.PLAN -> ExecMode.PLAN
            com.andmx.agent.permission.CollaborationMode.EDIT -> ExecMode.EDIT
            com.andmx.agent.permission.CollaborationMode.AUTO -> ExecMode.AUTO
            com.andmx.agent.permission.CollaborationMode.YOLO -> ExecMode.YOLO
            com.andmx.agent.permission.CollaborationMode.GUARDED -> ExecMode.GUARDED
            com.andmx.agent.permission.CollaborationMode.BUILD -> ExecMode.BUILD
        }
        return approveToolWith(
            conversationId = conversationId,
            collaboration = collaboration,
            labelMode = labelMode,
            tool = tool,
            args = args,
            denyPrompts = permissionMode == "dontAsk" && !parentPlan,
        )
    }

    private suspend fun approveToolWith(
        conversationId: Long,
        collaboration: com.andmx.agent.permission.CollaborationMode,
        labelMode: ExecMode,
        tool: Tool,
        args: JsonObject,
        denyPrompts: Boolean = false,
    ): ApprovalOutcome {
        val planActive = collaboration == com.andmx.agent.permission.CollaborationMode.PLAN
        var capability = com.andmx.agent.permission.PermissionToolCapability(
            userApprovalRule = tool.userApprovalRule,
            allowedInPlanMode = tool.allowedInPlanMode,
            alwaysAsk = tool.alwaysAsk,
            readOnly = tool.readOnly,
            destructive = tool.destructive,
            requiresUserInteraction = tool.requiresUserInteraction,
            sideEffectScope = tool.sideEffectScope,
            riskLevel = tool.riskLevel,
            needsApproval = tool.needsApproval,
            permissionName = tool.permissionName,
        )
        if (com.andmx.agent.BashReadonlyPolicy.isShellTool(tool.name)) {
            capability = com.andmx.agent.permission.bashRuntimeCapability(
                args["command"]?.jsonPrimitive?.content,
                capability,
                collaboration,
            )
        }
        val command = args["command"]?.jsonPrimitive?.content
        val grantRules = if (tool.name == "Bash" && command != null) {
            sessionControl.bashGrantRules(conversationId, command)
        } else {
            emptyList()
        }
        val project = projectKey()
        val rules = approvalRuleStore.ruleset(project).let { it.copy(allow = it.allow + grantRules) }
        val decision = (sessions[conversationId]?.permissions ?: com.andmx.agent.permission.PermissionService()).checkPermission(
            com.andmx.agent.permission.PermissionContext(
                toolName = tool.name,
                input = args,
                riskLevel = capability.riskLevel ?: tool.riskLevel,
                mode = collaboration,
                planEnabled = planActive,
                workingDirectory = access.guestCwd(),
            ),
            capability,
            rules,
        )
        return when {
            decision.decision == "allow" -> ApprovalOutcome.AllowedOnce
            decision.decision == "deny" -> ApprovalOutcome.Rejected(decision.reason)
            denyPrompts -> ApprovalOutcome.Rejected("Subagent permission mode dontAsk denies prompts")
            tool.name == "ExitPlanMode" && decision.ruleId == "tool.userInteraction" ->
                ApprovalOutcome.AllowedOnce
            else -> sessions[conversationId]?.interactionLock?.withLock {
                prompt(conversationId, tool, args, labelMode, decision.reason, project)
            } ?: ApprovalOutcome.Unavailable(tr("会话不可用"))
        }
    }

    private suspend fun prompt(
        conversationId: Long,
        tool: Tool,
        args: JsonObject,
        mode: ExecMode,
        reason: String? = null,
        projectKey: String,
    ): ApprovalOutcome = sessionControl.prompt(
        conversationId = conversationId,
        tool = tool,
        args = com.andmx.agent.DeviceInputPrivacy.safe(tool.name, args),
        mode = mode,
        reason = reason,
        projectKey = projectKey,
        notify = { id, title, body -> notifyIfBackground(id, title, body) },
        launchPermissionHook = { toolName, toolArgs ->
            if (hookSystem.hasHooksFor(com.andmx.agent.hooks.HookSystem.HookEvent.PERMISSION_REQUEST)) {
                controllerScope.launch(com.andmx.workspace.LocalWorktree.inherit()) {
                    attempt {
                        hookSystem.runEvent(
                            com.andmx.agent.hooks.HookSystem.HookEvent.PERMISSION_REQUEST,
                            com.andmx.agent.hooks.HookSystem.HookContext(
                                toolName = toolName,
                                toolArgs = toolArgs,
                            ),
                        )
                    }
                }
            }
        },
    )
}
