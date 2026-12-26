package com.andmx.workspace

import kotlinx.coroutines.asContextElement
import kotlin.coroutines.EmptyCoroutineContext

internal class TaskWorkspace(
    val conversationId: Long,
    val project: String?,
    val remote: RemoteWorkspaceSpec?,
    private val validate: () -> Boolean,
) {
    val pathFlow = kotlinx.coroutines.flow.MutableStateFlow(project)
    val kindFlow = kotlinx.coroutines.flow.MutableStateFlow(if (remote == null) WorkspaceKind.LOCAL else WorkspaceKind.REMOTE)
    @Volatile var promptId: Long = 0
        private set

    fun verify() {
        check(validate()) { "任务工作区已切换或不可用，请核对原项目后继续" }
    }

    fun admit(id: Long) {
        check(promptId == 0L && id > 0)
        promptId = id
    }

    fun context() = active.asContextElement(this)

    companion object {
        private val active = ThreadLocal<TaskWorkspace>()
        fun current(): TaskWorkspace? = active.get()
        fun inherit() = current()?.context() ?: EmptyCoroutineContext
    }
}
