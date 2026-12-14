/*
 * SPDX-FileCopyrightText: 2023-2026 IacobIacob01
 * SPDX-License-Identifier: Apache-2.0
 */

package com.dot.gallery.core.decoder

import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.os.Build
import android.os.ParcelFileDescriptor
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.dot.gallery.feature.editor.bake.NativeHeifEncoder
import com.dot.gallery.feature.editor.bake.NativeImageEncoder
import java.io.File
import java.nio.ByteBuffer
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Built-in editor encoders (libheif grid HEIC/AVIF, libjpeg/libpng row streaming) round trips.
 * Sizes are odd on purpose so the edge tiles and the grid crop are exercised.
 */
@RunWith(AndroidJUnit4::class)
class NativeEditorEncodersTest {

    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext

    /** Smooth gradient with a coarse checker, so the lossy encoders have some detail to keep. */
    private fun pixel(x: Int, y: Int, w: Int, h: Int): Int {
        val checker = if (((x / 64) + (y / 64)) % 2 == 0) 24 else 0
        val r = min(255, x * 255 / (w - 1) + checker)
        val g = y * 255 / (h - 1)
        val b = (x + y) and 0xFF
        return (0xFF shl 24) or (r shl 16) or (g shl 8) or b
    }

    private fun channelDiff(a: Int, b: Int): Int = max(
        abs(((a shr 16) and 0xFF) - ((b shr 16) and 0xFF)),
        max(
            abs(((a shr 8) and 0xFF) - ((b shr 8) and 0xFF)),
            abs((a and 0xFF) - (b and 0xFF))
        )
    )

    private fun decodeSoftware(bytes: ByteArray): Bitmap =
        ImageDecoder.decodeBitmap(ImageDecoder.createSource(ByteBuffer.wrap(bytes))) { decoder, _, _ ->
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
        }

    private fun encodeGrid(w: Int, h: Int, tile: Int, format: Int, quality: Int): ByteArray {
        val file = File(context.cacheDir, "grid_${format}_${w}x$h.bin")
        file.delete()
        ParcelFileDescriptor.open(
            file,
            ParcelFileDescriptor.MODE_CREATE or ParcelFileDescriptor.MODE_WRITE_ONLY or
                ParcelFileDescriptor.MODE_TRUNCATE
        ).use { pfd ->
            val handle = NativeHeifEncoder.nativeOpen(pfd.fd, w, h, tile, tile, format, quality)
            assertTrue("nativeOpen", handle != 0L)
            val columns = (w + tile - 1) / tile
            val rows = (h + tile - 1) / tile
            for (ty in 0 until rows) for (tx in 0 until columns) {
                val tw = min(tile, w - tx * tile)
                val th = min(tile, h - ty * tile)
                val argb = IntArray(tw * th) { i -> pixel(tx * tile + i % tw, ty * tile + i / tw, w, h) }
                assertTrue("tile $tx,$ty", NativeHeifEncoder.nativeEncodeTile(handle, argb, tw, th, tx, ty))
            }
            assertTrue("nativeFinish", NativeHeifEncoder.nativeFinish(handle))
        }
        return file.readBytes()
    }

    @Test
    fun encodersAreAvailable() {
        assertTrue("heifenc", NativeHeifEncoder.isAvailable)
        assertTrue("imgstream", NativeImageEncoder.isAvailable)
    }

    @Test
    fun heicGridRoundTripAtOddSize() {
        assumeTrue(NativeHeifEncoder.isAvailable)
        val w = 1100
        val h = 700
        val bytes = encodeGrid(w, h, 512, NativeHeifEncoder.FORMAT_HEIC, 85)

        val bitmap = decodeSoftware(bytes)
        assertEquals(w, bitmap.width)
        assertEquals(h, bitmap.height)
        for ((x, y) in listOf(0 to 0, w - 1 to h - 1, 600 to 300, 1050 to 650, 512 to 512, 100 to 600)) {
            val diff = channelDiff(bitmap.getPixel(x, y), pixel(x, y, w, h))
            assertTrue("pixel ($x,$y) differs by $diff", diff <= 24)
        }

        val handle = NativeHeifTiler.open(bytes)
        assertTrue("NativeHeifTiler.open", handle != 0L)
        try {
            val info = NativeHeifTiler.getInfo(handle)!!
            assertEquals(listOf(w, h, 512, 512, 3, 2), info.take(6))
        } finally {
            NativeHeifTiler.close(handle)
        }
    }

