package com.andmx.ui2.chat

import com.andmx.ui2.theme.WorkbenchDialog
import com.andmx.ui2.theme.pressAction
import ui.feice.mochi.shape.MochiRoundedRectangle
import com.andmx.ui2.settings.tr
import com.andmx.ui2.theme.Chrome
import com.andmx.ui2.theme.TextAction
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.andmx.agent.changeTotals
import com.andmx.workspace.FileChange

@Composable
fun RewindBar(
    changes: List<FileChange>,
    rewindResult: ChatController.RewindResult?,
    onOpen: () -> Unit,
    onDismissResult: () -> Unit,
    modifier: Modifier = Modifier,
) {
    if (changes.isEmpty() && rewindResult == null) return

    if (changes.isNotEmpty()) {
        val totals = remember(changes) { changeTotals(changes) }
        Row(
            modifier
                .fillMaxWidth()
                .padding(horizontal = Chrome.gutter, vertical = 2.dp)
                .clip(MochiRoundedRectangle(12.dp))
                .background(MaterialTheme.colorScheme.surfaceContainer)
                .pressAction { onOpen() }
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                Icons.Outlined.Description,
                null,
                Modifier.size(14.dp),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.width(8.dp))
            Text(tr("改动 ${changes.size} 个文件"),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.weight(1f),
            )
            Text("+${totals.added}", color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelMedium)
            Spacer(Modifier.width(6.dp))
            Text("−${totals.removed}", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.labelMedium)
            Spacer(Modifier.width(12.dp))
            Text(tr("查看"),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }

    val res = rewindResult
    if (res != null) {
        WorkbenchDialog(
            scrollBody = false,
            onDismissRequest = onDismissResult,
            title = { Text(tr("撤回结果")) },
            text = {
                Column(Modifier.heightIn(max = 320.dp).verticalScroll(rememberScrollState())) {
                    Text(tr("已恢复 ${res.reverted} 项文件改动。"), style = MaterialTheme.typography.bodySmall)
                    if (res.unsafe > 0) {
                        Spacer(Modifier.padding(3.dp))
                        Text(tr("${res.unsafe} 项因被外部改动而跳过："),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                        )
                        res.unsafePaths.forEach {
                            Text(
                                it,
                                style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                                color = MaterialTheme.colorScheme.error.copy(alpha = 0.85f),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            },
            confirmButton = {
                TextAction(onClick = onDismissResult) { Text(tr("知道了")) }
            },
        )
    }
}
