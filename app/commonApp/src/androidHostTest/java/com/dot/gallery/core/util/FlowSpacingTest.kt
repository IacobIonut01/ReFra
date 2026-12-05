package com.dot.gallery.core.util

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class FlowSpacingTest {

    @Test
    fun firstValueImmediateThenAtMostOnePerPeriod() = runTest {
        val upstream = MutableStateFlow(0)
        val received = mutableListOf<Pair<Long, Int>>()
        val job = backgroundScope.launch {
            upstream.spacedBy(3_000).collect { received.add(currentTime to it) }
        }

        runCurrent()
        assertEquals(listOf(0L to 0), received)

        // Burst of updates every 100 ms for 10 s.
        repeat(100) { i ->
            advanceTimeBy(100)
            upstream.value = i + 1
        }
        advanceTimeBy(3_001)
        runCurrent()
        advanceUntilIdle()
        job.cancel()

        assertTrue("expected at most 5 values, got ${received.size}", received.size <= 5)
        assertEquals("latest upstream value must be delivered", 100, received.last().second)
        assertEquals(0L, received.first().first)
    }
}
