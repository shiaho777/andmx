package com.andmx.ui2.drawer

import com.andmx.ui2.theme.SheetSystemBars
import com.andmx.ui2.settings.ResourceSearchField
import com.andmx.ui2.settings.tr
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import com.andmx.ui2.theme.AndMXType
import com.andmx.ui2.theme.Chrome
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Bolt
import androidx.compose.material.icons.outlined.ChatBubbleOutline
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.Menu
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.TaskAlt
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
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
import androidx.compose.ui.text.font.FontWeight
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

data class CommandCenterTask(
    val id: Long,
    val title: String,
    val subtitle: String = "",
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CommandCenterSheet(
    open: Boolean,
    onDismiss: () -> Unit,
    items: List<CommandCenterItem>,
    tasks: List<CommandCenterTask> = emptyList(),
    files: List<String> = emptyList(),
    onOpenTask: (Long) -> Unit = {},
    onInsertFile: (String) -> Unit = {},
) {
    if (!open) return
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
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
    val filteredTasks = remember(query, tasks) {
        val q = query.trim()
        val pool = if (q.isEmpty()) tasks else tasks.filter {
            it.title.contains(q, true) || it.subtitle.contains(q, true)
        }
        pool.take(if (q.isEmpty()) 3 else 8)
    }
    val filteredFiles = remember(query, files) {
        val q = query.trim()
        if (q.isEmpty()) emptyList()
        else files.filter { it.contains(q, true) }.take(8)
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.background,
        contentColor = MaterialTheme.colorScheme.onSurface,
        shape = Chrome.sheet,
    ) {
        SheetSystemBars()
        Column(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
                .padding(bottom = 24.dp),
        ) {
            Text(tr("搜索"),
                style = MaterialTheme.typography.titleMedium.copy(
                    fontSize = AndMXType.stat.fontSize,
                    fontWeight = FontWeight.SemiBold,
                ),
            )
            Spacer(Modifier.height(10.dp))
            ResourceSearchField(
                value = query,
                onValueChange = { query = it },
                placeholder = tr("搜索命令、设置与入口…"),
                modifier = Modifier.focusRequester(focusRequester),
            )
            LaunchedEffect(Unit) {
                focusRequester.requestFocus()
            }
            Spacer(Modifier.height(12.dp))
            val hasAny = filtered.isNotEmpty() || filteredTasks.isNotEmpty() || filteredFiles.isNotEmpty()
            if (!hasAny) {
                MochiEmptyState(title = tr("暂无相关结果"))
            } else {
                LazyColumn(
                    Modifier
                        .fillMaxWidth()
                        .heightIn(max = 420.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    mochiListSection("commands", header = tr("命令").takeIf { filtered.isNotEmpty() }) {
                        rows(filtered, key = { it.id }) { item ->
                            CommandResultRow(item.icon, item.title, item.subtitle) {
                                item.onRun()
                                onDismiss()
                            }
                        }
                    }
                    if (filteredTasks.isNotEmpty()) {
                        val heading = if (query.isBlank()) tr("最近任务") else tr("任务")
                        mochiListSection("tasks", header = heading) {
                            rows(filteredTasks, key = { "task_${it.id}" }) { task ->
                                CommandResultRow(Icons.Outlined.ChatBubbleOutline, task.title, task.subtitle) {
                                    onOpenTask(task.id)
                                    onDismiss()
                                }
                            }
                        }
                    }
                    if (filteredFiles.isNotEmpty()) {
                        mochiListSection("files", header = tr("文件")) {
                            rows(filteredFiles, key = { "file_$it" }) { path ->
                                CommandResultRow(Icons.Outlined.Description, path.substringAfterLast('/'), path) {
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
    onOpenSkills: () -> Unit,
    onToggleSidebar: () -> Unit,
    onOpenBackgroundTasks: () -> Unit = {},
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
        id = "skills",
        title = tr("技能"),
        subtitle = tr("管理已安装技能"),
        icon = Icons.Outlined.Bolt,
        keywords = listOf("skills", "skill", "技能"),
        onRun = onOpenSkills,
    ),
    CommandCenterItem(
        id = "background-tasks",
        title = tr("后台任务"),
        subtitle = tr("查看运行中的 shell 任务与输出"),
        icon = Icons.Outlined.TaskAlt,
        keywords = listOf("background", "tasks", "task", "后台", "任务", "shell"),
        onRun = onOpenBackgroundTasks,
    ),
    CommandCenterItem(
        id = "sidebar",
        title = tr("切换侧边栏"),
        subtitle = tr("显示或隐藏任务侧边栏"),
        icon = Icons.Outlined.Menu,
        keywords = listOf("sidebar", "drawer", "侧边栏", "菜单"),
        onRun = onToggleSidebar,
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
