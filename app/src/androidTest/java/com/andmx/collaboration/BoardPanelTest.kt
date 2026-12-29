package com.andmx.collaboration

import android.content.Context
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.lifecycle.viewModelScope
import androidx.test.core.app.ApplicationProvider
import com.andmx.ui2.chat.ChatViewModel
import com.andmx.ui2.theme.AndMX2Theme
import kotlinx.coroutines.cancel
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class BoardPanelTest {
    @get:Rule val compose = createComposeRule()

    @Test fun createReviewPairWithoutExecutingEitherTask() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val board = AgentBoard.get(context)
        val vm = compose.runOnIdle { com.andmx.chatFixture(context) }
        val text = "Fixture " + java.util.UUID.randomUUID()
        try {
            compose.setContent { AndMX2Theme { CollaborationPanel(vm, {}, {}) } }
            compose.waitUntil(10000) { board.ready.value }
            compose.onNodeWithText("新建分工").performClick()
            compose.onNodeWithText("执行 → 复核").performClick()
            compose.onAllNodesWithText("本机 AndMX")[0].performClick()
            compose.onAllNodesWithText("本机 AndMX")[1].performClick()
            compose.onAllNodes(hasSetTextAction())[0].performScrollTo().performTextInput(text)
            compose.onNodeWithText("保存到看板").performScrollTo().performClick()
            compose.waitUntil(10000) { board.tasks.value.any { it.prompt == text } }
            val first = board.tasks.value.first { it.prompt == text }
            val pair = board.tasks.value.filter { it.group == first.group }
            assertEquals(2, pair.size)
            assertTrue(pair.none { it.started })
            assertFalse(pair.last().unlocked(pair))
            compose.onAllNodesWithText("本机运行")[0].assertHasClickAction()
            compose.onAllNodesWithText("复用分工")[0].performClick()
            compose.onNodeWithText("执行 → 复核").assertExists()
            compose.onAllNodes(hasSetTextAction())[0].assert(!hasText(text, substring = true))
            assertTrue(board.tasks.value.filter { it.group == first.group }.none { it.started })
        } finally {
            compose.runOnIdle {
                board.tasks.value.find { it.prompt == text }?.let { board.removeGroup(it.group) }
                vm.viewModelScope.cancel()
            }
        }
    }
}
