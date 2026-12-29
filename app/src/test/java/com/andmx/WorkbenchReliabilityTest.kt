package com.andmx

import com.andmx.data.ConversationFile
import com.andmx.data.ConversationTransfer
import com.andmx.agent.multi.AgentMailbox
import com.andmx.agent.plugins.PluginOptions
import com.andmx.data.TaskArchive
import com.andmx.data.rollout.*
import com.andmx.llm.TokenUsageTracker
import com.andmx.ui2.chat.ProjectImport
import java.io.File
import kotlinx.coroutines.*
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

class WorkbenchReliabilityTest {
    @Test fun nestedQuestionsShareDeadlineAndRejectCycles() = runBlocking {
        val box = AgentMailbox(2)
        lateinit var first: AgentMailbox.Request
        val a = async(start = CoroutineStart.UNDISPATCHED) { box.ask("A", "B", 5000) { first = it; true } }
        assertTrue(runCatching { box.ask("B", "A", 5000) { true } }.exceptionOrNull()?.message.orEmpty().contains("循环"))
        val result = box.ask("B", "C", 60000) {
            assertEquals(first.id, it.parent)
            assertEquals(first.deadline, it.deadline)
            assertFalse(box.reply("A", it.id, "bad"))
            box.reply("C", it.id, "ok")
        }
        assertEquals("ok", result)
        assertTrue(runCatching { box.ask("B", "D", 1000) { true } }.isFailure)
        assertTrue(box.reply("B", first.id, "done"))
        assertEquals("done", a.await())
    }

    @Test fun cancellingAncestorUnblocksChildAndExpiresLateReplies() = runBlocking {
        val box = AgentMailbox()
        val parent = async(start = CoroutineStart.UNDISPATCHED) { box.ask("A", "B", 60000) { true } }
        var id = ""
        val child = async(start = CoroutineStart.UNDISPATCHED) {
            runCatching { box.ask("B", "C", 60000) { id = it.id; true } }.isFailure
        }
        parent.cancelAndJoin()
        assertTrue(withTimeout(1000) { child.await() })
        assertFalse(box.reply("C", id, "late"))
        assertTrue(runCatching { box.ask("A", "B", 10) { true } }.isFailure)
        assertEquals("next", box.ask("A", "B", 500) { box.reply("B", it.id, "next") })
    }

    @Test fun usageReplayCombinesDeltasSnapshotsAndLegacyEvents() {
        val file = File.createTempFile("andmx-events", ".jsonl")
        try {
            val start = EventMsg("token_usage", eventId = "a", inputTokens = 12, outputTokens = 3, cacheWriteTokens = 4)
            val total = start.copy(usageScope = "session", eventId = "b", inputTokens = 20, outputTokens = 5)
            val legacy = EventMsg("token_usage", outputTokens = 1)
            file.writeText(listOf(start, start, total, total.copy(eventId = "c"), legacy, legacy).joinToString("\n") {
                Json.encodeToString(RolloutEntryBuilder.eventMsg(it))
            })
            val events = RolloutUsageReader.read(file)
            assertEquals(listOf(15L, 10L, 1L, 1L), events.map { it.tokens })
            assertEquals(4, events.sumOf { it.usage.cacheWriteTokens })
        } finally { file.delete() }
    }

    @Test fun cachedTokensAreSubsetsOfNormalizedInput() {
        fun parse(s: String) = TokenUsageTracker.parseUsage(Json.parseToJsonElement(s).jsonObject)
        val usage = parse("""{"input_tokens":10,"output_tokens":2,"cache_read_input_tokens":5,"cache_creation_input_tokens":4}""")
        assertEquals(21, usage.totalTokens)
        assertEquals(4, usage.cacheWriteTokens)
        val openai = parse("""{"input_tokens":19,"output_tokens":2,"input_tokens_details":{"cached_tokens":5}}""")
        assertEquals(5, openai.cachedInputTokens)
        assertEquals(21, openai.totalTokens)
    }

    @Test fun settingsCannotDeclareForeignKeysOrReadPlaintextSecrets() {
        val field = PluginOptions.parse("""[{"key":"auth","label":"Token","type":"credential"}]""").single()
        assertNotNull(PluginOptions.error("example", field, "secret://neighbor/key"))
        assertTrue(runCatching { PluginOptions.parse("""[{"key":"android.sdk_path","label":"overwrite"}]""") }.isFailure)
        assertTrue(runCatching { PluginOptions.parse("""[{"key":"key","type":"password","label":"pwd"}]""") }.isFailure)
        assertNotNull(PluginOptions.error(PluginOptions.ANDROID, PluginOptions.Field("api_level","API"), "-7"))
    }

    @Test fun conversationImportAcceptsExistingTextAndReadOnlyTreeFormats() {
        val raw = """{"title":"old","format":"andmx-conversation-v1","messages":[{"role":"user","text":"go"}]}"""
        assertEquals(ConversationTransfer.read(raw.byteInputStream()), ConversationFile.read(raw.byteInputStream()))
        val tree = TaskArchive("andmx-task-archive-v1", listOf(TaskArchive.Thread(1, "title", null, emptyList(), emptyList())))
        assertEquals(tree, ConversationFile.read(tree.encode().inputStream()))
    }

    @Test fun conversationImportChecksTheSelectedFormatsLimitsAndRoles() {
        val raw = """{"format":"andmx-conversation-v1","title":"old","messages":[{"role":"user","text":"hello"}]}"""
        listOf(raw.replace("user", "tool"), raw.replace("hello", "x".repeat(2 * 1024 * 1024)),
            raw.replace("v1", "v2"), raw.replace("conversation", "task-archive")).forEach {
            assertTrue(runCatching { ConversationFile.read(it.byteInputStream()) }.isFailure)
        }
    }

    @Test fun invalidTargetsAndUntrustedArchivesAreRejected() {
        listOf("../etc", "/tmp/x", ".", ".git", "x/y", "foo\nbar").forEach {
            assertTrue(runCatching { ProjectImport.fileName(it) }.isFailure)
        }
        assertEquals("a'b.txt", ProjectImport.fileName("a'b.txt"))
        val root = TaskArchive.Thread(1, "title", null, emptyList(), emptyList())
        val data = TaskArchive("andmx-task-archive-v1", listOf(root))
        assertEquals(data, TaskArchive.read(data.encode().inputStream()))
        listOf(data.copy(format = "other"), data.copy(threads = listOf(root, root.copy(parent = 1)))).forEach {
            assertTrue(runCatching { TaskArchive.read(it.encode().inputStream()) }.isFailure)
        }
    }
}
