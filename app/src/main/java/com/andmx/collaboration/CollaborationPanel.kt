package com.andmx.collaboration

import android.net.ConnectivityManager
import android.net.Network
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.andmx.data.sourceExcerpt
import com.andmx.ui2.chat.ChatViewModel
import com.andmx.ui2.theme.PrimaryAction
import com.andmx.ui2.theme.TextAction
import com.andmx.ui2.theme.TonalAction
import com.andmx.workspace.DeviceSsh
import com.andmx.workspace.ProjectManager
import com.andmx.workspace.RemoteWorkspaceSpec
import kotlinx.coroutines.*
import ui.feice.mochi.basic.MochiChip
import ui.feice.mochi.m3.M3OutlinedTextField

internal val phases = mapOf(
    "draft" to "待分配", "connecting" to "准备会话", "ready" to "待发送", "configuring" to "更新模型",
    "running" to "执行中", "done" to "待审阅", "failed" to "失败", "stopped" to "已停止", "interrupted" to "任务中断",
)

@Composable
internal fun Strip(content: @Composable RowScope.() -> Unit) {
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp), content = content)
}

@Composable
internal fun Detail(text: String) {
    Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun Monitor(board: AgentBoard) {
    val owner = LocalLifecycleOwner.current
    val context = LocalContext.current
    LaunchedEffect(owner) {
        owner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            val manager = context.getSystemService(ConnectivityManager::class.java)
            val callback = object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) {
                    launch(Dispatchers.Main) { board.refreshAll() }
                }
            }
            manager?.registerDefaultNetworkCallback(callback)
            try {
                while (isActive) {
                    board.refreshAll()
                    delay(if (board.warnings.value.isEmpty()) 1100L else 4000L)
                }
            } finally {
                manager?.unregisterNetworkCallback(callback)
            }
        }
    }
}

