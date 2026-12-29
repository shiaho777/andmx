package com.andmx

import com.andmx.ui2.chat.DraftEditorHost
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.andmx.ui2.chat.ChatMessage
import com.andmx.ui2.chat.Composer
import com.andmx.ui2.chat.ExecMode
import com.andmx.ui2.chat.InputHistoryEntry
import com.andmx.ui2.chat.MessageBubble
import com.andmx.ui2.chat.ReasoningCard
import com.andmx.ui2.chat.ReasoningItem
import com.andmx.ui2.chat.TaskMenu
import com.andmx.ui2.chat.TurnEntry
import com.andmx.ui2.chat.TurnNavigator
import com.andmx.ui2.markdown.CodeBlockThemed
import com.andmx.ui2.markdown.CodeThemes
import com.andmx.ui2.settings.tr
import com.andmx.ui2.theme.AndMX2Theme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ChatPresentationTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun turnMenuJumpsByNumberAndCloses() {
        var target = 0
        compose.setContent {
            AndMX2Theme {
                TurnNavigator(
                    turn = 2,
                    total = 2,
                    onPrev = {},
                    onNext = {},
                    turns = listOf(TurnEntry(1, "First question", 0, 2, 1), TurnEntry(2, "Follow-up", 3, 4, 0)),
                    onJumpToTurn = { target = it },
                )
            }
        }
        compose.onNodeWithText(tr("回合") + " 2/2").assertIsDisplayed().performClick()
        compose.onNodeWithText("First question").assertIsDisplayed().performClick()
        compose.runOnIdle { assertEquals(1, target) }
        compose.onNodeWithText("Follow-up").assertDoesNotExist()
    }

    @Test
    fun reasoningKeepsManualExpansionWhenStreamingEndsAndHistoryOmitsUnknownDuration() {
        val state = mutableStateOf(ReasoningItem("live", "Inspecting the file"))
        compose.setContent { AndMX2Theme { ReasoningCard(state.value) } }
        compose.onNodeWithText(tr("正在思考")).performClick()
        compose.runOnIdle { state.value = state.value.copy(content = "Finished reading", isStreaming = false, durationMs = 3100) }
        compose.onNodeWithText("Finished reading").assertIsDisplayed()
        compose.onNodeWithText(tr("思考 · 持续了 3 秒")).performClick()
        compose.onNodeWithText("Finished reading").assertDoesNotExist()
        compose.runOnIdle { state.value = ReasoningItem("history", "Restored", isStreaming = false) }
        compose.onNodeWithText(tr("思考过程")).assertHasClickAction().performClick()
        compose.onNodeWithText("Restored").assertIsDisplayed()
    }

    @Test
    fun wrappedCodeLabelsOnlyLogicalLines() {
        compose.setContent {
            AndMX2Theme {
                Column(Modifier.width(244.dp)) {
                    CodeBlockThemed(
                        code = "a".repeat(34) + "\nnext",
                        theme = CodeThemes.OneDarkPro,
                        showLineNumbers = true,
                        wrapLongLines = true,
                        fontSize = 13,
                        lineNumberStart = 98,
                        language = "kotlin",
                    )
                }
            }
        }
        compose.onNodeWithText("98\n\n99").assertIsDisplayed()
        val wrap = compose.onNodeWithContentDescription(tr("自动换行"))
        wrap.assertIsSelected().performClick()
        wrap.assertIsNotSelected()
        compose.onNodeWithText("98\n99").assertIsDisplayed()
        compose.onNodeWithContentDescription(tr("复制代码")).performClick()
        compose.onNodeWithContentDescription(tr("已复制")).assertIsDisplayed()
    }

    @Test
    fun secondaryMessageActionsRemainReachable() {
        var action = ""
        compose.setContent {
            AndMX2Theme {
                MessageBubble(
                    message = ChatMessage(role = "assistant", content = "Done"),
                    onQuote = { action = "quote" },
                    onRegenerate = { action = "retry" },
                    onBranch = { action = "branch" },
                )
            }
        }
        for ((label, expected) in listOf("引用" to "quote", "重新生成" to "retry", "分支" to "branch")) {
            compose.onNodeWithContentDescription(tr("更多操作")).performClick()
            compose.onNodeWithText(tr(label)).performClick()
            compose.runOnIdle { assertEquals(expected, action) }
        }
    }

    @Test
    fun conversationExportChoosesOneFormatAndKeepsImportSeparate() {
        val submitted = mutableListOf<String>()
        compose.setContent {
            AndMX2Theme {
                TaskMenu(
                    onFind = null,
                    onBrowser = {},
                    onGit = null,
                    onShare = { submitted.add("md") },
                    onExport = { submitted.add("json") },
                    onImport = { submitted.add("import") },
                    onArchive = { submitted.add("archive") },
                )
            }
        }
        for (label in listOf("Markdown", "会话 JSON", "任务树归档", "导入对话")) {
            compose.onNodeWithContentDescription(tr("更多操作")).performClick()
            if (label != "导入对话") compose.onNodeWithText(tr("导出对话")).performClick()
            compose.onNodeWithText(tr(label)).performClick()
        }
        compose.runOnIdle { assertEquals(listOf("md", "json", "archive", "import"), submitted) }
    }

    @Test
    fun compactComposerKeepsHistoryAndSendAvailable() {
        var picked = 0L
        compose.setContent {
            AndMX2Theme {
                DraftEditorHost("Continue", {}) { input ->
                    Composer(
                        input = input,
                        onSend = {},
                        isLoading = false,
                        onStop = {},
                        modelLabel = "A very long model name",
                        selectedModel = "",
                        activeProviderId = "",
                        providers = emptyList(),
                        onSwitchModel = { _, _ -> },
                        reasoningEffort = "",
                        reasoning = null,
                        onReasoningSelected = {},
                        inputHistory = listOf(InputHistoryEntry(8L, "Previous request", 1L)),
                        onPickHistory = { picked = it.messageId },
                        modifier = Modifier.width(288.dp),
                    )
                }
            }
        }
        compose.onNodeWithContentDescription(tr("发送")).assertIsDisplayed()
        compose.onNodeWithContentDescription(tr("选择模型")).assertIsDisplayed()
        compose.onNodeWithContentDescription(tr("添加上下文")).assertIsDisplayed()
        for (mode in listOf(ExecMode.BUILD, ExecMode.GUARDED, ExecMode.YOLO)) {
            compose.onNodeWithContentDescription(mode.label).assertDoesNotExist()
            compose.onNodeWithText(mode.label).assertDoesNotExist()
        }
        compose.onNodeWithContentDescription(tr("历史提示词")).performClick()
        compose.onNodeWithText("Previous request").performClick()
        compose.runOnIdle { assertEquals(8L, picked) }
    }
}
