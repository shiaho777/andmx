package com.andmx.workspace

import java.io.File
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

internal object WorkspaceMutations {
    private class Gate(val lock: Mutex = Mutex(), var users: Int = 0)
    private val gates = mutableMapOf<String, Gate>()

    private fun key(workspace: TaskWorkspace): String {
        workspace.remote?.let {
            return "ssh:${it.host.lowercase()}:${it.port}:${GuestPaths.normalize(it.remotePath)}"
        }
        return LocalWorktree.current()?.let { File(it.project).canonicalPath + it.path }
            ?: workspace.project?.let { File(it).canonicalPath } ?: "default"
    }

    suspend fun <T> run(name: String, block: suspend () -> T): T {
        val workspace = TaskWorkspace.current() ?: return block()
        workspace.verify()
        when (name) {
            "Write", "Edit", "apply_patch", "Bash", "git" -> Unit
            else -> return block()
        }
        val key = key(workspace)
        val gate = synchronized(gates) { gates.getOrPut(key) { Gate() }.also { it.users++ } }
        return try {
            gate.lock.withLock {
                workspace.verify()
                block()
            }
        } finally {
            synchronized(gates) { if (--gate.users == 0) gates.remove(key) }
        }
    }
}
