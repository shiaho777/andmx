package com.andmx

import android.app.Activity
import android.app.Instrumentation
import android.content.Intent
import android.content.IntentFilter
import android.net.Uri
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotFocused
import androidx.compose.ui.test.assertIsNotDisplayed
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.core.content.FileProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.andmx.data.AndmxDatabase
import com.andmx.data.ConversationEntity
import com.andmx.data.MessageEntity
import com.andmx.llm.VideoAttachments
import com.andmx.llm.provider.ModelDefinition
import com.andmx.llm.provider.ProviderDefinition
import com.andmx.llm.provider.ProviderKind
import com.andmx.settings.ProviderStore
import com.andmx.settings.SettingsStore
import com.andmx.ui2.MainActivity2
import com.andmx.ui2.product.FirstTaskKind
import com.andmx.ui2.product.FirstTaskStore
import com.andmx.ui2.settings.UiLang
import java.io.RandomAccessFile
import java.util.concurrent.TimeUnit
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.json.JSONObject
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SmokeTest {
    @get:Rule
    val compose = createAndroidComposeRule<MainActivity2>()

    /**
     * 断言文案是中文；CI 模拟器默认 en_US，若不固定语言，Drawer 的
     * tr("设置") 会变成 "Settings" 而让测试与语言设置耦合。
     */
    @Before
    fun forceChineseLocale() {
        val store = SettingsStore(compose.activity)
        runBlocking {
            val current = store.settings.first()
            if (current.locale != "zh") store.update(current.copy(locale = "zh"))
        }
        compose.waitUntil(5_000) { UiLang.tag == "zh" }
        if (compose.onAllNodes(androidx.compose.ui.test.hasTestTag("product-first-skip")).fetchSemanticsNodes().isNotEmpty()) {
            compose.onNodeWithTag("product-first-skip").performScrollTo().performClick()
        }
    }

    @Test
    fun offlineSampleCanDeclineApplyAndRestoreARealPrivateFile() {
        val store = FirstTaskStore(compose.activity)
        val previous = store.read(FirstTaskKind.SAMPLE)
        if (previous != null && (previous.change != null || previous.proposal != null)) {
            store.restore(FirstTaskKind.SAMPLE, previous)
        }
        compose.onNodeWithContentDescription("切换侧边栏").performClick()
        compose.onNodeWithText("设置").performClick()
        compose.onNode(hasSetTextAction() and hasText("搜索设置")).performTextInput("快速入门")
        compose.onNodeWithText("重播离线样例或使用你自己的文件").performClick()
        compose.onNodeWithTag("product-first-sample").performClick()
        val draft = hasTestTag("product-task-content") and hasText("Status: draft", substring = true)
        compose.waitUntil(5_000) { compose.onAllNodes(draft).fetchSemanticsNodes().isNotEmpty() }
        val content = compose.onNodeWithTag("product-task-content")
        content.assertTextContains("Status: draft", substring = true)
        compose.onNodeWithTag("product-sample-propose").performClick()
        compose.waitUntil(5_000) { compose.onAllNodesWithText("拒绝").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("拒绝").performScrollTo().performClick()
        compose.waitUntil(5_000) { compose.onAllNodesWithText("已拒绝，文件未修改。").fetchSemanticsNodes().isNotEmpty() }
        content.assertTextContains("Status: draft", substring = true)
        compose.onNodeWithTag("product-sample-propose").performScrollTo().performClick()
        compose.waitUntil(5_000) { compose.onAllNodesWithText("仅本次允许").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("仅本次允许").performScrollTo().performClick()
        compose.waitUntil(5_000) { compose.onAllNodesWithText("还原此文件").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("还原此文件").performClick()
        compose.onNodeWithText("还原").performClick()
        compose.waitUntil(5_000) { compose.onAllNodesWithText("已还原为初始内容。").fetchSemanticsNodes().isNotEmpty() }
        content.assertTextContains("Status: draft", substring = true)
        val directory = java.io.File(compose.activity.noBackupFilesDir, "first-task")
        val sampleId = JSONObject(directory.resolve("SAMPLE.json").readText()).getString("id")
        check(directory.resolve("$sampleId.txt").readText() == "# AndMX sample\n\nStatus: draft\n")
    }

    @Test
    fun firstRealTaskConfirmsAnIsolatedModelRequestAndExportsACopy() {
        val activity = compose.activity
        val providers = ProviderStore(activity)
        val providerId = "product-local-fixture"
        val original = activity.cacheDir.resolve("product-source.txt").apply { writeText("status: draft") }
        val exported = activity.cacheDir.resolve("product-copy.txt").apply { writeText("") }
        val server = MockWebServer()
        val instrument = InstrumentationRegistry.getInstrumentation()
        fun intercept(action: String, file: java.io.File): Instrumentation.ActivityMonitor {
            val uri = FileProvider.getUriForFile(activity, "${activity.packageName}.fileprovider", file)
            val filter = IntentFilter(action).apply {
                addCategory(Intent.CATEGORY_OPENABLE)
                addDataType("*/*")
            }
            return instrument.addMonitor(filter, Instrumentation.ActivityResult(Activity.RESULT_OK, Intent().setData(uri)), true)
        }
        val picker = intercept(Intent.ACTION_OPEN_DOCUMENT, original)
        val save = intercept(Intent.ACTION_CREATE_DOCUMENT, exported)
        try {
            server.start(java.net.InetAddress.getByName("127.0.0.1"), 0)
            val revised = JSONObject().put("content", "status: reviewed").toString()
            val response = "{\"choices\":[{\"message\":{\"role\":\"assistant\",\"content\":${JSONObject.quote(revised)}},\"finish_reason\":\"stop\"}]}"
            server.enqueue(MockResponse().setHeader("Content-Type", "application/json").setBody(response))
            runBlocking {
                providers.upsert(ProviderDefinition(
                    id = providerId,
                    name = "Local product fixture",
                    kind = ProviderKind.OPENAI,
                    baseUrl = "http://127.0.0.1:${server.port}/v1",
                    apiKey = "test-only",
                    models = mapOf("revision-fixture" to ModelDefinition()),
                ))
            }
            compose.onNodeWithContentDescription("切换侧边栏").performClick()
            compose.onNodeWithText("设置").performClick()
            compose.onNode(hasSetTextAction() and hasText("搜索设置")).performTextInput("快速入门")
            compose.onNodeWithText("重播离线样例或使用你自己的文件").performClick()
            compose.onNodeWithTag("product-first-document").performClick()
            compose.waitUntil(5_000) { compose.onAllNodesWithText("Local product fixture (revision-fixture)").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithText("导入文本文件").performClick()
            compose.waitUntil(5_000) { compose.onAllNodesWithText("status: draft").fetchSemanticsNodes().isNotEmpty() }
            compose.onNode(hasSetTextAction() and hasText("你想修改什么？")).performTextInput("Mark reviewed")
            compose.onNodeWithText("请求改动").performScrollTo().performClick()
            check(server.requestCount == 0)
            compose.onNodeWithText("取消").performClick()
            check(server.requestCount == 0)
            compose.onNodeWithText("请求改动").performScrollTo().performClick()
            compose.onNodeWithText("发送并预览改动").performClick()
            val request = checkNotNull(server.takeRequest(10, TimeUnit.SECONDS))
            val body = JSONObject(request.body.readUtf8())
            check(body.getString("model") == "revision-fixture")
            check(!body.has("tools"))
            val sent = JSONObject(body.getJSONArray("messages").getJSONObject(1).getString("content"))
            check(sent.getString("file") == "status: draft" && sent.getString("instruction") == "Mark reviewed")
            check(original.readText() == "status: draft" && exported.readText().isEmpty())
            compose.waitUntil(5_000) { compose.onAllNodesWithText("仅本次允许").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithText("仅本次允许").performScrollTo().performClick()
            compose.waitUntil(5_000) { compose.onAllNodesWithText("还原此文件").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithText("关闭差异").performClick()
            compose.onNodeWithText("保存修改后的副本").performScrollTo().performClick()
            compose.waitUntil(5_000) { exported.readText() == "status: reviewed" }
            check(original.readText() == "status: draft")
            check(server.requestCount == 1)
        } finally {
            instrument.removeMonitor(picker)
            instrument.removeMonitor(save)
            original.delete()
            exported.delete()
            runBlocking { providers.delete(providerId) }
            server.shutdown()
        }
    }

    @Test
    fun coldLaunchDrawerSearchAndSettingsStayLocal() {
        compose.onNodeWithContentDescription("切换侧边栏").assertIsDisplayed().performClick()
        compose.onNodeWithText("全局搜索").assertIsDisplayed()
        compose.onNodeWithText("运行中心").assertIsDisplayed()
        compose.onNodeWithText("进行中", substring = true).assertDoesNotExist()
        compose.onNodeWithContentDescription("视图与排序").assertIsDisplayed().performClick()
        compose.onNodeWithText("更新时间").assertIsDisplayed()
        compose.onNodeWithText("归档任务").performClick()
        compose.onNodeWithContentDescription("返回任务").assertIsDisplayed().performClick()
        compose.onNodeWithText("设置").assertIsDisplayed()
        compose.runOnIdle { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.onNodeWithText("全局搜索").assertIsNotDisplayed()
        compose.onNodeWithContentDescription("切换侧边栏").assertIsDisplayed().performClick()

        compose.onNodeWithText("运行中心").performClick()
        compose.onNodeWithText("后台任务").performClick()
        compose.onNodeWithText("暂无后台任务").assertIsDisplayed()
        compose.onNodeWithText("关闭").performClick()
        compose.onNodeWithContentDescription("切换侧边栏").performClick()
        compose.onNodeWithText("全局搜索").performClick()
        compose.onNode(hasSetTextAction() and hasText("搜索任务、文件、命令和设置"))
            .assertIsDisplayed()
            .performTextInput("offline-smoke-no-matching-task")
        compose.onNodeWithContentDescription("清除").assertIsDisplayed().performClick()
        compose.onNode(hasSetTextAction() and hasText("搜索任务、文件、命令和设置")).performTextInput("／comp")
        compose.onNode(hasText("/compact") and hasText("压缩当前上下文")).assertIsDisplayed()
        compose.onNodeWithContentDescription("关闭搜索").assertIsDisplayed().performClick()
        compose.onNodeWithContentDescription("切换侧边栏").performClick()
        compose.onNodeWithText("全局搜索").performClick()
        compose.onNode(hasSetTextAction() and hasText("搜索任务、文件、命令和设置"))
            .assertIsDisplayed()
            .performTextInput("settings")
        compose.onNodeWithText("打开应用设置").assertIsDisplayed().performClick()
        compose.onNodeWithText("常规").assertIsDisplayed()
        compose.onNodeWithText("代码预览").assertDoesNotExist()
        compose.onNodeWithText("外观").performClick()
        compose.onNodeWithText("代码预览").performScrollTo().performClick()
        compose.onNodeWithText("实时预览").assertIsDisplayed()
        compose.onNodeWithContentDescription("返回").performClick()
        compose.onNodeWithText("代码预览").performScrollTo().assertIsDisplayed()
        compose.onNodeWithContentDescription("返回").performClick()
        compose.onNodeWithContentDescription("返回").performClick()
        compose.onNodeWithContentDescription("切换侧边栏").assertIsDisplayed().performClick()
        compose.onNodeWithText("设置").performClick()
        compose.onNodeWithText("常规").assertIsDisplayed()
        compose.onNodeWithContentDescription("返回").performClick()
        compose.onNodeWithContentDescription("切换侧边栏").assertIsDisplayed()
    }

    @Test
    fun nestedSettingsAndWorkflowSwitchSurviveNavigation() {
        val store = SettingsStore(compose.activity)
        fun enabled() = runBlocking { store.settings.first().dynamicWorkflowToolsEnabled }
        val before = enabled()
        fun tap(text: String) = compose.onNodeWithText(text).performScrollTo().performClick()
        fun back() = compose.onNodeWithContentDescription("返回").performClick()
        try {
            compose.onNodeWithContentDescription("切换侧边栏").performClick()
            compose.onNodeWithText("设置").performClick()
            tap("扩展")
            compose.onNodeWithText("MCP 服务器").assertIsDisplayed()
            back()
            tap("工作环境")
            tap("展开高级选项")
            compose.onNodeWithText("运行环境").performScrollTo().assertIsDisplayed()
            tap("工具与权限")
            tap("浏览器控制")
            compose.onNodeWithText("忽略证书校验").assertDoesNotExist()
            back()
            back()
            back()
            repeat(2) { step ->
                tap("自动化")
                tap("展开高级选项")
                val label = "启用动态工作流工具"
                compose.waitUntil(5_000) { compose.onAllNodesWithText(label).fetchSemanticsNodes().isNotEmpty() }
                val row = compose.onNodeWithText(label).performScrollTo()
                val current = if (step == 0) before else !before
                if (current) row.assertIsOn() else row.assertIsOff()
                row.performClick()
                compose.waitUntil(5_000) { enabled() != current }
                back()
            }
        } finally {
            runBlocking { store.update { it.copy(dynamicWorkflowToolsEnabled = before) } }
        }
    }

    private fun SemanticsNodeInteraction.awaitDisplayed(): SemanticsNodeInteraction {
        compose.waitUntil(5_000) { isDisplayed() }
        return assertIsDisplayed()
    }

    private fun openNewTask() {
        compose.onNodeWithContentDescription("切换侧边栏").performClick()
        compose.onNodeWithText("新建任务").performClick()
        compose.onNodeWithContentDescription("选择项目").awaitDisplayed()
    }

    @Test
    fun newTaskSuggestionPreparesAnEditableDraft() {
        openNewTask()
        listOf("本地项目", "SSH", "命令面板").forEach {
            compose.onNodeWithText(it).assertDoesNotExist()
        }
        compose.onNodeWithText("前沿快讯").awaitDisplayed().performClick()
        val input = compose.onNode(hasSetTextAction())
        input.assertIsFocused()
        compose.onNodeWithContentDescription("全屏编辑").performClick()
        compose.onNodeWithText("编辑草稿").awaitDisplayed()
        compose.onNode(hasSetTextAction()).assertIsFocused().performTextInput("优先关注 Android。")
        compose.runOnIdle { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.onNodeWithText("编辑草稿").assertDoesNotExist()
        input.assertIsFocused().assertTextContains("无法核实时请直说。优先关注 Android。", substring = true)
        compose.onNodeWithContentDescription("切换侧边栏").performClick()
        compose.onNodeWithText("设置").assertIsDisplayed()
        compose.runOnIdle { compose.activity.onBackPressedDispatcher.onBackPressed() }
        input.assertIsNotFocused().assertTextContains("无法核实时请直说。优先关注 Android。", substring = true)
        compose.onNodeWithText("前沿快讯").assertDoesNotExist()
        compose.onNodeWithText("拆解需求").assertDoesNotExist()
        input.performTextClearance()
        input.assertTextContains("")
        compose.onNodeWithText("拆解需求").awaitDisplayed()
        compose.onNodeWithText("前沿快讯").assertIsDisplayed()
    }

    private fun assertBrowserToolbarPainted() {
        val pixels = compose.onNodeWithText("关闭", useUnmergedTree = true).awaitDisplayed()
            .captureToImage().toPixelMap()
        var low = 1f
        var high = 0f
        for (y in 0 until pixels.height) {
            for (x in 0 until pixels.width) {
                val value = pixels[x, y].luminance()
                low = minOf(low, value)
                high = maxOf(high, value)
            }
        }
        check(high - low > .15f) { "Browser close label was obscured ($low..$high)" }
    }

    @Test
    fun builtInBrowserRejectsFileSchemes() {
        openNewTask()
        listOf("任务建议", "文件", "浏览器", "工作流").forEach {
            compose.onNodeWithText(it).assertDoesNotExist()
        }
        compose.onNodeWithContentDescription("更多操作").performClick()
        compose.onNodeWithText("浏览器").awaitDisplayed().performClick()
        val address = compose.onNode(hasSetTextAction() and hasText("网址")).awaitDisplayed()
        assertBrowserToolbarPainted()
        address.performTextInput("file:///data/local/tmp/index.html")
        compose.onNodeWithText("打开").performClick()
        compose.onNodeWithText("无法打开网址或保存页面。").assertIsDisplayed()
        compose.onNodeWithText("关闭").performClick()
        compose.onNodeWithContentDescription("更多操作").assertIsDisplayed()
    }
    @Test
    fun draftWorkspaceAndModelSettingsAreReachableFromComposer() {
        openNewTask()
        compose.onNodeWithContentDescription("选择模型").awaitDisplayed().performClick()
        compose.onNodeWithText("管理模型").awaitDisplayed().performClick()
        compose.onNodeWithText("模型设置").awaitDisplayed()
        compose.onNodeWithContentDescription("返回").performClick()
        compose.onNodeWithContentDescription("选择模型").awaitDisplayed()
    }

    @Test
    fun videoPickerAppearsOnlyForTheSelectedCompatibleModel() {
        val settings = SettingsStore(compose.activity)
        val providers = ProviderStore(compose.activity)
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        fun interceptPicker(type: String, result: Instrumentation.ActivityResult): Instrumentation.ActivityMonitor {
            val filter = IntentFilter(Intent.ACTION_GET_CONTENT).apply {
                addCategory(Intent.CATEGORY_OPENABLE)
                addDataType(type)
            }
            return instrumentation.addMonitor(filter, result, true)
        }
        val id = "video-picker-smoke"
        val initial = runBlocking { settings.settings.first() }
        try {
            runBlocking {
                providers.upsert(ProviderDefinition(
                    id = id,
                    name = "Video picker fixture",
                    kind = ProviderKind.OPENAI,
                    baseUrl = "http://127.0.0.1:1",
                    apiKey = "fixture",
                    models = mapOf(
                        "picker-text" to ModelDefinition(inputModalities = listOf("text")),
                        "picker-video" to ModelDefinition(inputModalities = listOf("text", "video")),
                    ),
                ))
                settings.update(initial.copy(activeProviderId = id, model = "picker-text"))
            }
            openNewTask()
            compose.onNodeWithText("picker-text").awaitDisplayed()
            compose.onNodeWithContentDescription("添加上下文").performClick()
            val document = compose.onNodeWithText("添加文档给模型").awaitDisplayed()
            compose.onNodeWithText("放入项目").awaitDisplayed()
            compose.onNodeWithText("添加视频").assertDoesNotExist()
            val documentPicker = interceptPicker("*/*", Instrumentation.ActivityResult(Activity.RESULT_CANCELED, null))
            try {
                document.performClick()
                compose.waitUntil(5_000) {
                    documentPicker.hits == 1 && compose.onAllNodesWithText("添加文档给模型").fetchSemanticsNodes().isEmpty()
                }
            } finally {
                instrumentation.removeMonitor(documentPicker)
            }

            compose.onNodeWithContentDescription("选择模型").awaitDisplayed().performClick()
            compose.onNodeWithText("picker-video").awaitDisplayed().performClick()
            compose.waitUntil(5_000) { compose.onAllNodesWithText("管理模型").fetchSemanticsNodes().isEmpty() }
            compose.onNodeWithText("picker-video").awaitDisplayed()
            compose.onNodeWithContentDescription("添加上下文").performClick()
            val video = compose.onNodeWithText("添加视频").awaitDisplayed()
            val oversized = compose.activity.cacheDir.resolve("oversized-picker-fixture.mp4")
            RandomAccessFile(oversized, "rw").use { it.setLength(VideoAttachments.MAX_FILE_BYTES + 1) }
            val monitor = interceptPicker(
                "video/*",
                Instrumentation.ActivityResult(Activity.RESULT_OK, Intent().setData(Uri.fromFile(oversized))),
            )
            try {
                video.performClick()
                val limit = "每条消息最多 20 MiB 视频"
                compose.waitUntil(8_000) { compose.onAllNodesWithText(limit).fetchSemanticsNodes().isNotEmpty() }
                compose.onNodeWithText(limit).assertIsDisplayed()
                compose.onNodeWithText(oversized.name).assertDoesNotExist()
                compose.onNodeWithText("知道了").performClick()
            } finally {
                instrumentation.removeMonitor(monitor)
                oversized.delete()
            }
        } finally {
            runBlocking {
                settings.update(initial)
                providers.delete(id)
            }
        }
    }

    @Test
    fun taskSearchOpensMatchInsideCollapsedProcess() {
        val dao = AndmxDatabase.get(compose.activity).dao()
        val title = "History task fixture"
        val query = "checkpoint-42%"
        val narration = "Read $query before applying changes."
        val created = System.currentTimeMillis()
        val id = runBlocking {
            val id = dao.insertConversation(ConversationEntity(project = "/root/project", title = title))
            listOf(
                "user" to "Check the build",
                "assistant" to narration,
                "tool" to "Workspace read complete",
                "assistant" to "Ready to continue.",
            ).forEachIndexed { index, (role, text) ->
                dao.insertMessage(
                    MessageEntity(
                        conversationId = id,
                        role = role,
                        content = text,
                        toolName = if (role == "tool") "Read" else null,
                        createdAt = created + index,
                    ),
                )
            }
            repeat(96) { index ->
                dao.insertMessage(MessageEntity(
                    conversationId = id,
                    role = if (index % 2 == 0) "user" else "assistant",
                    content = "later message $index",
                    createdAt = created + 4 + index,
                ))
            }
            id
        }
        try {
            compose.onNodeWithContentDescription("切换侧边栏").performClick()
            compose.onNodeWithText("全局搜索").performClick()
            compose.onNode(hasSetTextAction() and hasText("搜索任务、文件、命令和设置")).performTextInput(query)
            compose.waitUntil(5_000) { compose.onAllNodesWithText(narration).fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithText(narration).assertIsDisplayed()
            compose.onNode(hasText(title) and hasText(narration)).assertIsDisplayed().performClick()
            compose.waitUntil(10_000) { compose.onAllNodesWithText(narration).fetchSemanticsNodes().isNotEmpty() &&
                compose.onAllNodesWithText("1/1").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithContentDescription("在任务中查找").assertIsDisplayed()
            compose.onNodeWithText("1/1").assertIsDisplayed()
            compose.onNodeWithText(narration).assertIsDisplayed()
            compose.onNodeWithText("关闭").performClick()
            compose.onNodeWithText(narration).assertDoesNotExist()
        } finally {
            runBlocking { dao.deleteConversation(id) }
        }
    }

}
