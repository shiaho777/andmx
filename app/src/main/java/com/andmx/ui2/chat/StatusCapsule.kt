package com.andmx.ui2.chat

import androidx.compose.ui.platform.LocalDensity
import com.andmx.ui2.theme.pressAction
import ui.feice.mochi.shape.MochiRoundedRectangle
import com.andmx.ui2.settings.tr
import com.andmx.ui2.theme.AndMXType
import com.andmx.ui2.theme.Chrome
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.outlined.AccountTree
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Commit
import androidx.compose.material.icons.outlined.Flag
import androidx.compose.material.icons.outlined.RadioButtonUnchecked
import androidx.compose.material.icons.outlined.Timer
import androidx.compose.material3.AssistChip
import androidx.compose.material3.AssistChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.andmx.agent.UpdatePlanTool
import com.andmx.agent.ConversationGoal
import com.andmx.agent.GoalStatus
import com.andmx.agent.workflow.WorkflowRunStatus
import com.andmx.data.WorkflowStore
import com.andmx.ui2.theme.LocalMotion
import com.andmx.ui2.theme.TextAction
import com.andmx.workspace.GitBaseline
import ui.feice.mochi.m3.M3WavyProgressBar

internal fun activeWorkflowRuns(
    runs: List<WorkflowStore.RunListItem>,
): List<WorkflowStore.RunListItem> = runs.filter {
    it.status == WorkflowRunStatus.running || it.status == WorkflowRunStatus.pending
}

