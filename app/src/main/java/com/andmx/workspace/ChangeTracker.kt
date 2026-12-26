package com.andmx.workspace

import android.content.Context
import androidx.room.withTransaction
import com.andmx.data.AndmxDatabase
import com.andmx.data.WorkspaceChangeEntity
import com.andmx.diff.FileBatch
import com.andmx.diff.FileEdit
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

data class FileChange(
    val path: String,
    val oldContent: String,
    val newContent: String,
    val existedBefore: Boolean = oldContent.isNotEmpty(),
    val timestamp: Long = System.currentTimeMillis(),
    val deleted: Boolean = false,
    val pending: Boolean = false,
    val peers: Set<String> = emptySet(),
) {
    val isNew: Boolean get() = !existedBefore
}

object ChangeTracker {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val flows = ConcurrentHashMap<Long, MutableStateFlow<List<FileChange>>>()
    private val lock = Mutex()
    @Volatile private var app: Context? = null
    private val database get() = app?.let { AndmxDatabase.get(it) }

    fun install(context: Context) {
        app = context.applicationContext
    }

    fun changesFor(conversationId: Long): StateFlow<List<FileChange>> = flowFor(conversationId)

    fun load(conversationId: Long) {
        if (conversationId > 0) scope.launch { refresh(conversationId) }
    }

    suspend fun refresh(conversationId: Long) = lock.withLock { publish(conversationId) }

    private suspend fun publish(id: Long) {
        val rows = database?.dao()?.workspaceChanges(id) ?: return
        flowFor(id).value = rows.groupBy { GuestPaths.normalize(it.path) }.values.map { history ->
            val first = history.first()
            val last = history.last()
            FileChange(last.path, first.oldContent.orEmpty(), last.newContent.orEmpty(), first.oldContent != null,
                last.timestamp, last.newContent == null, history.any { it.pending }, history.mapNotNull { it.peer }.toSet())
        }.sortedByDescending { it.timestamp }
    }

    internal suspend fun write(id: Long, access: WorkspaceAccess, path: String, before: String?, after: String) {
        commit(id, TrackedFiles(access), listOf(FileEdit(path, before, after)))
    }

    internal suspend fun commit(id: Long, files: TrackedFiles, edits: List<FileEdit>) = lock.withLock {
        val db = database?.takeIf { id > 0 }
        val dao = db?.dao()
        val binding = TaskWorkspace.current()
        binding?.verify()
        if (binding != null && id > 0) check(binding.conversationId == id) { "文件操作所属任务不匹配" }
        val prompt = binding?.takeIf { it.conversationId == id }?.promptId?.takeIf { it > 0 }
            ?: dao?.lastPromptId(id) ?: 0
        val rows = edits.map {
            WorkspaceChangeEntity(conversationId = id, path = it.path, oldContent = it.before, newContent = it.after,
                timestamp = System.currentTimeMillis(), promptId = prompt, peer = it.peer, pending = true)
        }
        var ids = emptyList<Long>()
        FileBatch(files::read, files::install).commit(edits, stage = {
            if (dao != null) ids = dao.stageChanges(rows)
        }, finish = { success, remaining ->
            if (dao != null) {
                if (success) dao.confirmChanges(ids)
                else dao.discardChanges(ids.filterIndexed { i, _ -> rows[i].path !in remaining })
                publish(id)
            } else if (success && id > 0) {
                edits.forEach { record(id, it.path, it.before.orEmpty(), it.after.orEmpty(), it.before != null) }
            }
        })
    }

    internal suspend fun rewind(id: Long, files: TrackedFiles, path: String?, prompt: Long): Pair<Int, List<String>> = lock.withLock {
        val db = requireNotNull(database)
        val dao = db.dao()
        val rows = dao.workspaceChanges(id)
        val selected = rows.filter { prompt == 0L || it.promptId >= prompt }
        val groups = selected.groupBy { files.resolve(it.path) }
        val todo = if (path == null) groups.keys.toMutableSet() else mutableSetOf(files.resolve(path))
        val unsafe = mutableListOf<String>()
        if (prompt > 0 && rows.any { it.promptId == 0L }) {
            val cut = dao.prompt(id, prompt)?.createdAt ?: error("检查点不存在")
            unsafe += rows.filter { it.promptId == 0L && it.timestamp >= cut }.map { it.path }
            if (unsafe.isNotEmpty()) return@withLock 0 to unsafe.distinct()
        }
        var count = 0
        while (todo.isNotEmpty()) {
            val paths = mutableSetOf(todo.first())
            do {
                val size = paths.size
                for (row in selected) {
                    val peer = row.peer ?: continue
                    if (row.path in paths || peer in paths) paths.addAll(listOf(row.path, peer))
                }
            } while (paths.size > size)
            todo.removeAll(paths)
            val histories = paths.mapNotNull { groups[it] }
            if (histories.isEmpty()) continue
            try {
                val edits = histories.map { history ->
                    val first = history.first()
                    val last = history.last()
                    check(history.zipWithNext().all { (a, b) -> a.newContent == b.oldContent })
                    val resolved = files.resolve(last.path)
                    val actual = files.read(resolved)
                    check(actual == last.newContent || actual == first.oldContent || last.pending && actual == last.oldContent)
                    FileEdit(resolved, actual, first.oldContent)
                }.filter { it.before != it.after }.sortedBy { it.after == null }
                FileBatch(files::read, files::install).commit(edits, finish = { success, _ ->
                    if (success) db.withTransaction {
                        histories.flatten().map { it.id }.chunked(500).forEach { dao.discardChanges(it) }
                    }
                })
                count += histories.size
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                unsafe += paths
            }
        }
        publish(id)
        count to unsafe.distinct()
    }

    internal fun record(id: Long, path: String, oldContent: String, newContent: String, existedBefore: Boolean) {
        if (id <= 0) return
        val flow = flowFor(id)
        val old = flow.value.firstOrNull { GuestPaths.same(it.path, path) }
        val change = FileChange(path, old?.oldContent ?: oldContent, newContent, old?.existedBefore ?: existedBefore)
        flow.value = (flow.value.filterNot { GuestPaths.same(it.path, path) } + change).sortedByDescending { it.timestamp }
    }

    internal fun remove(id: Long, path: String) {
        val flow = flowFor(id)
        flow.value = flow.value.filterNot { GuestPaths.same(it.path, path) }
    }

    fun clear(conversationId: Long) {
        flowFor(conversationId).value = emptyList()
        flows.remove(conversationId)
    }

    suspend fun copy(sourceId: Long, targetId: Long) = lock.withLock {
        val db = database ?: return@withLock
        val dao = db.dao()
        db.withTransaction {
            val prompts = dao.promptIds(sourceId).zip(dao.promptIds(targetId)).toMap()
            val changes = dao.workspaceChanges(sourceId)
            check(changes.none { it.pending })
            dao.stageChanges(changes.map { it.copy(id = 0, conversationId = targetId, promptId = prompts[it.promptId] ?: 0) })
        }
        publish(targetId)
    }

    private fun flowFor(id: Long) = flows.getOrPut(id) { MutableStateFlow(emptyList()) }
}
