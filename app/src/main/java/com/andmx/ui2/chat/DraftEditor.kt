package com.andmx.ui2.chat

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.andmx.ui2.theme.TextAction

@Composable
internal fun DraftEditor(
    value: TextFieldValue,
    attachments: Int,
    change: (TextFieldValue) -> Unit,
    close: () -> Unit,
) {
    Dialog(onDismissRequest = close, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        val focus = remember { FocusRequester() }
        Surface(Modifier.fillMaxSize()) {
            Column(Modifier.safeDrawingPadding().imePadding().padding(horizontal = 16.dp)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                    Text("编辑草稿", style = MaterialTheme.typography.titleLarge)
                    TextAction(onClick = close) { Text("完成") }
                }
                Text("仅保存文字，$attachments 个附件仅本次保留。最近 ${DraftStore.MAX_DRAFTS} 份草稿，每份最多 ${DraftStore.MAX_CHARS} 字符。",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                OutlinedTextField(
                    value = value, onValueChange = change,
                    modifier = Modifier.fillMaxWidth().weight(1f).padding(vertical = 12.dp).focusRequester(focus),
                    placeholder = { Text("输入需求、代码或错误信息") },
                )
                val length = value.text.length
                Text(if (length > DraftStore.MAX_CHARS) "$length 字符，超出部分不会持久保存" else "$length 字符",
                    color = if (length > DraftStore.MAX_CHARS) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.labelMedium, modifier = Modifier.padding(bottom = 10.dp))
            }
        }
        LaunchedEffect(Unit) { focus.requestFocus() }
    }
}