@Composable
internal fun CollaborationPanel(vm: ChatViewModel, onRemote: () -> Unit, dismiss: () -> Unit, reviewApprovals: Boolean = false, onReport: ((String) -> Unit)? = null) {
    val context = LocalContext.current
    val board = remember { AgentBoard.get(context) }
    val tasks by board.tasks.collectAsState()
    val ready by board.ready.collectAsState()
    val warnings by board.warnings.collectAsState()
    val busy by board.busy.collectAsState()
    val approvals by vm.pendingApprovals.collectAsState()
    val profiles by vm.remoteProfiles.collectAsState()
    val current by vm.currentConversationId.collectAsState()
    val scope = rememberCoroutineScope()
    var tab by remember { mutableIntStateOf(if (reviewApprovals) 1 else 0) }
    val dao = remember { com.andmx.data.AndmxDatabase.get(context).dao() }
    val ids = approvals.keys.toList()
    val parents by remember(ids) { dao.observeParents(ids) }.collectAsState(emptyList())
    val owners = parents.associate { it.childConversationId to it.parentConversationId }
    val projects by produceState(emptyMap<Long, String>(), ids) {
        value = ids.associateWith { dao.getConversation(it)?.project.orEmpty() }
    }
    fun localProject(id: Long) = "本机 · " + projects[id].orEmpty().ifBlank { "默认项目" }
    fun externalProject(target: AgentTarget) = "${target.location} · ${target.project}"
    val options = (ids.map { localProject(it) } + tasks.filter { it.snapshot.approvals.isNotEmpty() }
        .map { externalProject(it.target) }).distinct()
    var selected by remember { mutableStateOf("") }
    val active = selected.takeIf { it in options }.orEmpty()
    val pending = approvals.values.filter { active.isEmpty() || active == localProject(it.conversationId) }
        .sortedWith(compareBy({ owners[it.conversationId] ?: it.conversationId }, { it.createdAt }))
    var draft by remember { mutableStateOf("") }
    val config by vm.composerConfig.collectAsState()
    val models = remember(config.providers) {
        config.providers.filter { it.enabled && it.isUsable }.flatMap { provider ->
            provider.models.keys.map { ModelChoice(provider.id, provider.name, it) }
        }
    }
    var template by remember { mutableStateOf(emptyList<Assignment>()) }
    var linkedOnly by remember(current) { mutableStateOf(false) }
    var filter by remember { mutableStateOf("") }
    val linked = tasks.filter { it.leader == current && current > 0 }
    val visible = if (linkedOnly && linked.isNotEmpty()) linked else tasks
    val projectsWithTasks = visible.map { externalProject(it.target) }.distinct()
    val projectFilter = filter.takeIf { it in projectsWithTasks }.orEmpty()
    var comparing by remember { mutableStateOf("") }
    val authorized by board.authorized.collectAsState()
    var pendingPlan by remember { mutableStateOf<Pair<List<Assignment>, List<Assignment>>?>(null) }
    var planError by remember { mutableStateOf("") }
    var remove by remember { mutableStateOf("") }
    val count = approvals.size + tasks.sumOf { it.snapshot.approvals.size }
    val open: (Long) -> Unit = { id -> dismiss(); vm.switchToConversation(id) }
    Monitor(board)
    Dialog(onDismissRequest = dismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize()) {
            Column(Modifier.safeDrawingPadding().imePadding().padding(horizontal = 16.dp)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("跨设备协作", style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(top = 10.dp))
                    TextAction(onClick = dismiss) { Text("关闭") }
                }
                Strip {
                    listOf("任务 ${tasks.size}", "待审批 $count", "新建分工").forEachIndexed { i, name ->
                        MochiChip(selected = tab == i, onClick = { tab = i }, label = name)
                    }
                    TextAction(onClick = onRemote) { Text("SSH 主机") }
                }
                warnings[""]?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                if (tab == 0 && tasks.isNotEmpty()) {
                    Strip {
                        if (linked.isNotEmpty()) {
                            MochiChip(selected = linkedOnly, onClick = { linkedOnly = !linkedOnly }, label = "当前主会话（${linked.size}）")
                            if (onReport != null) TextAction(onClick = {
                                onReport("请依据以下分工记录核对验收要求，指出未完成项和需要我决定的事项。\n" + coordinationReport(linked, current))
                                dismiss()
                            }) { Text("汇总到草稿") }
                        }
                        if (projectsWithTasks.size > 1) {
                            MochiChip(selected = projectFilter.isBlank(), onClick = { filter = "" }, label = "全部项目")
                            projectsWithTasks.forEach { project ->
                                MochiChip(selected = projectFilter == project, onClick = { filter = project }, label = project)
                            }
                        }
                    }
                }
                if (tab == 1 && options.isNotEmpty()) Strip {
                    MochiChip(selected = active.isEmpty(), onClick = { selected = "" }, label = "全部项目")
                    options.forEach { label ->
                        MochiChip(selected = active == label, onClick = { selected = label }, label = label)
                    }
                }
                if (!ready && tab != 1) return@Column
                when (tab) {
                    2 -> NewGroup(board, profiles, draft, current, models, template, { template = emptyList() }, { draft = it }, {
                        val before = draft
                        scope.launch {
                            val recent = dao.recentMessages(current, 12).asReversed()
                                .filter { it.role in setOf("user", "assistant", "tool") }.takeLast(6)
                            if (vm.currentConversationId.value == current && draft == before) {
                                draft = recent.joinToString("\n\n") { it.sourceExcerpt(4000) }
                            }
                        }
                    }) { draft = ""; template = emptyList(); filter = ""; linkedOnly = false; tab = 0 }
                    else -> LazyColumn(verticalArrangement = Arrangement.spacedBy(12.dp), contentPadding = PaddingValues(vertical = 12.dp)) {
                        if (tab == 1) {
                            if (count == 0) item { Detail("暂无待审批请求。") }
                            items(pending, key = { it.id }) { req ->
                                OutlinedCard(Modifier.fillMaxWidth()) {
                                    Column(Modifier.padding(12.dp)) {
                                        Text("${req.toolName}（本机任务 #${req.conversationId}）", style = MaterialTheme.typography.titleMedium)
                                        Detail(localProject(req.conversationId))
                                        Detail("${req.modeLabel} · ${req.risk} · ${req.summary}")
                                        if (req.reason.isNotBlank()) Detail(req.reason)
                                        owners[req.conversationId]?.let { parent ->
                                            TextAction(onClick = { open(parent) }) { Text("查看主任务 #$parent") }
                                        }
                                        TextAction(onClick = {
                                            if (vm.pendingApprovals.value[req.conversationId]?.id == req.id) open(req.conversationId)
                                        }) { Text("查看上下文并处理") }
                                    }
                                }
                            }
                        }
                        if (tab == 0 && tasks.isEmpty()) item {
                            Text("分配给本机或已连接的电脑", style = MaterialTheme.typography.titleMedium)
                            Detail("可安排一人执行、一人复核，或在独立的 Git 工作树中并行评审。每次发送前都能核对内容和目标。")
                            TonalAction(onClick = { tab = 2 }) { Text("创建第一组任务") }
                        }
                        val source = if (tab == 0) visible else tasks
                        source.groupBy { it.group }.forEach { (group, members) ->
                            if (tab == 0 && projectFilter.isNotBlank() && members.none { externalProject(it.target) == projectFilter }) return@forEach
                            if (tab == 0) item(key = group) {
                                Strip {
                                    Text("${if (members.size == 1) "单项任务" else if (members.last().after.isEmpty()) "独立评审" else "执行与复核"} #${group.take(6)}",
                                        style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 14.dp))
                                    TextAction(onClick = {
                                        template = members
                                        draft = ""
                                        tab = 2
                                    }) { Text("复用分工") }
                                    if (group in authorized) {
                                        TextAction(onClick = { board.pause(group) }) { Text("暂停后续派发") }
                                    } else if (members.all { it.target.local && (!it.started || it.snapshot.phase == "done") } && members.any { !it.started }) {
                                        TextAction(onClick = {
                                            runCatching { scheduleGroup(members, config.settings, config.providers) }
                                                .onSuccess { pendingPlan = members to it }
                                                .onFailure { planError = it.message ?: "请先处理待确认问题" }
                                        }) { Text(if (members.any { it.scheduled }) "继续派发" else "自动执行并验收") }
                                    }
                                    val owner = members.first().leader
                                    if (owner > 0 && owner != current) {
                                        TextAction(onClick = { open(owner) }) { Text("主会话 #$owner") }
                                    }
                                    if (members.count { it.snapshot.text.isNotEmpty() } > 1) {
                                        TextAction(onClick = { comparing = group }) { Text("比较成果") }
                                    }
                                    if (members.all { !it.started || it.snapshot.finished }) {
                                        TextAction(onClick = { remove = group }) { Text("移除") }
                                    }
                                }
                            }
                            items(members.filter { tab == 0 || (it.snapshot.approvals.isNotEmpty() && (active.isEmpty() || active == externalProject(it.target))) }, key = { it.id }) { task ->
                                TaskCard(task, members, board, warnings[task.id], task.id in busy, open, { text ->
                                    template = emptyList()
                                    draft = text
                                    tab = 2
                                })
                            }
                        }
                    }
                }
            }
        }
        if (planError.isNotEmpty()) AlertDialog(
            onDismissRequest = { planError = "" }, text = { Text(planError) },
            confirmButton = { TextAction(onClick = { planError = "" }) { Text("知道了") } },
        )
        pendingPlan?.let { (before, plan) ->
            AlertDialog(
                onDismissRequest = { pendingPlan = null }, title = { Text("仅派发本组待执行任务？") },
                text = {
                    Column(Modifier.verticalScroll(rememberScrollState())) {
                        Text("前置任务完成后将把结果和交付记录发送给复核模型。复核仅可读取和搜索文件。审批仍需按当前设置处理，最终采纳由你决定。")
                        plan.forEach {
                            Text("\n${it.role}  ${it.target.project}\n${it.target.provider} / ${it.target.model}")
                            Detail(if (it.started) it.handoff() else it.prompt)
                        }
                    }
                },
                confirmButton = { TextAction(onClick = { board.schedule(before, plan); pendingPlan = null }) { Text("确认派发") } },
                dismissButton = { TextAction(onClick = { pendingPlan = null }) { Text("取消") } },
            )
        }
        if (remove.isNotBlank()) AlertDialog(
            onDismissRequest = { remove = "" }, title = { Text("移除本机看板记录？") },
            text = { Text("保留会话、远端记录和工作树。") },
            confirmButton = { TextAction(onClick = { board.removeGroup(remove); remove = "" }) { Text("移除") } },
            dismissButton = { TextAction(onClick = { remove = "" }) { Text("取消") } },
        )
        if (comparing.isNotBlank()) AlertDialog(
            onDismissRequest = { comparing = "" }, title = { Text("比较成果") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    tasks.filter { it.group == comparing }.forEach {
                        Text(it.target.label, style = MaterialTheme.typography.titleMedium)
                        SelectionContainer { Text(it.snapshot.text) }
                        TextAction(enabled = it.snapshot.phase == "done" && it.question.isBlank(),
                            onClick = { board.accept(it) }) { Text(if (it.accepted) "撤销采纳" else "采纳此结果") }
                        HorizontalDivider()
                    }
                }
            }, confirmButton = { TextAction(onClick = { comparing = "" }) { Text("返回") } },
        )
    }
}

