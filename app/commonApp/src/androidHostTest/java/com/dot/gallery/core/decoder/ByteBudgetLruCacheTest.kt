package com.dot.gallery.core.decoder

import java.util.concurrent.ConcurrentLinkedQueue
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ByteBudgetLruCacheTest {

    private fun cache(budget: Long) = ByteBudgetLruCache<String, ByteArray>(budget) { it.size.toLong() }

    @Test
    fun evictsLeastRecentlyUsedFirst() {
        val cache = cache(budget = 30)
        cache.put("a", ByteArray(10))
        cache.put("b", ByteArray(10))
        cache.put("c", ByteArray(10))
        // Touch "a" so "b" becomes the eldest.
        assertTrue(cache.get("a") != null)
        cache.put("d", ByteArray(10))

        assertNull(cache.get("b"))
        assertTrue(cache.get("a") != null)
        assertTrue(cache.get("c") != null)
        assertTrue(cache.get("d") != null)
    }

    @Test
    fun totalStaysWithinBudget() {
        val cache = cache(budget = 25)
        for (i in 0 until 10) cache.put("k$i", ByteArray(10))
        assertTrue("total ${cache.sizeBytes()}", cache.sizeBytes() <= 25)
        assertEquals(2, cache.size())
        assertTrue(cache.get("k9") != null)
        assertTrue(cache.get("k8") != null)
    }

    @Test
    fun newestOversizedEntryIsKept() {
        val cache = cache(budget = 16)
        cache.put("small", ByteArray(8))
        cache.put("huge", ByteArray(100))

        assertNull(cache.get("small"))
        assertTrue(cache.get("huge") != null)
        assertEquals(100L, cache.sizeBytes())
    }

    @Test
    fun replacingAKeyUpdatesItsSize() {
        val cache = cache(budget = 100)
        cache.put("a", ByteArray(40))
        cache.put("a", ByteArray(10))
        assertEquals(10L, cache.sizeBytes())
        assertEquals(1, cache.size())
    }

    @Test
    fun removeAllDropsMatchingKeysOnly() {
        val cache = cache(budget = 1000)
        cache.put("owner1/0", ByteArray(10))
        cache.put("owner1/1", ByteArray(10))
        cache.put("owner2/0", ByteArray(10))

        cache.removeAll { it.startsWith("owner1/") }

        assertNull(cache.get("owner1/0"))
        assertNull(cache.get("owner1/1"))
        assertTrue(cache.get("owner2/0") != null)
        assertEquals(10L, cache.sizeBytes())
        assertEquals(1, cache.size())
    }

    @Test
    fun concurrentPutAndGetKeepTotalsConsistent() {
        val budget = 4_000L
        val cache = cache(budget)
        val failures = ConcurrentLinkedQueue<Throwable>()
        val threads = (0 until 8).map { t ->
            Thread {
                try {
                    for (i in 0 until 500) {
                        val key = "t$t/${i % 40}"
                        cache.put(key, ByteArray(16 + (i % 7)))
                        cache.get(key)
                        cache.get("t${(t + 1) % 8}/${i % 40}")
                        if (cache.sizeBytes() > budget) error("budget exceeded: ${cache.sizeBytes()}")
                    }
                } catch (e: Throwable) {
                    failures += e
                }
            }
        }
        threads.forEach { it.start() }
        threads.forEach { it.join() }

        assertTrue("failures: $failures", failures.isEmpty())
        assertTrue(cache.sizeBytes() <= budget)
        val present = (0 until 8).flatMap { t -> (0 until 40).mapNotNull { cache.get("t$t/$it") } }
        assertEquals(present.sumOf { it.size.toLong() }, cache.sizeBytes())
        assertEquals(present.size, cache.size())
    }
}
