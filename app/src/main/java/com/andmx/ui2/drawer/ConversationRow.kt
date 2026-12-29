package com.andmx.ui2.drawer

import androidx.compose.foundation.layout.heightIn
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.material.icons.outlined.ChatBubbleOutline
import ui.feice.mochi.shape.rememberMochiAnimatedCornerShape
import com.andmx.ui2.theme.ActionMenu
import com.andmx.ui2.theme.menuAction
import ui.feice.mochi.effect.glow.mochiPressIndication
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width
import com.andmx.ui2.theme.pressAction
import com.andmx.ui2.settings.tr
import com.andmx.ui2.theme.LocalMotion
import com.andmx.ui2.theme.workspaceLinkColor
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Archive
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.DriveFileRenameOutline
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.MarkEmailRead
import androidx.compose.material.icons.outlined.MarkEmailUnread
import androidx.compose.material.icons.outlined.MoreHoriz
import androidx.compose.material.icons.outlined.PushPin
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.material.icons.outlined.Unarchive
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
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.animation.core.animateFloatAsState
import com.andmx.data.ConversationEntity
import com.andmx.workspace.ProjectManager
import ui.feice.mochi.m3.M3LoadingIndicator
import ui.feice.mochi.m3.M3LoadingIndicatorDefaults

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun ConversationRow(
    conversation: ConversationEntity,
    selected: Boolean,
    sortMode: SortMode,
    modifier: Modifier = Modifier,
    compact: Boolean = true,
    showWorkspaceMeta: Boolean = false,
    archivedMode: Boolean = false,
    streaming: Boolean = false,
    onClick: () -> Unit,
    onRename: () -> Unit,
    onDelete: () -> Unit,
    onArchive: () -> Unit,
    onUnarchive: () -> Unit = {},
    onTogglePin: () -> Unit,
    onToggleUnread: () -> Unit = {},
    onMoveToGroup: () -> Unit = {},
    searchExcerpt: String? = null,
    awaitingApproval: Boolean = false,
) {
    val unread = conversation.unreadAt != null
    var menuOpen by remember { mutableStateOf(false) }
    val shape = rememberMochiAnimatedCornerShape(if (selected || menuOpen) 14.dp else 10.dp)
    val selection by animateFloatAsState(
        targetValue = if (selected) 1f else 0f,
        animationSpec = LocalMotion.current.defaultEffects,
        label = "taskSelection",
    )
    val bg = lerp(MaterialTheme.colorScheme.background, MaterialTheme.colorScheme.primaryContainer, selection)
    val titleColor = if (selected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface
    val metaColor = MaterialTheme.colorScheme.onSurfaceVariant
    val ts = activityTimestamp(
        createdAt = conversation.createdAt,
        updatedAt = conversation.updatedAt,
        preferCreated = sortMode == SortMode.CREATED,
    )
    val timeText = relativeTaskTime(ts)
    val title = conversation.title.ifBlank { tr("新任务") }
    val multiLine = showWorkspaceMeta || !compact || searchExcerpt != null

    Box(
        modifier
            .fillMaxWidth()
            .padding(vertical = 2.dp),
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .clip(shape)
                .background(bg)
                .semantics { this.selected = selected }
                .combinedClickable(
                    interactionSource = null,
                    indication = mochiPressIndication(),
                    onClick = onClick,
                    role = Role.Button,
                    onLongClickLabel = tr("更多"),
                    onLongClick = { menuOpen = true },
                )
                .then(
                    if (multiLine) Modifier.padding(vertical = 10.dp)
                    else Modifier.heightIn(min = 52.dp),
                )
                .padding(start = 12.dp, end = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                Modifier
                    .padding(end = 8.dp)
                    .size(18.dp),
                contentAlignment = Alignment.Center,
            ) {
                when {
                    awaitingApproval -> Icon(
                        Icons.Outlined.Shield,
                        tr("等待确认"),
                        Modifier.size(16.dp),
                        tint = MaterialTheme.colorScheme.tertiary,
                    )
                    streaming -> {
                        M3LoadingIndicator(
                            modifier = Modifier.size(14.dp),
                            size = 14.dp,
                            colors = M3LoadingIndicatorDefaults.colors(MaterialTheme.colorScheme.secondary),
                        )
                    }
                    unread -> {
                        Box(
                            Modifier
                                .size(7.dp)
                                .clip(CircleShape)
                                .background(workspaceLinkColor()),
                        )
                    }
                    conversation.pinned && !archivedMode -> {
                        Icon(
                            Icons.Outlined.PushPin,
                            tr("取消置顶任务"),
                            Modifier
                                .size(16.dp)
                                .pressAction(onClick = onTogglePin),
                            tint = metaColor,
                        )
                    }
                    else -> Icon(Icons.Outlined.ChatBubbleOutline, null, Modifier.size(17.dp), tint = metaColor)
                }
            }

            if (showWorkspaceMeta || searchExcerpt != null) {
                Column(Modifier.weight(1f)) {
                    Text(
                        title,
                        style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.Medium),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        color = titleColor,
                    )
                    if (searchExcerpt != null) {
                        Text(
                            searchExcerpt,
                            style = MaterialTheme.typography.bodySmall,
                            color = metaColor,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(top = 3.dp),
                        )
                    }
                    Row(
                        Modifier.padding(top = 3.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            ProjectManager.displayName(conversation.project),
                            style = MaterialTheme.typography.bodySmall,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            color = metaColor,
                            modifier = Modifier.weight(1f, fill = false),
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            timeText,
                            style = MaterialTheme.typography.bodySmall,
                            color = metaColor,
                        )
                    }
                }
            } else {
                Text(
                    title,
                    style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.Medium),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    color = titleColor,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    timeText,
                    style = MaterialTheme.typography.bodySmall,
                    color = metaColor,
                    modifier = Modifier.padding(start = 8.dp, end = 2.dp),
                )
            }

            ActionMenu(
                expanded = menuOpen,
                onExpandedChange = { menuOpen = it },
                label = tr("更多"),
                icon = Icons.Outlined.MoreHoriz,
                size = 36.dp,
                items = buildList {
                    if (archivedMode) add(menuAction(tr("取消归档"), Icons.Outlined.Unarchive, action = onUnarchive))
                    add(menuAction(
                        if (conversation.pinned) tr("取消置顶任务") else tr("置顶任务"),
                        Icons.Outlined.PushPin,
                        action = onTogglePin,
                    ))
                    add(menuAction(tr("重命名任务"), Icons.Outlined.DriveFileRenameOutline, action = onRename))
                    if (!archivedMode) add(menuAction(tr("移动到分组"), Icons.Outlined.Folder, action = onMoveToGroup))
                    add(menuAction(
                        if (unread) tr("标记为已读") else tr("标记为未读"),
                        if (unread) Icons.Outlined.MarkEmailRead else Icons.Outlined.MarkEmailUnread,
                        action = onToggleUnread,
                    ))
                    if (!archivedMode && !streaming && !awaitingApproval) {
                        add(menuAction(tr("归档任务"), Icons.Outlined.Archive, divider = true, action = onArchive))
                    }
                    add(menuAction(tr("删除"), Icons.Outlined.Delete, destructive = true, action = onDelete))
                },
            )
        }
    }
}
