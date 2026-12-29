package com.andmx.ui2.chat

import com.andmx.ui2.theme.WorkbenchDialog
import ui.feice.mochi.list.MochiListRow
import ui.feice.mochi.list.MochiListSection
import androidx.room.withTransaction
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.andmx.data.AndmxDatabase
import com.andmx.data.ArchiveOptions
import com.andmx.data.TaskArchive
import kotlinx.coroutines.*
import com.andmx.ui2.theme.TextAction
import ui.feice.mochi.basic.MochiWavyProgressBar
import ui.feice.mochi.m3.M3Checkbox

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
    WorkbenchDialog(
        scrollBody = false,
        onDismissRequest = dismiss,
        title = { Text(if (data == null) "任务树归档" else if (bytes == null) "只读归档" else "导出预览") },
        text = {
            Column {
                if (busy) MochiWavyProgressBar(progress = null)
                if (status.isNotBlank()) Text(status)
                if (data == null) {
                    LazyColumn {
                        item { Text("明文 JSON，最多 12 MiB。默认包含本对话的标题、用户和助手正文。正文也可能含敏感信息。") }
                        item { OptionRow("所有子任务", options.children, !busy) { options = options.copy(children = it) } }
                        item { OptionRow("工具摘要（前 600 字）", options.tools, !busy) { options = options.copy(tools = it) } }
                        item { OptionRow("内联文档、图片与可用视频", options.media, !busy) { options = options.copy(media = it) } }
                        item { OptionRow("回答版本关系", options.versions, !busy) { options = options.copy(versions = it) } }
                        item { TextAction(enabled = !busy, onClick = { open.launch(arrayOf("*/*")) }) { Text("以只读方式导入归档") } }
                    }
                } else {
                    val entries = remember(data) { data.threads.flatMap { it.messages } }
                    val media = remember(data) { entries.flatMap { it.attachments } }
                    LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        item {
                            MochiListSection {
                                MochiListRow("任务", value = "${data.threads.size}")
                                MochiListRow("消息", value = "${entries.size}", subtitle = "其中工具消息 ${entries.count { it.role == "tool" }} 条")
                                MochiListRow("媒体", value = "${media.size}", subtitle = "缺失 ${media.count { it.base64 == null }} 项")
                                MochiListRow("版本链接", value = "${data.threads.sumOf { it.versions.size }}")
                                bytes?.let {
                                    MochiListRow("文件大小", value = "${it.size} 字节", subtitle = "保存前请核对敏感内容", destructive = true)
                                }
                            }
                        }
                        data.threads.forEach { thread ->
                            item {
                                HorizontalDivider()
                                Text("#${thread.id} ${thread.title}", style = MaterialTheme.typography.titleMedium)
                                thread.parent?.let { Text("上级任务 #$it") }
                            }
                            items(thread.versions) {
                                MochiListRow("版本 ${it.key}", subtitle = "对话 #${it.thread} 的消息 #${it.prompt}")
                            }
                            items(thread.messages) { entry ->
                                Column {
                                    Text("${entry.role} #${entry.id}", color = MaterialTheme.colorScheme.primary)
                                    Text(entry.text, style = MaterialTheme.typography.bodySmall)
                                    entry.attachments.forEach {
                                        MochiListRow(
                                            title = it.name,
                                            subtitle = it.mime,
                                            value = if (it.base64 == null) "缺失" else "已内嵌",
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            if (data == null) TextAction(enabled = !busy && owner > 0, onClick = {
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
            else if (bytes != null) TextAction(enabled = !busy, onClick = { save.launch("andmx-task-$owner.json") }) { Text("保存归档") }
        },
        dismissButton = {
            TextAction(onClick = {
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
        M3Checkbox(checked, onCheckedChange = change, enabled = enabled)
        Text(text)
    }
}
