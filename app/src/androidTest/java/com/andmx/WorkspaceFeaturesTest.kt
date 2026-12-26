package com.andmx

import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.andmx.data.ConversationRepository
import com.andmx.mcp.McpImport
import com.andmx.ui2.chat.DeliverFileTool
import com.andmx.ui2.chat.Delivery
import com.andmx.workspace.ProjectManager
import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class WorkspaceFeaturesTest {
    @Test fun patchAndRewindUseOriginalProjectOnDevice() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val root = Files.createTempDirectory(context.cacheDir.toPath(), "patch").toFile()
        val manager = ProjectManager(context)
        val repo = ConversationRepository(context)
        val id = repo.createConversation(root.path, "Patch")
        val previous = manager.hostPath.value
        val remote = manager.currentRemoteSpec()
        try {
            manager.selectProject(root.path)
            val file = File(root, "sample").apply { writeText("initial") }
            val patch = com.andmx.agent.ApplyPatchTool(context, id)
            suspend fun apply(ops: String) = patch.execute(buildJsonObject { put("patch", "*** Begin Patch\n$ops\n*** End Patch") })
            repo.addMessage(id, "user", "edit")
            val edit = "*** Update File: sample\n@@\n-initial\n+edited"
            assertTrue(apply(edit + "\n*** Delete File: absent").isError)
            assertEquals("initial", file.readText())
            assertFalse(apply(edit).isError)
            val prompt = repo.addMessage(id, "user", "move")
            assertFalse(apply("*** Update File: sample\n*** Move to: target\n@@\n-edited\n+moved").isError)
            val controller = com.andmx.ui2.chat.ChatController.get(context)
            manager.clearProject()
            assertTrue(runCatching { controller.revertFileChanges(id) }.isFailure)
            manager.selectProject(root.path)
            assertEquals(2, controller.revertFileChanges(id, prompt).reverted)
            assertEquals("edited", file.readText())
            assertFalse(File(root, "target").exists())
            assertEquals(1, controller.revertFileChanges(id).reverted)
            assertEquals("initial", file.readText())
        } finally {
            if (remote != null) manager.selectRemoteProject(remote)
            else if (previous != null) manager.selectProject(previous)
            else manager.clearProject()
            repo.delete(id)
            root.deleteRecursively()
        }
        Unit
    }

    @Test fun tomlImportWorksOnDevice() {
        val item = McpImport.parse("[mcp_servers.local]\ncommand = 'node'\nargs = ['hello world']\nenv_vars = ['ACCESS_TOKEN']", emptySet()).single()
        assertEquals("hello world", item.config!!.args.single())
        assertEquals(listOf("ACCESS_TOKEN"), McpImport.missing(requireNotNull(item.config)))
        assertFalse(com.andmx.data.DiagnosticText.clean("api_key=private").contains("private"))
    }

    @Test fun exportRequiresOriginalProject() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val root = Files.createTempDirectory(context.cacheDir.toPath(), "delivery").toFile()
        val manager = ProjectManager(context)
        val repo = ConversationRepository(context)
        val id = repo.createConversation(root.path, "Deliver")
        try {
            manager.selectProject(root.path)
            File(root, "report.pdf").writeText("contents")
            val tool = DeliverFileTool(context, id)
            val args = buildJsonObject {
                put("path", "report.pdf")
                put("purpose", "report")
            }
            val result = tool.execute(args)
            assertFalse(result.output, result.isError)
            val file = requireNotNull(Delivery.decode(result.output))
            val output = File(root, "export")
            file.save(context, requireNotNull(repo.conversation(id)), Uri.fromFile(output))
            assertEquals("contents", output.readText())
            manager.clearProject()
            assertTrue(tool.execute(args).isError)
        } finally {
            manager.clearProject()
            com.andmx.data.AndmxDatabase.get(context).dao().deleteConversation(id)
            root.deleteRecursively()
        }
        Unit
    }
}
