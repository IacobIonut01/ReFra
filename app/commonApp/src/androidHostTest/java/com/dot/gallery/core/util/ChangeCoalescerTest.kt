package com.dot.gallery.core.util

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ChangeCoalescerTest {

    @Test
    fun singleRequestRunsOnceAfterQuietWindow() = runTest {
        var runs = 0
        val coalescer = ChangeCoalescer(
            backgroundScope, quietMillis = 300, maxWaitMillis = 2_000,
            nowMillis = { testScheduler.currentTime }
        ) { runs++ }

        coalescer.request()
        runCurrent()
        assertEquals(0, runs)
        advanceTimeBy(299)
        runCurrent()
        assertEquals(0, runs)
        advanceTimeBy(2)
        runCurrent()
        assertEquals(1, runs)
    }

    @Test
    fun burstRunsOnMaxWaitCadenceNotPerSignal() = runTest {
        var runs = 0
        val coalescer = ChangeCoalescer(
            backgroundScope, quietMillis = 300, maxWaitMillis = 2_000,
            nowMillis = { testScheduler.currentTime }
        ) { runs++ }

        // 50 requests 100 ms apart -> a 4.9 s burst.
        repeat(50) {
            coalescer.request()
            advanceTimeBy(100)
        }
        assertTrue("burst should coalesce, got $runs runs", runs <= 4)
        advanceUntilIdle()
        assertTrue("expected coalesced runs, got $runs", runs <= 5)
        assertTrue(runs >= 1)
    }

    @Test
    fun requestNowRunsWithoutWaiting() = runTest {
        var runs = 0
        val coalescer = ChangeCoalescer(
            backgroundScope, quietMillis = 300, maxWaitMillis = 2_000,
            nowMillis = { testScheduler.currentTime }
        ) { runs++ }

        coalescer.requestNow()
        runCurrent()
        assertEquals(1, runs)
    }

    @Test
    fun requestNowDuringPendingWaitRunsPromptly() = runTest {
        var runs = 0
        val coalescer = ChangeCoalescer(
            backgroundScope, quietMillis = 300, maxWaitMillis = 2_000,
            nowMillis = { testScheduler.currentTime }
        ) { runs++ }

        coalescer.request()
        runCurrent()
        advanceTimeBy(100)
        coalescer.requestNow()
        runCurrent()
        assertEquals(1, runs)
    }

    @Test
    fun requestsDuringActionProduceExactlyOneFollowUp() = runTest {
        var runs = 0
        val gate = CompletableDeferred<Unit>()
        val coalescer = ChangeCoalescer(
            backgroundScope, quietMillis = 300, maxWaitMillis = 2_000,
            nowMillis = { testScheduler.currentTime }
        ) {
            runs++
            if (runs == 1) gate.await()
        }

        coalescer.requestNow()
        runCurrent()
        assertEquals(1, runs) // first run started, suspended on the gate

        coalescer.request()
        coalescer.requestNow()
        coalescer.request()
        gate.complete(Unit)
        runCurrent()
        assertEquals(2, runs)
        advanceUntilIdle()
        assertEquals(2, runs)
    }
}
