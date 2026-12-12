package com.dot.gallery.core.decoder

import org.junit.Assert.assertEquals
import org.junit.Test

class HeifRegionTileSizeTest {

    private fun size(l: Int, t: Int, r: Int, b: Int, step: Int, w: Int = 7728, h: Int = 5152) =
        HeifRegionDecoder.regionTileSize(l, t, r, b, step, w, h).let { it.width to it.height }

    @Test
    fun fullResolutionRegionIsItsOwnSize() {
        assertEquals(516 to 1031, size(2580, 0, 3096, 1031, 1))
    }

    @Test
    fun sampleSizeDividesTheRegion() {
        assertEquals(258 to 515, size(2580, 0, 3096, 1031, 2))
        assertEquals(64 to 128, size(0, 0, 512, 1024, 8))
    }

    @Test
    fun nonMultipleRegionsRoundDown() {
        assertEquals(64 to 128, size(0, 0, 515, 1031, 8))
    }

    @Test
    fun regionPastTheEdgeIsClamped() {
        assertEquals(516 to 1028, size(4644, 4124, 5160, 5152, 1))
        assertEquals(1 to 1, size(7728, 5152, 7800, 5200, 1))
    }

    @Test
    fun oversizedStepStillYieldsOnePixel() {
        assertEquals(1 to 1, size(0, 0, 3, 3, 8))
    }

    @Test
    fun nonPositiveStepIsTreatedAsOne() {
        assertEquals(516 to 1031, size(2580, 0, 3096, 1031, 0))
    }

    @Test
    fun emptyRegionIsOnePixel() {
        assertEquals(1 to 1, size(100, 100, 100, 100, 1))
        assertEquals(1 to 1, size(-50, -50, -10, -10, 1))
    }
}
