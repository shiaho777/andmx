package com.andmx.computeruse

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ScreenChangesTest {
    @Test fun observesChangesDuringTheGestureAndWaitsForQuiet() = runTest {
        val changes = ScreenChanges()
        val before = changes.version
        changes.changed()
        val wait = launch { changes.awaitSettled(before) }
        advanceTimeBy(120)
        changes.changed()
        advanceTimeBy(149)
        assertFalse(wait.isCompleted)
        advanceTimeBy(1)
        runCurrent()
        assertTrue(wait.isCompleted)
    }

    @Test fun noEventsAndContinuousAnimationBothHaveADeadline() = runTest {
        val changes = ScreenChanges()
        for (animate in listOf(false, true)) {
            val wait = launch { changes.awaitSettled(changes.version) }
            repeat(12) {
                advanceTimeBy(100)
                if (animate) changes.changed()
            }
            runCurrent()
            assertTrue(wait.isCompleted)
        }
    }
}
