package com.andmx.ui2.drawer

import com.andmx.ui2.theme.LocalMotion
import androidx.compose.ui.draw.rotate
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import com.andmx.ui2.theme.WorkbenchField
import ui.feice.mochi.basic.MochiDialogDismissReason
import com.andmx.ui2.theme.WorkbenchDialog
import com.andmx.ui2.theme.ContentMenu
import androidx.compose.material.icons.outlined.Check
import com.andmx.ui2.theme.pressAction
import ui.feice.mochi.effect.content.MochiCounterText
import ui.feice.mochi.shape.MochiRoundedRectangle
import kotlinx.collections.immutable.persistentListOf
import ui.feice.mochi.basic.MochiDialog
import ui.feice.mochi.basic.MochiDialogAction
import ui.feice.mochi.basic.MochiDialogActionRole
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Archive
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.UnfoldLess
import androidx.compose.material.icons.outlined.UnfoldMore
import androidx.compose.material3.DropdownMenuItem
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.andmx.data.TaskGroupEntity
import com.andmx.ui2.settings.tr
import com.andmx.ui2.theme.ActionIcon
import com.andmx.ui2.theme.AndMXType
import com.andmx.ui2.theme.Chrome
import com.andmx.ui2.theme.PrimaryAction
import com.andmx.ui2.theme.TextAction
import ui.feice.mochi.basic.MochiButtonStyle
import ui.feice.mochi.basic.MochiEmptyState
import ui.feice.mochi.list.MochiListCard
import ui.feice.mochi.list.MochiListDefaults
import ui.feice.mochi.list.MochiListRow

@Composable
fun NewTaskButton(onClick: () -> Unit) {
    PrimaryAction(onClick = onClick, modifier = Modifier.fillMaxWidth().height(54.dp)) {
        Icon(Icons.Outlined.Add, null, Modifier.size(24.dp))
        Text(tr("新建任务"), style = MaterialTheme.typography.titleMedium)
    }
}

