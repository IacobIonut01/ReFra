/*
 * SPDX-FileCopyrightText: 2023-2026 IacobIacob01
 * SPDX-License-Identifier: Apache-2.0
 */

package com.dot.gallery.core.presentation.components

import androidx.compose.runtime.Stable

/**
 * Precomputed, binary-searchable mapping from a [androidx.compose.foundation.lazy.grid.LazyGridState]
 * item index to a human readable timeline label (month, plus year for past years).
 *
 * Built once per [mappedData] change instead of walking the list / formatting dates every
 * frame, which is what made the old indicator stutter during fast scroll.
 */
@Stable
class MonthSegments (
    private val starts: IntArray,
    private val labels: Array<String>,
    /** `year * 100 + month` of each segment (see [monthKeyOf]). */
    private val keys: IntArray = IntArray(starts.size),
) {
    /** Item indices where each month begins; the scrollbar uses these to snap drags to months. */
    val snapIndices: IntArray get() = starts

    fun labelAt(index: Int): String? = segmentAt(index)?.let { labels[it] }

    fun keyAt(index: Int): Int? = segmentAt(index)?.let { keys[it] }

    /** The item index a month starts at, or null when the month isn't in this grid. */
    fun startOf(monthKey: Int): Int? {
        val segment = keys.indexOf(monthKey)
        return if (segment >= 0) starts[segment] else null
    }

    /** Each year with the item index of its first month, in grid order. */
    fun yearStarts(): List<Pair<Int, Int>> {
        val result = ArrayList<Pair<Int, Int>>()
        var lastYear = Int.MIN_VALUE
        for (i in keys.indices) {
            val year = keys[i] / 100
            if (year != lastYear) {
                lastYear = year
                result.add(year to starts[i])
            }
        }
        return result
    }

    private fun segmentAt(index: Int): Int? {
        if (starts.isEmpty()) return null
        var lo = 0
        var hi = starts.size - 1
        var result = 0
        while (lo <= hi) {
            val mid = (lo + hi) ushr 1
            if (starts[mid] <= index) {
                result = mid
                lo = mid + 1
            } else {
                hi = mid - 1
            }
        }
        return result
    }
}