private data class ModelChoice(val provider: String, val name: String, val model: String)

@Composable
private fun NewGroup(
    board: AgentBoard, profiles: List<RemoteWorkspaceSpec>, draft: String,
    owner: Long, models: List<ModelChoice>, template: List<Assignment>, reset: () -> Unit,
    edit: (String) -> Unit, handoff: () -> Unit, created: () -> Unit,
) {
    val seed = template.firstOrNull()
    var mode by remember(template) { mutableIntStateOf(when {
        template.size < 2 -> 0
        template.last().after.isNotBlank() -> 1
        else -> 2
    }) }
    var first by remember(template) { mutableStateOf(seed?.target?.copy(resume = "")) }
    var second by remember(template) { mutableStateOf(template.getOrNull(1)?.target?.copy(resume = "")) }
    var isolate by remember(template) { mutableStateOf(seed?.isolated == true) }
    var criteria by remember(template) { mutableStateOf(seed?.criteria.orEmpty()) }
    var link by remember(owner) { mutableStateOf(owner > 0) }
    var issue by remember { mutableStateOf("") }
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Strip {
            listOf("单项任务", "执行 → 复核", "独立评审").forEachIndexed { index, label ->
                MochiChip(selected = mode == index, onClick = { mode = index }, label = label)
            }
        }
        Detail(when (mode) {
            1 -> "第一项完成后解锁复核。可编辑要交给下一台设备的内容。"
            2 -> "两份相同提问，独立查看各自的结果。两端都将从各自仓库的 HEAD 创建工作树。"
            else -> "本机使用当前模型。远端使用对应主机已安装并已登录的 ACP 程序。"
        })
        if (seed != null) {
            Detail("已复用角色和目标")
            TextAction(onClick = reset) { Text("取消复用") }
        }
        if (owner > 0) {
            MochiChip(selected = link, onClick = { link = !link }, label = "关联主会话 #$owner")
            if (link) Detail("主会话可通过 Coordinate 查看关联任务的进度和结果摘要，调用前需要批准。")
        }
        TargetPicker(if (mode == 2) "评审 A" else "执行人", profiles, board, models, first) { first = it }
        if (mode != 0) TargetPicker(if (mode == 2) "评审 B" else "复核人", profiles, board, models, second) { second = it }
        if (mode != 2) MochiChip(selected = isolate, onClick = { isolate = !isolate }, label = "从 Git HEAD 创建隔离工作树")
        M3OutlinedTextField(draft, edit, label = { Text("任务与交接材料") }, modifier = Modifier.fillMaxWidth(), minLines = 4, maxLines = 12)
        if (link && (first?.local == true || mode != 0 && second?.local == true)) {
            Detail("启动时，本机任务会继承主会话的任务约定。远程任务只发送你核对过的内容。")
        }
        M3OutlinedTextField(criteria, { criteria = it }, label = { Text("验收要求（可选）") }, modifier = Modifier.fillMaxWidth(), maxLines = 4)
        TextAction(onClick = handoff) { Text("填入近期要求、建议和工具结果（可编辑）") }
        Detail("仅保存到本机看板。发送前请检查私密内容。不同主机之间不会自动同步源码、文件或密钥。")
        if (issue.isNotEmpty()) Text(issue, color = MaterialTheme.colorScheme.error)
        PrimaryAction(enabled = first != null && (mode == 0 || second != null) && draft.isNotBlank(), onClick = {
            runCatching {
                bindGroup(assignments(first!!, second.takeIf { mode != 0 }, draft.trim(), mode == 2, isolate),
                    if (link) owner else 0L, criteria.trim())
            }
                .onSuccess { board.add(it); created() }
                .onFailure { issue = it.message ?: "无法创建" }
        }) { Text("保存到看板") }
        Spacer(Modifier.height(18.dp))
    }
}

