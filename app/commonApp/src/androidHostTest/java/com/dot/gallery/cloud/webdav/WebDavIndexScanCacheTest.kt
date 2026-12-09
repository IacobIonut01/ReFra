/*
 * SPDX-FileCopyrightText: 2023-2026 IacobIacob01
 * SPDX-License-Identifier: Apache-2.0
 */

package com.dot.gallery.cloud.webdav

import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

/**
 * WebDAV library enumeration is a recursive PROPFIND walk with no server-side
 * paging, so the pages of one refresh must share a single walk. These tests pin
 * the cache policy: page 0 opens a refresh with a fresh walk, higher pages reuse
 * it while the library roots are unchanged, and a reconfigure/invalidate or a
 * roots change forces a new walk.
 */
class WebDavIndexScanCacheTest {

    private class CountingScan {
        var calls = 0
            private set

        fun scan(): List<String> {
            calls++
            return listOf("walk-$calls")
        }
    }

    @Test
    fun pagesOfOneRefreshShareASingleScan() {
        val counter = CountingScan()
        val cache = WebDavIndexScanCache<List<String>>()
        val roots = listOf("")

        val page0 = cache.scanForPage(0, roots) { counter.scan() }
        val page1 = cache.scanForPage(1, roots) { counter.scan() }
        val page2 = cache.scanForPage(2, roots) { counter.scan() }

        assertEquals("five batches must share one directory walk", 1, counter.calls)
        assertSame("higher pages must slice the page-0 walk, not a rescan", page0, page1)
        assertSame(page0, page2)
    }

    @Test
    fun newRefreshStartingAtPageZeroRescans() {
        val counter = CountingScan()
        val cache = WebDavIndexScanCache<List<String>>()
        val roots = listOf("")

        cache.scanForPage(0, roots) { counter.scan() }
        cache.scanForPage(1, roots) { counter.scan() }
        cache.scanForPage(0, roots) { counter.scan() }

        assertEquals(2, counter.calls)
    }

    @Test
    fun firstPageAboveZeroWithoutCacheScansOnce() {
        val counter = CountingScan()
        val cache = WebDavIndexScanCache<List<String>>()

        cache.scanForPage(3, listOf("")) { counter.scan() }

        assertEquals(1, counter.calls)
    }

    @Test
    fun rootsChangeOnHigherPageRescans() {
        val counter = CountingScan()
        val cache = WebDavIndexScanCache<List<String>>()

        cache.scanForPage(0, listOf("")) { counter.scan() }
        cache.scanForPage(1, listOf("Library")) { counter.scan() }

        assertEquals("a library-scope change must not slice the stale walk", 2, counter.calls)
    }

    @Test
    fun invalidateForcesRescanOnHigherPages() {
        val counter = CountingScan()
        val cache = WebDavIndexScanCache<List<String>>()
        val roots = listOf("")

        cache.scanForPage(0, roots) { counter.scan() }
        cache.invalidate()
        cache.scanForPage(1, roots) { counter.scan() }

        assertEquals(2, counter.calls)
    }

    @Test
    fun interleavedConsumersWithDifferentPageSizesShareTheWalk() {
        val counter = CountingScan()
        val cache = WebDavIndexScanCache<List<String>>()
        val roots = listOf("")

        // The prefetch pages at 500 while a manual sync pages at 200; both slice
        // the same immutable walk, keyed by page number rather than consumer.
        val prefetch0 = cache.scanForPage(0, roots) { counter.scan() }
        val sync1 = cache.scanForPage(1, roots) { counter.scan() }
        val prefetch1 = cache.scanForPage(1, roots) { counter.scan() }

        assertEquals(1, counter.calls)
        assertSame(prefetch0, sync1)
        assertSame(prefetch0, prefetch1)
    }
}
