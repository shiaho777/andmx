package com.andmx.data

import android.app.Application
import android.content.ContentValues
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.andmx.diff.CodexPatchEngine
import com.andmx.workspace.ChangeTracker
import com.andmx.workspace.ProjectManager
import com.andmx.workspace.TrackedFiles
import com.andmx.workspace.WorkspaceAccess
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.SQLiteMode

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
@SQLiteMode(SQLiteMode.Mode.NATIVE)
class StageOneTest {
    private val ctx = ApplicationProvider.getApplicationContext<Context>()

    @Before @After fun reset() {
        AndmxDatabase.resetForTests()
        ctx.deleteDatabase("andmx.db")
    }

    @Test fun rulesSurviveRestartAndForkWithoutLeakingToOtherTasks() = runBlocking {
        val repo = ConversationRepository(ctx)
        val id = repo.createConversation("/project", "task")
        repo.changeNotes(id, "rule first")
        repo.changeNotes(id, "edit 1 updated")
        repo.changeNotes(id, "question need approval")
        val fork = requireNotNull(repo.forkConversation(id))
        repo.changeNotes(id, "done 3")
        AndmxDatabase.resetForTests()
        val reopened = ConversationRepository(ctx)
        val notes = requireNotNull(reopened.conversation(id)).taskNotes
        assertTrue(TaskNotes.render(notes).contains("updated"))
        assertFalse(TaskNotes.render(notes).contains("first"))
        assertFalse(TaskNotes.render(notes).contains("need approval"))
        assertTrue(TaskNotes.render(notes, true).contains("first"))
        assertTrue(TaskNotes.render(requireNotNull(reopened.conversation(fork)).taskNotes).contains("need approval"))
        assertEquals("", reopened.conversation(reopened.createConversation("/other", "task"))?.taskNotes)
    }

    @Test fun upgradePublishedAndDevelopmentSchemas() = runBlocking {
        for (version in listOf(25, 26, 27, 28, 29)) {
            reset()
            val name = "/com.andmx.data.AndmxDatabase/$version.json"
            val schema = javaClass.getResourceAsStream(name)!!.bufferedReader().use { JSONObject(it.readText()) }.getJSONObject("database")
            val entities = schema.getJSONArray("entities")
            ctx.openOrCreateDatabase("andmx.db", Context.MODE_PRIVATE, null).use { sqlite ->
                for (i in 0 until entities.length()) {
                    val table = entities.getJSONObject(i)
                    val tableName = table.getString("tableName")
                    fun create(def: JSONObject) = sqlite.execSQL(def.getString("createSql").replace("\${TABLE_NAME}", tableName))
                    create(table)
                    table.optJSONArray("indices")?.let { indexes ->
                        for (j in 0 until indexes.length()) create(indexes.getJSONObject(j))
                    }
                    if (tableName !in listOf("conversations", "messages", "workspace_changes")) continue
                    val values = ContentValues()
                    val fields = table.getJSONArray("fields")
                    for (j in 0 until fields.length()) {
                        val field = fields.getJSONObject(j)
                        val key = field.getString("columnName")
                        if (field.optBoolean("notNull")) {
                            if (field.getString("affinity") == "INTEGER") values.put(key, 0) else values.put(key, "")
                        }
                    }
                    when (tableName) {
                        "conversations" -> {
                            values.put("id", 1)
                            values.put("project", "/repo")
                            values.put("taskStatus", "running")
                            values.put("pendingQueueJson", "[1]")
                        }
                        "messages" -> {
                            values.put("conversationId", 1)
                            values.put("content", "saved")
                            values.put("role", "user")
                            values.put("imageUrlsJson", "[1]")
                            if (version >= 26) values.put("requestId", "once")
                        }
                        else -> {
                            values.put("conversationId", 1)
                            if (version < 27) values.put("existedBefore", 1) else values.put("oldContent", "")
                            values.put("newContent", "changed")
                        }
                    }
                    sqlite.insertOrThrow(tableName, null, values)
                }
                if (version >= 28) sqlite.execSQL("INSERT INTO pending_terms SELECT id FROM messages")
                sqlite.version = version
            }
            val db = AndmxDatabase.get(ctx)
            val dao = db.dao()
            val task = requireNotNull(dao.getConversation(1))
            assertEquals("interrupted", task.taskStatus)
            assertEquals("[1]", task.pendingQueueJson)
            assertEquals("/repo", task.project)
            val msg = dao.messagesFor(1).single()
            assertEquals("saved", msg.content)
            assertEquals(msg.id, dao.observeConversationMessageMatches("ave", false).first().single().messageId)
            MessageIndex.drain(db)
            assertEquals(msg.id, dao.observeConversationMessageMatches("SAVED", false).first().single().messageId)
            assertEquals("[1]", msg.imageUrlsJson)
            assertEquals(version >= 26, dao.admitted("once"))
            val change = dao.workspaceChanges(1).single()
            assertEquals("", change.oldContent)
            assertEquals("changed", change.newContent)
            assertEquals(30, db.openHelper.writableDatabase.version)
            dao.deleteConversation(1)
            assertTrue(dao.workspaceChanges(1).isEmpty())
        }
    }

