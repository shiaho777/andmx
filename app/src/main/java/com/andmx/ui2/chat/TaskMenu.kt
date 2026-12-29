package com.andmx.ui2.chat

import com.andmx.ui2.theme.WorkbenchDialog
import com.andmx.ui2.theme.TextAction
import androidx.compose.material3.Text
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Commit
import androidx.compose.material.icons.outlined.FileOpen
import androidx.compose.material.icons.outlined.Language
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.andmx.ui2.settings.tr
import com.andmx.ui2.theme.ActionIcon
import com.andmx.ui2.theme.DestinationTile
import ui.feice.mochi.basic.MochiAlign
import ui.feice.mochi.basic.MochiButtonStyle
import ui.feice.mochi.basic.MochiPopoverBox
import ui.feice.mochi.basic.MochiPopoverDefaults
import ui.feice.mochi.list.MochiListCard
import ui.feice.mochi.list.MochiListDefaults
import ui.feice.mochi.list.MochiListRow

@Composable
internal fun TaskMenu(
    onFind: (() -> Unit)?,
    onBrowser: () -> Unit,
    onGit: (() -> Unit)?,
    onShare: (() -> Unit)?,
    onExport: (() -> Unit)?,
    onImport: () -> Unit,
    onArchive: () -> Unit,
) {
    var exporting by remember { mutableStateOf(false) }
    var open by remember { mutableStateOf(false) }
    fun pick(action: () -> Unit): () -> Unit = {
        open = false
        action()
    }
    val palette = MaterialTheme.colorScheme
    MochiPopoverBox(
        expanded = open,
        onExpandedChange = { open = it },
        align = MochiAlign.End,
        width = 328.dp,
        contentPadding = PaddingValues(10.dp),
        colors = MochiPopoverDefaults.colors(panel = palette.surfaceContainer),
        popover = {
            Row(
                Modifier.fillMaxWidth().height(IntrinsicSize.Min),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                val tile = Modifier.weight(1f).fillMaxHeight()
                if (onFind != null) {
                    DestinationTile(tr("在任务中查找"), Icons.Outlined.Search, pick(onFind), tile, compact = true)
                }
                DestinationTile(tr("浏览器"), Icons.Outlined.Language, pick(onBrowser), tile, compact = true, accent = true)
                if (onGit != null) {
                    DestinationTile(tr("Git 操作"), Icons.Outlined.Commit, pick(onGit), tile, compact = true)
                }
            }
            Spacer(Modifier.height(8.dp))
            MochiListCard(colors = MochiListDefaults.colors(container = palette.surface)) {
                if (onShare != null && onExport != null) {
                    MochiListRow(tr("导出对话"), onClick = pick { exporting = true }, leading = { Icon(Icons.Outlined.Share, null) })
                }
                MochiListRow(tr("导入对话"), onClick = pick(onImport), leading = { Icon(Icons.Outlined.FileOpen, null) })
            }
        },
    ) {
        ActionIcon(onClick = { open = !open }, modifier = Modifier.size(46.dp), style = MochiButtonStyle.Tonal) {
            Icon(Icons.Outlined.MoreVert, tr("更多操作"))
        }
    }
    if (exporting && onShare != null && onExport != null) {
        fun export(action: () -> Unit): () -> Unit = {
            exporting = false
            action()
        }
        WorkbenchDialog(
            onDismissRequest = { exporting = false },
            title = { Text(tr("导出对话")) },
            text = {
                MochiListCard {
                    MochiListRow("Markdown", subtitle = tr("适合阅读和分享"), onClick = export(onShare))
                    MochiListRow(tr("会话 JSON"), subtitle = tr("导入后可继续对话"), onClick = export(onExport))
                    MochiListRow(tr("任务树归档"), subtitle = tr("可包含子任务和附件，仅供查阅"), onClick = export(onArchive))
                }
            },
            confirmButton = { TextAction(onClick = { exporting = false }) { Text(tr("取消")) } },
        )
    }
}
