package com.andmx.diff

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

data class FileEdit(val path: String, val before: String?, val after: String?, val peer: String? = null) {
    fun reverse() = copy(before = after, after = before)
}

class FileBatch(
    private val read: suspend (String) -> String?,
    private val install: suspend (FileEdit) -> Unit,
) {
    suspend fun commit(
        edits: List<FileEdit>,
        stage: suspend () -> Unit = {},
        finish: suspend (Boolean, Set<String>) -> Unit = { _, _ -> },
    ) {
        require(edits.map { it.path }.distinct().size == edits.size)
        for (edit in edits) verify(edit.path, edit.before)
        val attempted = mutableListOf<FileEdit>()
        try {
            stage()
            for (edit in edits) {
                currentCoroutineContext().ensureActive()
                verify(edit.path, edit.before)
                attempted += edit
                install(edit)
                verify(edit.path, edit.after)
            }
        } catch (error: Throwable) {
            val unresolved = linkedSetOf<String>()
            withContext(NonCancellable) {
                for (edit in attempted.asReversed()) {
                    try {
                        val current = read(edit.path)
                        if (current != edit.before) {
                            check(current == edit.after)
                            install(edit.reverse())
                            verify(edit.path, edit.before)
                        }
                    } catch (failure: Exception) {
                        unresolved += edit.path
                        error.addSuppressed(failure)
                    }
                }
                finish(false, unresolved)
            }
            if (unresolved.isEmpty() || error is CancellationException) throw error
            error("补丁未完成，需要核对: ${unresolved.joinToString()}。原因: ${error.message}")
        }
        withContext(NonCancellable) { finish(true, emptySet()) }
    }

    private suspend fun verify(path: String, expected: String?) {
        check(read(path) == expected) { "文件状态不符，请重新读取: $path" }
    }
}
