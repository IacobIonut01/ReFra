/*
 * SPDX-FileCopyrightText: 2023-2026 IacobIacob01
 * SPDX-License-Identifier: Apache-2.0
 */

package com.dot.gallery.core.decoder.format

import android.graphics.Bitmap
import android.graphics.Color
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SmallTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Embedded JPEG selection in a little-endian TIFF with two IFDs: IFD0 holds a 1600x1200 JPEG and
 * IFD1 (chained via the next-IFD pointer) holds a 240x180 JPEG.
 */
@RunWith(AndroidJUnit4::class)
@SmallTest
class TiffEmbeddedPreviewTest {

    private fun solidJpeg(width: Int, height: Int, color: Int): ByteArray {
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        bitmap.eraseColor(color)
        return ByteArrayOutputStream().use { out ->
            bitmap.compress(Bitmap.CompressFormat.JPEG, 95, out)
            bitmap.recycle()
            out.toByteArray()
        }
    }

    /** Layout: header | IFD0 (513/514 -> A, next -> IFD1) | IFD1 (513/514 -> B, next 0) | A | B. */
    private fun buildTiff(a: ByteArray, b: ByteArray): ByteArray {
        val ifd0 = 8
        val ifd1 = ifd0 + 2 + 2 * 12 + 4
        val dataA = ifd1 + 2 + 2 * 12 + 4
        val dataB = dataA + a.size
        val buf = ByteBuffer.allocate(dataB + b.size).order(ByteOrder.LITTLE_ENDIAN)
        buf.put(byteArrayOf('I'.code.toByte(), 'I'.code.toByte(), 42, 0))
        buf.putInt(ifd0)
        writeIfd(buf, ifd0, dataA, a.size, ifd1)
        writeIfd(buf, ifd1, dataB, b.size, 0)
        buf.position(dataA)
        buf.put(a)
        buf.put(b)
        return buf.array()
    }

    private fun writeIfd(buf: ByteBuffer, at: Int, offset: Int, length: Int, next: Int) {
        buf.position(at)
        buf.putShort(2)
        buf.putShort(513).putShort(4).putInt(1).putInt(offset)
        buf.putShort(514).putShort(4).putInt(1).putInt(length)
        buf.putInt(next)
    }

    private val jpegA = solidJpeg(1600, 1200, Color.RED)
    private val jpegB = solidJpeg(240, 180, Color.BLUE)
    private val tiff = buildTiff(jpegA, jpegB)

    @Test
    fun smallRequestTakesSmallestCoveringPreview() {
        val bitmap = TiffImageDecoder.decodePreview(tiff, 200, 150)!!
        assertEquals(240, bitmap.width)
        assertEquals(180, bitmap.height)
        val centre = bitmap.getPixel(120, 90)
        assertTrue(Color.blue(centre) > 200 && Color.red(centre) < 50)
    }

    @Test
    fun zeroRequestKeepsLargestPreview() {
        val bitmap = TiffImageDecoder.decodePreview(tiff, 0, 0)!!
        assertEquals(1600, bitmap.width)
        assertEquals(1200, bitmap.height)
    }

    @Test
    fun largeRequestKeepsLargestPreview() {
        val bitmap = TiffImageDecoder.decodePreview(tiff, 1080, 2400)!!
        assertEquals(1600, bitmap.width)
        assertEquals(1200, bitmap.height)
    }

    @Test
    fun portraitRequestDownsamplesLandscapeJpeg() {
        val landscape = buildTiff(solidJpeg(2400, 1600, Color.RED), solidJpeg(240, 180, Color.BLUE))
        val bitmap = TiffImageDecoder.decodePreview(landscape, 540, 1200)!!
        assertEquals(1200, bitmap.width)
        assertEquals(800, bitmap.height)
    }
}
