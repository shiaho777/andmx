package com.andmx.ui2.settings.pages

import androidx.compose.foundation.layout.heightIn
import androidx.compose.animation.AnimatedVisibility
import com.andmx.ui2.theme.LocalMotion
import com.andmx.ui2.theme.TextAction
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.KeyboardArrowUp
import androidx.compose.material3.Icon
import com.andmx.android.Capacity
import com.andmx.android.Workbench
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import com.andmx.ui2.settings.SettingsPage
import com.andmx.ui2.settings.SettingsLink
import com.andmx.ui2.settings.SettingsScaffold
import com.andmx.ui2.settings.tr
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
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
import com.andmx.ui2.settings.ExpandableSettingsPanel
import com.andmx.ui2.settings.SettingsPanel
import com.andmx.ui2.settings.StackedSettingRow
import com.andmx.ui2.settings.SwitchRow
import com.andmx.ui2.settings.backAppBar
import kotlinx.coroutines.launch
import com.andmx.ui2.theme.TextAction

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GeneralPage(onBack: () -> Unit, open: (SettingsPage) -> Unit) {
    val context = LocalContext.current
    val store = remember { SettingsStore(context) }
    val s = store.settings.collectAsState(initial = null).value ?: return
    val scope = rememberCoroutineScope()
    fun save(change: (ProviderSettings) -> ProviderSettings) {
        scope.launch { store.update(change) }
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
                        onSelect = { value -> save { it.copy(locale = value) } },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }

            val options = Workbench.read()
            ExpandableSettingsPanel("移动工作台") {
                SwitchRow(
                    title = "精简模式",
                    description = "隐藏技能、插件和语音入口，保留已有配置。进行中的任务和审批仍可处理。",
                    checked = options.slim,
                    onCheckedChange = { Workbench.update(context, options.copy(slim = it)) },
                )
                AdvancedSettings {
                    if (!options.slim) SwitchRow(
                        title = "优先离线语音",
                        description = "模型就绪后使用本机 Whisper 分段预览，录音结束后再转写全文。",
                        checked = options.offlineVoice,
                        onCheckedChange = { Workbench.update(context, options.copy(offlineVoice = it)) },
                    )
                    val budget = options.effective
                    val files = options.fileLimit(s.indexFileLimit)
                    val english = com.andmx.ui2.settings.UiLang.tag == "en"
                    val reason = if (english && options.manual == null && !options.lowRam && options.ramMiB > 0) {
                        "${options.ramMiB} MiB RAM"
                    } else tr(options.reason)
                    StackedSettingRow(
                        title = "${tr("资源用量")} · ${tr(budget.label)}",
                        description = if (english) {
                            "$reason. Cache up to ${budget.sessions} sessions, index $files files and run ${budget.tools} tools in parallel. Changes apply on the next dispatch or index build. Active tasks are kept."
                        } else {
                            "$reason。缓存会话上限 ${budget.sessions}，索引上限 $files 个文件，最多 ${budget.tools} 个工具并行。下次调度和索引时生效，活动任务不会被清理。"
                        },
                    ) {
                        SegmentedRow(
                            options = listOf("auto" to "自动") + Capacity.entries.map { it.name to it.label },
                            selected = options.manual?.name ?: "auto",
                            onSelect = { id -> Workbench.update(context, options.copy(manual = Capacity.entries.find { it.name == id })) },
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                    SettingsLink(SettingsPage.SHORTCUTS) { open(SettingsPage.SHORTCUTS) }
                }
            }

            SettingsPanel("输入与交互") {
                StackedSettingRow(
                    title = tr("交互行为"),
                    description = tr("任务运行时，可将新消息加入队列，或让 Agent 在下一轮工具调用后处理。"),
                ) {
                    SegmentedRow(
                        options = listOf("queue" to tr("队列"), "guide" to tr("引导")),
                        selected = s.interactionBehavior,
                        onSelect = { value -> save { it.copy(interactionBehavior = value) } },
                    )
                }
                PanelDivider()
                SwitchRow(
                    title = tr("提问自动继续"),
                    description = tr("开启后，Agent 提问 5 分钟未回答会自动继续；关闭后，当前和后续提问会一直等待你的回答。"),
                    checked = s.askAutoResolve,
                    onCheckedChange = { value -> save { it.copy(askAutoResolve = value) } },
                )
                PanelDivider()
                SettingsLink(SettingsPage.CHAT) { open(SettingsPage.CHAT) }
            }

            SettingsPanel(tr("通知")) {
                SwitchRow(
                    title = tr("任务通知"),
                    description = tr("任务完成、失败或需要确认时发送系统通知。"),
                    checked = s.notification,
                    onCheckedChange = { value -> save { it.copy(notification = value) } },
                )
                PanelDivider()
                SwitchRow(
                    title = tr("通知声音"),
                    description = tr("通知开启后，可单独关闭任务通知提示音。"),
                    checked = s.notificationSound,
                    onCheckedChange = { value -> save { it.copy(notificationSound = value) } },
                    enabled = s.notification,
                )
            }

            SettingsPanel(tr("任务管理")) {
                SwitchRow(
                    title = tr("自动归档旧任务"),
                    description = tr("定时扫描最近打开过的工作区，将已完成、无未读、未置顶且超过保留期的任务自动归档。"),
                    checked = s.taskAutoArchive,
                    onCheckedChange = { value -> save { it.copy(taskAutoArchive = value) } },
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
                        onSelect = { value -> save { it.copy(taskAutoArchiveDays = value.toInt()) } },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        }
    }
}

@Composable
internal fun AutomationOptions() {
    val context = LocalContext.current
    val store = remember { SettingsStore(context) }
    val s = store.settings.collectAsState(initial = null).value ?: return
    val scope = rememberCoroutineScope()
    fun save(change: (ProviderSettings) -> ProviderSettings) {
        scope.launch { store.update(change) }
    }
    SettingsPanel(tr("定时任务")) {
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
                onSelect = { value -> save { it.copy(offPeakStartHour = value.toInt()) } },
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
    SettingsPanel("实验功能") {
        SwitchRow(
            title = tr("启用动态工作流工具"),
            description = tr("允许 Agent 创建和运行工作流脚本。在下一轮对话生效，正在执行的任务不受影响。"),
            checked = s.dynamicWorkflowToolsEnabled,
            onCheckedChange = { value -> save { it.copy(dynamicWorkflowToolsEnabled = value) } },
        )
    }
}

internal enum class ToolDisplay(val label: String, val explore: Boolean, val terminal: Boolean, val changes: Boolean) {
    COMPACT("精简", true, true, true),
    STANDARD("标准", true, true, false),
    DETAILED("详细", false, false, false);

    fun applyTo(settings: ProviderSettings) = settings.copy(
        toolGroupingExplore = explore,
        toolGroupingTerminal = terminal,
        toolGroupingChanges = changes,
    )

    companion object {
        fun from(settings: ProviderSettings) = entries.firstOrNull {
            it.explore == settings.toolGroupingExplore && it.terminal == settings.toolGroupingTerminal &&
                it.changes == settings.toolGroupingChanges
        }
    }
}

@Composable
internal fun ChatDisplayPage(onBack: () -> Unit) {
    val context = LocalContext.current
    val store = remember { SettingsStore(context) }
    val s = store.settings.collectAsState(initial = null).value ?: return
    val scope = rememberCoroutineScope()
    fun save(change: (ProviderSettings) -> ProviderSettings) {
        scope.launch { store.update(change) }
    }
    SettingsScaffold("对话显示", onBack) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
            ExpandableSettingsPanel("消息流") {
                SwitchRow(
                    title = tr("显示思考过程"),
                    description = tr("在消息流中展示完整的模型思考内容；关闭时每轮仍展示第一次思考。"),
                    checked = s.showReasoning,
                    onCheckedChange = { value -> save { it.copy(showReasoning = value) } },
                )
                PanelDivider()
                SwitchRow(
                    title = tr("显示待办"),
                    description = tr("在消息流中展示 Todo 工具卡片。"),
                    checked = s.showTodos,
                    onCheckedChange = { value -> save { it.copy(showTodos = value) } },
                )
                PanelDivider()
                val display = ToolDisplay.from(s)
                StackedSettingRow(
                    title = tr("工具调用显示方式"),
                    description = tr(if (display == null) "正在沿用原有分组，选择下方选项后才会更改。"
                        else "精简合并同类操作，标准单列文件更改，详细逐条显示。"),
                ) {
                    SegmentedRow(
                        options = ToolDisplay.entries.map { it.name to tr(it.label) },
                        selected = display?.name.orEmpty(),
                        onSelect = { id -> save(ToolDisplay.valueOf(id)::applyTo) },
                    )
                }
                PanelDivider()
                AdvancedSettings {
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
                            onSelect = { value -> save { it.copy(summaryPanelDisplayMode = value) } },
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
            }
        }
    }
}

@Composable
internal fun AdvancedSettings(initiallyOpen: Boolean = false, content: @Composable () -> Unit) {
    var expanded by rememberSaveable { mutableStateOf(initiallyOpen) }
    val motion = LocalMotion.current
    TextAction(
        onClick = { expanded = !expanded },
        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
    ) {
        Text(tr(if (expanded) "收起高级选项" else "展开高级选项"))
        Icon(if (expanded) Icons.Outlined.KeyboardArrowUp else Icons.Outlined.KeyboardArrowDown, null)
    }
    AnimatedVisibility(visible = expanded, enter = motion.riseIn(), exit = motion.riseOut()) {
        Column(Modifier.fillMaxWidth()) { content() }
    }
}

@Composable
internal fun ApprovalRulesSection() {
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

    SettingsPanel(tr("项目权限规则")) {
        if (current.isEmpty()) {
            Text(tr("当前项目没有已保存的权限规则。"), modifier = Modifier.padding(vertical = 12.dp))
            return@SettingsPanel
        }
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
                    TextAction(
                        onClick = { scope.launch { store.remove(projectKey, rule) } },
                    ) {
                        Text(tr("移除"))
                    }
                }
                PanelDivider()
            }
        }
        TextAction(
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
