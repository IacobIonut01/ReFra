/*
 * SPDX-FileCopyrightText: 2023-2026 IacobIacob01
 * SPDX-License-Identifier: Apache-2.0
 */

package com.dot.gallery.cloud.netfs

import java.io.ByteArrayInputStream
import java.io.InputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class NetFsReadBudgetTest {

    private val mb = 1024L * 1024

    @Test
    fun concurrentLargeReadsStayWithinTheBudget() {
        val budget = NetFsReadBudget(64 * mb)
        val inFlight = AtomicInteger()
        val peak = AtomicInteger()
        val start = CountDownLatch(1)
        val pool = Executors.newFixedThreadPool(12)
        repeat(12) {
            pool.execute {
                start.await()
                budget.withReservation(21 * mb) {
                    val now = inFlight.incrementAndGet()
                    peak.accumulateAndGet(now, ::maxOf)
                    Thread.sleep(20)
                    inFlight.decrementAndGet()
                }
            }
        }
        start.countDown()
        pool.shutdown()
        assertTrue(pool.awaitTermination(30, TimeUnit.SECONDS))

        assertTrue("peak ${peak.get()}", peak.get() in 1..3)
        assertEquals(64 * 1024, budget.availableUnits())
    }

    @Test
    fun oversizedAndUnknownSizesTakeTheWholeBudget() {
        val budget = NetFsReadBudget(64 * mb)

        assertEquals(64 * 1024, budget.unitsFor(200 * mb))
        assertEquals(64 * 1024, budget.unitsFor(0L))
        assertEquals(1, budget.unitsFor(10L))
    }

    @Test
    fun reservationIsReleasedWhenTheBlockThrows() {
        val budget = NetFsReadBudget(8 * mb)

        runCatching { budget.withReservation(4 * mb) { throw OutOfMemoryError("boom") } }

        assertEquals(8 * 1024, budget.availableUnits())
    }

    @Test
    fun heapBudgetIsAnEighthWithAFloor() {
        assertEquals(64 * 1024, NetFsReadBudget.forHeap(512 * mb).availableUnits())
        assertEquals(32 * 1024, NetFsReadBudget.forHeap(128 * mb).availableUnits())
    }

    @Test
    fun readFullyReturnsExactBytesForKnownUnknownShortAndLongStreams() {
        val data = ByteArray(300_000) { (it % 251).toByte() }

        assertArrayEquals(data, readFully(TrickleStream(data), data.size.toLong(), 1024))
        assertArrayEquals(data, readFully(TrickleStream(data), 0L, 1024))
        assertArrayEquals(data, readFully(TrickleStream(data), data.size + 500L, 1024))
        assertArrayEquals(data, readFully(TrickleStream(data), data.size - 500L, 1024))
    }

    /** Returns at most 7 KB per read, like a network stream that never fills a whole request. */
    private class TrickleStream(data: ByteArray) : InputStream() {
        private val inner = ByteArrayInputStream(data)
        override fun read(): Int = inner.read()
        override fun read(b: ByteArray, off: Int, len: Int): Int = inner.read(b, off, minOf(len, 7 * 1024))
    }
}