    @Test fun checkpointSurvivesRestartAndProjectSwitchAndMoves() = runBlocking {
        ChangeTracker.install(ctx)
        val manager = ProjectManager(ctx)
        val root = File(ctx.cacheDir, "first").apply { mkdirs() }
        val other = File(ctx.cacheDir, "second").apply { mkdirs() }
        manager.selectProject(root.path)
        val repo = ConversationRepository(ctx)
        val id = repo.createConversation(root.path, "fixture")
        val access = WorkspaceAccess(ctx)
        val files = TrackedFiles(access)
        val a = File(root, "a").apply { writeText("A") }
        val path = files.resolve("a")
        val first = repo.addMessage(id, "user", "first")
        ChangeTracker.write(id, access, path, "A", "B")
        val second = repo.addMessage(id, "user", "second")
        ChangeTracker.write(id, access, path, "B", "C")
        AndmxDatabase.resetForTests()
        assertEquals(1, ChangeTracker.rewind(id, files, null, second).first)
        assertEquals("B", a.readText())
        val edits = CodexPatchEngine.plan("*** Begin Patch\n*** Update File: a\n*** Move to: b\n@@\n-B\n+C\n*** End Patch", files::resolve, files::read)
        ChangeTracker.commit(id, files, edits)
        assertFalse(a.exists())
        assertEquals("C", File(root, "b").readText())
        assertEquals(2, ChangeTracker.rewind(id, files, path, second).first)
        assertEquals("B", a.readText())
        assertFalse(File(root, "b").exists())
        val deletion = CodexPatchEngine.plan("*** Begin Patch\n*** Delete File: a\n*** End Patch", files::resolve, files::read)
        ChangeTracker.commit(id, files, deletion)
        assertFalse(a.exists())
        assertEquals(1, ChangeTracker.rewind(id, files, null, second).first)
        assertEquals("B", a.readText())
        val binding = manager.bind(id, root.path)
        withContext(binding.context() + Dispatchers.IO) {
            manager.selectProject(other.path)
            assertTrue(runCatching { access.writeText(path, "wrong") }.isFailure)
        }
        assertFalse(File(other, "a").exists())
        assertTrue(runCatching { manager.bind(id, root.path) }.isFailure)
        manager.selectProject(root.path)
        a.writeText("external")
        assertEquals(listOf(path), ChangeTracker.rewind(id, files, null, first).second)
        assertEquals("external", a.readText())
    }

