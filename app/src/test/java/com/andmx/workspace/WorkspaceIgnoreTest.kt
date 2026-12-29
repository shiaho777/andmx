package com.andmx.workspace

import java.nio.file.Files
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WorkspaceIgnoreTest {
    @Test
    fun unindexedSearchRespectsExclusionsSymlinksAndLimits() = runBlocking {
        val root = Files.createTempDirectory("andmx-search").toFile()
        try {
            root.resolve(WorkspaceIgnore.FILE_NAME).writeText("private/\n")
            listOf("src", "private", "build", ".cache").forEach {
                root.resolve(it).mkdir()
                root.resolve("$it/README.md").writeText("contents only")
            }
            Files.createSymbolicLink(root.resolve("alias").toPath(), root.resolve("src").toPath())
            Files.createSymbolicLink(root.resolve("README.link").toPath(), root.resolve("src/README.md").toPath())
            assertEquals(listOf("src/README.md"), WorkspaceIndex.searchFileNames(root, "readme", 100, 8))
            assertTrue(WorkspaceIndex.searchFileNames(root, "contents", 100, 8).isEmpty())
            assertTrue(WorkspaceIndex.searchFileNames(root, "readme", 0, 8).isEmpty())
            root.resolve("README.txt").writeText("sample")
            assertEquals(1, WorkspaceIndex.searchFileNames(root, "readme", 100, 1).size)
        } finally {
            root.resolve("alias").delete()
            root.deleteRecursively()
        }
    }

    @Test
    fun workspaceAndSearchPreferTheCurrentIgnoreFile() {
        val root = java.nio.file.Files.createTempDirectory("andmx-ignore").toFile()
        try {
            assertTrue(WorkspaceIgnore.rgIgnoreFileArg(root.path).isEmpty())
            root.resolve(WorkspaceIgnore.FILE_NAME).writeText("local.txt")
            val rules = WorkspaceIgnore.load(root)
            assertTrue(rules.ignores("local.txt", false))
            assertFalse(rules.ignores("old.txt", false))
            assertTrue(WorkspaceIgnore.rgIgnoreFileArg(root.path).contains("/root/project/.andmxignore"))
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun unanchoredNameMatchesAnywhere() {
        val ignore = WorkspaceIgnore.fromLines(listOf("secret.txt", "*.log"))
        assertTrue(ignore.ignores("secret.txt", false))
        assertTrue(ignore.ignores("src/secret.txt", false))
        assertTrue(ignore.ignores("build/app.log", false))
        assertFalse(ignore.ignores("src/App.kt", false))
    }

    @Test
    fun directoryRuleSkipsChildren() {
        val ignore = WorkspaceIgnore.fromLines(listOf("tmp/"))
        assertTrue(ignore.ignores("tmp", true))
        assertTrue(ignore.ignores("src/tmp", true))
        assertTrue(ignore.ignores("tmp/a.txt", false))
        assertFalse(ignore.ignores("tmpfile.txt", false))
    }

    @Test
    fun negationWinsLast() {
        val ignore = WorkspaceIgnore.fromLines(listOf("*.log", "!keep.log"))
        assertTrue(ignore.ignores("a.log", false))
        assertFalse(ignore.ignores("keep.log", false))
    }

    @Test
    fun anchoredPatternStaysAtRoot() {
        val ignore = WorkspaceIgnore.fromLines(listOf("/build"))
        assertTrue(ignore.ignores("build", false))
        assertFalse(ignore.ignores("src/build", false))
    }
}
