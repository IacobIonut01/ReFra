/*
 * SPDX-FileCopyrightText: 2023-2026 IacobIacob01
 * SPDX-License-Identifier: Apache-2.0
 */

package com.dot.gallery.core.decoder

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class JxlDecodePolicyTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun smallStandardJxlStaysOnJxlCoderPath() {
        assertFalse(
            JxlDecodePolicy.shouldUseStreamingDecode(
                width = 4032,
                height = 3024,
                fileBytes = 3L * 1024 * 1024,
                targetMaxDim = 2048,
            )
        )
        assertFalse(
            JxlDecodePolicy.shouldUseTiledRegionCache(
                width = 4032,
                height = 3024,
                fileBytes = 3L * 1024 * 1024,
            )
        )
    }

    @Test
    fun oversizedDimensionsRouteToStreamingAndTiling() {
        // Long strip exceeding awxkee/jxl-coder's 16384 px hard axis limit even at small file size.
        assertTrue(
            JxlDecodePolicy.shouldUseStreamingDecode(
                width = 2000,
                height = 20_000,
                fileBytes = 2L * 1024 * 1024,
            )
        )
        assertTrue(
            JxlDecodePolicy.shouldUseTiledRegionCache(
                width = 2000,
                height = 20_000,
                fileBytes = 2L * 1024 * 1024,
            )
        )
    }

    @Test
    fun ultraLargeHighBitDepthJxlRoutesToStreamingAndTiling() {
        // Real-world 168.8 MP / 521 MB 16-bit JXL.
        val bytes = 546_301_250L
        assertTrue(
            JxlDecodePolicy.shouldUseStreamingDecode(
                width = 15_919,
                height = 10_603,
                fileBytes = bytes,
                targetMaxDim = 1080,
            )
        )
        assertTrue(
            JxlDecodePolicy.shouldUseTiledRegionCache(
                width = 15_919,
                height = 10_603,
                fileBytes = bytes,
            )
        )
    }

    @Test
    fun midSizeThumbnailPrefersStreaming() {
        assertTrue(
            JxlDecodePolicy.shouldUseStreamingDecode(
                width = 6000,
                height = 4000,
                fileBytes = 8L * 1024 * 1024,
                targetMaxDim = 512,
            )
        )
    }

    @Test
    fun chooseTileSizeShrinksForUltraWidePanoramas() {
        assertEquals(512, JxlDecodePolicy.chooseTileSize(15_919, 10_603))
        assertEquals(256, JxlDecodePolicy.chooseTileSize(24_000, 6_000))
    }

    @Test
    fun regionTileSizeMatchesZoomimageContract() {
        val full = JxlDecodePolicy.regionTileSize(0, 0, 512, 512, 1, 15_919, 10_603)
        assertEquals(512, full.width)
        assertEquals(512, full.height)

        val sampled = JxlDecodePolicy.regionTileSize(0, 0, 515, 1031, 8, 15_919, 10_603)
        assertEquals(64, sampled.width)
        assertEquals(128, sampled.height)

        val clamped = JxlDecodePolicy.regionTileSize(15_800, 10_500, 16_500, 11_000, 1, 15_919, 10_603)
        assertEquals(119, clamped.width)
        assertEquals(103, clamped.height)

        val empty = JxlDecodePolicy.regionTileSize(100, 100, 100, 100, 1, 15_919, 10_603)
        assertEquals(1, empty.width)
        assertEquals(1, empty.height)
    }

    @Test
    fun tilePackEvictionRemovesOldestPacksAndPreservesKeepFile() {
        val dir = tempFolder.newFolder("jxl_tiles")
        val oldest = File(dir, "a.jtp").apply {
            writeBytes(ByteArray(1024))
            setLastModified(1_000L)
        }
        val middle = File(dir, "b.jtp").apply {
            writeBytes(ByteArray(1024))
            setLastModified(2_000L)
        }
        val newest = File(dir, "c.jtp").apply {
            writeBytes(ByteArray(1024))
            setLastModified(3_000L)
        }

        JxlTilePack.evictIfNeeded(dir, keepFile = newest, maxBytes = 2048L)

        assertFalse(oldest.exists())
        assertTrue(middle.exists())
        assertTrue(newest.exists())
    }
}
