package com.andmx.data

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.flow.first
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.SQLiteMode

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
@SQLiteMode(SQLiteMode.Mode.NATIVE)
class AndmxMigrationTest {
    @Test fun deliveryAndAnswerVersionsSurviveReopening() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        AndmxDatabase.resetForTests()
        context.deleteDatabase("andmx.db")
        try {
            val store = ConversationRepository(context)
            val id = store.createConversation("/sample", "Task", "/worktree")
            store.addMessage(id, "user", "earlier")
            store.addMessage(id, "assistant", "context")
            val request = """{"requestId":"q1","text":"prompt"}"""
            assertTrue(store.claimInput(id, "q1", request, "[]"))
            assertFalse(store.claimInput(id, "q1", request, "[]"))
            val prompt = store.admitUser(id, "prompt", listOf("photo"), emptyList(), "q1", null)
            assertFalse(store.claimInput(id, "q1", request, "[]"))
            store.addMessage(id, "assistant", "v1")
            store.setTaskStatus(id, "completed")
            val (branch, key) = store.answerBranch(id, prompt) { """[{"versionKey":"$it"}]""" }
            assertTrue(store.conversation(branch)!!.pendingQueueJson.contains(key))
            assertEquals("/worktree", store.conversation(branch)?.worktreePath)
            assertEquals(listOf("earlier", "context"), store.messages(branch).map { it.content })
            store.admitUser(branch, "prompt", listOf("photo"), emptyList(), "q2", key)
            store.setPendingTools(branch, "Edit")
            val other = store.createConversation("/sample", "Unclaimed")
            assertTrue(store.claimInput(other, "q3", """{"requestId":"q3"}""", "[]"))
            AndmxDatabase.resetForTests()
            val restart = ConversationRepository(context)
            assertEquals("interrupted", restart.conversation(branch)?.taskStatus)
            assertEquals("Edit", restart.conversation(branch)?.pendingTools)
            assertEquals("interrupted", restart.conversation(other)?.taskStatus)
            assertTrue(restart.acknowledge(other, """[{"requestId":"q3"}]"""))
            assertFalse(restart.acknowledge(other, null))
            assertTrue(restart.conversation(other)!!.pendingQueueJson.contains("q3"))
            assertEquals("v1", restart.messages(id).last().content)
            assertEquals(listOf(id, branch), restart.versions(id).first().map { it.conversationId })
            assertTrue(restart.acknowledge(branch, null))
            restart.setArchived(branch, true)
            assertEquals(listOf(id), restart.versions(id).first().map { it.conversationId })
        } finally {
            AndmxDatabase.resetForTests()
            context.deleteDatabase("andmx.db")
        }
        Unit
    }


    @Test
    fun productionMigrationRegistrationPreservesVersionOneRows() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        context.deleteDatabase("andmx.db")
        context.openOrCreateDatabase("andmx.db", Context.MODE_PRIVATE, null).use { legacy ->
            legacy.execSQL(
                "CREATE TABLE conversations (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                    "project TEXT NOT NULL, title TEXT NOT NULL, createdAt INTEGER NOT NULL, updatedAt INTEGER NOT NULL)"
            )
            legacy.execSQL(
                "CREATE TABLE messages (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                    "conversationId INTEGER NOT NULL, role TEXT NOT NULL, content TEXT NOT NULL, " +
                    "toolName TEXT, createdAt INTEGER NOT NULL, " +
                    "FOREIGN KEY(conversationId) REFERENCES conversations(id) ON DELETE CASCADE)"
            )
            legacy.execSQL("CREATE INDEX index_messages_conversationId ON messages(conversationId)")
            legacy.execSQL("INSERT INTO conversations VALUES (41, '/offline/project', '保留的任务', 100, 200)")
            legacy.execSQL("INSERT INTO messages VALUES (51, 41, 'tool', 'preserved output', 'Read', 150)")
            legacy.version = 1
        }

        val database = AndmxDatabase.get(context)
        try {
            val sqlite = database.openHelper.writableDatabase
            assertEquals(26, sqlite.version)
            val dao = database.dao()
            val conversation = requireNotNull(dao.getConversation(41))
            assertEquals("/offline/project", conversation.project)
            assertEquals("保留的任务", conversation.title)
            assertEquals(100L, conversation.createdAt)
            assertEquals(200L, conversation.updatedAt)
            assertEquals("", conversation.goalText)
            assertEquals(0, conversation.goalTokenBudget)
            assertEquals(0, conversation.goalTokensUsed)
            assertEquals("TERMINAL", conversation.workPaneTab)
            assertTrue(conversation.workPaneVisible)
            assertFalse(conversation.terminalDockVisible)
            assertEquals("/", conversation.fileCurrentGuestPath)
            assertEquals("enabled", conversation.memoryMode)
            assertFalse(conversation.archived)
            assertFalse(conversation.pinned)
            assertEquals("", conversation.groupId)
            assertEquals("", conversation.pendingQueueJson)
            assertEquals("", conversation.permissionGrantsJson)
            assertEquals(null, conversation.unreadAt)
            assertEquals("idle", conversation.taskStatus)
            assertEquals("", conversation.worktreePath)

            val message = dao.messagesFor(41).single()
            assertEquals(51L, message.id)
            assertEquals("preserved output", message.content)
            assertEquals("Read", message.toolName)
            assertEquals(150L, message.createdAt)
            assertEquals("", message.toolArgs)
            assertFalse(message.toolError)
            assertEquals("", message.approvalRisk)
            assertEquals("", message.imageUrlsJson)
            assertEquals("", message.videosJson)
            assertEquals(0, message.feedback)
            assertTrue(dao.allProviders().isEmpty())
            assertTrue(dao.allTaskGroups().isEmpty())
            assertTrue(dao.goalsFor(41).isEmpty())
            assertTrue(dao.childEdges(41).isEmpty())
            assertTrue(dao.logsFor(41).isEmpty())

            val newId = dao.insertConversation(ConversationEntity(project = "/offline/new", title = "new"))
            assertTrue(newId > 41)
            dao.deleteConversation(41)
            assertTrue(dao.messagesFor(41).isEmpty())
            for (table in listOf(
                "cron_automations", "workflow_definitions", "workflow_runs", "workflow_events",
                "workspace_changes",
                "workflow_journals",
                "workflow_actor_messages",
                "discovered_tools",
                "background_tasks",
            )) {
                sqlite.query(
                    "SELECT name FROM sqlite_master WHERE type='table' AND name='$table'"
                ).use { c -> assertTrue("$table missing", c.moveToFirst()) }
            }
            sqlite.query("PRAGMA foreign_key_check").use { assertFalse(it.moveToFirst()) }
        } finally {
            AndmxDatabase.resetForTests()
            context.deleteDatabase("andmx.db")
        }
    }
}
