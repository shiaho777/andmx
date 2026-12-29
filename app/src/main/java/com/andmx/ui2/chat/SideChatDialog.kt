package com.andmx.ui2.chat

import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import com.andmx.ui2.settings.tr
import com.andmx.ui2.theme.TextAction
import com.andmx.ui2.theme.WorkbenchDialog
import ui.feice.mochi.basic.MochiComposerBar
import ui.feice.mochi.basic.MochiComposerBarDefaults
import ui.feice.mochi.basic.MochiMessageBubble
import ui.feice.mochi.basic.MochiMessageBubbleColors

@Composable
fun SideChatDialog(
    excerpt: String,
    onSubmit: (String) -> Unit,
    onShare: ((String) -> Unit)? = null,
    onDismiss: () -> Unit,
) {
    var question by rememberSaveable(excerpt) { mutableStateOf("") }
    val colors = MaterialTheme.colorScheme
    WorkbenchDialog(
        onDismissRequest = onDismiss,
        title = { Text(tr("侧聊这段回复")) },
        text = {
            MochiMessageBubble(
                outgoing = false,
                modifier = Modifier.fillMaxWidth(),
                colors = MochiMessageBubbleColors(colors.surfaceContainerLow, colors.onSurface),
            ) {
                SelectionContainer {
                    Text(
                        excerpt.take(600),
                        style = MaterialTheme.typography.bodyMedium,
                        maxLines = 6,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            MochiComposerBar(
                value = question,
                onValueChange = { question = it },
                onSend = { if (question.isNotBlank()) onSubmit(question.trim()) },
                placeholder = tr("针对这段内容提问…"),
                colors = MochiComposerBarDefaults.colors(platterContainer = colors.surfaceContainer),
                modifier = Modifier.consumeWindowInsets(WindowInsets.navigationBars.union(WindowInsets.ime)),
            )
        },
        confirmButton = {
            if (onShare != null) TextAction(onClick = { onShare(excerpt) }) { Text(tr("分享选段")) }
        },
        dismissButton = { TextAction(onClick = onDismiss) { Text(tr("取消")) } },
    )
}
