/*
 * SPDX-FileCopyrightText: 2023-2026 IacobIacob01
 * SPDX-License-Identifier: Apache-2.0
 */

package com.dot.gallery.cloud

import com.dot.gallery.cloud.sync.FREE_UP_SPACE_VERIFY_CONCURRENCY
import com.dot.gallery.cloud.sync.verifyFreeUpSpaceCandidates
import com.dot.gallery.cloud.webdav.webDavSizeRulesOutMatch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Collections
import java.util.concurrent.atomic.AtomicInteger

/** Free Up Space took minutes for a few hundred items because it verified them one by one (#1576). */
class FreeUpSpaceVerificationConcurrencyTest {

    @Test
    fun verifiesSeveralCandidatesAtOnce() = runBlocking {
        val inFlight = AtomicInteger(0)
        val peak = AtomicInteger(0)

        withContext(Dispatchers.IO) {
            verifyFreeUpSpaceCandidates((1..20).toList()) {
                peak.accumulateAndGet(inFlight.incrementAndGet(), ::maxOf)
                delay(20)
                inFlight.decrementAndGet()
                null
            }
        }

        assertTrue(FREE_UP_SPACE_VERIFY_CONCURRENCY > 1)
        assertEquals(FREE_UP_SPACE_VERIFY_CONCURRENCY, peak.get())
    }

    @Test
    fun keepsResultsInCandidateOrder() = runBlocking {
        val results = withContext(Dispatchers.IO) {
            verifyFreeUpSpaceCandidates((1..12).toList()) { item ->
                delay((12 - item) * 5L)
                if (item % 3 == 0) null else "sha-$item"
            }
        }

        assertEquals((1..12).map { if (it % 3 == 0) null else "sha-$it" }, results)
    }

    @Test
    fun reportsEachFinishedItemOnceInRisingOrder() = runBlocking {
        val reported = Collections.synchronizedList(mutableListOf<Int>())

        withContext(Dispatchers.IO) {
            verifyFreeUpSpaceCandidates((1..30).toList(), onScanned = reported::add) { item ->
                delay((item % 4) * 3L)
                null
            }
        }

        assertEquals((1..30).toList(), reported.toList())
    }

    @Test
    fun webDavSkipsTheDownloadOnlyWhenKnownSizesDiffer() {
        assertTrue(webDavSizeRulesOutMatch(localSize = 100, remoteSize = 101))
        assertFalse(webDavSizeRulesOutMatch(localSize = 100, remoteSize = 100))
        assertFalse(webDavSizeRulesOutMatch(localSize = 100, remoteSize = 0))
        assertFalse(webDavSizeRulesOutMatch(localSize = 0, remoteSize = 100))
    }
}
