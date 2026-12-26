package com.andmx.agent

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.andmx.llm.ApiFunctionCall
import com.andmx.llm.ApiMessage
import com.andmx.llm.ApiToolCall
import com.andmx.llm.ChatRequest
import com.andmx.llm.LlmApi
import com.andmx.llm.provider.ProviderDefinition
import com.andmx.settings.ProviderSettings
import com.andmx.workspace.TaskWorkspace
import com.andmx.workspace.WorkspaceAccess
import com.andmx.workspace.WorkspaceMutations
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class AgentScenarioTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val access = WorkspaceAccess(context)
    private val path = "/root/eval-${System.nanoTime()}.kt"

    @Test fun scriptedBugFixUsesReadEditAndVerification() = runBlocking {
        val state = ReadFileState()
        val actions = listOf(
            "Read" to buildJsonObject { put("file_path", path) },
            "Edit" to buildJsonObject {
                put("file_path", path)
                put("old_string", "x > 18")
                put("new_string", "x >= 18")
            },
            "Read" to buildJsonObject { put("file_path", path) },
        )
        val model = object : LlmApi {
            var calls = 0
            override suspend fun chat(request: ChatRequest): Result<ApiMessage> {
                val action = actions.getOrNull(calls++)
                if (action == null) {
                    val ok = request.messages.last { it.role == "tool" }.content.orEmpty().contains("x >= 18")
                    return Result.success(ApiMessage(role = "assistant", content = if (ok) "verified" else "failed"))
                }
                val call = ApiToolCall(id = "step$calls", function = ApiFunctionCall(action.first, action.second.toString()))
                return Result.success(ApiMessage(role = "assistant", toolCalls = listOf(call)))
            }
        }
        val tools = listOf(ReadFileTool(context, state), EditFileTool(context, state))
        val engine = AgentEngine(tools = tools, client = model, readFileState = state)
        val turn = TurnContext(ProviderDefinition(id = "test", name = "test", baseUrl = "http://x", apiKey = "x"), "test")
        try {
            access.writeText(path, "fun adult(x: Int) = x > 18")
            val events = engine.runTurn(ProviderSettings(model = "test"), turn, "修复 18 岁边界并核对文件").toList()
            assertEquals("fun adult(x: Int) = x >= 18", access.readText(path))
            assertEquals("verified", events.filterIsInstance<AgentEvent.Assistant>().last().text)
            assertEquals(3, events.filterIsInstance<AgentEvent.ToolFinished>().size)
            assertEquals(4, model.calls)
        } finally {
            access.deleteFile(path)
        }
    }

    @Test fun twoWritersRejectStaleSameSizeContentUntilReread() = runBlocking {
        val a = ReadFileState()
        val b = ReadFileState()
        val read = buildJsonObject { put("file_path", path) }
        suspend fun write(state: ReadFileState, body: String) = WriteFileTool(context, state).execute(
            buildJsonObject { put("file_path", path); put("content", body) },
        )
        try {
            access.writeText(path, "abc")
            val file = access.hostFile(path)!!
            val time = file.lastModified()
            for (agent in listOf(a, b)) assertFalse(ReadFileTool(context, agent).execute(read).isError)
            assertFalse(write(a, "def").isError)
            assertTrue(file.setLastModified(time))
            assertTrue(write(b, "ghi").isError)
            assertEquals("def", access.readText(path))
            assertTrue(ReadFileTool(context, b).execute(read).output.contains("def"))
            assertFalse(write(b, "ghi").isError)
            assertEquals("ghi", access.readText(path))
        } finally {
            access.deleteFile(path)
        }
    }

    @Test fun writersQueuePerWorkspaceWithoutBlockingReadsOrOtherProjects() = runBlocking {
        val first = TaskWorkspace(1, "/repo", null) { true }
        val second = TaskWorkspace(2, "/repo/.", null) { true }
        val other = TaskWorkspace(3, "/other", null) { true }
        val acquired = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        withTimeout(5000) {
            val writer = async(first.context()) {
                WorkspaceMutations.run("Bash") { acquired.complete(Unit); release.await() }
            }
            acquired.await()
            val cancelled = async(second.context()) { WorkspaceMutations.run("Edit") { fail() } }
            val next = async(second.context()) { WorkspaceMutations.run("apply_patch") { "next" } }
            withContext(other.context()) { WorkspaceMutations.run("Write") { assertFalse(next.isCompleted) } }
            withContext(second.context()) { WorkspaceMutations.run("Read") { assertFalse(next.isCompleted) } }
            cancelled.cancelAndJoin()
            release.complete(Unit)
            writer.await()
            assertEquals("next", next.await())
        }
    }
}
