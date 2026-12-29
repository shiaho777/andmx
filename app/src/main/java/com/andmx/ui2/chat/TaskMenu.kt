package com.andmx.ui2.chat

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
import androidx.compose.material.icons.outlined.Description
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
) {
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
                if (onShare != null) {
                    MochiListRow(tr("分享对话"), onClick = pick(onShare), leading = { Icon(Icons.Outlined.Share, null) })
                }
                if (onExport != null) {
                    MochiListRow(tr("分享对话文本文件"), onClick = pick(onExport), leading = { Icon(Icons.Outlined.Description, null) })
                }
                MochiListRow(tr("从文件导入对话并继续"), onClick = pick(onImport), leading = { Icon(Icons.Outlined.FileOpen, null) })
            }
        },
    ) {
        ActionIcon(onClick = { open = !open }, modifier = Modifier.size(46.dp), style = MochiButtonStyle.Tonal) {
            Icon(Icons.Outlined.MoreVert, tr("更多操作"))
        }
    }
}