@Composable
internal fun RowScope.DrawerShortcut(label: String, icon: ImageVector, onClick: () -> Unit) {
    Row(
        Modifier.weight(1f).heightIn(min = 48.dp).clip(Chrome.control).pressAction(onClick = onClick)
            .padding(horizontal = 2.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
    ) {
        Icon(icon, null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.primary)
        Text(label, style = MaterialTheme.typography.labelLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
fun TaskToolbar(
    viewMode: ViewMode,
    sortMode: SortMode,
    onViewChange: (ViewMode) -> Unit,
    onSortChange: (SortMode) -> Unit,
    allExpanded: Boolean,
    canToggleExpand: Boolean,
    runningCount: Int,
    runningOnly: Boolean,
    onToggleRunning: () -> Unit,
    onToggleExpandAll: () -> Unit,
    showArchived: Boolean,
    onToggleArchived: () -> Unit,
    onNewGroup: (() -> Unit)? = null,
) {
    var sortMenu by remember { mutableStateOf(false) }

    Row(
        Modifier
            .fillMaxWidth()
            .padding(start = 10.dp, end = 6.dp, top = 2.dp, bottom = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (showArchived) {
            ToolbarIcon(
                icon = Icons.AutoMirrored.Outlined.ArrowBack,
                contentDescription = tr("返回任务"),
                selected = false,
                onClick = onToggleArchived,
            )
            Spacer(Modifier.width(4.dp))
            Text(tr("归档任务"),
                style = MaterialTheme.typography.titleSmall.copy(
                    fontSize = AndMXType.chatBody.fontSize,
                    fontWeight = FontWeight.SemiBold,
                ),
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.weight(1f),
            )
            ToolbarIcon(
                icon = Icons.Outlined.Archive,
                contentDescription = tr("归档"),
                selected = true,
                onClick = onToggleArchived,
            )
            return
        }

        ContentMenu(
            expanded = sortMenu,
            onDismissRequest = { sortMenu = false },
            modifier = Modifier.weight(1f),
            width = 212.dp,
            anchor = {
                Row(
                    Modifier.heightIn(min = 48.dp).clip(Chrome.control).pressAction { sortMenu = true }
                        .padding(horizontal = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(
                        tr(if (viewMode == ViewMode.GROUPED) "分组" else "项目"),
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    Icon(Icons.Outlined.KeyboardArrowDown, tr("视图与排序"), Modifier.size(20.dp))
                }
            },
        ) {
            ViewMode.entries.forEach { mode ->
                DropdownMenuItem(
                    text = { Text(tr(if (mode == ViewMode.GROUPED) "分组" else "项目")) },
                    trailingIcon = { if (viewMode == mode) Icon(Icons.Outlined.Check, null) },
                    onClick = { onViewChange(mode); sortMenu = false },
                )
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            Text(tr("排序方式"),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
            )
            DropdownMenuItem(
                text = { Text(tr("更新时间")) },
                trailingIcon = {
                    if (sortMode == SortMode.UPDATED) Icon(Icons.Outlined.Check, null)
                },
                onClick = {
                    onSortChange(SortMode.UPDATED)
                    sortMenu = false
                },
            )
            DropdownMenuItem(
                text = { Text(tr("创建时间")) },
                trailingIcon = {
                    if (sortMode == SortMode.CREATED) Icon(Icons.Outlined.Check, null)
                },
                onClick = {
                    onSortChange(SortMode.CREATED)
                    sortMenu = false
                },
            )
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            if (onNewGroup != null) {
                DropdownMenuItem(
                    text = { Text(tr("新建分组")) },
                    onClick = { sortMenu = false; onNewGroup() },
                )
            }
            DropdownMenuItem(
                text = { Text(tr("归档任务")) },
                leadingIcon = { Icon(Icons.Outlined.Archive, null) },
                onClick = { sortMenu = false; onToggleArchived() },
            )
        }
        if (runningCount > 0) {
            Text(
                "${tr("进行中")} $runningCount",
                style = MaterialTheme.typography.labelLarge,
                color = if (runningOnly) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.widthIn(max = 138.dp).clip(Chrome.control)
                    .then(if (runningOnly) Modifier.background(MaterialTheme.colorScheme.primaryContainer) else Modifier)
                    .semantics { selected = runningOnly }.pressAction(onClick = onToggleRunning)
                    .padding(horizontal = 10.dp, vertical = 10.dp),
            )
        }
        if (canToggleExpand) {
            ToolbarIcon(
                icon = if (allExpanded) Icons.Outlined.UnfoldLess else Icons.Outlined.UnfoldMore,
                contentDescription = if (allExpanded) tr("收起全部") else tr("展开全部"),
                selected = false,
                onClick = onToggleExpandAll,
            )
        }
    }
}

@Composable
fun ToolbarIcon(
    icon: ImageVector,
    contentDescription: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    ActionIcon(
        onClick = onClick,
        modifier = Modifier.size(40.dp),
        style = if (selected) MochiButtonStyle.Tonal else MochiButtonStyle.Text,
    ) {
        Icon(icon, contentDescription, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
fun SectionHeader(
    title: String,
    modifier: Modifier = Modifier,
    count: Int? = null,
    collapsed: Boolean = false,
    color: Color = Color.Transparent,
    onToggle: (() -> Unit)? = null,
    trailing: (@Composable () -> Unit)? = null,
) {
    Row(
        modifier
            .fillMaxWidth()
            .clip(MochiRoundedRectangle(8.dp))
            .then(if (onToggle != null) Modifier.pressAction(onClick = onToggle) else Modifier)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (color != Color.Transparent) {
            Box(
                Modifier
                    .padding(end = 8.dp)
                    .size(8.dp)
                    .clip(CircleShape)
                    .background(color),
            )
        }
        Text(
            title,
            style = MaterialTheme.typography.labelLarge.copy(
                fontSize = AndMXType.cardTitle.fontSize,
                fontWeight = FontWeight.SemiBold,
            ),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        if (count != null) {
            MochiCounterText(
                value = count.toLong(),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
                modifier = Modifier.padding(end = 6.dp),
            )
        }
        trailing?.invoke()
        if (onToggle != null) {
            val angle by animateFloatAsState(
                if (collapsed) 0f else 180f, LocalMotion.current.defaultSpatial, label = "taskGroup",
            )
            Icon(
                Icons.Outlined.ExpandMore,
                null,
                Modifier.size(16.dp).rotate(angle),
                tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
            )
        }
    }
}

@Composable
fun DrawerEmpty(searching: Boolean, archived: Boolean = false) {
    Box(Modifier.fillMaxSize().padding(32.dp), contentAlignment = Alignment.Center) {
        MochiEmptyState(
            title = when {
                searching && archived -> tr("没有找到相关归档任务")
                searching -> tr("没有找到相关任务")
                archived -> tr("暂无归档任务")
                else -> tr("暂无任务")
            },
            icon = {
                Icon(if (searching) Icons.Outlined.Search else Icons.Outlined.Archive, null,
                    Modifier.size(40.dp), tint = MaterialTheme.colorScheme.primary)
            },
        )
    }
}

@Composable
fun DrawerFooter(onOpenSettings: () -> Unit) {
    MochiListCard(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 6.dp),
        colors = MochiListDefaults.colors(container = MaterialTheme.colorScheme.surface),
    ) {
        MochiListRow(
            title = tr("设置"),
            onClick = onOpenSettings,
            leading = { Icon(Icons.Outlined.Settings, null, Modifier.size(22.dp), tint = MaterialTheme.colorScheme.primary) },
            chevron = true,
        )
    }
}

@Composable
fun ShowMoreButton(expanded: Boolean, onClick: () -> Unit) {
    TextAction(
        onClick = onClick,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 8.dp),
    ) {
        Text(
            if (expanded) tr("显示更少") else tr("显示更多"),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
fun RenameDialog(
    initial: String,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit,
) {
    var value by remember { mutableStateOf(initial) }
    MochiDialog(
        visible = true,
        title = tr("重命名"),
        onDismissRequest = onDismiss,
        dismissOnOutsideTap = true,
        actions = persistentListOf(
            MochiDialogAction(tr("取消"), MochiDialogActionRole.Cancel),
            MochiDialogAction(tr("保存"), MochiDialogActionRole.Primary, enabled = value.isNotBlank()) {
                onConfirm(value.trim())
            },
        ),
    ) {
        WorkbenchField(
            value = value,
            onValueChange = { value = it },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

@Composable
fun DeleteDialog(
    title: String,
    archived: Boolean = false,
    deleting: Boolean = false,
    previewSummary: String? = null,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    MochiDialog(
        visible = true,
        title = if (archived) tr("删除这个归档任务？") else tr("删除这个任务？"),
        message = if (archived) {
            tr("该任务会从归档中移除，并清理本地会话数据。不会删除工作区中的文件。")
        } else {
            tr("任务“$title”会从当前工作区移除，现有记录无法恢复。")
        },
        onDismiss = { reason ->
            if (!deleting && reason != MochiDialogDismissReason.Action) onDismiss()
        },
        dismissOnOutsideTap = !deleting,
        dismissOnBack = !deleting,
        actions = persistentListOf(
            MochiDialogAction(tr("取消"), MochiDialogActionRole.Cancel, enabled = !deleting, onClick = onDismiss),
            MochiDialogAction(
                if (deleting) tr("删除中") else tr("删除"),
                MochiDialogActionRole.Destructive,
                enabled = !deleting,
                onClick = onConfirm,
            ),
        ),
    ) {
        if (!previewSummary.isNullOrBlank()) {
            Text(tr("将同时清理：$previewSummary"), style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
fun DeleteBlockedDialog(onDismiss: () -> Unit) {
    MochiDialog(
        visible = true,
        title = tr("无法删除"),
        message = tr("任务运行中，请先停止再删除"),
        onDismissRequest = onDismiss,
        dismissOnOutsideTap = true,
        actions = persistentListOf(MochiDialogAction(tr("知道了"), MochiDialogActionRole.Primary)),
    )
}

@Composable
fun CreateGroupDialog(
    onDismiss: () -> Unit,
    onConfirm: (String, String) -> Unit,
) {
    var name by remember { mutableStateOf("") }
    var color by remember { mutableStateOf("blue") }
    MochiDialog(
        visible = true,
        title = tr("新建分组"),
        onDismissRequest = onDismiss,
        dismissOnOutsideTap = true,
        actions = persistentListOf(
            MochiDialogAction(tr("取消"), MochiDialogActionRole.Cancel),
            MochiDialogAction(tr("创建"), MochiDialogActionRole.Primary, enabled = name.isNotBlank()) {
                onConfirm(name.trim(), color)
            },
        ),
    ) {
        WorkbenchField(
            value = name,
            onValueChange = { name = it },
            placeholder = { Text(tr("分组名称")) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        Text(tr("分组颜色"),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 12.dp, bottom = 6.dp),
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            groupColors.forEach { (key, c) ->
                Box(
                    Modifier
                        .size(if (color == key) 32.dp else 26.dp)
                        .clip(CircleShape)
                        .background(c)
                        .pressAction { color = key },
                )
            }
        }
    }
}

@Composable
fun MoveToGroupDialog(
    groups: List<TaskGroupEntity>,
    currentGroupId: String,
    onDismiss: () -> Unit,
    onSelect: (String) -> Unit,
) {
    WorkbenchDialog(
        onDismissRequest = onDismiss,
        title = { Text(tr("移动到分组")) },
        text = {
            Column {
                TextAction(
                    onClick = { onSelect("") },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    if (currentGroupId.isBlank()) Icon(Icons.Outlined.Check, tr("已选择"), Modifier.padding(end = 8.dp))
                    Text(
                        tr("最近任务"),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                groups.sortedBy { it.sortOrder }.forEach { g ->
                    TextAction(
                        onClick = { onSelect(g.id) },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        if (g.id == currentGroupId) Icon(Icons.Outlined.Check, tr("已选择"), Modifier.padding(end = 8.dp))
                        Text(
                            g.name,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = {
            TextAction(onClick = onDismiss) { Text(tr("取消")) }
        },
    )
}

@Composable
fun ArchiveConfirmDialog(
    title: String,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    MochiDialog(
        visible = true,
        title = tr("归档任务"),
        message = tr("任务“$title”会移入归档列表，之后仍可恢复。"),
        onDismissRequest = onDismiss,
        dismissOnOutsideTap = true,
        actions = persistentListOf(
            MochiDialogAction(tr("取消"), MochiDialogActionRole.Cancel),
            MochiDialogAction(tr("归档"), MochiDialogActionRole.Primary, onClick = onConfirm),
        ),
    )
}

@Composable
fun ProjectSectionActions(onOpenFiles: () -> Unit) {
    Box(
        Modifier
            .size(32.dp)
            .clip(MochiRoundedRectangle(8.dp))
            .pressAction(onClick = onOpenFiles),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            Icons.Outlined.FolderOpen,
            tr("查看文件"),
            Modifier.size(18.dp),
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}
