package com.andmx.agent

import com.andmx.llm.ApiFunctionCall
import com.andmx.llm.ApiMessage
import com.andmx.llm.ApiToolCall
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ReadFileStateTest {
    @Test fun partialReadDetectsChangesOutsideWindowAndCacheIsBounded() {
        val state = ReadFileState()
        state.record("file", "beta", offset = 1, limit = 1, snapshot = "alpha\nbeta")
        assertTrue(!state.matches("file", "other\nbeta"))
        repeat(140) { state.record("file-$it", "x") }
        assertEquals(128, state.entries().size)
        repeat(10) { state.record("large-$it", "y".repeat(256 * 1024)) }
        assertTrue(state.entries().sumOf { it.content.length } <= 2 * 1024 * 1024)
        state.clear()
        state.record("new", "ok")
        assertEquals("new", state.entries().single().path)
    }


    private fun readCall(id: String, path: String) = ApiMessage(
        role = "assistant",
        toolCalls = listOf(
            ApiToolCall(id, "function", ApiFunctionCall("read_file", """{"path":"$path"}""")),
        ),
    )

    @Test
    fun recordedFileReplaysWithLineNumbers() {
        val state = ReadFileState()
        state.record("/w/a.kt", "l1\nl2")
        val out = state.postCompactReminders()
        assertEquals(1, out.size)
        assertTrue(out[0].contains("<system-reminder>"))
        assertTrue(out[0].contains("file_path\":\"/w/a.kt"))
        assertTrue(out[0].contains("1\tl1\n2\tl2"))
    }

    @Test
    fun oversizedFileDegradesToReferenceNote() {
        val state = ReadFileState()
        state.record("/w/big.kt", "x".repeat(60_000))
        val out = state.postCompactReminders()
        assertEquals(1, out.size)
        assertTrue(out[0].contains("too large to include"))
        assertTrue(!out[0].contains("Result of calling"))
    }

    @Test
    fun preservedAndGitPathsSkipped() {
        val state = ReadFileState()
        state.record("/w/a.kt", "a")
        state.record("/w/.git/config", "g")
        val out = state.postCompactReminders(preservedPaths = setOf("/w/a.kt"))
        assertTrue(out.isEmpty())
    }

    @Test
    fun writeStateNotReplayed() {
        val state = ReadFileState()
        state.record("/w/a.kt", "new", sourceTool = ReadFileState.WRITE_TOOL)
        assertTrue(state.postCompactReminders().isEmpty())
    }

    @Test
    fun maxFilesCapsReplay() {
        val state = ReadFileState()
        repeat(8) { state.record("/w/f$it.kt", "c$it") }
        assertEquals(ReadFileState.MAX_REPLAY_FILES, state.postCompactReminders().size)
    }

    @Test
    fun hydrateRebuildsFromToolCalls() {
        val state = ReadFileState()
        val messages = listOf(
            readCall("c1", "/w/a.kt"),
            ApiMessage(role = "tool", content = "contents of a", toolCallId = "c1", name = "read_file"),
            readCall("c2", "/w/b.kt"),
            ApiMessage(role = "tool", content = "contents of b", toolCallId = "c2", name = "read_file"),
        )
        state.hydrate(messages)
        val entries = state.entries()
        assertEquals(2, entries.size)
        assertEquals("contents of a", entries[0].content)
        assertEquals(1, state.postCompactReminders(preservedPaths = setOf("/w/a.kt")).size)
    }

    @Test
    fun stalenessUnreadFile() {
        val state = ReadFileState()
        assertEquals("未读取", state.staleness("/w/x.kt", 1000L, 10L))
    }

    @Test
    fun stalenessFreshAfterRead() {
        val state = ReadFileState()
        state.record("/w/a.kt", "abc", mtimeMs = 1000L, sizeBytes = 3L)
        assertEquals(null, state.staleness("/w/a.kt", 1000L, 3L))
    }

    @Test
    fun stalenessMtimeAdvanced() {
        val state = ReadFileState()
        state.record("/w/a.kt", "abc", mtimeMs = 1000L, sizeBytes = 3L)
        assertEquals("已修改", state.staleness("/w/a.kt", 2000L, 3L))
    }

    @Test
    fun stalenessSizeChanged() {
        val state = ReadFileState()
        state.record("/w/a.kt", "abc", mtimeMs = 1000L, sizeBytes = 3L)
        assertEquals("已修改", state.staleness("/w/a.kt", 1000L, 10L))
    }

    @Test
    fun stalenessUnknownMtimePasses() {
        val state = ReadFileState()
        state.record("/w/a.kt", "abc")
        assertEquals(null, state.staleness("/w/a.kt", null, null))
    }

    @Test
    fun unchangedFullReadMatchesMtimeAndSize() {
        val state = ReadFileState()
        state.record("/w/a.kt", "abc", mtimeMs = 1000L, sizeBytes = 3L)
        assertTrue(state.unchangedFullRead("/w/a.kt", 1000L, 3L))
        assertTrue(!state.unchangedFullRead("/w/a.kt", 1000L, 4L))
        assertTrue(!state.unchangedFullRead("/w/a.kt", 2000L, 3L))
    }

    @Test
    fun partialReadDoesNotShortCircuit() {
        val state = ReadFileState()
        state.record("/w/a.kt", "abc", offset = 0, limit = 1, mtimeMs = 1000L, sizeBytes = 3L)
        assertTrue(!state.unchangedFullRead("/w/a.kt", 1000L, 3L))
    }

    @Test
    fun writeRecordDoesNotShortCircuitRead() {
        val state = ReadFileState()
        state.record("/w/a.kt", "v1", sourceTool = ReadFileState.WRITE_TOOL, mtimeMs = 1000L, sizeBytes = 2L)
        assertTrue(!state.unchangedFullRead("/w/a.kt", 1000L, 2L))
        state.record("/w/a.kt", "v1", mtimeMs = 1000L, sizeBytes = 2L)
        assertTrue(state.unchangedFullRead("/w/a.kt", 1000L, 2L))
    }

    @Test
    fun writeThenEditRefreshesState() {
        val state = ReadFileState()
        state.record("/w/a.kt", "v1", sourceTool = ReadFileState.WRITE_TOOL, mtimeMs = 500L, sizeBytes = 2L)
        assertEquals(null, state.staleness("/w/a.kt", 500L, 2L))
        assertEquals("已修改", state.staleness("/w/a.kt", 900L, 2L))
    }
}
