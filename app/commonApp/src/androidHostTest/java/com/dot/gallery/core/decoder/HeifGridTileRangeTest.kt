package com.dot.gallery.core.decoder

import org.junit.Assert.assertEquals
import org.junit.Test

class HeifGridTileRangeTest {

    @Test
    fun zeroOffsetMatchesPlainTileIndices() {
        assertEquals(0..0, HeifRegionDecoder.overlappingTiles(0, 1, 512, 0, 4))
        assertEquals(1..2, HeifRegionDecoder.overlappingTiles(512, 1100, 512, 0, 4))
        assertEquals(0..0, HeifRegionDecoder.overlappingTiles(0, 512, 512, 0, 4))
    }

    @Test
    fun leftOffsetShiftsTileBoundaries() {
        // Tile 0 starts at -24, so it covers pixels 0..487; tile 1 starts at 488.
        assertEquals(0..0, HeifRegionDecoder.overlappingTiles(0, 1, 512, 24, 3))
        assertEquals(0..0, HeifRegionDecoder.overlappingTiles(0, 488, 512, 24, 3))
        assertEquals(1..1, HeifRegionDecoder.overlappingTiles(488, 489, 512, 24, 3))
        assertEquals(0..1, HeifRegionDecoder.overlappingTiles(0, 489, 512, 24, 3))
    }

    @Test
    fun rangeIsClampedToTileCount() {
        assertEquals(2..2, HeifRegionDecoder.overlappingTiles(1400, 1500, 512, 24, 3))
        assertEquals(0..0, HeifRegionDecoder.overlappingTiles(-50, 10, 512, 0, 3))
    }

    @Test
    fun offsetAtLeastTileSizeMovesWholeTilesAway() {
        // With an offset of 600, tile 0 starts at -600 and tile 1 at -88, so pixel 0 is in tile 1.
        assertEquals(1..1, HeifRegionDecoder.overlappingTiles(0, 1, 512, 600, 4))
        assertEquals(1..2, HeifRegionDecoder.overlappingTiles(0, 600, 512, 600, 4))
    }
}
