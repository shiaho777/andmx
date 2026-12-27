package com.andmx

import android.view.ViewConfiguration
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.click
import androidx.compose.ui.test.doubleClick
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.test.swipeRight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.andmx.ui2.chat.WorkbenchRobot
import com.andmx.ui2.settings.SwitchRow
import com.andmx.ui2.settings.tr
import com.andmx.ui2.theme.AndMX2Theme
import com.andmx.ui2.theme.LocalMotion
import com.andmx.ui2.theme.Motion
import com.andmx.ui2.theme.SlidingChoices
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class MotionControlsTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun robotRespondsToGesturesAndReturnsToRestWithReducedMotion() {
        compose.setContent {
            AndMX2Theme {
                CompositionLocalProvider(LocalMotion provides Motion.Reduced) {
                    WorkbenchRobot(drafting = false, active = true)
                }
            }
        }
        val robot = compose.onNodeWithContentDescription(tr("AndMX 机器人")).assertHasClickAction()
        fun expect(expression: String) {
            compose.mainClock.advanceTimeBy(64)
            robot.assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, tr(expression)))
        }
        compose.mainClock.autoAdvance = false
        try {
            robot.performTouchInput { click() }
            compose.mainClock.advanceTimeBy(ViewConfiguration.getDoubleTapTimeout().toLong())
            expect("眨左眼")
            robot.performSemanticsAction(SemanticsActions.OnClick)
            expect("眨右眼")
            robot.performTouchInput { doubleClick() }
            expect("跳跃欢呼")
            robot.performSemanticsAction(SemanticsActions.OnLongClick)
            expect("爱心眼")
            compose.mainClock.advanceTimeBy(800)
            robot.assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.StateDescription))
        } finally {
            compose.mainClock.autoAdvance = true
        }
    }

    @Test
    fun dragCommitsOnceAndMirrorsInRtl() {
        val changes = mutableListOf<Int>()
        var rtl by mutableStateOf(false)
        var enabled by mutableStateOf(true)
        compose.setContent {
            var selected by remember { mutableIntStateOf(0) }
            AndMX2Theme {
                CompositionLocalProvider(
                    LocalLayoutDirection provides if (rtl) LayoutDirection.Rtl else LayoutDirection.Ltr,
                    LocalMotion provides if (rtl) Motion.Reduced else Motion(),
                ) {
                    SlidingChoices(listOf("A", "B", "C"), selected, Modifier.testTag("choices"), enabled) {
                        changes.add(it)
                        selected = it
                    }
                }
            }
        }
        val controls = compose.onNodeWithTag("choices")
        controls.performTouchInput { swipeRight() }
        compose.onNodeWithText("C").assertIsSelected()
        compose.runOnIdle { rtl = true }
        controls.performTouchInput { swipeRight() }
        compose.onNodeWithText("A").assertIsSelected()
        compose.runOnIdle { enabled = false }
        controls.performTouchInput { swipeLeft() }
        compose.onNodeWithText("A").assertIsNotEnabled().assertIsSelected()
        compose.runOnIdle { assertEquals(listOf(2, 0), changes) }
    }

    @Test
    fun switchLabelAndControlAreOneAction() {
        compose.setContent {
            var checked by remember { mutableStateOf(false) }
            AndMX2Theme {
                SwitchRow("Option", checked = checked, onCheckedChange = { checked = it })
            }
        }
        val option = compose.onNodeWithText("Option")
        option.performClick().assertIsOn()
        option.performTouchInput {
            swipe(centerRight.copy(x = right - 14.dp.toPx()), centerRight.copy(x = right - 42.dp.toPx()))
        }
        option.assertIsOff()
    }
}
