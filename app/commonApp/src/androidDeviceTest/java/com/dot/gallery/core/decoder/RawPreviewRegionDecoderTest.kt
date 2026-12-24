/*
 * SPDX-FileCopyrightText: 2023-2026 IacobIacob01
 * SPDX-License-Identifier: Apache-2.0
 */

package com.dot.gallery.core.decoder

import android.graphics.Bitmap
import android.graphics.Color
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SmallTest
import com.github.panpf.zoomimage.subsampling.ImageSource
import com.github.panpf.zoomimage.subsampling.SubsamplingImage
import com.github.panpf.zoomimage.subsampling.fromByteArray
import com.github.panpf.zoomimage.util.IntRectCompat
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Tiles the embedded JPEG of a little-endian TIFF: a 1600x1200 JPEG with a red left half and a blue
 * right half. LibRaw is not loaded in the test APK, so this covers the TIFF path only.
 */
@RunWith(AndroidJUnit4::class)
@SmallTest
class RawPreviewRegionDecoderTest {

    private fun halfSplitJpeg(): ByteArray {
        val bitmap = Bitmap.createBitmap(1600, 1200, Bitmap.Config.ARGB_8888)
        bitmap.eraseColor(Color.RED)
        for (x in 800 until 1600) for (y in 0 until 1200) bitmap.setPixel(x, y, Color.BLUE)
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

    private fun decoder(bytes: ByteArray): RawPreviewRegionDecoder {
        val source = ImageSource.fromByteArray(bytes)
        val image = SubsamplingImage(ImageSource.WrapperFactory(source))
        return RawPreviewRegionDecoder(image, source)
    }

    @Test
    fun untaggedTiffTilesAsLandscape() {
        val decoder = decoder(tiff(halfSplitJpeg(), orientation = null))
        try {
            val info = decoder.getImageInfo()
            assertEquals(1600, info.width)
            assertEquals(1200, info.height)
            val tile = decoder.decodeRegion(IntRectCompat(0, 0, 1600, 1200), 4)
            assertEquals(400, tile.width)
            assertEquals(300, tile.height)
            assertTrue(Color.red(tile.getPixel(50, 150)) > 200)
            assertTrue(Color.blue(tile.getPixel(350, 150)) > 200)
        } finally {
            decoder.close()
        }
    }

    @Test
    fun orientation6TiffTilesPortraitWithRedOnTop() {
        val decoder = decoder(tiff(halfSplitJpeg(), orientation = 6))
        try {
            val info = decoder.getImageInfo()
            assertEquals(1200, info.width)
            assertEquals(1600, info.height)
            val tile = decoder.decodeRegion(IntRectCompat(0, 0, 1200, 1600), 4)
            assertEquals(300, tile.width)
            assertEquals(400, tile.height)
            assertTrue(Color.red(tile.getPixel(150, 50)) > 200)
            assertTrue(Color.blue(tile.getPixel(150, 350)) > 200)
        } finally {
            decoder.close()
        }
    }

    @Test
    fun nonRawBlobHasZeroSizedInfo() {
        val decoder = decoder(ByteArray(256) { it.toByte() })
        try {
            val info = decoder.getImageInfo()
            assertEquals(0, info.width)
            assertEquals(0, info.height)
        } finally {
            decoder.close()
        }
    }
}
