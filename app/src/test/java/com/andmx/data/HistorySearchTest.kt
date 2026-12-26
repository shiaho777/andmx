package com.andmx.data

import android.app.Application
import android.content.Context
import androidx.room.withTransaction
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.SQLiteMode
import kotlin.system.measureNanoTime

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
@SQLiteMode(SQLiteMode.Mode.NATIVE)
class HistorySearchTest {
    private val ctx = ApplicationProvider.getApplicationContext<Context>()

    @Before @After fun reset() {
        AndmxDatabase.resetForTests()
        ctx.deleteDatabase("andmx.db")
    }

    @Test fun pagesAndSearchStayExactAcrossIndexUpdates() = runBlocking {
        val db = AndmxDatabase.get(ctx)
        val dao = db.dao()
        val id = dao.insertConversation(ConversationEntity(project = "/test", title = "large"))
        suspend fun add(body: String, role: String = "assistant") =
            dao.insertMessage(MessageEntity(conversationId = id, role = role, content = body, toolName = "Bash"))
        val first = add("文件名 Foo-Bar.kt 甲乙丙 😀")
        db.withTransaction { repeat(208) { add("log $it") } }
        val latest = add("文件名 foo-bar.kt 甲乙 乙丙")
        val big = add("x".repeat(8300) + "尾部")
        val tool = add("文件名".repeat(2000), "tool")
        suspend fun matches(q: String) = dao.observeConversationMessageMatches(q, false).first()
        assertEquals(latest, matches("文件").single().messageId)
        MessageIndex.drain(db)
        assertTrue(dao.pendingDocuments().isEmpty())
        for (q in listOf("文件", "件", "O-BAR.", "甲乙丙", "😀", "尾部", "no match", "‘ OR *")) {
            assertEquals(q, dao.scanConversationMessages(q, false).first(), matches(q))
        }
        assertEquals(first, dao.indexedConversationMessages(MessageIndex.search("甲乙丙", false)).first().single().messageId)
        assertEquals(first, matches("甲乙丙").single().messageId)
        assertEquals(big, matches("尾部").single().messageId)
        val recent = dao.historyPage(id, Long.MAX_VALUE, 81)
        assertTrue(recent.first().deferred)
        assertEquals(4096, recent.first().content.length)
        assertEquals(6000, dao.toolOutput(tool)!!.length)
        val earlier = dao.historyPage(id, recent[79].id, 81)
        val oldest = dao.historyPage(id, earlier[79].id, 81)
        assertEquals((first..tool).toList().reversed(), (recent.take(80) + earlier.take(80) + oldest).map { it.id })
        db.openHelper.writableDatabase.execSQL("UPDATE messages SET content='changed' WHERE id=$latest")
        assertEquals(first, matches("文件").single().messageId)
        assertEquals(latest, matches("changed").single().messageId)
        dao.setArchived(id, true)
        assertTrue(matches("文件").isEmpty())
        assertEquals(first, dao.observeConversationMessageMatches("文件", true).first().single().messageId)
        dao.deleteConversation(id)
        assertTrue(dao.pendingDocuments().isEmpty())
        db.openHelper.readableDatabase.query("SELECT * FROM message_terms").use { assertEquals(0, it.count) }
    }

    @Test fun denseCandidatesDoNotHideLatestMatch() = runBlocking {
        val db = AndmxDatabase.get(ctx)
        val dao = db.dao()
        val id = dao.insertConversation(ConversationEntity(project = "/test", title = "dense"))
        val latest = db.withTransaction {
            repeat(1025) { dao.insertMessage(MessageEntity(conversationId = id, role = "user", content = "common")) }
            dao.insertMessage(MessageEntity(conversationId = id, role = "user", content = "common latest"))
        }
        val query = MessageIndex.search("common", false)
        assertEquals(latest, dao.indexedConversationMessages(query).first().single().messageId)
        MessageIndex.drain(db)
        assertEquals(latest, dao.indexedConversationMessages(query).first().single().messageId)
        repeat(6) {
            val other = dao.insertConversation(ConversationEntity(project = "/test", title = "sample $it"))
            dao.insertMessage(MessageEntity(conversationId = other, role = "assistant", content = "common"))
        }
        assertEquals(dao.scanConversationMessages("common", false).first().toSet(),
            dao.indexedConversationMessages(query).first().toSet())
    }

    @Test fun searchBenchmark() = runBlocking {
        if (System.getenv("ANDMX_BENCHMARK") != "1") return@runBlocking
        val db = AndmxDatabase.get(ctx)
        val dao = db.dao()
        val body = "0123456789abcdef".repeat(32)
        val longId = dao.insertConversation(ConversationEntity(project = "/test", title = "history"))
        db.withTransaction {
            repeat(1000) { dao.insertMessage(MessageEntity(conversationId = longId, role = "user", content = body)) }
        }
        suspend fun timings(block: suspend () -> Unit): String {
            block()
            val us = List(20) { measureNanoTime { block() } / 1000 }.sorted()
            return "${us[9]}/${us[18]}"
        }
        val all = timings { assertEquals(1000, dao.messagesFor(longId).size) }
        val page = timings { assertEquals(81, dao.historyPage(longId, Long.MAX_VALUE, 81).size) }
        dao.deleteConversation(longId)
        db.withTransaction {
            repeat(1000) {
                val id = dao.insertConversation(ConversationEntity(project = "/test", title = "$it"))
                val row = MessageEntity(conversationId = id, role = "user", content = body)
                repeat(100) { dao.insertMessage(row) }
            }
        }
        val load = measureNanoTime { MessageIndex.drain(db) }
        val scan = timings { assertTrue(dao.scanConversationMessages("missing", false).first().isEmpty()) }
        val index = timings { assertTrue(dao.observeConversationMessageMatches("missing", false).first().isEmpty()) }
        val hitScan = timings { assertEquals(1000, dao.scanConversationMessages("9abcd", false).first().size) }
        val hitIndex = timings { assertEquals(1000, dao.observeConversationMessageMatches("9abcd", false).first().size) }
        println("AndMXBenchmark p50/p95(us) history=$all page=$page rows=100000 backfillMs=${load / 1000000} " +
            "missScan=$scan missIndex=$index hitScan=$hitScan hitIndex=$hitIndex")
    }
}
