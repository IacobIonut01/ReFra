/*
 * SPDX-FileCopyrightText: 2023-2026 IacobIacob01
 * SPDX-License-Identifier: Apache-2.0
 */

package com.dot.gallery.feature.editor

import kotlin.math.floor
import kotlin.math.max
import kotlin.math.sqrt

/**
 * Largest decode size for the whole-image full-res bake, or null when the source fits as is.
 * The bake holds the decoded source and the replay output at once (ARGB_8888 each), so both
 * count against [maxHeapBytes], and the bake may use at most 40% of it.
 */
fun fullResBakeCap(width: Int, height: Int, maxHeapBytes: Long): Pair<Int, Int>? {
    if (width <= 0 || height <= 0) return null
    val budget = maxHeapBytes * 2 / 5
    val needed = width.toLong() * height * BAKE_BYTES_PER_PIXEL
    if (needed <= budget) return null
    val scale = sqrt(budget.toDouble() / needed)
    return max(1, floor(width * scale).toInt()) to max(1, floor(height * scale).toInt())
}

private const val BAKE_BYTES_PER_PIXEL = 8L
