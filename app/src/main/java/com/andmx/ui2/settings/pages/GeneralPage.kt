package com.andmx.ui2.settings.pages

import com.andmx.android.Capacity
import com.andmx.android.Workbench
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.ui.graphics.Color
import com.andmx.ui2.theme.Chrome
import com.andmx.ui2.settings.tr

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.andmx.settings.ProviderSettings
import com.andmx.settings.SettingsStore
import com.andmx.ui2.settings.SegmentedRow
import com.andmx.ui2.settings.SettingsPanel
import com.andmx.ui2.settings.StackedSettingRow
import com.andmx.ui2.settings.SwitchRow
import com.andmx.ui2.settings.backAppBar
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GeneralPage(onBack: () -> Unit) {
    val context = LocalContext.current
    val store = remember { SettingsStore(context) }
    val s by store.settings.collectAsState(initial = ProviderSettings())
    val scope = rememberCoroutineScope()
    fun save(u: ProviderSettings) {
        scope.launch { store.update(u) }
    }
    val localeValue = when (s.locale) {
        "zh", "zh-CN" -> "zh-CN"
        "en", "en-US" -> "en-US"
        else -> "system"
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        contentColor = MaterialTheme.colorScheme.onSurface,
        topBar = { backAppBar(tr("常规"), onBack) },
    ) { padding ->
        Column(
            Modifier
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp)
                .padding(bottom = 40.dp),
        ) {
            SettingsPanel(tr("语言")) {
                StackedSettingRow(
                    title = tr("界面语言"),
                    description = tr("选择应用 UI 的显示语言。"),
                ) {
                    SegmentedRow(
                        options = listOf(
                            "system" to tr("系统默认"),
                            "zh-CN" to tr("中文简体"),
                            "en-US" to "English",
                        ),
                        selected = localeValue,
                        onSelect = { save(s.copy(locale = it)) },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }

            val options = Workbench.read()
            SettingsPanel("移动工作台") {
                SwitchRow(
                    title = "精简模式",
                    description = "隐藏技能、插件、扩展入口和语音按钮，收起相关搜索与提示。保留配置，已启动的任务与审批仍可处理。",
                    checked = options.slim,
                    onCheckedChange = { Workbench.update(context, options.copy(slim = it)) },
                )
                if (!options.slim) SwitchRow(
                    title = "优先离线语音",
                    description = "模型就绪后使用本机 Whisper 分段预览，录音结束后再转写全文。",
                    checked = options.offlineVoice,
                    onCheckedChange = { Workbench.update(context, options.copy(offlineVoice = it)) },
                )
                val budget = options.effective
                StackedSettingRow(
                    title = "资源用量 · ${budget.label}",
                    description = "${options.reason}。缓存会话上限 ${budget.sessions}，索引上限 ${options.fileLimit(s.indexFileLimit)} 个文件，最多 ${budget.tools} 个工具并行。下次调度和索引时生效，活动任务不会被清理。",
                ) {
                    SegmentedRow(
                        options = listOf("auto" to "自动") + Capacity.entries.map { it.name to it.label },
                        selected = options.manual?.name ?: "auto",
                        onSelect = { id -> Workbench.update(context, options.copy(manual = Capacity.entries.find { it.name == id })) },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }

            SettingsPanel(tr("回复语言")) {
                OutlinedTextField(
                    value = s.replyLanguage,
                    onValueChange = { save(s.copy(replyLanguage = it.take(64))) },
                    label = { Text(tr("模型回复语言")) },
                    shape = Chrome.inset,
                    colors = OutlinedTextFieldDefaults.colors(
                        unfocusedBorderColor = Color.Transparent,
                        focusedBorderColor = MaterialTheme.colorScheme.primary.copy(alpha = .55f),
                    ),
                    placeholder = { Text(tr("留空时由模型根据对话决定")) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            }

            SettingsPanel(tr("消息流")) {
                SwitchRow(
                    title = tr("显示思考过程"),
                    description = tr("在消息流中展示完整的模型思考内容；关闭时每轮仍展示第一次思考。"),
                    checked = s.showReasoning,
                    onCheckedChange = { save(s.copy(showReasoning = it)) },
                )
                PanelDivider()
                SwitchRow(
                    title = tr("显示待办"),
                    description = tr("在消息流中展示 Todo 工具卡片。"),
                    checked = s.showTodos,
                    onCheckedChange = { save(s.copy(showTodos = it)) },
                )
                PanelDivider()
                SwitchRow(
                    title = tr("分组探索工具"),
                    description = tr("将连续的读取和搜索工具聚合为 Explore 分组。"),
                    checked = s.toolGroupingExplore,
                    onCheckedChange = { save(s.copy(toolGroupingExplore = it)) },
                )
                PanelDivider()
                SwitchRow(
                    title = tr("分组终端命令"),
                    description = tr("将连续的非只读 Shell 命令聚合为 Terminal 分组。"),
                    checked = s.toolGroupingTerminal,
                    onCheckedChange = { save(s.copy(toolGroupingTerminal = it)) },
                )
                PanelDivider()
                SwitchRow(
                    title = tr("分组文件更改"),
                    description = tr("将连续的 Write、Edit 和 ApplyPatch 调用聚合为 Changes 分组。"),
                    checked = s.toolGroupingChanges,
                    onCheckedChange = { save(s.copy(toolGroupingChanges = it)) },
                )
                PanelDivider()
                SwitchRow(
                    title = tr("提问自动继续"),
                    description = tr("开启后，Agent 提问 5 分钟未回答会自动继续；关闭后，当前和后续提问会一直等待你的回答。"),
                    checked = s.askAutoResolve,
                    onCheckedChange = { save(s.copy(askAutoResolve = it)) },
                )
                PanelDivider()
                StackedSettingRow(
                    title = tr("交互行为"),
                    description = tr("在 ZCode 运行时将后续操作加入队列，或引导至下一轮工具调用后运行。"),
                ) {
                    SegmentedRow(
                        options = listOf(
                            "queue" to tr("队列"),
                            "guide" to tr("引导"),
                        ),
                        selected = s.interactionBehavior,
                        onSelect = { save(s.copy(interactionBehavior = it)) },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                PanelDivider()
                StackedSettingRow(
                    title = tr("状态面板展开策略"),
                    description = tr("对话底部状态胶囊与面板的展开方式。"),
                ) {
                    SegmentedRow(
                        options = listOf(
                            "auto" to tr("自动展开"),
                            "expanded" to tr("始终展开"),
                            "collapsed" to tr("始终收起"),
                        ),
                        selected = s.summaryPanelDisplayMode,
                        onSelect = { save(s.copy(summaryPanelDisplayMode = it)) },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }

            SettingsPanel(tr("动态工作流")) {
                SwitchRow(
                    title = tr("启用动态工作流工具"),
                    description = tr("开放 CreateWorkflow、AmendWorkflow、EvalWorkflowSnippet 等 11 个工作流工具。实验能力：脚本在设备内的 WebView 沙箱执行；切换后空闲会话会重建工具面。"),
                    checked = s.dynamicWorkflowToolsEnabled,
                    onCheckedChange = { save(s.copy(dynamicWorkflowToolsEnabled = it)) },
                )
            }

            SettingsPanel(tr("通知")) {
                SwitchRow(
                    title = tr("任务通知"),
                    description = tr("任务完成、失败或需要确认时发送系统通知。"),
                    checked = s.notification,
                    onCheckedChange = { save(s.copy(notification = it)) },
                )
                PanelDivider()
                SwitchRow(
                    title = tr("通知声音"),
                    description = tr("通知开启后，可单独关闭任务通知提示音。"),
                    checked = s.notificationSound,
                    onCheckedChange = { save(s.copy(notificationSound = it)) },
                    enabled = s.notification,
                )
            }

            SettingsPanel(tr("终端")) {
                StackedSettingRow(
                    title = tr("终端字体"),
                    description = tr("留空时自动探测系统终端配置；填写后作为 ZCode 终端的字体覆盖。"),
                ) {
                    OutlinedTextField(
                        value = s.terminalFontFamily,
                        onValueChange = { save(s.copy(terminalFontFamily = it)) },
                        placeholder = { Text(tr("留空自动继承，例如 MesloLGS NF, monospace")) },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                    )
                }
            }

            SettingsPanel(tr("任务管理")) {
                SwitchRow(
                    title = tr("自动归档旧任务"),
                    description = tr("定时扫描最近打开过的工作区，将已完成、无未读、未置顶且超过保留期的任务自动归档。"),
                    checked = s.taskAutoArchive,
                    onCheckedChange = { save(s.copy(taskAutoArchive = it)) },
                )
                PanelDivider()
                StackedSettingRow(
                    title = tr("归档保留时长"),
                    description = tr("任务最后更新时间早于该时长后，才会进入自动归档候选。"),
                ) {
                    SegmentedRow(
                        options = listOf(
                            "3" to tr("3 天后归档"),
                            "7" to tr("7 天后归档"),
                            "14" to tr("14 天后归档"),
                            "30" to tr("30 天后归档"),
                        ),
                        selected = s.taskAutoArchiveDays.toString(),
                        enabled = s.taskAutoArchive,
                        onSelect = { save(s.copy(taskAutoArchiveDays = it.toInt())) },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                PanelDivider()
                StackedSettingRow(
                    title = tr("闲时窗口"),
                    description = tr("OffPeak 任务排入每日该时刻启动的闲时窗口（本地时间）。"),
                ) {
                    SegmentedRow(
                        options = listOf(
                            "0" to "0:00",
                            "2" to "2:00",
                            "4" to "4:00",
                            "6" to "6:00",
                            "22" to "22:00",
                        ),
                        selected = s.offPeakStartHour.toString(),
                        onSelect = { save(s.copy(offPeakStartHour = it.toInt())) },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }

            SettingsPanel(tr("输出风格")) {
                Text(tr("写进动态系统提示。名称为空时用 custom。正文为空则不注入。"),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(bottom = 8.dp),
                )
                OutlinedTextField(
                    value = s.outputStyleName,
                    onValueChange = { save(s.copy(outputStyleName = it)) },
                    placeholder = { Text(tr("风格名称")) },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                )
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = s.outputStylePrompt,
                    onValueChange = { save(s.copy(outputStylePrompt = it)) },
                    placeholder = { Text(tr("风格要求")) },
                    modifier = Modifier.fillMaxWidth(),
                    minLines = 3,
                )
            }

            SettingsPanel(tr("自定义指令")) {
                Text(tr("追加到系统提示的额外指令，会在所有新任务中生效。"),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(bottom = 8.dp),
                )
                OutlinedTextField(
                    value = s.customInstructions,
                    onValueChange = { save(s.copy(customInstructions = it)) },
                    placeholder = { Text(tr("追加到系统提示的额外指令…")) },
                    modifier = Modifier.fillMaxWidth(),
                    minLines = 3,
                )
            }

            ApprovalRulesSection()
        }
    }
}

/**
 * 「始终允许本项目」持久规则管理（ZCode allowForProject 对齐）：
 * 展示当前项目的已授权规则，可单独移除或全部清空。
 */
@Composable
private fun ApprovalRulesSection() {
    val context = LocalContext.current
    val store = remember { com.andmx.agent.ApprovalRuleStore(context) }
    val rules by store.rules.collectAsState()
    val scope = rememberCoroutineScope()
    val projectKey = remember {
        com.andmx.agent.ApprovalRuleStore.projectKeyOf(
            com.andmx.workspace.ProjectManager(context).hostPath.value,
        )
    }
    val current = rules[projectKey].orEmpty()
    if (current.isEmpty()) return

    SettingsPanel(tr("项目权限规则")) {
        Text(tr("本项目内的持久规则：始终允许 / 每次询问 / 始终拒绝。移除后对应操作回到按模式判定。"),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(bottom = 8.dp),
        )
        val grouped = current.groupBy { it.behavior }
        listOf(
            com.andmx.agent.ApprovalRuleStore.RuleBehavior.ALLOW to tr("始终允许"),
            com.andmx.agent.ApprovalRuleStore.RuleBehavior.ASK to tr("每次询问"),
            com.andmx.agent.ApprovalRuleStore.RuleBehavior.DENY to tr("始终拒绝"),
        ).forEach { (behavior, label) ->
            grouped[behavior].orEmpty().sortedBy { it.display }.forEach { rule ->
                StackedSettingRow(
                    title = rule.display,
                    description = "${rule.toolCanonical} · $label",
                ) {
                    androidx.compose.material3.TextButton(
                        onClick = { scope.launch { store.remove(projectKey, rule) } },
                    ) {
                        Text(tr("移除"))
                    }
                }
                PanelDivider()
            }
        }
        androidx.compose.material3.TextButton(
            onClick = { scope.launch { store.clear(projectKey) } },
        ) {
            Text(tr("清除本项目全部规则"), color = MaterialTheme.colorScheme.error)
        }
    }
}


@Composable
private fun PanelDivider() {
    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = .45f))
}
