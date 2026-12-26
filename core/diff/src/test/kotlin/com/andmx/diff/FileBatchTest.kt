package com.andmx.diff

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class FileBatchTest {
    private val files = mutableMapOf("a" to "initial", "b" to "existing")

    private suspend fun plan(text: String) = CodexPatchEngine.plan("*** Begin Patch\n$text\n*** End Patch", { it }) { files[it] }

    @Test fun preflightRejectsLateFailureAndOccupiedMove() = runBlocking {
        for (op in listOf(
            "*** Update File: a\n@@\n-initial\n+edited\n*** Update File: absent\n@@\n-old\n+new",
            "*** Update File: a\n*** Move to: b\n@@\n-initial\n+edited",
        )) {
            assertTrue(runCatching { plan(op) }.isFailure)
            assertEquals(mapOf("a" to "initial", "b" to "existing"), files)
        }
    }

    @Test fun moveFailureRestoresSourceAndTarget() = runBlocking {
        val edits = plan("*** Update File: a\n*** Move to: c\n@@\n-initial\n+edited")
        val batch = FileBatch({ files[it] }) {
            if (it.after == null) files.remove(it.path) else files[it.path] = it.after
            if (it.path == "a" && it.after == null) throw CancellationException()
        }
        assertTrue(runCatching { batch.commit(edits) }.exceptionOrNull() is CancellationException)
        assertEquals(mapOf("a" to "initial", "b" to "existing"), files)
    }

    @Test fun partialFailurePreservesExternalEditAndNamesUnresolvedFile() = runBlocking {
        val edits = listOf(FileEdit("a", "initial", "edited"), FileEdit("b", "existing", null))
        var remaining = emptySet<String>()
        val batch = FileBatch({ files[it] }) {
            if (it.path == "a") files["a"] = "edited"
            else {
                files["a"] = "user"
                error("delete failed")
            }
        }
        val result = runCatching { batch.commit(edits, finish = { _, paths -> remaining = paths }) }
        assertTrue(result.isFailure)
        assertEquals(setOf("a"), remaining)
        assertEquals("user", files["a"])
        assertEquals("existing", files["b"])
    }
}
