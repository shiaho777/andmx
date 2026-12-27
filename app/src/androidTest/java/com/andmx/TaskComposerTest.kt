package com.andmx

import android.content.Context
import androidx.lifecycle.viewModelScope
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.andmx.agent.GoalStatus
import com.andmx.data.ConversationRepository
import com.andmx.llm.provider.ModelDefinition
import com.andmx.llm.provider.ProviderDefinition
import com.andmx.llm.provider.ProviderKind
import com.andmx.settings.ProviderStore
import com.andmx.settings.SettingsStore
import com.andmx.ui2.chat.Attachment
import com.andmx.ui2.chat.ChatController
import com.andmx.ui2.chat.ChatViewModel
import com.andmx.ui2.chat.ExecMode
import com.andmx.ui2.chat.QueuedMessage
import com.andmx.ui2.settings.tr
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class TaskComposerTest {
    private fun selectedProject(context: Context): String {
        val manager = com.andmx.workspace.ProjectManager(context)
        return manager.hostPath.value ?: manager.guestMountPath
    }

    @Test
    fun failedScheduledTurnDoesNotConsumeOneShotOrReplay() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val repo = ConversationRepository(context)
        val cron = com.andmx.data.CronStore(context)
        val providers = ProviderStore(context)
        val settings = SettingsStore(context)
        val before = settings.settings.first()
        val controller = ChatController.get(context)
        val provider = "andmx-automation-fixture"
        val id = repo.createConversation(selectedProject(context), "Scheduled")
        val server = MockWebServer()
        var automationId = ""
        try {
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest) =
                    MockResponse().setResponseCode(400).setBody("""{"error":{"message":"fixture rejection"}}""")
            }
            server.start(java.net.InetAddress.getByName("127.0.0.1"), 0)
            providers.upsert(ProviderDefinition(
                id = provider, name = provider, kind = ProviderKind.OPENAI,
                baseUrl = server.url("/v1").toString(), apiKey = "fixture",
                models = mapOf("fixture" to ModelDefinition(contextWindow = 64000)),
                requestMaxRetries = 0, streamMaxRetries = 0,
            ))
            settings.update(before.copy(activeProviderId = provider, model = "fixture"))
            val item = cron.createDeferred(id, "once", "one scheduled input", "fixture", 1)
            automationId = item.id
            withTimeout(30000) {
                controller.launchTurn(id, item.prompt, automation = item).join()
                controller.launchTurn(id, item.prompt, automation = item).join()
            }
            assertEquals("failed", repo.conversation(id)?.taskStatus)
            assertEquals("failed", cron.get(item.id)?.lifecycleStatus)
            assertEquals(0, cron.get(item.id)?.runCount)
            assertEquals(1, repo.messages(id).count { it.role == "user" })
        } finally {
            settings.update(before)
            providers.delete(provider)
            if (automationId.isNotBlank()) cron.delete(automationId)
            repo.delete(id)
            server.shutdown()
        }
    }

    @Test
    fun workflowSwitchChangesToolsOnTheNextTurnOfTheSameConversation() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val repo = ConversationRepository(context)
        val providers = ProviderStore(context)
        val settings = SettingsStore(context)
        val before = settings.settings.first()
        val controller = ChatController.get(context)
        val provider = "andmx-workflow-fixture"
        val id = repo.createConversation(selectedProject(context), "Workflow tools")
        val server = MockWebServer()
        val results = java.util.concurrent.CopyOnWriteArrayList<String>()
        val names = listOf("CreateWorkflow", "AmendWorkflow", "ListWorkflowRuns")
        server.dispatcher = object : Dispatcher() {
            private var pendingCall: String? = null

            override fun dispatch(request: RecordedRequest): MockResponse {
                val body = JSONObject(request.body.readUtf8())
                if (!body.has("tools")) return MockResponse().setResponseCode(400)
                val callId = pendingCall
                val event = if (callId == null) {
                    pendingCall = "lookup_${results.size}"
                    val args = JSONObject.quote("""{"query":"select:${names.joinToString(",")}","max_results":3}""")
                    """data: {"choices":[{"delta":{"tool_calls":[{"index":0,"id":"$pendingCall","type":"function","function":{"name":"ToolSearch","arguments":$args}}]}}]}""" +
                        "\n\n" + """data: {"choices":[{"delta":{},"finish_reason":"tool_calls"}]}"""
                } else {
                    val messages = body.getJSONArray("messages")
                    val result = (0 until messages.length()).map { messages.getJSONObject(it) }
                        .firstOrNull { it.optString("tool_call_id") == callId }
                    results.add(result?.optString("content").orEmpty())
                    pendingCall = null
                    """data: {"choices":[{"delta":{"content":"Done"}}]}""" +
                        "\n\n" + """data: {"choices":[{"delta":{},"finish_reason":"stop"}]}"""
                }
                return MockResponse().setHeader("Content-Type", "text/event-stream").setBody("$event\n\ndata: [DONE]\n\n")
            }
        }
        try {
            server.start(java.net.InetAddress.getByName("127.0.0.1"), 0)
            providers.upsert(ProviderDefinition(
                id = provider, name = provider, kind = ProviderKind.OPENAI,
                baseUrl = server.url("/v1").toString(), apiKey = "fixture",
                models = mapOf("fixture" to ModelDefinition(contextWindow = 64000)),
                requestMaxRetries = 0, streamMaxRetries = 0,
            ))
            repo.addMessage(id, "user", "Prior message")
            repo.addMessage(id, "assistant", "Prior answer")
            listOf(false, true, false).forEachIndexed { index, enabled ->
                settings.update {
                    it.copy(activeProviderId = provider, model = "fixture", dynamicWorkflowToolsEnabled = enabled)
                }
                withTimeout(30000) { controller.launchTurn(id, "Turn $index").join() }
                assertEquals(index + 1, results.size)
                val result = results.last()
                if (enabled) {
                    names.forEach { assertTrue("Missing $it in ${result.take(120)}", it in result) }
                    assertTrue("parameters" in result)
                } else {
                    assertTrue(result.take(120), "No matching deferred tools found" in result)
                }
            }
        } finally {
            settings.update(before)
            providers.delete(provider)
            repo.delete(id)
            server.shutdown()
        }
    }

    @Test
    fun newTaskUsesFullAccessBeforeAndAfterPlanning() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val repo = ConversationRepository(context)
        val controller = ChatController.get(context)
        val id = repo.createConversation("", "Plan mode fixture")
        try {
            suspend fun checkMode(mode: ExecMode) {
                assertTrue(controller.statusText(id).lineSequence().any { it == "执行模式：${mode.label}" })
            }
            checkMode(ExecMode.YOLO)
            controller.applyExecMode(ExecMode.PLAN, id)
            checkMode(ExecMode.PLAN)
            controller.exitPlan(id)
            checkMode(ExecMode.YOLO)
        } finally {
            repo.delete(id)
        }
    }

    @Test
    fun retryPreservesOriginalAndSendsOnePrompt() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val repo = ConversationRepository(context)
        val providers = ProviderStore(context)
        val settings = SettingsStore(context)
        val before = settings.settings.first()
        val source = repo.createConversation(selectedProject(context), "Original")
        val vm = withContext(Dispatchers.Main) { com.andmx.chatFixture(context) }
        val provider = "andmx-version-test"
        val server = MockWebServer()
        val requests = java.util.concurrent.CopyOnWriteArrayList<String>()
        val prompt = "Version request 777"
        var branch = 0L
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val body = JSONObject(request.body.readUtf8())
                if (!body.optBoolean("stream")) return MockResponse().setResponseCode(400)
                requests.add(body.getJSONArray("messages").toString())
                return MockResponse().setHeader("Content-Type", "text/event-stream").setBody(
                    """data: {"choices":[{"delta":{"content":"Alternative"}}]}""" + "\n\n" +
                        """data: {"choices":[{"delta":{},"finish_reason":"stop"}]}""" + "\n\ndata: [DONE]\n\n",
                )
            }
        }
        try {
            server.start(java.net.InetAddress.getByName("127.0.0.1"), 0)
            providers.upsert(ProviderDefinition(
                id = provider, name = provider, kind = ProviderKind.OPENAI,
                baseUrl = server.url("/v1").toString(), apiKey = "fixture",
                models = mapOf("fixture" to ModelDefinition(contextWindow = 64000)),
                requestMaxRetries = 0, streamMaxRetries = 0,
            ))
            settings.update(before.copy(activeProviderId = provider, model = "fixture"))
            repo.addMessage(source, "user", prompt)
            repo.addMessage(source, "assistant", "Original answer")
            repo.addMessage(source, "user", "Later question")
            repo.addMessage(source, "assistant", "Later answer")
            withTimeout(30000) {
                withContext(Dispatchers.Main) {
                    vm.switchToConversation(source)
                    vm.restoringConversation.first { !it }
                    vm.retryFromAssistant(vm.messages.value[1].id)
                    branch = vm.currentConversationId.first { it > 0 && it != source }
                    vm.messages.first { rows -> rows.any { it.content == "Alternative" && !it.isStreaming } }
                    vm.runningConversationIds.first { branch !in it }
                    assertEquals(1, requests.size)
                    assertEquals(1, Regex(prompt).findAll(requests.single()).count())
                    assertFalse(requests.single().contains("Later question"))
                    assertEquals(listOf(source, branch), repo.versions(source).first().map { it.conversationId })
                    vm.switchToConversation(source)
                    vm.restoringConversation.first { !it }
                    assertEquals("Later answer", vm.messages.value.last().content)
                }
            }
        } finally {
            withContext(Dispatchers.Main) {
                if (branch > 0) ChatController.get(context).cancelTurn(branch)
                vm.viewModelScope.cancel()
            }
            settings.update(before)
            providers.delete(provider)
            if (branch > 0) repo.delete(branch)
            repo.delete(source)
            server.shutdown()
        }
    }

    @Test
    fun queuedGoalStartsOnlyInItsOriginalTaskWhenTheTurnEnds() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val repo = ConversationRepository(context)
        val providers = ProviderStore(context)
        val settings = SettingsStore(context)
        val before = settings.settings.first()
        val a = repo.createConversation(selectedProject(context), "Queue A")
        val b = repo.createConversation(selectedProject(context), "Queue B")
        val vm = withContext(Dispatchers.Main) { com.andmx.chatFixture(context) }
        val controller = ChatController.get(context)
        val server = MockWebServer()
        val firstRequest = CompletableDeferred<Unit>()
        val goalRequest = CompletableDeferred<Unit>()
        val finishFirst = CountDownLatch(1)
        val finishGoal = CountDownLatch(1)
        val providerId = "andmx-queue-test"
        val objective = "Verify the queued fixture"
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val body = JSONObject(request.body.readUtf8())
                if (!body.optBoolean("stream")) return MockResponse().setResponseCode(400)
                if (body.toString().contains(objective)) {
                    goalRequest.complete(Unit)
                    finishGoal.await(30, TimeUnit.SECONDS)
                } else {
                    firstRequest.complete(Unit)
                    finishFirst.await(30, TimeUnit.SECONDS)
                }
                return MockResponse().setHeader("Content-Type", "text/event-stream").setBody(
                    """data: {"choices":[{"delta":{"content":"OK"}}]}""" + "\n\n" +
                        """data: {"choices":[{"delta":{},"finish_reason":"stop"}]}""" + "\n\ndata: [DONE]\n\n",
                )
            }
        }
        try {
            server.start(java.net.InetAddress.getByName("127.0.0.1"), 0)
            providers.upsert(ProviderDefinition(
                id = providerId, name = providerId, kind = ProviderKind.OPENAI,
                baseUrl = server.url("/v1").toString(), apiKey = "fixture",
                models = mapOf("fixture" to ModelDefinition(contextWindow = 64000)),
                requestMaxRetries = 0, streamMaxRetries = 0,
            ))
            settings.update(before.copy(activeProviderId = providerId, model = "fixture"))
            withTimeout(60000) {
                withContext(Dispatchers.Main) {
                    vm.switchToConversation(a)
                    vm.restoringConversation.first { !it }
                    vm.sendMessage("Start the first fixture")
                    firstRequest.await()
                    vm.sendMessage("/goal replace " + objective)
                    assertTrue(vm.queue.value.single().requestId.isNotBlank())
                    assertEquals(QueuedMessage("/goal replace " + objective, goalCommand = true), vm.queue.value.single().copy(requestId = ""))
                    assertFalse(controller.goalFor(a).hasGoal)
                    vm.switchToConversation(b)
                    vm.restoringConversation.first { !it }
                    finishFirst.countDown()
                    if (kotlinx.coroutines.withTimeoutOrNull(10000) { goalRequest.await() } == null) {
                        val task = repo.conversation(a)
                        error("Goal dispatch stalled: status=${task?.taskStatus}, running=${controller.isTurnRunning(a)}, queued=${task?.pendingQueueJson?.length}, claimed=${task?.dispatchJson?.length}, goal=${controller.goalFor(a).status}")
                    }
                    assertEquals(objective, controller.goalFor(a).text)
                    assertEquals(GoalStatus.ACTIVE, controller.goalFor(a).status)
                    assertFalse(controller.goalFor(b).hasGoal)
                    vm.switchToConversation(a)
                    vm.restoringConversation.first { !it }
                    vm.messages.first { rows -> rows.any { it.content == objective } }
                    assertEquals(1, vm.messages.value.count { it.content == objective })
                    assertEquals(1, vm.messages.value.count { it.content == "Start the first fixture" })
                    assertTrue(vm.queue.value.isEmpty())
                    controller.cancelTurn(a)
                    finishGoal.countDown()
                    controller.runningIds.first { a !in it }
                    assertEquals(GoalStatus.PAUSED, controller.goalFor(a).status)
                }
            }
        } finally {
            finishFirst.countDown()
            finishGoal.countDown()
            withContext(Dispatchers.Main) {
                controller.cancelTurn(a)
                vm.viewModelScope.cancel()
            }
            settings.update(before)
            providers.delete(providerId)
            repo.delete(a)
            repo.delete(b)
            server.shutdown()
        }
    }

    @Test
    fun switchingTasksRestoresReferencesAttachmentsAndQueuedGoals() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val repo = ConversationRepository(context)
        val a = repo.createConversation("/workspace", "Task A")
        val b = repo.createConversation("/workspace", "Task B")
        val attachment = Attachment("a.png", "content://fixture/a")
        val goal = QueuedMessage("/goal replace task A only", goalCommand = true)
        repo.setPendingQueue(a, """[{"text":"/goal replace task A only","goalCommand":true}]""")
        val vm = withContext(Dispatchers.Main) { com.andmx.chatFixture(context) }
        try {
            withTimeout(20000) {
                withContext(Dispatchers.Main) {
                    vm.switchToConversation(a)
                    vm.restoringConversation.first { !it }
                    vm.enterPlanMode()
                    vm.addFileContext("/workspace/a")
                    vm.attachmentDraft(a).value = listOf(attachment)
                    assertEquals(listOf(goal), vm.queue.value)

                    vm.switchToConversation(b)
                    vm.restoringConversation.first { !it }
                    assertTrue(vm.attachmentDraft(b).value.isEmpty())
                    assertTrue(vm.contextChips.value.isEmpty())
                    assertTrue(vm.queue.value.isEmpty())
                    vm.addFileContext("/workspace/b")

                    vm.switchToConversation(a)
                    vm.restoringConversation.first { !it }
                    assertEquals(listOf("/workspace/a"), vm.contextChips.value.map { it.payload })
                    assertEquals(listOf(attachment), vm.attachmentDraft(a).value)
                    assertEquals(listOf(goal), vm.queue.value)
                    vm.resumeQueue()
                    vm.messages.first { messages -> messages.any { it.content == tr("请先退出计划模式，再启动或恢复目标。") } }
                    assertTrue(vm.queue.value.isEmpty())
                    assertFalse(ChatController.get(context).goalFor(a).hasGoal)
                    assertFalse(ChatController.get(context).goalFor(b).hasGoal)
                }
            }
        } finally {
            withContext(Dispatchers.Main) { vm.viewModelScope.cancel() }
            repo.delete(a)
            repo.delete(b)
        }
    }
}
