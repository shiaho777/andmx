package com.andmx.ui2.chat

import com.andmx.android.Capacity
import com.andmx.android.WorkbenchSettings
import com.andmx.computeruse.*
import com.andmx.ui2.markdown.InteractiveCardSpec
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

class MobileWorkbenchTest {
    @Test fun boundedCardsAreStrictAndReadOnly() {
        fun parse(fields: String) = InteractiveCardSpec.parse("""{"title":"Demo",$fields}""")
        assertNotNull(parse(""""kind":"checklist","items":["build","test"]"""))
        assertNotNull(parse(""""kind":"table","columns":["case","result"],"rows":[["unit","pass"]]"""))
        assertNotNull(parse(""""kind":"chart","items":["ok"],"values":[0]"""))
        assertNull(parse(""""kind":"table","columns":["a","b"],"rows":[["a"]]"""))
        assertNull(parse(""""kind":"chart","items":["a"],"values":[-1]"""))
        assertNull(parse(""""kind":"chart","items":["a"],"values":[1],"action":"run""""))
        assertNull(parse(""""kind":"checklist","items":["a","a"]"""))
        assertNull(parse(""""kind":"checklist","items":["a"],"fields":[{"id":"a","type":"toggle","label":"A"}]"""))
        assertNull(parse(""""kind":"checklist","items":["${"x".repeat(8192)}"]"""))
    }

    @Test fun lowMemoryPolicyHonorsOverridesAndKeepsRunningSessions() {
        val profile = WorkbenchSettings(10000, true)
        assertEquals(Capacity.LIGHT, profile.effective)
        assertEquals(Capacity.NORMAL, WorkbenchSettings(6000).effective)
        assertEquals(Capacity.LARGE, profile.copy(manual = Capacity.LARGE).effective)
        assertEquals(12345, profile.fileLimit(12345))
        assertEquals(8000, profile.fileLimit(50000))
        val sessions = (1L..6L).map { SessionEvictionCandidate(it, it, if (it == 1L) setOf("running") else emptySet()) }
        assertEquals(listOf(2L, 3L, 4L, 5L), SessionEvictionPolicy.selectEvictions(sessions, 7L, SessionEvictionConfig(4, 2)))
    }

    @Test fun burstCatchesUpWithoutSplittingSurrogatePairs() {
        val text = "🌊".repeat(1024)
        var end = 0
        for (remaining in 6 downTo 1) {
            end = revealEnd(text, end, remaining)
            assertFalse(text[end - 1].isHighSurrogate())
        }
        assertEquals(text.length, end)
        assertEquals(5, revealEnd("short", 0, 6))
    }

    @Test fun matchingDoesNotActOnAmbiguity() {
        assertEquals(MatchStatus.WAITING, matchStatus("enabled", listOf(false)))
        assertEquals(MatchStatus.READY, matchStatus("visible", listOf(false)))
        assertEquals(MatchStatus.AMBIGUOUS, matchStatus("visible", listOf(true, true)))
        assertEquals(MatchStatus.READY, matchStatus("gone", emptyList()))
        assertEquals(MatchStatus.WAITING, matchStatus("gone", listOf(false)))
    }

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    @Test fun usesOneTimeoutAndStopsPollingWhenBlocked() = runTest {
        assertEquals(MatchStatus.TIMEOUT, awaitCondition(500) { MatchStatus.WAITING })
        assertEquals(500L, testScheduler.currentTime)
        var count = 0
        assertEquals(MatchStatus.BLOCKED, awaitCondition(5000) {
            if (++count < 2) MatchStatus.WAITING else MatchStatus.BLOCKED
        })
        assertEquals(680L, testScheduler.currentTime)
    }

    @Test fun takeoverInvalidatesOldObservationsEvenAfterResume() {
        ScreenControl.reset()
        val initial = ScreenControl.current.epoch
        ScreenControl.target("example")
        assertTrue(ScreenControl.valid(initial))
        ScreenControl.pause(true)
        assertFalse(ScreenControl.valid(initial))
        assertEquals("", ScreenControl.current.target)
        ScreenControl.pause(false)
        assertFalse(ScreenControl.valid(initial))
        assertTrue(ScreenControl.valid(ScreenControl.current.epoch))
    }
}
