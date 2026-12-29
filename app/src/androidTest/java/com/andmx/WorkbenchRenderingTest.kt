package com.andmx

import com.andmx.ui2.chat.DraftEditorHost
import androidx.compose.ui.test.assertIsFocused
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.platform.InterceptPlatformTextInput
import androidx.compose.ui.platform.PlatformTextInputInterceptor
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.awaitCancellation
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.performTextInputSelection
import androidx.compose.ui.text.TextRange
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeDown
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.andmx.ui2.chat.Composer
import com.andmx.ui2.chat.TaskSuggestions
import com.andmx.ui2.chat.ChatMessage
import com.andmx.ui2.chat.ChatScrollMemory
import com.andmx.ui2.chat.ConversationViewport
import com.andmx.ui2.chat.ApprovalBanner
import com.andmx.ui2.chat.ApprovalRequest
import com.andmx.ui2.chat.ApprovalScope
import com.andmx.ui2.chat.FileRewindDialog
import com.andmx.ui2.chat.TimelineItem
import com.andmx.ui2.chat.ToolCall
import com.andmx.ui2.chat.ToolGroupCard
import com.andmx.ui2.chat.rememberConversationViewport
import com.andmx.ui2.markdown.MarkdownView
import com.andmx.ui2.settings.tr
import com.andmx.ui2.theme.AndMX2Theme
import com.andmx.agent.SlashCommands
import com.andmx.agent.ToolRisk
import com.andmx.workspace.FileChange
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class WorkbenchRenderingTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun taskSuggestionsAdaptToTheWorkspaceAndHideWhileDrafting() {
        val workspace = mutableStateOf(false)
        val changed = mutableStateOf(false)
        val draft = mutableStateOf("")
        compose.setContent {
            AndMX2Theme {
                TaskSuggestions(
                    modifier = Modifier.height(220.dp),
                    visible = draft.value.isEmpty(),
                    hasWorkspace = workspace.value,
                    hasChanges = changed.value,
                    onSelect = { draft.value = it },
                )
            }
        }
        fun select(label: String, prompt: String) {
            compose.onNodeWithText(tr(label)).assertIsDisplayed().performClick()
            compose.onNodeWithText(tr(label)).assertDoesNotExist()
            compose.runOnIdle {
                assertEquals(prompt, draft.value)
                draft.value = ""
            }
        }
        compose.onNodeWithText(tr("了解项目")).assertDoesNotExist()
        compose.onNodeWithText(tr("排查报错")).assertDoesNotExist()
        compose.onNodeWithText(tr("审查改动")).assertDoesNotExist()
        select("拆解需求", tr("请把下面的需求拆成实现步骤，列出需要先确认的问题。") + "\n")
        select("前沿快讯", tr("请联网精选过去 24 小时内的 3 条 AI 与软件开发快讯，简述每条对开发者的影响，附发布时间和原文链接。无法核实时请直说。"))
        compose.runOnIdle { workspace.value = true }
        compose.onNodeWithText(tr("拆解需求")).assertDoesNotExist()
        compose.onNodeWithText(tr("前沿快讯")).assertDoesNotExist()
        select("了解项目", tr("请梳理当前项目的用途、入口和主要模块，说明如何运行和测试。"))
        select("排查报错", tr("请根据下面的报错定位原因，给出最小修复方案和验证步骤。") + "\n")
        compose.runOnIdle { changed.value = true }
        compose.onNodeWithText(tr("排查报错")).assertDoesNotExist()
        select("审查改动", tr("请审查当前项目未提交的改动，按严重程度列出问题，标注文件和行号，并指出缺少的测试。"))
    }

    @Test
    @OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)
    fun keyboardCompletesACommandAndSubmitsItsArguments() {
        var sent = ""
        compose.setContent {
            val draft = remember { mutableStateOf("") }
            val suggestions = if (draft.value == "/go") SlashCommands.suggestions(draft.value) else emptyList()
            AndMX2Theme {
                DraftEditorHost(draft.value, { draft.value = it }) { input ->
                    Composer(
                        input = input,
                        onSend = { sent = draft.value },
                        isLoading = false,
                        onStop = {},
                        modelLabel = "",
                        selectedModel = "",
                        activeProviderId = "",
                        providers = emptyList(),
                        onSwitchModel = { _, _ -> },
                        reasoningEffort = "",
                        reasoning = null,
                        onReasoningSelected = {},
                        slashSuggestions = suggestions,
                        onPickSlash = { draft.value = SlashCommands.complete(it) },
                    )
                }
            }
        }
        val input = compose.onNode(hasSetTextAction())
        input.performClick().performTextInput("/go")
        compose.onNodeWithText("/goal").assertIsDisplayed()
        input.performKeyInput { pressKey(Key.Tab) }
        input.assertIsFocused().performTextInput("replace check")
        input.performKeyInput {
            keyDown(Key.ShiftLeft)
            pressKey(Key.Enter)
            keyUp(Key.ShiftLeft)
        }
        compose.runOnIdle { assertEquals("", sent) }
        input.performTextInput("fixtures")
        input.performKeyInput { pressKey(Key.Enter) }
        compose.runOnIdle { assertEquals("/goal replace check\nfixtures", sent) }
        input.performTextInputSelection(TextRange(6, 14))
        input.performKeyInput {
            keyDown(Key.ShiftLeft)
            pressKey(Key.Enter)
            keyUp(Key.ShiftLeft)
        }
        input.performTextInput("run ")
        input.performKeyInput { pressKey(Key.Enter) }
        compose.runOnIdle { assertEquals("/goal \nrun check\nfixtures", sent) }
        input.performTextInputSelection(TextRange(7, 10))
        compose.onNodeWithContentDescription(tr("全屏编辑")).performClick()
        compose.onNode(hasSetTextAction() and hasAnyAncestor(isDialog())).performTextInput("verify")
        compose.onNodeWithText(tr("完成")).performClick()
        input.assertIsFocused().performTextInput(" all")
        input.performKeyInput { pressKey(Key.Enter) }
        compose.runOnIdle { assertEquals("/goal \nverify all check\nfixtures", sent) }
    }

    @OptIn(ExperimentalComposeUiApi::class, androidx.compose.ui.test.ExperimentalTestApi::class)
    @Test
    fun shiftEnterKeepsTheWordBeingComposed() {
        val draft = mutableStateOf("/goal replace ")
        val connection = AtomicReference<InputConnection>()
        val ime = PlatformTextInputInterceptor { request, _ ->
            connection.set(request.createInputConnection(EditorInfo()))
            awaitCancellation()
        }
        compose.setContent {
            AndMX2Theme {
                InterceptPlatformTextInput(ime) {
                    DraftEditorHost(draft.value, { draft.value = it }) { input ->
                        Composer(
                            input = input,
                            onSend = { error("Shift+Enter must not send") },
                            isLoading = false,
                            onStop = {},
                            modelLabel = "",
                            selectedModel = "",
                            activeProviderId = "",
                            providers = emptyList(),
                            onSwitchModel = { _, _ -> },
                            reasoningEffort = "",
                            reasoning = null,
                            onReasoningSelected = {},
                        )
                    }
                }
            }
        }
        val input = compose.onNode(hasSetTextAction())
        input.performClick()
        compose.waitUntil(5_000) { connection.get() != null }
        compose.runOnIdle {
            check(connection.get().setSelection(draft.value.length, draft.value.length))
            check(connection.get().setComposingText("check", 1))
        }
        compose.runOnIdle { assertEquals("/goal replace check", draft.value) }
        input.performKeyInput {
            keyDown(Key.ShiftLeft)
            pressKey(Key.Enter)
            keyUp(Key.ShiftLeft)
        }
        input.performTextInput("fixtures")
        compose.runOnIdle { assertEquals("/goal replace check\nfixtures", draft.value) }
    }

    @Test
    fun runningTaskKeepsStopAndQueueActionsAvailableForADraft() {
        var sends = 0
        var stops = 0
        compose.setContent {
            AndMX2Theme {
                DraftEditorHost("A follow-up draft", {}) { input ->
                    Composer(
                        input = input,
                        onSend = { sends++ },
                        isLoading = true,
                        onStop = { stops++ },
                        modelLabel = "",
                        selectedModel = "",
                        activeProviderId = "",
                        providers = emptyList(),
                        onSwitchModel = { _, _ -> },
                        reasoningEffort = "",
                        reasoning = null,
                        onReasoningSelected = {},
                    )
                }
            }
        }
        compose.onNodeWithContentDescription(tr("停止生成")).assertIsDisplayed().performClick()
        compose.onNodeWithContentDescription(tr("加入队列")).assertIsDisplayed().performClick()
        compose.runOnIdle {
            assertEquals(1, stops)
            assertEquals(1, sends)
        }
    }

    @Test
    fun longCodeBlockRevealsItsTailOnlyAfterExpansion() {
        val code = (1..30).joinToString("\n") { "val step$it = $it" }
        compose.setContent {
            AndMX2Theme {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    MarkdownView("```kotlin\n$code\n```")
                }
            }
        }
        compose.onNodeWithText("val step30 = 30", substring = true).assertDoesNotExist()
        compose.onNodeWithText(tr("展开代码"), substring = true).performClick()
        compose.onNodeWithText("val step30 = 30", substring = true).assertExists()
    }

    @Test
    fun toolGroupKeepsManualFoldWhenAnotherToolArrives() {
        fun read(id: String, running: Boolean = false) = ToolCall(
            id = id,
            name = "Read",
            args = """{"file_path":"/root/project/$id.md"}""",
            isRunning = running,
        )
        val tools = mutableStateOf(listOf(read("overview"), read("checks", running = true)))
        compose.setContent {
            AndMX2Theme { ToolGroupCard(tools.value) }
        }
        compose.onNodeWithText("overview.md").assertHasClickAction()
        compose.onNodeWithText(tr("2 步"), substring = true).performClick()
        compose.runOnIdle { tools.value = tools.value + read("build", running = true) }
        val group = compose.onNodeWithText(tr("3 步"), substring = true)
        group.assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, tr("已折叠")))
        compose.onNodeWithText("overview.md").assertDoesNotExist()
        group.performClick()
        compose.onNodeWithText("overview.md").assertHasClickAction()
    }

    @Test
    fun viewportFollowsNewRepliesOnlyUntilUserScrollsAway() {
        fun row(id: Long) = TimelineItem.Message(
            ChatMessage(id = id, role = "assistant", content = "Reply $id", sortKey = id),
        )
        val replies = mutableStateOf((30L downTo 1L).map(::row))
        val selected = mutableStateOf(-1L)
        val memory = ChatScrollMemory(ApplicationProvider.getApplicationContext())
        lateinit var viewport: ConversationViewport
        compose.setContent {
            AndMX2Theme {
                viewport = rememberConversationViewport(selected.value, replies.value, false, memory)
                LazyColumn(
                    modifier = Modifier.fillMaxWidth().height(260.dp)
                        .nestedScroll(viewport.scrollConnection).testTag("viewport"),
                    state = viewport.list,
                    reverseLayout = true,
                ) {
                    items(replies.value, key = { it.stableId }) {
                        Text(it.message.content, Modifier.height(56.dp))
                    }
                }
            }
        }
        compose.runOnIdle { replies.value = listOf(row(31)) + replies.value }
        compose.onNodeWithText("Reply 31").assertIsDisplayed()
        compose.runOnIdle { assertEquals(0, viewport.list.firstVisibleItemIndex) }
        compose.onNodeWithTag("viewport").performTouchInput { swipeDown() }
        var readingKey: Any? = null
        compose.runOnIdle {
            assertEquals(false, viewport.following)
            readingKey = viewport.list.layoutInfo.visibleItemsInfo.minByOrNull { it.index }?.key
            replies.value = listOf(row(32)) + replies.value
        }
        compose.runOnIdle {
            assertEquals(readingKey, viewport.list.layoutInfo.visibleItemsInfo.minByOrNull { it.index }?.key)
        }
    }

    @Test
    fun commandDetailStaysOpenAfterItsGroupIsCollapsedAndReopened() {
        val first = ToolCall(
            id = "first",
            name = "Bash",
            args = """{"command":"printf workdir"}""",
            output = "/root/project",
            isRunning = false,
        )
        val second = first.copy(id = "second", args = """{"command":"echo ready"}""", output = "ready")
        compose.setContent { AndMX2Theme { ToolGroupCard(listOf(first, second)) } }
        val group = compose.onNodeWithText(tr("执行 2 条命令"))
        group.performClick()
        compose.onNodeWithText("printf workdir").performClick()
        compose.onNodeWithText("/root/project").assertIsDisplayed()
        group.performClick()
        compose.onNodeWithText("/root/project").assertDoesNotExist()
        group.performClick()
        compose.onNodeWithText("/root/project").assertIsDisplayed()
    }

    @Test
    fun approvalShowsTheActualCommandAndDispatchesOnlyTheChosenScope() {
        var once = 0
        var scope: ApprovalScope? = null
        val request = ApprovalRequest(
            conversationId = 1L,
            toolName = "Bash",
            risk = ToolRisk.EXECUTE,
            summary = "Check the document",
            modeLabel = "构建",
            inputPreview = "short preview",
            rulePreview = "命令前缀: printf …",
            arguments = """{"command":"printf 'verified output'"}""",
            projectKey = "/sample",
        )
        compose.setContent {
            AndMX2Theme {
                ApprovalBanner(request, onAllow = { once++ }, onDeny = {}, onScope = { scope = it })
            }
        }
        compose.onNodeWithText("printf 'verified output'").assertIsDisplayed()
        compose.onNodeWithText(tr("授权范围")).performClick()
        compose.onNodeWithText(tr("允许本会话")).performClick()
        compose.runOnIdle {
            assertEquals(0, once)
            assertEquals(ApprovalScope.SESSION_ALLOW, scope)
        }
    }

    @Test
    fun recordedChangePreviewKeepsReviewSeparateFromRevert() {
        val path = "/root/project/README.md"
        var reverted: String? = null
        compose.setContent {
            AndMX2Theme {
                FileRewindDialog(
                    changes = listOf(FileChange(path, "Old instructions", "New instructions")),
                    onRevertOne = { reverted = it },
                    onRevertAll = {},
                    onDismiss = {},
                )
            }
        }
        compose.onNodeWithText("README.md").performClick()
        compose.onNodeWithText("Old instructions").assertIsDisplayed()
        compose.onNodeWithText("New instructions").assertIsDisplayed()
        compose.onNodeWithText(tr("还原此文件")).performClick()
        compose.runOnIdle { assertEquals(null, reverted) }
        compose.onNodeWithText(tr("返回")).performClick()
        compose.onNodeWithText("New instructions").assertIsDisplayed()
        compose.onNodeWithText(tr("还原此文件")).performClick()
        compose.onNodeWithText(tr("还原")).performClick()
        compose.runOnIdle { assertEquals(path, reverted) }
    }
}
