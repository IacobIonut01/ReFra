/*
 * SPDX-FileCopyrightText: 2023-2026 IacobIacob01
 * SPDX-License-Identifier: Apache-2.0
 */

package com.dot.gallery.core.decoder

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
 * Fit-to-target base sizing for RAW previews: the base fills the target and zoom tiles cover the rest.
 * LibRaw is not loaded in the test APK, so these cover the TIFF path only.
 */
@RunWith(AndroidJUnit4::class)
@SmallTest
class RawPreviewFitTest {

    private fun solidJpeg(width: Int, height: Int, color: Int): ByteArray {
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        bitmap.eraseColor(color)
        return ByteArrayOutputStream().use { out ->
            bitmap.compress(Bitmap.CompressFormat.JPEG, 95, out)
            bitmap.recycle()
            out.toByteArray()
        }
    }

    /** Single-IFD TIFF with the JPEG (513/514) and an optional Orientation (274, SHORT). */
    private fun tiff(jpeg: ByteArray, orientation: Int?): ByteArray {
        val entries = if (orientation == null) 2 else 3
        val ifd = 8
        val data = ifd + 2 + entries * 12 + 4
        val buf = ByteBuffer.allocate(data + jpeg.size).order(ByteOrder.LITTLE_ENDIAN)
        buf.put(byteArrayOf('I'.code.toByte(), 'I'.code.toByte(), 42, 0))
        buf.putInt(ifd)
        buf.putShort(entries.toShort())
        if (orientation != null) buf.putShort(274).putShort(3).putInt(1).putShort(orientation.toShort()).putShort(0)
        buf.putShort(513).putShort(4).putInt(1).putInt(data)
        buf.putShort(514).putShort(4).putInt(1).putInt(jpeg.size)
        buf.putInt(0)
        buf.position(data)
        buf.put(jpeg)
        return buf.array()
    }

    /** Two IFDs: IFD0 holds [a], IFD1 (next-pointer chained) holds [b]. */
    private fun twoIfdTiff(a: ByteArray, b: ByteArray): ByteArray {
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

    private val wide = solidJpeg(3200, 2400, Color.RED)

    @Test
    fun noOrientationCoversTargetByDefault() {
        val preview = requireNotNull(RawPreview.extract(tiff(wide, orientation = null)))
        val bitmap = requireNotNull(preview.decode(1080, 2400))
        assertEquals(3200, bitmap.width)
        assertEquals(2400, bitmap.height)
    }

    @Test
    fun noOrientationFitsPortraitTarget() {
        val preview = requireNotNull(RawPreview.extract(tiff(wide, orientation = null)))
        val bitmap = requireNotNull(preview.decode(1080, 2400, fitToTarget = true))
        assertEquals(1600, bitmap.width)
        assertEquals(1200, bitmap.height)
    }

    @Test
    fun noOrientationFitsLandscapeTarget() {
        val preview = requireNotNull(RawPreview.extract(tiff(wide, orientation = null)))
        val bitmap = requireNotNull(preview.decode(2400, 1080, fitToTarget = true))
        assertEquals(1600, bitmap.width)
        assertEquals(1200, bitmap.height)
    }

    @Test
    fun rotatedOrientationFitsPortraitTargetWithSwappedSample() {
        val preview = requireNotNull(RawPreview.extract(tiff(wide, orientation = 6)))
        val bitmap = requireNotNull(preview.decode(1080, 2400, fitToTarget = true))
        assertEquals(1200, bitmap.width)
        assertEquals(1600, bitmap.height)
    }

    @Test
    fun rotatedOrientationCoversTargetByDefault() {
        val preview = requireNotNull(RawPreview.extract(tiff(wide, orientation = 6)))
        val bitmap = requireNotNull(preview.decode(1080, 2400))
        assertEquals(2400, bitmap.width)
        assertEquals(3200, bitmap.height)
    }

    @Test
    fun fitUsesScreenJpegNotSmallerPreview() {
        val large = solidJpeg(1600, 1200, Color.RED)
        val small = solidJpeg(240, 180, Color.BLUE)
        val preview = requireNotNull(RawPreview.extract(twoIfdTiff(large, small)))
        val bitmap = requireNotNull(preview.decode(200, 150, fitToTarget = true))
        assertEquals(200, bitmap.width)
        assertEquals(150, bitmap.height)
        assertTrue(Color.red(bitmap.getPixel(100, 75)) > 200)
        assertTrue(Color.blue(bitmap.getPixel(100, 75)) < 50)
    }
}
