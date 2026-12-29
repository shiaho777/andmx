package com.andmx.ui2.chat

import com.andmx.ui2.theme.WorkbenchDialog
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.andmx.data.AndmxDatabase
import com.andmx.workspace.ProjectManager
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.collectLatest
import com.andmx.ui2.theme.TextAction
import ui.feice.mochi.basic.MochiChip
import ui.feice.mochi.basic.MochiWavyProgressBar

@Composable
internal fun DeliveryCenter(conversation: Long, dismiss: () -> Unit) {
    val context = LocalContext.current
    val projects = remember { ProjectManager(context) }
    val profile by projects.remoteSpecJson.collectAsState()
    val kind by projects.workspaceKind.collectAsState()
    val remote = remember(profile, kind) { projects.currentRemoteSpec() }
    val pin = remote?.let { com.andmx.workspace.DeviceSsh.pin(context, it) }
    var retry by remember(remote) { mutableIntStateOf(0) }
    val health = remote?.let { com.andmx.workspace.remoteHealth(it, retry) }
    val dao = remember { AndmxDatabase.get(context).dao() }
    val scope = rememberCoroutineScope()
    var project by remember { mutableStateOf(false) }
    var files by remember(conversation) { mutableStateOf<List<Pair<Long, Delivery>>?>(null) }
    var links by remember(conversation) { mutableStateOf(emptyList<Delivery>()) }
    var notice by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    LaunchedEffect(conversation) {
        val task = dao.getConversation(conversation) ?: run { files = emptyList(); return@LaunchedEffect }
        links = withContext(Dispatchers.Default) {
            val root = task.worktreePath.ifBlank {
                if (task.project.startsWith("/")) ProjectManager(context).guestMountPath else ""
            }
            dao.recentMessages(conversation, 150).filter { it.role == "assistant" }.flatMap { msg ->
                AssistantFileCitations.project(msg.content).cards.mapNotNull { card ->
                    if (card.url != null) return@mapNotNull null
                    val path = if (root.isEmpty()) card.path else card.path.removePrefix("$root/")
                    runCatching { Delivery(Delivery.relative(path), card.name, task.project, task.worktreePath) }.getOrNull()
                }
            }.distinctBy { it.path }
        }
        dao.deliveries(task.project).collectLatest { rows ->
            files = withContext(Dispatchers.Default) {
                rows.mapNotNull { row ->
                    Delivery.decode(row.content)?.takeIf { it.source.isNotBlank() && it.turn.isNotBlank() }
                        ?.let { row.conversationId to it }
                }
            }
        }
    }

    var saving by remember(conversation, remote, pin) { mutableStateOf<Pair<Long, Delivery>?>(null) }
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        val selected = saving
        saving = null
        if (uri != null && selected != null) scope.launch {
            busy = true
            notice = ""
            try {
                withContext(Dispatchers.IO) {
                    check(remote == projects.currentRemoteSpec() && (remote == null ||
                        pin != null && pin == com.andmx.workspace.DeviceSsh.pin(context, remote))) { "目标已变更，请重新选择" }
                    selected.second.save(context, requireNotNull(dao.getConversation(selected.first)), uri)
                }
                notice = "文件已保存"
            } catch (e: Exception) {
                currentCoroutineContext().ensureActive()
                notice = "保存失败，请检查文件、连接和目标位置。"
            } finally {
                busy = false
            }
        }
    }

    fun open(id: Long, delivery: Delivery) {
        if (busy) return
        busy = true
        notice = ""
        scope.launch {
            try {
                val path = withContext(Dispatchers.IO) {
                    delivery.resolve(context, requireNotNull(dao.getConversation(id)) { "来源对话已删除" })
                }
                ChatActionBus.openFile(path, addContext = false)
                dismiss()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                notice = e.message ?: "文件已不可用"
            } finally {
                busy = false
            }
        }
    }
    WorkbenchDialog(
        scrollBody = false,
        onDismissRequest = { if (!busy) dismiss() },
        title = { Text("交付文件") },
        text = {
            Column {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    MochiChip(selected = !project, onClick = { project = false }, label = "本次对话")
                    MochiChip(selected = project, onClick = { project = true }, label = "整个项目")
                }
                if (health != null && !health.export) {
                    Text(health.failure ?: if (health.checking) "正在检查远端导出能力…" else "远端缺少读取权限、realpath 或 cat")
                    if (!health.checking) TextAction(onClick = { retry++ }) { Text("重新检查") }
                }
                if (busy || files == null) MochiWavyProgressBar(progress = null, modifier = Modifier.fillMaxWidth())
                if (notice.isNotEmpty()) Text(notice)
                val results = files.orEmpty().filter { project || it.first == conversation }
                LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (results.isEmpty() && files != null) item {
                        Text("暂无正式交付。可以请助手使用 deliver_file 登记最终文件。")
                    }
                    items(results) { (id, file) ->
                        OutlinedCard(onClick = { open(id, file) }, enabled = !busy, modifier = Modifier.fillMaxWidth()) {
                            Column(Modifier.padding(12.dp)) {
                                Text(file.purpose, style = MaterialTheme.typography.titleSmall)
                                Text(file.path)
                                Text("对话 #$id\n${file.source.take(48)}", style = MaterialTheme.typography.bodySmall)
                                TextAction(onClick = {
                                    saving = id to file
                                    save.launch(file.path.substringAfterLast('/'))
                                }, enabled = !busy && health?.export != false) { Text("另存为") }
                            }
                        }
                    }
                    if (!project && links.isNotEmpty()) {
                        item { Text("最近消息中的文件引用", style = MaterialTheme.typography.titleSmall) }
                        items(links) { file ->
                            TextAction(onClick = { open(conversation, file) }, enabled = !busy) { Text(file.path) }
                        }
                    }
                }
            }
        },
        confirmButton = { TextAction(onClick = dismiss, enabled = !busy) { Text("关闭") } },
    )
}
