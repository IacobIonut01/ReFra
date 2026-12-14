/*
 * SPDX-FileCopyrightText: 2023-2026 IacobIacob01
 * SPDX-License-Identifier: Apache-2.0
 */

package com.dot.gallery.core.decoder

import android.graphics.ImageDecoder
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.nio.ByteBuffer
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * libheif thread-safety guard for [HeifRegionDecoder]: the tiles of one grid handle decoded from
 * several threads at once must match a sequential reference pixel for pixel. The asset is a
 * 4x3 grid of 512x512 HEVC tiles written by testing/media-tools/make_grid_heic.py.
 */
@RunWith(AndroidJUnit4::class)
class NativeHeifTilerConcurrencyTest {

    private val asset = "heif/grid512_2048x1536.heic"
    private val columns = 4
    private val rows = 3

    private fun assetBytes(): ByteArray =
        InstrumentationRegistry.getInstrumentation().context.assets.open(asset).use { it.readBytes() }

    @Test
    fun platformDecodesGridAsset() {
        val bitmap = ImageDecoder.decodeBitmap(ImageDecoder.createSource(ByteBuffer.wrap(assetBytes())))
        assertEquals(2048, bitmap.width)
        assertEquals(1536, bitmap.height)
    }

    @Test
    fun concurrentTileDecodesMatchSequentialReference() {
        assertTrue("native HEIF tiler unavailable", NativeHeifTiler.isAvailable)
        val handle = NativeHeifTiler.open(assetBytes())
        assertTrue("NativeHeifTiler.open failed", handle != 0L)
        try {
            val info = NativeHeifTiler.getInfo(handle)
            assertNotNull("getInfo failed", info)
            assertEquals("tile size", listOf(512, 512), listOf(info!![2], info[3]))
            assertEquals("grid", listOf(columns, rows), listOf(info[4], info[5]))

            val count = columns * rows
            val reference = (0 until count).map { i ->
                NativeHeifTiler.decodeTile(handle, i % columns, i / columns)
                    ?: error("sequential tile $i failed")
            }

            val pool = Executors.newFixedThreadPool(8)
            try {
                repeat(3) { round ->
                    val workers = (0 until 8).map { worker ->
                        pool.submit(Callable {
                            (0 until count).map { step ->
                                val i = (step + worker * 5 + round) % count
                                i to NativeHeifTiler.decodeTile(handle, i % columns, i / columns)
                            }
                        })
                    }
                    workers.forEach { worker ->
                        worker.get().forEach { (i, pixels) ->
                            assertNotNull("concurrent tile $i round $round", pixels)
                            assertArrayEquals("tile $i round $round", reference[i], pixels ?: IntArray(0))
                        }
                    }
                }
            } finally {
                pool.shutdownNow()
            }
        } finally {
            NativeHeifTiler.close(handle)
        }
    }
}