    @Test
    fun avifGridRoundTripSize() {
        assumeTrue(NativeHeifEncoder.isAvailable)
        assumeTrue("platform AVIF decode needs API 31", Build.VERSION.SDK_INT >= 31)
        val bytes = encodeGrid(1100, 700, 512, NativeHeifEncoder.FORMAT_AVIF, 70)
        val bitmap = decodeSoftware(bytes)
        assertEquals(1100, bitmap.width)
        assertEquals(700, bitmap.height)
    }

    @Test
    fun jpegStreamRoundTripSize() {
        assumeTrue(NativeImageEncoder.isAvailable)
        val w = 1100
        val h = 700
        val file = File(context.cacheDir, "stream_${w}x$h.jpg")
        file.delete()
        ParcelFileDescriptor.open(
            file,
            ParcelFileDescriptor.MODE_CREATE or ParcelFileDescriptor.MODE_WRITE_ONLY or
                ParcelFileDescriptor.MODE_TRUNCATE
        ).use { pfd ->
            val handle = NativeImageEncoder.nativeJpegOpen(pfd.fd, w, h, 90)
            assertTrue("nativeJpegOpen", handle != 0L)
            writeRows(w, h) { argb, rows -> NativeImageEncoder.nativeJpegWriteRows(handle, argb, rows) }
            assertTrue("nativeJpegFinish", NativeImageEncoder.nativeJpegFinish(handle))
        }
        val bitmap = decodeSoftware(file.readBytes())
        assertEquals(w, bitmap.width)
        assertEquals(h, bitmap.height)
        assertTrue(channelDiff(bitmap.getPixel(w - 1, h - 1), pixel(w - 1, h - 1, w, h)) <= 24)
    }

    @Test
    fun pngStreamRoundTripIsExact() {
        assumeTrue(NativeImageEncoder.isAvailable)
        val w = 1100
        val h = 700
        val file = File(context.cacheDir, "stream_${w}x$h.png")
        file.delete()
        ParcelFileDescriptor.open(
            file,
            ParcelFileDescriptor.MODE_CREATE or ParcelFileDescriptor.MODE_WRITE_ONLY or
                ParcelFileDescriptor.MODE_TRUNCATE
        ).use { pfd ->
            val handle = NativeImageEncoder.nativePngOpen(pfd.fd, w, h)
            assertTrue("nativePngOpen", handle != 0L)
            writeRows(w, h) { argb, rows -> NativeImageEncoder.nativePngWriteRows(handle, argb, rows) }
            assertTrue("nativePngFinish", NativeImageEncoder.nativePngFinish(handle))
        }
        val bitmap = decodeSoftware(file.readBytes())
        assertEquals(w, bitmap.width)
        assertEquals(h, bitmap.height)
        val actual = IntArray(w * h)
        bitmap.getPixels(actual, 0, w, 0, 0, w, h)
        val expected = IntArray(w * h) { i -> pixel(i % w, i / w, w, h) }
        assertTrue("PNG pixels differ", actual.contentEquals(expected))
    }

    private fun writeRows(w: Int, h: Int, write: (IntArray, Int) -> Boolean) {
        val chunk = 64
        var y = 0
        while (y < h) {
            val rows = min(chunk, h - y)
            val argb = IntArray(w * rows) { i -> pixel(i % w, y + i / w, w, h) }
            assertTrue("write rows at $y", write(argb, rows))
            y += rows
        }
    }
}
