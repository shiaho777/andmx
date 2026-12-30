package com.andmx.collaboration

import android.content.Context
import android.util.AtomicFile
import com.andmx.data.ConversationRepository
import com.andmx.agent.TaskRunner
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Inject
import javax.inject.Provider
import javax.inject.Singleton
import com.andmx.workspace.LocalWorktree
import com.andmx.workspace.ProjectManager
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.encodeToString
import java.io.File

@kotlinx.serialization.Serializable
private data class Receipt(val path: String, val purpose: String, val turn: String, val source: String)

@EntryPoint
@InstallIn(SingletonComponent::class)
internal interface BoardEntryPoint {
    fun board(): AgentBoard
}

@Singleton
internal class AgentBoard @Inject constructor(
    @ApplicationContext private val context: Context,
    private val repo: ConversationRepository,
    private val runner: Provider<TaskRunner>,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val store = AtomicFile(File(context.noBackupFilesDir, "collaboration.json"))
    private val gate = Mutex()
    private val link = AgentLink(context)
    private val controller get() = runner.get()
    val tasks = MutableStateFlow<List<Assignment>>(emptyList())
    val busy = MutableStateFlow(emptySet<String>())
    val warnings = MutableStateFlow(emptyMap<String, String>())
    val ready = MutableStateFlow(false)
    private val polling = mutableSetOf<String>()
    val authorized = MutableStateFlow(emptySet<String>())

    init {
        scope.launch {
            try {
                tasks.value = withContext(Dispatchers.IO) {
                    if (store.baseFile.exists()) wire.decodeFromString<List<Assignment>>(store.readFully().decodeToString())
                    else emptyList()
                }
                ready.value = true
            } catch (e: Exception) {
                warnings.value = mapOf("" to "无法打开协作记录，已保留原文件")
            }
        }
    }

    private suspend fun change(update: (List<Assignment>) -> List<Assignment>) = gate.withLock {
        check(ready.value)
        val next = update(tasks.value)
        if (next == tasks.value) return@withLock
        withContext(Dispatchers.IO) {
            val bytes = wire.encodeToString(next).encodeToByteArray()
            val stream = store.startWrite()
            try {
                stream.write(bytes)
                store.finishWrite(stream)
            } catch (e: Exception) {
                store.failWrite(stream)
                throw e
            }
        }
        tasks.value = next
    }

    private suspend fun patch(id: String, block: (Assignment) -> Assignment) {
        change { all -> all.map { if (it.id == id) block(it) else it } }
    }

    private fun run(id: String, block: suspend () -> Unit) {
        if (id in busy.value) return
        busy.value += id
        warnings.value -= id
        scope.launch {
            try {
                block()
            } catch (e: Exception) {
                ensureActive()
                warnings.value += id to (e.message ?: "操作失败")
            } finally {
                busy.value -= id
            }
        }
    }

    fun add(items: List<Assignment>) = run("") {
        change { all ->
            check(items.none { item -> all.any { it.id == item.id } })
            items + all
        }
    }

    suspend fun reuse(leader: Long, group: String, prompt: String, criteria: String): List<Assignment> {
        var added = emptyList<Assignment>()
        change { all ->
            val members = all.filter { it.group == group && it.leader == leader }
            added = repeatGroup(members, prompt, criteria)
            added + all
        }
        return added
    }

    fun question(id: String, value: String) = run(id) {
        tasks.value.firstOrNull { it.id == id }?.let { pause(it.group) }
        patch(id) { it.copy(question = value) }
    }

    fun accept(item: Assignment) = run(item.id) {
        change { all ->
            require(item.snapshot.phase == "done" && item.question.isBlank())
            all.map {
                if (it.group != item.group) it
                else it.copy(accepted = it.id == item.id && !item.accepted)
            }
        }
    }

    fun removeGroup(group: String) = run("") {
        change { all ->
            check(all.filter { it.group == group }.all { it.id !in busy.value && (!it.started || it.snapshot.finished) })
            all.filterNot { it.group == group }
        }
    }

    private fun checkLocal(item: Assignment) {
        val active = ProjectManager(context)
        check(!active.isRemote && (active.hostPath.value ?: active.guestMountPath) == item.target.project) {
            "请切回原本机项目 ${item.target.project}"
        }
    }

    fun schedule(before: List<Assignment>, plan: List<Assignment>) = run("") {
        require(plan.isNotEmpty() && plan.all { it.target.local && it.group == before.first().group })
        plan.forEach { checkLocal(it) }
        val group = plan.first().group
        change { all ->
            check(all.filter { it.group == group } == before && before.none { it.id in busy.value }) { "任务状态已变，请刷新" }
            plan + all.filterNot { it.group == group }
        }
        authorized.value += group
        dispatch(group)
    }

    fun pause(group: String) {
        authorized.value -= group
    }

    private fun dispatch(group: String) {
        if (group !in authorized.value) return
        val all = tasks.value.filter { it.group == group }
        if (all.none { !it.started } || all.any { it.question.isNotBlank() || it.started && it.snapshot.phase !in setOf("running", "done") }) {
            pause(group)
            return
        }
        all.filter { it.readyForDispatch(all) }.forEach { item ->
            run(item.id) {
                try {
                    launchLocal(item, all)
                } catch (error: Exception) {
                    pause(group)
                    throw error
                }
            }
        }
    }

    private suspend fun launchLocal(item: Assignment, plan: List<Assignment>? = null) {
        checkLocal(item)
        val project = item.target.project
        val notes = if (item.leader <= 0) "" else requireNotNull(repo.conversation(item.leader)) {
            "主会话已移除，请重新建立分工"
        }.taskNotes
        val prior = plan?.firstOrNull { it.id == item.after }
        val worktree = when {
            prior?.isolated == true -> prior.snapshot.path.also { require(it.isNotBlank() && it != project) }
            item.isolated -> LocalWorktree.create(context, project).path
            else -> ""
        }
        if (plan != null) check(item.group in authorized.value && tasks.value.contains(item)) { "已暂停派发" }
        checkLocal(item)
        val id = repo.createConversation(project, "${item.role} · ${item.prompt.take(36)}", worktree, notes)
        val next = item.copy(conversation = id, snapshot = AgentSnapshot(phase = "running", path = worktree.ifBlank { project }))
        change { all ->
            require(all.any { it.id == item.id && !it.started })
            if (plan != null) check(item.group in authorized.value && item.readyForDispatch(all) && item in all)
            all.map { if (it.id == item.id) next else it }
        }
        val job = try {
            checkLocal(item)
            if (plan != null) check(item.group in authorized.value && item.readyForDispatch(tasks.value)) { "已暂停派发" }
            controller.launchTask(id, if (plan == null) next.prompt else item.brief(plan),
                item.target.provider, item.target.model, plan != null && item.review)
        } catch (e: Exception) {
            patch(item.id) { item }
            throw e
        }
        scope.launch {
            job.join()
            while (next.id in polling) delay(50)
            refresh(next.id, true)
        }
    }

    private suspend fun localSnapshot(item: Assignment): AgentSnapshot {
        val id = item.conversation
        val task = repo.conversation(id) ?: return item.snapshot.copy(phase = "failed", note = "本机任务已移除")
        if (controller.isTurnRunning(id)) return item.snapshot
        val rows = repo.recentMessages(id, 32)
        val files = repo.deliveryMessages(id).mapNotNull { row ->
            runCatching { wire.decodeFromString<Receipt>(row.content) }.getOrNull()?.let {
                "会话 #$id，消息 #${row.id}，${it.path}，${it.purpose.take(160)}，${it.turn} / ${it.source.take(96)}"
            }
        }
        val phase = when (task.taskStatus) {
            "completed" -> "done"
            "interrupted" -> "interrupted"
            else -> "failed"
        }
        return item.snapshot.copy(phase = phase, text = rows.lastOrNull { it.role == "assistant" }?.content.orEmpty().takeLast(120000),
            deliveries = files,
            tools = rows.filter { it.role == "tool" }.map { "消息 #${it.id} · ${it.toolName} · " + if (it.toolError) "失败" else "完成" })
    }

    fun act(item: Assignment, op: String, value: String = "", key: String = "") = run(item.id) {
        val current = tasks.value.first { it.id == item.id }
        check(current == item && current.unlocked(tasks.value)) { "任务状态已变，请刷新" }
        if (op == "prepare" || op == "stop") pause(item.group)
        if (op == "prepare" || op == "send") {
            val prompt = value.trim()
            require(prompt.length in 1..64000) { "请填写 1 到 64000 字的内容" }
            check(if (op == "prepare") !item.started || item.snapshot.phase == "connecting" else item.snapshot.phase == "ready")
            val criteria = item.criteria.takeIf { it.isNotBlank() && prompt.contains("\n\n验收要求\n$it") }.orEmpty()
            val changed = item.copy(prompt = prompt, criteria = criteria)
            if (item.target.local) {
                launchLocal(changed)
                return@run
            }
            link.resolve(item.target)
            val pending = if (op == "prepare" && !item.started) changed.copy(snapshot = AgentSnapshot(phase = "connecting")) else changed
            patch(item.id) { pending }
            val result = link.request(pending, op)
            if (result != null) applySnapshot(item.id, result)
        } else if (item.target.local && op == "stop") {
            controller.cancelTurn(item.conversation)
        } else {
            link.request(item, op, value, key)
        }
        delay(200)
        refresh(item.id, true)
    }

    private suspend fun applySnapshot(id: String, result: AgentSnapshot) = patch(id) {
        if (result.revision < it.snapshot.revision || it.snapshot.finished) it
        else it.copy(snapshot = result)
    }

    fun refresh(id: String, force: Boolean = false): Job? {
        if ((!force && id in busy.value) || !polling.add(id)) return null
        return scope.launch {
            try {
                val item = tasks.value.firstOrNull { it.id == id } ?: return@launch
                if (!item.started || item.snapshot.finished) return@launch
                val snapshot = if (item.target.local) localSnapshot(item) else link.request(item, "status")
                if (snapshot != null) {
                    applySnapshot(id, snapshot)
                    if (snapshot.phase != "running") dispatch(item.group)
                }
                if (warnings.value[id]?.startsWith("连接中断") == true) warnings.value -= id
            } catch (e: Exception) {
                ensureActive()
                warnings.value += id to "连接中断 · ${e.message}。刷新只读取状态，不会重发。"
            } finally {
                polling.remove(id)
            }
        }
    }

    suspend fun report(leader: Long): String = withContext(Dispatchers.Main.immediate) {
        fun linked() = tasks.value.filter { it.leader == leader && leader > 0 }
        val active = linked().filter { it.started && !it.snapshot.finished }
        val jobs = active.take(4).mapNotNull { refresh(it.id) }
        withTimeoutOrNull(1800) { jobs.joinAll() }
        val stale = active.any { it.id in warnings.value || it.id in busy.value || it.id in polling } || active.size > 4
        val notice = if (stale) "部分任务使用最近保存的状态，请在看板确认。\n" else ""
        notice + coordinationReport(linked(), leader)
    }

    suspend fun plan(leader: Long, prompt: String, criteria: String, mode: String): List<Assignment> {
        val active = ProjectManager(context)
        require(!active.isRemote) { "远程任务请在协作看板选择已验证的主机" }
        val project = active.hostPath.value ?: active.guestMountPath
        val target = AgentTarget(location = "本机", project = project, backend = "AndMX")
        require(mode in setOf("single", "review", "parallel")) { "请指定 single、review 或 parallel" }
        val items = assignments(target, target.takeIf { mode != "single" }, prompt, mode == "parallel", false)
        val drafts = bindGroup(items, leader, criteria)
        change { drafts + it }
        return drafts
    }

    fun refreshAll() {
        tasks.value.filter { it.started && !it.snapshot.finished }.forEach { refresh(it.id) }
    }

    suspend fun probe(target: AgentTarget) = link.probe(target)

    companion object {
        fun get(context: Context): AgentBoard =
            EntryPointAccessors.fromApplication(context.applicationContext, BoardEntryPoint::class.java).board()
    }
}
