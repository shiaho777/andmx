package com.andmx

import androidx.core.content.FileProvider
import androidx.test.platform.app.InstrumentationRegistry
import com.andmx.agent.ext.ExtensionSecrets
import com.andmx.agent.plugins.PluginOptions
import com.andmx.agent.plugins.PluginSystem
import com.andmx.data.*
import com.andmx.exec.files.GuestFs
import com.andmx.ui2.chat.ProjectImport
import com.andmx.workspace.ProjectManager
import java.io.File
import java.util.UUID
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class TaskStorageTest {
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext

    @Test fun localTransferRejectsSwitchesAndConflicts() = runBlocking {
        val dao = AndmxDatabase.get(context).dao()
        val manager = ProjectManager(context)
        val previous = manager.hostPath.value
        val spec = manager.currentRemoteSpec()
        val source = File.createTempFile("import", ".txt", context.cacheDir).apply { writeText("sample") }
        val folder = File(context.cacheDir, UUID.randomUUID().toString()).apply { mkdir() }
        val id = dao.insertConversation(ConversationEntity(project = folder.path, title = "transfer"))
        try {
            manager.selectProject(folder.path)
            val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", source)
            val plan = ProjectImport.inspect(context, id, uri, "")
            val dest = File(folder, source.name)
            manager.clearProject()
            assertTrue(runCatching { plan.transfer(context) }.isFailure)
            assertFalse(dest.exists())
            manager.selectProject(folder.path)
            plan.transfer(context)
            assertEquals("sample", dest.readText())
            dest.writeText("protected")
            assertTrue(runCatching { plan.transfer(context) }.isFailure)
            assertEquals("protected", dest.readText())
        } finally {
            when {
                spec != null -> manager.selectRemoteProject(spec)
                previous != null -> manager.selectProject(previous)
                else -> manager.clearProject()
            }
            dao.deleteConversation(id)
            folder.deleteRecursively()
            source.delete()
        }
    }

    @Test fun archivePreservesTreeAndOnlySelectedData() = runBlocking {
        val dao = AndmxDatabase.get(context).dao()
        val root = dao.insertConversation(ConversationEntity(project = "/test", title = "root"))
        val child = dao.insertConversation(ConversationEntity(project = "/test", title = "child"))
        try {
            dao.insertSpawnEdge(ThreadSpawnEdgeEntity(parentConversationId = root, childConversationId = child))
            dao.insertMessage(MessageEntity(conversationId = root, role = "user", versionKey = UUID.randomUUID().toString(),
                content = "request\n\n附件 file:\n" + "\u0060\u0060\u0060\ntext\n\u0060\u0060\u0060",
                imageUrlsJson = """["data:image/png;base64,YQ=="]"""))
            dao.insertMessage(MessageEntity(conversationId = child, role = "tool", content = "token=private", toolName = "read"))
            val minimal = TaskArchive.build(dao, root, ArchiveOptions())
            assertEquals("request", minimal.threads.single().messages.single().text)
            assertTrue(minimal.threads.single().messages.single().attachments.isEmpty())
            val full = TaskArchive.build(dao, root, ArchiveOptions(true, true, true, true))
            assertEquals(full, TaskArchive.read(full.encode().inputStream()))
            assertEquals(root, full.threads.last().parent)
            assertEquals("YQ==", full.threads.first().messages.single().attachments.single().base64)
            assertEquals(root, full.threads.first().versions.single().thread)
            assertFalse(full.threads.last().messages.single().text.contains("private"))
        } finally {
            dao.deleteConversation(child)
            dao.deleteConversation(root)
        }
    }

    @Test fun pluginRevisionAndCredentialIsolation() {
        val id = "check-${UUID.randomUUID()}"
        val fs = GuestFs(context)
        val path = "${PluginSystem.PLUGINS_DIR}/$id"
        val secrets = ExtensionSecrets.create(context)
        try {
            fs.writeText("$path/andmx-settings.json", """[{"key":"auth","label":"Credential","type":"credential"}]""")
            val first = PluginOptions.load(context, id)
            val change = mapOf("auth" to "test")
            assertTrue(runCatching { PluginOptions.save(context, first, change) }.exceptionOrNull() is PluginOptions.Invalid)
            secrets.set(id, "test", "fixture")
            PluginOptions.save(context, first, change)
            assertTrue(runCatching { PluginOptions.save(context, first, first.values) }.isFailure)
            val json = PluginOptions.exposed(context, id, secrets).toString()
            assertTrue(json.contains(secrets.handle(id, "test")))
            assertFalse(json.contains("fixture"))
        } finally {
            secrets.remove(id, "test")
            context.deleteSharedPreferences("andmx_plugin_options_$id")
            fs.resolve(path).deleteRecursively()
        }
    }
}
