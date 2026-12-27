package com.andmx.ui2.chat

import com.andmx.ui2.settings.tr
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.andmx.ui2.theme.TextAction
import ui.feice.mochi.m3.M3OutlinedTextField

@Composable
fun SideChatDialog(
    excerpt: String,
    onSubmit: (String) -> Unit,
    onShare: ((String) -> Unit)? = null,
    onDismiss: () -> Unit,
) {
    var question by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(tr("侧聊这段回复")) },
        text = {
            Column(Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState())) {
                Text(
                    excerpt.take(600),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 8,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.padding(6.dp))
                M3OutlinedTextField(
                    value = question,
                    onValueChange = { question = it },
                    modifier = Modifier.fillMaxWidth(),
                    placeholder = { Text(tr("针对这段内容提问…")) },
                    minLines = 2,
                )
                if (onShare != null) {
                    TextAction(onClick = { onShare(excerpt) }) { Text(tr("分享选段")) }
                }
            }
        },
        confirmButton = {
            TextAction(
                onClick = { if (question.isNotBlank()) onSubmit(question.trim()) },
                enabled = question.isNotBlank(),
            ) { Text(tr("开始侧聊")) }
        },
        dismissButton = {
            TextAction(onClick = onDismiss) { Text(tr("取消")) }
        },
    )
}
