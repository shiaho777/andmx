package com.andmx

import com.andmx.ui2.settings.tr
import com.andmx.ui2.settings.pages.GeneralPage
import androidx.compose.runtime.*
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import com.andmx.ui2.chat.DraftEditor
import com.andmx.android.Workbench
import com.andmx.agent.ext.SlotDeclaration
import com.andmx.ui2.ext.LocalExtensionSlots
import com.andmx.ui2.ext.visibleExtensionSlots
import com.andmx.ui2.ext.fileViewerDeclaration
import kotlinx.coroutines.flow.MutableStateFlow
import com.andmx.ui2.markdown.InteractiveCard
import com.andmx.ui2.markdown.InteractiveCardSpec
import com.andmx.ui2.theme.AndMX2Theme
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class MobileWorkbenchUiTest {
    @get:Rule val compose = createComposeRule()

    @Test fun advancedSettingsReturnTheFollowingSectionToItsOriginalPosition() {
        compose.setContent { AndMX2Theme { GeneralPage({}, {}) } }
        val expand = tr("展开高级选项")
        compose.waitUntil(5_000) { compose.onAllNodesWithText(expand).fetchSemanticsNodes().isNotEmpty() }
        val next = compose.onNodeWithText(tr("输入与交互"))
        val top = next.assertIsDisplayed().fetchSemanticsNode().boundsInRoot.top
        compose.onNodeWithText(expand).performClick()
        compose.onNodeWithText(tr("收起高级选项")).performClick()
        assertEquals(top, next.assertIsDisplayed().fetchSemanticsNode().boundsInRoot.top, 1f)
    }

    @Test fun slimModeReleasesAndRestoresViewerSubscription() {
        val context = androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().targetContext
        val original = Workbench.current
        val declarations = MutableStateFlow(listOf(SlotDeclaration("demo", "file.viewer", "Report viewer", "view.pdf.html")))
        try {
            Workbench.update(context, original.copy(slim = false))
            compose.setContent {
                CompositionLocalProvider(LocalExtensionSlots provides declarations) {
                    val viewer = fileViewerDeclaration(visibleExtensionSlots(), "report.pdf")
                    androidx.compose.material3.Text(viewer?.title ?: "Built-in")
                }
            }
            compose.onNodeWithText("Report viewer").assertExists()
            compose.runOnIdle { Workbench.update(context, original.copy(slim = true)) }
            compose.onNodeWithText("Built-in").assertExists()
            compose.waitUntil(3000) { declarations.subscriptionCount.value == 0 }
            compose.runOnIdle { Workbench.update(context, original.copy(slim = false)) }
            compose.onNodeWithText("Report viewer").assertExists()
        } finally {
            Workbench.update(context, original)
        }
    }

    @Test fun expandedEditorPreservesSelectionAndEditsWithoutSending() {
        var field by mutableStateOf(TextFieldValue("abc", TextRange(1, 2)))
        var open by mutableStateOf(true)
        compose.setContent {
            AndMX2Theme {
                if (open) DraftEditor(field, 2, { field = it }, { open = false })
            }
        }
        compose.onNodeWithText(tr("编辑草稿")).assertIsDisplayed()
        compose.onNode(hasSetTextAction()).performTextInput("中")
        compose.onNodeWithText(tr("完成")).performClick()
        compose.runOnIdle {
            assertEquals("a中c", field.text)
            assertEquals(TextRange(2), field.selection)
            assertFalse(open)
        }
    }

    @Test fun diagnosticSectionsHideOnSwitchAndOnlyShowOnePart() {
        var conversation by mutableStateOf(1L)
        val body = "first-part".padEnd(480, 'x') + "second-part"
        compose.setContent {
            AndMX2Theme {
                key(conversation) {
                    androidx.compose.foundation.layout.Column {
                        com.andmx.ui2.settings.pages.DiagnosticSections(body)
                    }
                }
            }
        }
        compose.onNodeWithText("first-part", substring = true).assertDoesNotExist()
        compose.onNodeWithText("查看第 2 / 2 段").performClick()
        compose.onNodeWithText("second-part").assertExists()
        compose.onNodeWithText("查看第 1 / 2 段").performClick()
        compose.onNodeWithText("second-part").assertDoesNotExist()
        compose.onNodeWithText("first-part", substring = true).assertExists()
        compose.runOnIdle { conversation = 2L }
        compose.onNodeWithText("first-part", substring = true).assertDoesNotExist()
    }

    @Test fun checklistIsLocalAndChartsHaveNoAction() {
        var spec by mutableStateOf(InteractiveCardSpec("检查", kind = "checklist", items = listOf("编译", "测试")))
        compose.setContent { AndMX2Theme { InteractiveCard(spec) } }
        compose.onAllNodes(isToggleable())[0].performClick()
        compose.onNodeWithText("已完成 1 / 2").assertExists()
        compose.runOnIdle { spec = InteractiveCardSpec("统计", kind = "chart", items = listOf("通过"), values = listOf(3.0)) }
        compose.onNode(hasText("通过") and hasText("3.0")).assertExists()
        compose.onAllNodes(hasClickAction()).assertCountEquals(0)
        compose.runOnIdle { spec = InteractiveCardSpec("表格", kind = "table", columns = listOf("结果"), rows = listOf(listOf("成功"))) }
        compose.onNodeWithText("成功").assertExists()
        compose.onAllNodes(hasClickAction()).assertCountEquals(0)
    }
}