@Composable
fun StatusCapsule(
    goal: ConversationGoal,
    onPauseGoal: () -> Unit,
    onResumeGoal: () -> Unit,
    planSteps: List<UpdatePlanTool.PlanStep>,
    workflows: List<WorkflowStore.RunListItem> = emptyList(),
    onOpenWorkflows: () -> Unit = {},
    subAgents: List<SubAgentItem>,
    gitInfo: GitBaseline.GitInfo?,
    contextTokens: Int,
    contextWindow: Int,
    breakdown: List<ChatController.ContextBreakdownItem> = emptyList(),
    onCompress: () -> Unit,
    displayMode: String = "auto",
    turnMetrics: TurnMetrics.Reading? = null,
    compactRunning: Boolean = false,
    compactResult: String? = null,
    modifier: Modifier = Modifier,
    turnNavigation: (@Composable () -> Unit)? = null,
) {
    val hasSteps = planSteps.isNotEmpty()
    val activeWorkflows = activeWorkflowRuns(workflows)
    val runningAgents = subAgents.count { it.state.equals("running", true) || it.state.equals("streaming", true) }
    val doneAgents = subAgents.count { it.state.equals("completed", true) || it.state.equals("done", true) }
    val contextPct = if (contextWindow > 0) (contextTokens.toFloat() / contextWindow).coerceIn(0f, 1f) else 0f

    val hasProgress = goal.hasGoal || hasSteps || activeWorkflows.isNotEmpty() ||
        runningAgents > 0 || gitInfo?.branch?.isNotBlank() == true
    val needsFullWidth = contextPct > 0.85f || activeWorkflows.isNotEmpty() || runningAgents > 0 ||
        (hasSteps && !gitInfo?.branch.isNullOrBlank()) || LocalDensity.current.fontScale > 1.3f
    val anythingToShow = hasProgress || subAgents.isNotEmpty() || contextTokens > 0 || turnMetrics != null
    if (!anythingToShow) {
        if (turnNavigation != null) {
            Box(modifier.fillMaxWidth().padding(horizontal = Chrome.gutter), contentAlignment = Alignment.CenterEnd) {
                turnNavigation()
            }
        }
        return
    }

    // auto 默认收起（用户可手动展开），
    // expanded 强制展开，collapsed 强制收起。
    var expanded by remember(displayMode) { mutableStateOf(displayMode == "expanded") }
    val motion = LocalMotion.current
    val chevronRotation by animateFloatAsState(
        targetValue = if (expanded) 90f else 0f,
        animationSpec = motion.defaultEffects,
        label = "statusChevron",
    )

    Column(
        modifier
            .fillMaxWidth()
            .padding(horizontal = Chrome.gutter),
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Row(
                Modifier.weight(1f).heightIn(min = 40.dp).clip(Chrome.control)
                    .pressAction { expanded = !expanded }
                    .padding(horizontal = 4.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                if (activeWorkflows.isNotEmpty()) {
                    val first = activeWorkflows.first()
                    StatusDot(Icons.Outlined.AccountTree, MaterialTheme.colorScheme.tertiary)
                    Text(
                        first.task.ifBlank { first.runId },
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    Text(
                        first.status.name,
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.75f),
                    )
                    if (activeWorkflows.size > 1) {
                        Text(
                            "+${activeWorkflows.size - 1}",
                            style = MaterialTheme.typography.labelMedium.copy(fontFamily = FontFamily.Monospace),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                } else {
                    val done = planSteps.count { it.status == UpdatePlanTool.StepStatus.COMPLETED }
                    val total = planSteps.size
                    if (goal.hasGoal) StatusDot(Icons.Outlined.Flag, MaterialTheme.colorScheme.tertiary)
                    if (hasSteps) {
                        StatusDot(Icons.Outlined.CheckCircle, MaterialTheme.colorScheme.primary)
                        Text(
                            "$done/$total",
                            style = MaterialTheme.typography.labelMedium.copy(fontFamily = FontFamily.Monospace),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    if (runningAgents > 0) {
                        StatusDot(Icons.Outlined.AccountTree, MaterialTheme.colorScheme.secondary)
                        Text(tr("$runningAgents 代理"),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    val branch = gitInfo?.branch.orEmpty()
                    if (branch.isNotBlank()) {
                        StatusDot(Icons.Outlined.Commit, MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(
                            branch,
                            style = MaterialTheme.typography.labelMedium.copy(fontFamily = FontFamily.Monospace),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false),
                        )
                        if ((gitInfo?.dirtyFileCount ?: 0) > 0) {
                            Text(
                                "●${gitInfo?.dirtyFileCount}",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.error.copy(alpha = 0.85f),
                            )
                        }
                        val ahead = gitInfo?.ahead ?: 0
                        val behind = gitInfo?.behind ?: 0
                        if (ahead > 0 || behind > 0) {
                            Text(
                                (if (ahead > 0) "↑$ahead " else "") + (if (behind > 0) "↓$behind" else ""),
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
                            )
                        }
                    }
                }
                if (!hasProgress) {
                    Text(tr("任务详情"), style = MaterialTheme.typography.labelMedium)
                }
                if (contextPct > 0.85f) {
                    Text(tr("上下文即将用满"), maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.error)
                }
                Icon(
                    Icons.AutoMirrored.Outlined.KeyboardArrowRight,
                    null,
                    Modifier.size(14.dp).rotate(chevronRotation).alpha(0.7f),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (!needsFullWidth) turnNavigation?.invoke()
        }
        if (needsFullWidth && turnNavigation != null) {
            Box(Modifier.align(Alignment.End)) { turnNavigation() }
        }

        AnimatedVisibility(
            visible = expanded,
            enter = motion.riseIn(),
            exit = motion.riseOut(),
        ) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .padding(top = 4.dp)
                    .clip(MochiRoundedRectangle(14.dp))
                    .background(MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.5f))
                    .padding(horizontal = 12.dp, vertical = 10.dp)
                    .heightIn(max = 320.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (activeWorkflows.isNotEmpty()) {
                    WorkflowSection(activeWorkflows, onOpenWorkflows)
                }
                if (goal.hasGoal) GoalSection(goal, onPauseGoal, onResumeGoal)
                if (hasSteps) ProgressSection(planSteps)
                if (subAgents.isNotEmpty()) AgentsSection(runningAgents, doneAgents, subAgents)
                if (gitInfo?.branch?.isNotBlank() == true) GitSection(gitInfo)
                turnMetrics?.let { metrics ->
                    metrics.ttftMs?.let { Text(tr("首字延迟") + " " + TurnMetrics.formatMs(it), style = MaterialTheme.typography.labelSmall) }
                    metrics.tokensPerSecond?.let { Text("本轮平均速度约 ${TurnMetrics.formatTps(it)}", style = MaterialTheme.typography.labelSmall) }
                    metrics.totalTokens?.let { Text("本轮供应商上报 ${TurnMetrics.formatTokens(it)}", style = MaterialTheme.typography.labelSmall) }
                }
                ContextSection(
                    contextTokens,
                    contextWindow,
                    contextPct,
                    breakdown,
                    onCompress,
                    compactRunning,
                    compactResult,
                )
            }
        }
    }
}

@Composable
private fun StatusDot(icon: ImageVector, tint: Color) {
    Icon(icon, null, Modifier.size(13.dp), tint = tint.copy(alpha = 0.85f))
}

@Composable
private fun SectionLabel(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.labelSmall.copy(
            fontWeight = FontWeight.SemiBold,
            letterSpacing = 0.6.sp,
        ),
        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f),
    )
}

@Composable
private fun GoalSection(goal: ConversationGoal, onPause: () -> Unit, onResume: () -> Unit) {
    Column {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Outlined.Flag, null, Modifier.size(13.dp), tint = MaterialTheme.colorScheme.tertiary)
            Spacer(Modifier.width(6.dp))
            SectionLabel(tr("目标"))
            Spacer(Modifier.weight(1f))
            when (goal.status) {
                GoalStatus.ACTIVE -> TextAction(onClick = onPause) { Text(tr("暂停目标")) }
                GoalStatus.PAUSED -> TextAction(onClick = onResume) { Text(tr("继续目标")) }
                else -> Text(goal.status.label, style = MaterialTheme.typography.labelSmall)
            }
        }
        Spacer(Modifier.height(3.dp))
        Text(
            goal.text,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.9f),
        )
        if (goal.goalIteration > 0) {
            Spacer(Modifier.height(3.dp))
            Text(tr("已验证 ${goal.goalIteration} 轮 · ${goal.status.label}"),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
            )
            if (goal.nextAction.isNotBlank() && goal.status == GoalStatus.ACTIVE) {
                Text(tr("下一步：${goal.nextAction}"),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary.copy(alpha = 0.8f),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (goal.tokenBudget > 0) {
            Spacer(Modifier.height(4.dp))
            val used = goal.tokensUsed.toFloat() / goal.tokenBudget.toFloat()
            M3WavyProgressBar(
                progress = used.coerceIn(0f, 1f),
                modifier = Modifier.fillMaxWidth().height(4.dp).clip(MochiRoundedRectangle(2.dp)),
                color = if (goal.isBudgetExhausted) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.tertiary,
                trackColor = MaterialTheme.colorScheme.surfaceVariant,
            )
            Text(
                "${goal.tokensUsed}/${goal.tokenBudget} ${tr("Token")}",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
            )
        }
    }
}

internal data class PlanFocusWindow(
    val before: List<UpdatePlanTool.PlanStep>,
    val visible: List<UpdatePlanTool.PlanStep>,
    val after: List<UpdatePlanTool.PlanStep>,
) {
    val beforeLabel: String?
        get() = when {
            before.isEmpty() -> null
            before.all { it.status == UpdatePlanTool.StepStatus.COMPLETED } ->
                "已完成 ${before.size} 项"
            else -> "前面 ${before.size} 项"
        }

    val afterLabel: String?
        get() = when {
            after.isEmpty() -> null
            after.all { it.status == UpdatePlanTool.StepStatus.PENDING } ->
                "待处理 ${after.size} 项"
            else -> "后面 ${after.size} 项"
        }
}

internal fun planFocusWindow(
    steps: List<UpdatePlanTool.PlanStep>,
    maxVisible: Int = 3,
): PlanFocusWindow {
    if (steps.size <= maxVisible * 2) {
        return PlanFocusWindow(emptyList(), steps, emptyList())
    }
    val anchor = steps.indexOfFirst {
        it.status == UpdatePlanTool.StepStatus.IN_PROGRESS
    }.takeIf { it >= 0 }
        ?: steps.indexOfFirst {
            it.status != UpdatePlanTool.StepStatus.COMPLETED
        }.takeIf { it >= 0 }
        ?: steps.lastIndex
    val start = (anchor - maxVisible / 2).coerceIn(0, steps.size - maxVisible)
    val end = start + maxVisible
    return PlanFocusWindow(
        before = steps.take(start),
        visible = steps.subList(start, end),
        after = steps.drop(end),
    )
}

@Composable
private fun ProgressSection(steps: List<UpdatePlanTool.PlanStep>) {
    val focus = remember(steps) { planFocusWindow(steps) }
    Column {
        SectionLabel(tr("进度"))
        Spacer(Modifier.height(4.dp))
        focus.beforeLabel?.let { label ->
            BucketRow(tr(label))
        }
        focus.visible.forEach { step ->
            Row(
                Modifier.padding(vertical = 2.dp),
                verticalAlignment = Alignment.Top,
            ) {
                when (step.status) {
                    UpdatePlanTool.StepStatus.COMPLETED ->
                        Icon(Icons.Outlined.CheckCircle, null, Modifier.size(14.dp), tint = MaterialTheme.colorScheme.primary)
                    UpdatePlanTool.StepStatus.IN_PROGRESS ->
                        Icon(Icons.Outlined.Timer, null, Modifier.size(14.dp), tint = MaterialTheme.colorScheme.tertiary)
                    else ->
                        Icon(Icons.Outlined.RadioButtonUnchecked, null, Modifier.size(14.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f))
                }
                Spacer(Modifier.width(8.dp))
                Text(
                    step.content,
                    style = MaterialTheme.typography.bodySmall.copy(fontSize = AndMXType.cardMeta.fontSize),
                    color = if (step.status == UpdatePlanTool.StepStatus.COMPLETED) {
                        MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f)
                    } else {
                        MaterialTheme.colorScheme.onSurface.copy(alpha = 0.92f)
                    },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
        focus.afterLabel?.let { label ->
            BucketRow(tr(label))
        }
    }
}

@Composable
private fun BucketRow(label: String) {
    Text(
        label,
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
        modifier = Modifier.padding(vertical = 3.dp),
    )
}

@Composable
private fun AgentsSection(running: Int, done: Int, agents: List<SubAgentItem>) {
    Column {
        SectionLabel("子代理 · $running 运行 / $done 完成")
        Spacer(Modifier.height(4.dp))
        agents.take(6).forEach { a ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier.size(8.dp).clip(MochiRoundedRectangle(4.dp)).background(
                        when {
                            a.state.equals("running", true) || a.state.equals("streaming", true) -> MaterialTheme.colorScheme.tertiary
                            a.state.equals("failed", true) -> MaterialTheme.colorScheme.error
                            else -> MaterialTheme.colorScheme.primary.copy(alpha = 0.6f)
                        },
                    ),
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    a.task.ifBlank { a.id },
                    style = MaterialTheme.typography.bodySmall.copy(fontSize = AndMXType.cardMeta.fontSize),
                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.85f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
        if (agents.size > 6) {
            Text(tr("… 另有 ${agents.size - 6} 个"),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f),
            )
        }
    }
}

@Composable
private fun WorkflowSection(
    workflows: List<WorkflowStore.RunListItem>,
    onOpen: () -> Unit,
) {
    Column(Modifier.pressAction(onClick = onOpen)) {
        SectionLabel(tr("工作流"))
        Spacer(Modifier.height(4.dp))
        workflows.forEach { run ->
            Row(
                Modifier.padding(vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    Icons.Outlined.AccountTree,
                    null,
                    Modifier.size(13.dp),
                    tint = MaterialTheme.colorScheme.tertiary,
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    run.task.ifBlank { run.runId },
                    style = MaterialTheme.typography.bodySmall.copy(fontSize = AndMXType.cardMeta.fontSize),
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    run.status.name,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.75f),
                )
            }
        }
    }
}

@Composable
private fun GitSection(info: GitBaseline.GitInfo) {
    Column {
        SectionLabel("Git")
        Spacer(Modifier.height(4.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Outlined.Commit, null, Modifier.size(13.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.width(6.dp))
            Text(
                info.branch,
                style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                color = MaterialTheme.colorScheme.onSurface,
            )
            Spacer(Modifier.weight(1f))
            if (info.dirtyFileCount > 0) {
                Text(tr("${info.dirtyFileCount} 改动"),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.error.copy(alpha = 0.85f),
                )
            } else {
                Text(tr("干净"), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary.copy(alpha = 0.8f))
            }
        }
        if (info.ahead > 0 || info.behind > 0) {
            Text(
                buildString {
                    if (info.ahead > 0) append("领先 ${info.ahead} 提交")
                    if (info.ahead > 0 && info.behind > 0) append(" · ")
                    if (info.behind > 0) append("落后 ${info.behind} 提交")
                },
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
            )
        }
    }
}

@Composable
private fun ContextSection(
    tokens: Int,
    window: Int,
    pct: Float,
    breakdown: List<ChatController.ContextBreakdownItem>,
    onCompress: () -> Unit,
    compactRunning: Boolean,
    compactResult: String?,
) {
    Column {
        Row(verticalAlignment = Alignment.CenterVertically) {
            SectionLabel("估算上下文")
            Spacer(Modifier.weight(1f))
            Text(
                "${formatTokens(tokens)} / ${formatTokens(window)}",
                style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.75f),
            )
        }
        Spacer(Modifier.height(4.dp))
        M3WavyProgressBar(
            progress = pct,
            modifier = Modifier.fillMaxWidth().height(4.dp).clip(MochiRoundedRectangle(2.dp)),
            color = when {
                pct > 0.85f -> MaterialTheme.colorScheme.error
                pct > 0.6f -> MaterialTheme.colorScheme.tertiary
                else -> MaterialTheme.colorScheme.primary.copy(alpha = 0.7f)
            },
            trackColor = MaterialTheme.colorScheme.surfaceVariant,
        )
        if (breakdown.isNotEmpty()) {
            Spacer(Modifier.height(8.dp))
            Text(tr("上下文来源"),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
            )
            Spacer(Modifier.height(4.dp))
            breakdown.forEach { item ->
                Row(
                    Modifier.fillMaxWidth().padding(vertical = 1.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        item.label,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.width(88.dp),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    M3WavyProgressBar(
                        progress = item.percent.toFloat().coerceIn(0f, 1f),
                        modifier = Modifier.weight(1f).height(3.dp).clip(MochiRoundedRectangle(2.dp)),
                        color = MaterialTheme.colorScheme.secondary.copy(alpha = 0.7f),
                        trackColor = MaterialTheme.colorScheme.surfaceVariant,
                    )
                    Text(
                        "${(item.percent * 100).toInt()}%",
                        style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.75f),
                        modifier = Modifier.width(38.dp),
                        textAlign = androidx.compose.ui.text.style.TextAlign.End,
                    )
                }
            }
        }
        Spacer(Modifier.height(6.dp))
        if (!compactRunning && !compactResult.isNullOrBlank()) {
            Text(
                compactResult,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Spacer(Modifier.height(6.dp))
        }
        AssistChip(
            onClick = onCompress,
            enabled = !compactRunning,
            label = {
                Text(
                    if (compactRunning) tr("正在压缩上下文") else tr("压缩上下文"),
                    style = MaterialTheme.typography.labelSmall,
                )
            },
            leadingIcon = { Icon(Icons.Outlined.Timer, null, Modifier.size(14.dp)) },
            colors = AssistChipDefaults.assistChipColors(),
        )
    }
}

@Composable
fun CompactMarkerRow(text: String) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = Chrome.gutter, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier
                .weight(1f)
                .height(1.dp)
                .background(MaterialTheme.colorScheme.outline.copy(alpha = 0.35f)),
        )
        Text(
            text,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 10.dp).widthIn(max = 280.dp),
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        Box(
            Modifier
                .weight(1f)
                .height(1.dp)
                .background(MaterialTheme.colorScheme.outline.copy(alpha = 0.35f)),
        )
    }
}

private fun formatTokens(n: Int): String = when {
    n >= 1000 -> "%.1fk".format(n / 1000f)
    else -> n.toString()
}