@Composable
private fun TargetPicker(
    label: String, profiles: List<RemoteWorkspaceSpec>, board: AgentBoard, models: List<ModelChoice>, selected: AgentTarget?, choose: (AgentTarget?) -> Unit,
) {
    val context = LocalContext.current
    val manager = remember { ProjectManager(context) }
    var profile by remember { mutableStateOf<RemoteWorkspaceSpec?>(null) }
    var custom by remember { mutableStateOf("") }
    var scan by remember { mutableIntStateOf(0) }
    var info by remember { mutableStateOf<HostFeatures?>(null) }
    var status by remember { mutableStateOf("") }
    var checking by remember { mutableStateOf(false) }
    val spec = profile
    val pin = spec?.let { DeviceSsh.pin(context, it) }.orEmpty()
    LaunchedEffect(spec, scan) {
        if (spec == null || scan == 0) return@LaunchedEffect
        checking = true
        info = null
        status = "正在探测…"
        try {
            val features = board.probe(AgentTarget.from(spec, pin, custom.trim()))
            ensureActive()
            info = features
            status = listOf(if (features.files) "文件可读" else "不可读", if (features.writable) "可写" else "只读",
                if (features.git) "Git" else "无 Git HEAD",
                if (features.available.isEmpty()) "未找到 ACP" else "ACP 可用").joinToString(" · ")
        } catch (e: Exception) {
            ensureActive()
            status = e.message.orEmpty()
        } finally {
            if (isActive) checking = false
        }
    }
    OutlinedCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp)) {
            Text(label, style = MaterialTheme.typography.titleSmall)
            Strip {
                MochiChip(
                    selected = selected?.local == true,
                    onClick = {
                        profile = null
                        choose(AgentTarget(location = "本机", project = manager.hostPath.value ?: manager.guestMountPath, backend = "AndMX"))
                    },
                    label = "本机 AndMX",
                    enabled = !manager.isRemote,
                )
                profiles.forEach { item ->
                    MochiChip(
                        selected = item.id == spec?.id,
                        onClick = {
                            choose(null)
                            profile = item
                            custom = ""
                            info = null
                            checking = false
                            scan = 0
                            status = ""
                        },
                        label = item.displayName,
                    )
                }
            }
            if (profiles.isEmpty()) Detail("通过「SSH 主机」添加电脑或服务器。")
            if (manager.isRemote) Detail("如需本机执行，请先打开本机项目。")
            if (spec != null) {
                Detail("${spec.sshTarget}:${spec.port} · ${spec.remotePath}")
                if (pin.isBlank()) Detail("请先到 SSH 主机核对指纹。")
                else {
                    M3OutlinedTextField(custom, { custom = it }, label = { Text("其他程序名（可选，如 team-acp）") }, singleLine = true)
                    TextAction(enabled = !checking, onClick = { choose(null); scan++ }) { Text("检查主机与可用 Agent") }
                    Detail(status)
                    Strip {
                        info?.available?.forEach { name ->
                            MochiChip(
                                selected = selected?.backend == name,
                                onClick = { choose(AgentTarget.from(spec, pin, name)) },
                                label = name,
                            )
                        }
                    }
                }
            } else selected?.let { target ->
                Detail("${target.label} · ${target.project}")
                if (target.local && models.isNotEmpty()) Strip {
                    MochiChip(selected = target.model.isBlank(), label = "跟随当前模型", onClick = {
                        choose(target.copy(provider = "", model = ""))
                    })
                    models.forEach { option ->
                        MochiChip(selected = target.provider == option.provider && target.model == option.model,
                            label = "${option.name}（${option.model}）",
                            onClick = { choose(target.copy(provider = option.provider, model = option.model)) })
                    }
                }
            }
        }
    }
}
