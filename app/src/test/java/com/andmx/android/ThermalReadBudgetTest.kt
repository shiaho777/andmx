package com.andmx.android

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ThermalReadBudgetTest {
    @Test fun heatLimitsNewReadsUntilSustainedCooling() = runTest {
        val budget = ThermalReadBudget(this)
        val release = CompletableDeferred<Unit>()
        var started = 0
        fun read(remote: Boolean = false) = launch {
            budget.read(remote) { started++; release.await() }
        }
        repeat(3) { read() }
        runCurrent()
        budget.temperature(2)
        val waiting = read()
        read(true)
        runCurrent()
        assertEquals(4, started)
        waiting.cancel()
        read()
        budget.temperature(0)
        advanceTimeBy(20_000)
        budget.temperature(3)
        advanceTimeBy(20_000)
        assertEquals(4, started)
        budget.temperature(1)
        advanceTimeBy(30_000)
        runCurrent()
        assertEquals(5, started)
        release.complete(Unit)
    }

    @Test fun cancellationReleasesAHeldSlot() = runTest {
        val budget = ThermalReadBudget(this)
        budget.temperature(4)
        val finished = CompletableDeferred<Unit>()
        val active = List(2) { launch { budget.read(false) { finished.await() } } }
        var admitted = false
        launch { budget.read(false) { admitted = true } }
        runCurrent()
        assertEquals(false, admitted)
        active.first().cancel()
        runCurrent()
        assertEquals(true, admitted)
        finished.complete(Unit)
    }
}