    @Test fun interruptedWriteAndToolResultsRecoverWithoutReplay() = runBlocking {
        val repo = ConversationRepository(ctx)
        val id = repo.createConversation("/root/project", "interrupted")
        val prompt = repo.admitUser(id, "start", emptyList(), emptyList(), "unique", null)
        repo.setPendingTools(id, "Write")
        val failure = runCatching {
            repo.completeTool(id, "") {
                repo.addMessage(id, "tool", "uncommitted")
                error("transaction interrupted")
            }
        }
        assertTrue(failure.isFailure)
        assertEquals("Write", repo.conversation(id)?.pendingTools)
        assertEquals(1, repo.messages(id).size)
        repo.completeTool(id, "") { repo.addMessage(id, "tool", "committed") }
        assertEquals("", repo.conversation(id)?.pendingTools)
        val dao = AndmxDatabase.get(ctx).dao()
        dao.stageChanges(listOf(WorkspaceChangeEntity(conversationId = id, path = "/root/file", oldContent = "old",
            newContent = "new", timestamp = 10, promptId = prompt, peer = null, pending = true)))
        repo.setTaskStatus(id, "completed")
        AndmxDatabase.resetForTests()
        val restarted = ConversationRepository(ctx)
        assertEquals("interrupted", restarted.conversation(id)?.taskStatus)
        assertEquals(listOf("start", "committed"), restarted.messages(id).map { it.content })
        assertFalse(restarted.claimInput(id, "other", "{}", ""))
        assertTrue(restarted.acknowledge(id, null))
        assertFalse(restarted.claimInput(id, "unique", "{}", ""))
        AndmxDatabase.resetForTests()
        assertEquals("idle", ConversationRepository(ctx).conversation(id)?.taskStatus)
    }

    @Test fun durableRecoveryKeepsReceiptsAndOriginalPromptAcrossRetries() = runBlocking {
        val repo = ConversationRepository(ctx)
        val id = repo.createConversation("/root/project", "resume")
        val prompt = repo.admitUser(id, "work", emptyList(), emptyList(), null, null)
        repo.completeTool(id, "Bash") { repo.addMessage(id, "tool", "ok", "Edit", """{"x":1,"y":2}""") }
        repo.settleTurn(id)
        assertTrue(runCatching { repo.recovery(id) }.isFailure)
        assertTrue(repo.acknowledge(id, null))
        AndmxDatabase.resetForTests()
        val after = ConversationRepository(ctx)
        val plan = after.recovery(id)
        val guard = com.andmx.agent.ReplayGuard(plan.rows, plan.anchor.uncertain)
        assertNotNull(guard.blocked("Edit", """{"y":2, "x":1}"""))
        assertNull(guard.blocked("Edit", """{"x":2}"""))
        assertNotNull(guard.blocked("Bash", "{}"))
        after.admitUser(id, plan.prompt(), emptyList(), emptyList(), null, null, resumeFrom = prompt)
        after.settleTurn(id)
        assertEquals(prompt, after.recovery(id).anchor.root)
        assertTrue(runCatching { after.admitUser(id, "stale", emptyList(), emptyList(), null, null, resumeFrom = prompt) }.isFailure)
        after.admitUser(id, "different", emptyList(), emptyList(), null, null)
        after.settleTurn(id)
        assertTrue(after.recovery(id).rows.isEmpty())
    }

    @Test fun exclusiveClaimAndExplicitCompletion() = runBlocking {
        val repo = ConversationRepository(ctx)
        val cron = CronStore(ctx)
        val id = repo.createConversation("/repo", "test")
        val auto = cron.createDeferred(id, "once", "task", "model", 1)
        val runs = List(5) { async(Dispatchers.IO) { cron.claim(auto) } }.awaitAll().filterNotNull()
        val run = runs.single()
        cron.started(run)
        repo.setTaskStatus(id, "completed")
        cron.finish(run, "succeeded")
        cron.finish(run, "succeeded")
        assertEquals(1, cron.get(auto.id)?.runCount)
        assertEquals("completed", cron.get(auto.id)?.lifecycleStatus)
        for (outcome in listOf("failed", "cancelled", "interrupted")) {
            val next = cron.createDeferred(id, outcome, "test", "model", 1)
            val claimed = requireNotNull(cron.claim(next))
            cron.started(claimed)
            cron.finish(claimed, outcome)
            assertEquals(0, cron.get(next.id)?.runCount)
            assertFalse(cron.get(next.id)!!.enabled)
        }
        val pending = cron.createDeferred(id, "stale", "task", "model", 1)
        val stale = requireNotNull(cron.claim(pending))
        AndmxDatabase.resetForTests()
        assertEquals("interrupted", CronStore(ctx).get(pending.id)?.lifecycleStatus)
        assertEquals("interrupted", AndmxDatabase.get(ctx).dao().runById(stale.id)?.state)
    }
}
