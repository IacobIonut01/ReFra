/*
 * SPDX-FileCopyrightText: 2023-2026 IacobIacob01
 * SPDX-License-Identifier: Apache-2.0
 */

package com.dot.gallery.feature.viewer.components.media

import androidx.compose.ui.unit.IntSize
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DrawableBitmapSizeTest {

    @Test
    fun phoneFoldableAnd4kWindowsAreUnchanged() {
        listOf(IntSize(1080, 2400), IntSize(2248, 2480), IntSize(3840, 2160)).forEach {
            assertEquals(it, it.coerceToDrawableBitmap())
        }
    }

    @Test
    fun sizeExactlyAtTheLimitIsUnchanged() {
        val atLimit = IntSize(4096, 3200)
        assertEquals(13_107_200L, atLimit.width.toLong() * atLimit.height)
        assertEquals(atLimit, atLimit.coerceToDrawableBitmap())
    }

    @Test
    fun largeWindowsAreCappedUnderTheF16DrawLimit() {
        val maxPixels = MAX_DRAWABLE_BITMAP_BYTES / 8
        listOf(IntSize(5120, 2880), IntSize(7680, 4320)).forEach { input ->
            val result = input.coerceToDrawableBitmap()
            val pixels = result.width.toLong() * result.height
            assertTrue("$result exceeds the draw limit", pixels * 8 <= MAX_DRAWABLE_BITMAP_BYTES)
            assertEquals(
                input.width.toDouble() / input.height,
                result.width.toDouble() / result.height,
                0.01,
            )
            assertTrue("$result uses too little of the budget", pixels > maxPixels * 0.99)
            assertTrue(result.width < input.width)
            assertTrue(result.height < input.height)
        }
    }

    @Test
    fun emptySizeIsUnchanged() {
        assertEquals(IntSize.Zero, IntSize.Zero.coerceToDrawableBitmap())
    }
}
