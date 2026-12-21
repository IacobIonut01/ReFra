/*
 * SPDX-FileCopyrightText: 2023-2026 IacobIacob01
 * SPDX-License-Identifier: Apache-2.0
 */

package com.dot.gallery.cloud.ui.offline

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ConflatedRefresherTest {

    @Test
    fun burstOfRequestsWhileComputingRunsAtMostOneFollowUp() = runTest {
        var inFlight = 0
        var maxInFlight = 0
        var computes = 0
        val refresher = ConflatedRefresher(
            scope = backgroundScope,
            minIntervalMillis = 1_000L,
            compute = {
                computes++
                inFlight++
                maxInFlight = maxOf(maxInFlight, inFlight)
                delay(500)
                inFlight--
                computes
            },
            onResult = {},
        )

        refresher.request()
        advanceTimeBy(100)
        repeat(1_000) { refresher.request() }
        advanceTimeBy(5_000)

        assertEquals(1, maxInFlight)
        assertEquals(2, computes)
    }

    @Test
    fun requestAfterIdleComputesAgainWithLatestValue() = runTest {
        var source = 1
        val results = mutableListOf<Int>()
        val refresher = ConflatedRefresher(
            scope = backgroundScope,
            minIntervalMillis = 1_000L,
            compute = { source },
            onResult = { results += it },
        )

        refresher.request()
        advanceTimeBy(2_000)
        source = 2
        refresher.request()
        advanceTimeBy(2_000)

        assertEquals(listOf(1, 2), results)
    }

    @Test
    fun throwingComputeDoesNotStopConsumer() = runTest {
        var calls = 0
        val results = mutableListOf<Int>()
        val refresher = ConflatedRefresher(
            scope = backgroundScope,
            minIntervalMillis = 1_000L,
            compute = {
                calls++
                if (calls == 1) error("boom")
                calls
            },
            onResult = { results += it },
        )

        refresher.request()
        advanceTimeBy(2_000)
        refresher.request()
        advanceTimeBy(2_000)

        assertEquals(2, calls)
        assertEquals(listOf(2), results)
    }
}
