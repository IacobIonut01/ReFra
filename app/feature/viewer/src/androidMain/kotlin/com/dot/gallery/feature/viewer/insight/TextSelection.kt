/*
 * SPDX-FileCopyrightText: 2023-2026 IacobIacob01
 * SPDX-License-Identifier: Apache-2.0
 */

package com.dot.gallery.feature.viewer.insight

import androidx.compose.runtime.Immutable
import com.dot.gallery.core.insight.TextInsight

/**
 * Selected units of a [com.dot.gallery.core.insight.TextInsight], as a range of its units in reading
 * order. Handles move [start] and [end]; the range never inverts.
 */
@Immutable
data class TextSelection(val start: Int, val end: Int) {
    val range: IntRange get() = minOf(start, end)..maxOf(start, end)
    val count: Int get() = range.last - range.first + 1

    fun withStart(index: Int) = copy(start = index.coerceAtMost(end))
    fun withEnd(index: Int) = copy(end = index.coerceAtLeast(start))

    /** The selected text: each line's selected span, lines joined by newlines. */
    fun text(insight: TextInsight): String {
        val units = insight.units
        return range.filter { it in units.indices }
            .map { units[it] }
            .groupBy { it.line }
            .map { (line, selected) ->
                insight.lines[line].text.substring(selected.minOf { it.start }, selected.maxOf { it.end })
            }
            .joinToString("\n")
    }

    companion object {
        fun all(insight: TextInsight) = TextSelection(0, (insight.units.size - 1).coerceAtLeast(0))
        fun single(index: Int) = TextSelection(index, index)

        /** The selection covering every unit of line [lineIndex], or null when the insight has no such units. */
        fun line(insight: TextInsight, lineIndex: Int): TextSelection? {
            val indices = insight.units.indices.filter { insight.units[it].line == lineIndex }
            return if (indices.isEmpty()) null else TextSelection(indices.first(), indices.last())
        }
    }
}
