package com.andmx.ui2.drawer

import com.andmx.workspace.WorkspaceIndex
import com.andmx.android.Workbench
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.io.File
import com.andmx.agent.SlashCommands
import androidx.compose.material.icons.outlined.Terminal
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.platform.LocalContext
import com.andmx.data.AndmxDatabase
import com.andmx.ui2.settings.SettingsPage
import com.andmx.ui2.settings.findSettings
import androidx.compose.material.icons.outlined.Close
import com.andmx.ui2.theme.ActionIcon
import com.andmx.ui2.theme.WorkbenchSheet
import ui.feice.mochi.basic.MochiSheetHeader
import com.andmx.ui2.settings.ResourceSearchField
import com.andmx.ui2.settings.tr
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.ChatBubbleOutline
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.TaskAlt
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import ui.feice.mochi.basic.MochiEmptyState
import ui.feice.mochi.list.MochiListRow
import ui.feice.mochi.list.mochiListSection
import ui.feice.mochi.list.rows

data class CommandCenterItem(
    val id: String,
    val title: String,
    val subtitle: String = "",
    val icon: ImageVector,
    val keywords: List<String> = emptyList(),
    val onRun: () -> Unit,
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CommandCenterSheet(
    open: Boolean,
    onDismiss: () -> Unit,
    items: List<CommandCenterItem>,
    slim: Boolean,
    extraCommands: List<SlashCommands.Spec>,
    onInsertCommand: (SlashCommands.Spec) -> Unit,
    onOpenSetting: (SettingsPage) -> Unit,
    projectPath: String?,
    files: List<String>,
    onOpenTask: (Long, Long?, String) -> Unit,
    onInsertFile: (String) -> Unit = {},
) {
    if (!open) return
    var query by remember { mutableStateOf("") }
    val focusRequester = remember { FocusRequester() }
    val filtered = remember(query, items) {
        val q = query.trim()
        if (q.isEmpty()) items
        else items.filter { item ->
            item.title.contains(q, true) ||
                item.subtitle.contains(q, true) ||
                item.keywords.any { it.contains(q, true) }
        }
    }
    val context = LocalContext.current
    val tasks by remember(context) { AndmxDatabase.get(context).dao().observeConversations() }
        .collectAsState(initial = emptyList())
    val term = query.trim()
    val matches = rememberMessageMatches(term, false)
    val filteredTasks = remember(term, tasks, matches) {
        if (term.isEmpty()) tasks.take(3) else filterConversations(tasks, term, matches.orEmpty().keys)
    }
    val settings = remember(term, slim) {
        if (term.isEmpty()) emptyList() else findSettings(term, slim).flatMap { it.second }
    }
    val commands = remember(term, slim, extraCommands) {
        if (term.isBlank() || term.contains(' ')) emptyList()
        else SlashCommands.suggestions(SlashCommands.suggestionQuery(term) ?: "/$term", extras = extraCommands)
            .filterNot { slim && it.name in setOf("/skill", "/plugins") }
    }
    var filteredFiles by remember(term, projectPath, files) { mutableStateOf(emptyList<String>()) }
    val localPath = projectPath?.takeIf { it.startsWith("/") && it.length > 1 }
    var searchingFiles by remember(term, localPath, files) { mutableStateOf(term.isNotEmpty() && localPath != null) }
    LaunchedEffect(term, localPath, files) {
        if (term.isEmpty() || localPath == null) return@LaunchedEffect
        val budget = Workbench.current.effective.files
        if (files.isEmpty()) delay(240)
        filteredFiles = withContext(Dispatchers.IO) {
            if (files.isEmpty()) WorkspaceIndex.searchFileNames(File(localPath), term, budget, 8)
            else files.asSequence().filter { it.contains(term, true) }.take(8).toList()
        }
        searchingFiles = false
    }

    WorkbenchSheet(onDismiss = onDismiss) {
        MochiSheetHeader(title = tr("全局搜索"), actions = {
            ActionIcon(onClick = onDismiss) { Icon(Icons.Outlined.Close, tr("关闭搜索")) }
        })
        Column(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
                .padding(bottom = 24.dp),
        ) {
            ResourceSearchField(
                value = query,
                onValueChange = { query = it },
                placeholder = tr("搜索任务、文件、命令和设置"),
                modifier = Modifier.focusRequester(focusRequester),
            )
            LaunchedEffect(Unit) {
                focusRequester.requestFocus()
            }
            Spacer(Modifier.height(12.dp))
            val hasAny = commands.isNotEmpty() || settings.isNotEmpty() || filtered.isNotEmpty() || filteredTasks.isNotEmpty() || filteredFiles.isNotEmpty()
            if (!hasAny && !searchingFiles && (term.isEmpty() || matches != null)) {
                MochiEmptyState(title = tr("暂无相关结果"))
            } else {
                LazyColumn(
                    Modifier
                        .fillMaxWidth()
                        .weight(1f, fill = false),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                        if (filtered.isNotEmpty()) {
                        mochiListSection("commands", header = tr("命令")) {
                            rows(filtered, key = { it.id }) { item ->
                                CommandResultRow(item.icon, item.title, item.subtitle) {
                                    onDismiss()
                                    item.onRun()
                                }
                            }
                        }
                    }
                    if (settings.isNotEmpty()) {
                        mochiListSection("settings-pages", header = tr("设置")) {
                            rows(settings, key = { "settings_" + it.name }) { page ->
                                CommandResultRow(page.icon, tr(page.title), "") {
                                    onDismiss()
                                    onOpenSetting(page)
                                }
                            }
                        }
                    }
                    if (filteredTasks.isNotEmpty()) {
                        val heading = if (query.isBlank()) tr("最近任务") else tr("任务")
                        mochiListSection("tasks", header = heading) {
                            rows(filteredTasks, key = { "task_${it.id}" }) { task ->
                                val match = matches?.get(task.id)
                                val subtitle = match?.excerpt?.replace(Regex("\\s+"), " ")
                                    ?: task.project.substringAfterLast('/')
                                CommandResultRow(Icons.Outlined.ChatBubbleOutline, task.title.ifBlank { tr("新任务") }, subtitle) {
                                    onDismiss()
                                    onOpenTask(task.id, match?.messageId, term)
                                }
                            }
                        }
                    }
                    if (commands.isNotEmpty()) {
                        mochiListSection("slash", header = tr("斜杠命令")) {
                            rows(commands, key = { "command_" + it.name }) { spec ->
                                CommandResultRow(Icons.Outlined.Terminal, spec.name, tr(spec.desc)) {
                                    onDismiss()
                                    onInsertCommand(spec)
                                }
                            }
                        }
                    }
                    if (filteredFiles.isNotEmpty()) {
                        mochiListSection("files", header = tr("文件")) {
                            rows(filteredFiles, key = { "file_$it" }) { path ->
                                CommandResultRow(Icons.Outlined.Description, path.substringAfterLast('/'), path.substringBeforeLast('/', "")) {
                                    onInsertFile(path)
                                    onDismiss()
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CommandResultRow(
    icon: ImageVector,
    title: String,
    subtitle: String,
    onClick: () -> Unit,
) {
    MochiListRow(
        title = title,
        subtitle = subtitle.takeIf { it.isNotBlank() },
        leading = { Icon(icon, null, Modifier.size(22.dp), tint = MaterialTheme.colorScheme.primary) },
        onClick = onClick,
    )
}

fun defaultCommandCenterItems(
    onNewTask: () -> Unit,
    onOpenFiles: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenRuns: () -> Unit = {},
): List<CommandCenterItem> = listOf(
    CommandCenterItem(
        id = "new-task",
        title = tr("新建任务"),
        subtitle = tr("开启一个新的会话任务"),
        icon = Icons.Outlined.Add,
        keywords = listOf("new", "task", "新建", "任务"),
        onRun = onNewTask,
    ),
    CommandCenterItem(
        id = "files",
        title = tr("查看文件"),
        subtitle = tr("打开当前工作区文件树"),
        icon = Icons.Outlined.FolderOpen,
        keywords = listOf("files", "file", "folder", "文件", "文件夹"),
        onRun = onOpenFiles,
    ),
    CommandCenterItem(
        id = "runs",
        title = tr("运行中心"),
        subtitle = tr("查看子代理、后台任务与工作流"),
        icon = Icons.Outlined.TaskAlt,
        keywords = listOf("background", "tasks", "task", "agent", "workflow", "后台", "任务", "shell"),
        onRun = onOpenRuns,
    ),
    CommandCenterItem(
        id = "settings",
        title = tr("设置"),
        subtitle = tr("打开应用设置"),
        icon = Icons.Outlined.Settings,
        keywords = listOf("settings", "设置"),
        onRun = onOpenSettings,
    )
)
