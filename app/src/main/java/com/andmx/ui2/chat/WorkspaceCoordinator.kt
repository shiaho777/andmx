package com.andmx.ui2.chat

import android.content.Context
import com.andmx.data.ConversationRepository
import com.andmx.workspace.ProjectManager

internal class WorkspaceCoordinator(
    private val context: Context,
    private val repo: ConversationRepository,
    private val projectManager: ProjectManager,
) {
    suspend fun <T> runInTaskWorkspace(conversationId: Long, block: suspend () -> T): T {
        val task = requireNotNull(repo.conversation(conversationId)) { "任务已删除" }
        val binding = projectManager.bind(task.id, task.project)
        val worktree = if (task.worktreePath.isBlank()) null else {
            requireNotNull(com.andmx.workspace.LocalWorktree.restore(task.project, task.worktreePath)) {
                "任务的 Worktree 无法识别"
            }.also { check(it.hostDirectory(context).isDirectory) { "任务的 Worktree 已不可用" } }
        }
        return kotlinx.coroutines.withContext(binding.context() + (worktree?.context() ?: kotlin.coroutines.EmptyCoroutineContext)) {
            block()
        }
    }
}
