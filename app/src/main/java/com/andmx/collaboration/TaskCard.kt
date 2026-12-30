package com.andmx.collaboration

import androidx.compose.ui.Alignment
import ui.feice.mochi.list.MochiListStatusChip
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.andmx.ui2.theme.TextAction
import com.andmx.ui2.theme.TonalAction
import java.util.UUID
import ui.feice.mochi.basic.MochiChip
import ui.feice.mochi.m3.M3WavyProgressBar
import ui.feice.mochi.m3.M3OutlinedTextField

@Composable
internal fun TaskCard(
    task: Assignment, group: List<Assignment>, board: AgentBoard, warning: String?,
    busy: Boolean, open: (Long) -> Unit, handoff: (String) -> Unit,
) {
    val state = task.snapshot
    val target = task.target
    val enabled = !busy && task.unlocked(group)
    var expanded by remember(task.id) { mutableStateOf(!task.started) }
    var prompt by remember(task.id, task.prompt) { mutableStateOf(task.prompt) }
    var question by remember(task.id, task.question) { mutableStateOf(task.question) }
    var action by remember { mutableStateOf("") }
    var selected by remember { mutableStateOf("") }
    var allowOption by remember { mutableStateOf("") }
    OutlinedCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            val status = when {
                !task.unlocked(group) -> "等待执行人完成"
                state.approvals.isNotEmpty() -> "待审批"
                task.accepted -> "已采纳"
                else -> phases[state.phase] ?: state.phase
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(task.role, color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelLarge)
                MochiListStatusChip(status)
            }
            Text(target.label, style = MaterialTheme.typography.titleMedium)
            Detail(state.path.ifBlank { target.project })
            if (task.isolated) Detail("独立工作树 · 从 HEAD 开始")
            if (target.resume.isNotEmpty()) Detail("续接会话 ${target.resume}")
            if (warning != null) Text(warning, color = MaterialTheme.colorScheme.error)
            if (state.note.isNotEmpty()) Detail(state.note)
            if (task.question.isNotBlank()) Text("待确认问题：${task.question}")
            if (busy) M3WavyProgressBar(progress = null, modifier = Modifier.fillMaxWidth())
            if (!task.started || state.phase == "ready") {
                M3OutlinedTextField(prompt, { prompt = it }, label = { Text("待发送内容") },
                    modifier = Modifier.fillMaxWidth(), minLines = 2, maxLines = 9, enabled = enabled)
                group.firstOrNull { it.id == task.after && it.snapshot.phase == "done" }?.let { prior ->
                    TextAction(enabled = enabled, onClick = { prompt = task.prompt + "\n\n" + prior.handoff() }) {
                        Text("填入执行成果与来源")
                    }
                }
            } else Detail(if (expanded) task.prompt else task.prompt.take(160))
            if (state.phase == "ready") {
                Detail("${state.agent} · 会话 ${state.session} · 设置经后端确认后，对本会话下一次发送生效")
                state.options.forEach { option ->
                    Detail(option.name)
                    Strip {
                        option.choices.forEach { choice ->
                            MochiChip(
                                selected = option.value == choice.id,
                                onClick = { board.act(task, "configure", choice.id, option.id) },
                                label = choice.name,
                                enabled = enabled && state.approvals.isEmpty(),
                            )
                        }
                    }
                }
                if (state.canLoad && state.history.isNotEmpty()) {
                    Detail("同目录历史 · 选择后创建续接草稿")
                    Strip {
                        state.history.forEach { entry ->
                            TextAction(onClick = { selected = entry.id; action = "resume" }) { Text(entry.name.take(42)) }
                        }
                    }
                }
            }
            state.approvals.forEach { approval ->
                HorizontalDivider()
                Text("本次远端请求审批", style = MaterialTheme.typography.titleSmall)
                SelectionContainer { Text(approval.title, style = MaterialTheme.typography.bodySmall) }
                approval.choices.forEach { choice ->
                    val allow = choice.kind == "allow_once"
                    TextAction(enabled = enabled, onClick = {
                        if (allow) { selected = approval.id; allowOption = choice.id; action = "allow" }
                        else board.act(task, "answer", choice.id, approval.id)
                    }) { Text((if (allow) "允许一次：" else "拒绝：") + choice.name) }
                }
                TextAction(enabled = enabled, onClick = { board.act(task, "answer", "", approval.id) }) { Text("取消请求") }
            }
            Strip {
                if (!task.started || state.phase == "ready") {
                    TonalAction(enabled = enabled && prompt.isNotBlank() && state.approvals.isEmpty(), onClick = {
                        action = if (!task.started) "prepare" else "send"
                    }) { Text(if (target.local) "本机运行" else if (!task.started) "准备远端会话" else "发送给 ${target.backend}") }
                }
                if (state.phase == "connecting" && warning != null) {
                    TextAction(enabled = !busy, onClick = { action = "prepare" }) { Text("重新核对并准备") }
                }
                if (task.conversation > 0) TextAction(onClick = { open(task.conversation) }) { Text("打开对话") }
                if (task.started && !state.finished) {
                    TextAction(enabled = !busy, onClick = { board.refresh(task.id) }) { Text("刷新") }
                    TextAction(enabled = !busy, onClick = { action = "stop" }) { Text("停止") }
                }
                if (state.finished && state.canLoad && state.session.isNotBlank() && !task.isolated) {
                    TextAction(onClick = { selected = state.session; action = "resume" }) { Text("继续会话") }
                }
                TextAction(onClick = { expanded = !expanded }) { Text(if (expanded) "收起" else "详情") }
            }
            if (expanded) {
                Detail("任务 ${task.id}")
                if (state.historyText.isNotBlank()) Detail("历史\n${state.historyText.takeLast(4000)}")
                state.deliveries.forEach { SelectionContainer { Detail(it) } }
                if (state.tools.isNotEmpty()) SelectionContainer { Detail(state.tools.joinToString("\n")) }
                M3OutlinedTextField(question, { question = it }, label = { Text("待确认问题（仅记录在本机）") }, modifier = Modifier.fillMaxWidth())
                if (question != task.question) TextAction(onClick = { board.question(task.id, question.trim()) }) { Text("保存问题") }
                if (task.question.isNotEmpty()) TextAction(onClick = { board.question(task.id, "") }) { Text("已解决") }
            }
            if (state.text.isNotBlank()) {
                HorizontalDivider()
                SelectionContainer { Text(if (expanded) state.text else state.text.takeLast(800)) }
                if (state.finished) Strip {
                    TextAction(onClick = { handoff(task.handoff()) }) { Text("编辑并交接") }
                    if (state.phase == "done") TextAction(enabled = task.question.isBlank(), onClick = { board.accept(task) }) {
                        Text(if (task.accepted) "撤销采纳" else "采纳成果")
                    }
                }
            }
        }
    }
    if (action.isNotEmpty()) {
        val approval = state.approvals.find { it.id == selected }
        val title = when (action) {
            "prepare" -> if (target.local) "运行本机任务？" else "在指定主机准备会话？"
            "send" -> "确认发送并执行？"
            "stop" -> "停止此任务？"
            "resume" -> "创建续接草稿？"
            else -> "允许这一次操作？"
        }
        AlertDialog(onDismissRequest = { action = "" }, title = { Text(title) }, text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(target.label)
                Detail(state.path.ifBlank { target.project })
                if (target.fingerprint.isNotEmpty()) Detail(target.fingerprint)
                when (action) {
                    "allow" -> Text(approval?.title ?: "审批已失效")
                    "prepare" -> {
                        if (task.isolated) Text("将创建独立 Git 工作树，原文件不会自动合并。")
                        if (target.local) Text(prompt)
                        else Text("将通过 SSH 运行 Python 与已安装的 ACP 后端，在 ~/.andmx/collaboration 保存任务状态。会话可能读取项目。准备阶段不发送任务正文或手机模型密钥。")
                    }
                    "send" -> {
                        Text("后端按主机自身权限执行，只有它发出的审批请求会显示在这里。")
                        Text(prompt)
                    }
                    "stop" -> Text("已执行的操作和文件修改会保留。")
                    "resume" -> Text("目标会话 $selected。新草稿需要单独确认。")
                }
            }
        }, confirmButton = {
            TextAction(enabled = !busy && (action != "allow" || approval != null), onClick = {
                when (action) {
                    "resume" -> board.add(listOf(Assignment(target.copy(resume = selected), "", UUID.randomUUID().toString(), "续接")))
                    "allow" -> approval?.choices?.firstOrNull { it.id == allowOption && it.kind == "allow_once" }?.let {
                        board.act(task, "answer", it.id, selected)
                    }
                    else -> board.act(task, action, prompt)
                }
                action = ""
            }) { Text("确认") }
        }, dismissButton = { TextAction(onClick = { action = "" }) { Text("取消") } })
    }
}
