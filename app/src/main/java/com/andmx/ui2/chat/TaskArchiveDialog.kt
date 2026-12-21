package com.andmx.ui2.chat

import androidx.room.withTransaction
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.andmx.data.AndmxDatabase
import com.andmx.data.ArchiveOptions
import com.andmx.data.TaskArchive
import kotlinx.coroutines.*

@Composable
internal fun TaskArchiveDialog(owner: Long, dismiss: () -> Unit) {
    val context = LocalContext.current
    val resolver = context.contentResolver
    val scope = rememberCoroutineScope()
    var options by remember { mutableStateOf(ArchiveOptions()) }
    var archive by remember { mutableStateOf<TaskArchive?>(null) }
    var bytes by remember { mutableStateOf<ByteArray?>(null) }
    var busy by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("") }

    fun run(action: suspend () -> Unit) {
        busy = true
        status = ""
        scope.launch {
            try {
                action()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                status = if (e is kotlinx.serialization.SerializationException) "无法解析任务归档" else
                    e.message?.take(160) ?: "操作失败，请检查文件"
            } finally { busy = false }
        }
    }

    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        val content = bytes
        if (uri != null && content != null) run {
            withContext(Dispatchers.IO) { requireNotNull(resolver.openOutputStream(uri, "wt")).use { it.write(content) } }
            status = "已导出 ${content.size} 字节"
        }
    }
    val open = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) run {
            bytes = null
            archive = withContext(Dispatchers.IO) { requireNotNull(resolver.openInputStream(uri)).use(TaskArchive::read) }
        }
    }
    val data = archive
    AlertDialog(
        onDismissRequest = dismiss,
        title = { Text(if (data == null) "任务树归档" else if (bytes == null) "只读归档" else "导出预览") },
        text = {
            Column {
                if (busy) LinearProgressIndicator()
                if (status.isNotBlank()) Text(status)
                if (data == null) {
                    LazyColumn {
                        item { Text("明文 JSON，最多 12 MiB。默认包含本对话的标题、用户和助手正文。正文也可能含敏感信息。") }
                        item { OptionRow("所有子任务", options.children, !busy) { options = options.copy(children = it) } }
                        item { OptionRow("工具摘要（前 600 字）", options.tools, !busy) { options = options.copy(tools = it) } }
                        item { OptionRow("内联文档、图片与可用视频", options.media, !busy) { options = options.copy(media = it) } }
                        item { OptionRow("回答版本关系", options.versions, !busy) { options = options.copy(versions = it) } }
                        item { TextButton(enabled = !busy, onClick = { open.launch(arrayOf("*/*")) }) { Text("导入归档 · 仅读取") } }
                    }
                } else {
                    val entries = remember(data) { data.threads.flatMap { it.messages } }
                    val media = remember(data) { entries.flatMap { it.attachments } }
                    Text("${data.threads.size} 个任务 · ${entries.size} 条消息 · 工具 ${entries.count { it.role == "tool" }} 条")
                    Text("媒体 ${media.size} 项（缺失 ${media.count { it.base64 == null }}） · 版本链接 ${data.threads.sumOf { it.versions.size }} 条")
                    bytes?.let { Text("${it.size} 字节 · 保存前请核对敏感内容", color = MaterialTheme.colorScheme.error) }
                    LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        data.threads.forEach { thread ->
                            item {
                                HorizontalDivider()
                                Text("#${thread.id} ${thread.title}", style = MaterialTheme.typography.titleMedium)
                                thread.parent?.let { Text("上级任务 #$it") }
                            }
                            items(thread.versions) { Text("版本 ${it.key} · 对话 #${it.thread} · 消息 #${it.prompt}") }
                            items(thread.messages) { entry ->
                                Column {
                                    Text("${entry.role} #${entry.id}", color = MaterialTheme.colorScheme.primary)
                                    Text(entry.text, style = MaterialTheme.typography.bodySmall)
                                    entry.attachments.forEach {
                                        Text("${it.name} · ${it.mime} · ${if (it.base64 == null) "缺失" else "已内嵌"}")
                                    }
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            if (data == null) TextButton(enabled = !busy && owner > 0, onClick = {
                run {
                    val result = withContext(Dispatchers.IO) {
                        val database = AndmxDatabase.get(context)
                        val tree = database.withTransaction { TaskArchive.build(database.dao(), owner, options) }
                        tree to tree.encode()
                    }
                    archive = result.first
                    bytes = result.second
                }
            }) { Text("生成预览") }
            else if (bytes != null) TextButton(enabled = !busy, onClick = { save.launch("andmx-task-$owner.json") }) { Text("保存归档") }
        },
        dismissButton = {
            TextButton(onClick = {
                if (data == null || busy) dismiss() else {
                    archive = null
                    bytes = null
                    status = ""
                }
            }) { Text(if (data != null && !busy) "返回" else "关闭") }
        },
    )
}

@Composable
private fun OptionRow(text: String, checked: Boolean, enabled: Boolean, change: (Boolean) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Checkbox(checked, onCheckedChange = change, enabled = enabled)
        Text(text)
    }
}
