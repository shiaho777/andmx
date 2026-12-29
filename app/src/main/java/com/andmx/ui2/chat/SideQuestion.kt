package com.andmx.ui2.chat

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.andmx.llm.ApiMessage
import com.andmx.ui2.theme.TextAction
import com.andmx.ui2.theme.WorkbenchSheet

internal data class SideQuestion(
    val owner: Long,
    val question: String,
    val answer: String = "",
    val error: String? = null,
    val busy: Boolean = true,
)

internal fun settledText(history: List<ApiMessage>, limit: Int = 24_000): String {
    val blocks = ArrayDeque<String>()
    var total = 0
    var index = 0
    while (index < history.size) {
        val message = history[index++]
        val calls = message.toolCalls.orEmpty()
        if (message.role == "system" || message.role == "tool") continue
        val text = if (calls.isEmpty()) {
            val body = message.content?.takeIf { it.isNotBlank() } ?: continue
            "${message.role}: ${body.takeLast(6000)}"
        } else {
            val remaining = calls.mapTo(mutableSetOf()) { it.id }
            val batch = mutableListOf<String>()
            while (index < history.size && history[index].role == "tool") {
                val result = history[index++]
                if (remaining.remove(result.toolCallId)) batch += "${result.name}: ${result.content.orEmpty().takeLast(1200)}"
            }
            if (remaining.isNotEmpty()) break
            batch.joinToString("\n").takeLast(6000)
        }
        blocks.addLast(text)
        total += text.length + 1
        while (total > limit && blocks.size > 1) total -= blocks.removeFirst().length + 1
    }
    return blocks.joinToString("\n").takeLast(limit)
}

@Composable
internal fun SideQuestionSheet(state: SideQuestion, dismiss: () -> Unit, insert: (String) -> Unit) {
    WorkbenchSheet(onDismiss = dismiss) {
        Column(Modifier.fillMaxWidth().padding(20.dp)) {
            Text("临时提问", style = MaterialTheme.typography.titleLarge)
            Text("只参考已完成的对话内容，不会修改任务或调用工具。", style = MaterialTheme.typography.bodySmall)
            SelectionContainer(Modifier.weight(1f, fill = false)) {
                Column(Modifier.verticalScroll(rememberScrollState()).padding(vertical = 16.dp)) {
                    Text(state.question, style = MaterialTheme.typography.titleMedium)
                    Text(state.error ?: state.answer.ifBlank { "正在回答…" }, Modifier.padding(top = 12.dp))
                }
            }
            Row(Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                TextAction(onClick = dismiss) { Text(if (state.busy) "取消提问" else "关闭") }
                Spacer(Modifier.weight(1f))
                if (!state.busy && state.error == null) {
                    TextAction(onClick = { insert(state.answer) }) { Text("加入草稿") }
                }
            }
        }
    }
}
