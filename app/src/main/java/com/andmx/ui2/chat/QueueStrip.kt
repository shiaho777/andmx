package com.andmx.ui2.chat

import com.andmx.ui2.theme.pressAction
import ui.feice.mochi.shape.MochiRoundedRectangle
import com.andmx.ui2.settings.tr
import com.andmx.ui2.theme.Chrome
import com.andmx.ui2.theme.TextAction
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.KeyboardArrowUp
import androidx.compose.material.icons.outlined.PauseCircle
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

@Composable
fun QueueStrip(
    queue: List<String>,
    paused: ChatViewModel.QueuePause,
    onResume: () -> Unit,
    onRemove: (Int) -> Unit,
    onSendNow: (Int) -> Unit,
    onEdit: (Int) -> Unit = {},
    onMove: (Int, Int) -> Unit = { _, _ -> },
    canSendNow: Boolean,
    modifier: Modifier = Modifier
) {
    Column(modifier.padding(bottom = 4.dp)) {
        if (paused != ChatViewModel.QueuePause.NONE) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = Chrome.gutter, vertical = 2.dp)
                    .clip(MochiRoundedRectangle(10.dp))
                    .background(MaterialTheme.colorScheme.surfaceVariant)
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    Icons.Outlined.PauseCircle, null,
                    Modifier.size(16.dp),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    when (paused) {
                        ChatViewModel.QueuePause.STOPPED -> tr("由于你中断了当前响应，队列已暂停")
                        ChatViewModel.QueuePause.ERROR -> tr("由于当前响应出错，队列已暂停（内容未丢失）")
                        ChatViewModel.QueuePause.NONE -> ""
                    },
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f).padding(start = 8.dp)
                )
                TextAction(onClick = onResume, enabled = canSendNow) {
                    Text(tr("继续"), style = MaterialTheme.typography.labelMedium)
                }
            }
        }
        Row(
            Modifier.padding(start = 8.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                Icons.Outlined.Schedule, null,
                Modifier.size(14.dp),
                tint = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Text(tr("待发送消息（${queue.size}）"),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(start = 6.dp)
            )
        }
        queue.forEachIndexed { i, item ->
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(vertical = 2.dp)
                    .clip(MochiRoundedRectangle(10.dp))
                    .background(MaterialTheme.colorScheme.surfaceVariant)
                    .padding(start = 12.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Text(
                    item,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                IconChip(Icons.Outlined.Edit, tr("编辑")) { onEdit(i) }
                if (i > 0) IconChip(Icons.Outlined.KeyboardArrowUp, tr("上移")) { onMove(i, -1) }
                if (i < queue.lastIndex) IconChip(Icons.Outlined.KeyboardArrowDown, tr("下移")) { onMove(i, 1) }
                if (canSendNow) {
                    IconChip(Icons.AutoMirrored.Filled.Send, tr("立即发送")) { onSendNow(i) }
                }
                IconChip(Icons.Outlined.Close, tr("移除")) { onRemove(i) }
            }
        }
    }
}

@Composable
private fun IconChip(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    desc: String,
    onClick: () -> Unit
) {
    Box(
        Modifier.size(28.dp).clip(MochiRoundedRectangle(14.dp)).pressAction(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Icon(icon, desc, Modifier.size(16.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
