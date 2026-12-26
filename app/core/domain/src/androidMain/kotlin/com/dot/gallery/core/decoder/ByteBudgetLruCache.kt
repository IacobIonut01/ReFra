/*
 * SPDX-FileCopyrightText: 2023-2026 IacobIacob01
 * SPDX-License-Identifier: Apache-2.0
 */

package com.dot.gallery.core.decoder

/**
 * Least-recently-used cache bounded by the summed [sizeOf] of its values, not by entry count.
 *
 * Entries are evicted from the least recently used end until the total is within [budgetBytes].
 * The entry just [put] is never evicted by that put, so a single value larger than the budget is
 * still kept for the next lookup. Evicted values are dropped, not recycled: a caller may still be
 * drawing from one.
 *
 * Public: unit-tested from the app test source set (friend compilation does not cover it).
 */
class ByteBudgetLruCache<K : Any, V : Any>(
    private val budgetBytes: Long,
    private val sizeOf: (V) -> Long,
) {
    private class Entry<V>(val value: V, val size: Long)

    private val map = LinkedHashMap<K, Entry<V>>(16, 0.75f, true)
    private var totalBytes = 0L

    @Synchronized
    fun get(key: K): V? = map[key]?.value

    @Synchronized
    fun put(key: K, value: V) {
        map.remove(key)?.let { totalBytes -= it.size }
        val size = sizeOf(value)
        map[key] = Entry(value, size)
        totalBytes += size
        val iterator = map.entries.iterator()
        while (totalBytes > budgetBytes && iterator.hasNext()) {
            val eldest = iterator.next()
            if (eldest.key == key) break
            totalBytes -= eldest.value.size
            iterator.remove()
        }
    }

    /** Drops every entry whose key matches [predicate]. Dropped values are not recycled. */
    @Synchronized
    fun removeAll(predicate: (K) -> Boolean) {
        val iterator = map.entries.iterator()
        while (iterator.hasNext()) {
            val entry = iterator.next()
            if (predicate(entry.key)) {
                totalBytes -= entry.value.size
                iterator.remove()
            }
        }
    }

    /** Summed [sizeOf] of the cached values. */
    @Synchronized
    fun sizeBytes(): Long = totalBytes

    @Synchronized
    fun size(): Int = map.size
}
