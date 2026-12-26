/*
 * SPDX-FileCopyrightText: 2023-2026 IacobIacob01
 * SPDX-License-Identifier: Apache-2.0
 */

package com.dot.gallery.core.decoder

import androidx.exifinterface.media.ExifInterface
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SmallTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Container orientation: EXIF wins when present; LibRaw's flip is used only without a readable tag. */
@RunWith(AndroidJUnit4::class)
@SmallTest
class RawOrientationTest {

    /** Minimal little-endian TIFF: IFD0 with an optional Orientation (274, SHORT) entry. */
    private fun tiff(orientation: Int?): ByteArray {
        val entries = if (orientation == null) 0 else 1
        val buf = ByteBuffer.allocate(8 + 2 + entries * 12 + 4).order(ByteOrder.LITTLE_ENDIAN)
        buf.put(byteArrayOf('I'.code.toByte(), 'I'.code.toByte(), 42, 0))
        buf.putInt(8)
        buf.putShort(entries.toShort())
        if (orientation != null) {
            buf.putShort(274).putShort(3).putInt(1).putShort(orientation.toShort()).putShort(0)
        }
        buf.putInt(0)
        return buf.array()
    }

    private val isoBmffStub = "....ftypcrx ".toByteArray(Charsets.US_ASCII)

    @Test
    fun exifTagWinsOverLibRawFlip() {
        val data = tiff(ExifInterface.ORIENTATION_ROTATE_90)
        assertEquals(ExifInterface.ORIENTATION_ROTATE_90, RawOrientation.exifOrientationOrNull(data))
        assertEquals(
            ExifInterface.ORIENTATION_ROTATE_90,
            RawOrientation.displayOrientation(data) { 5 },
        )
        assertEquals(6, RawOrientation.libRawUserFlip(data))
    }

    @Test
    fun missingTagFallsBackToLibRawFlip() {
        val data = tiff(null)
        assertNull(RawOrientation.exifOrientationOrNull(data))
        assertEquals(ExifInterface.ORIENTATION_ROTATE_90, RawOrientation.displayOrientation(data) { 6 })
        assertEquals(ExifInterface.ORIENTATION_ROTATE_180, RawOrientation.displayOrientation(data) { 3 })
        assertEquals(ExifInterface.ORIENTATION_ROTATE_270, RawOrientation.displayOrientation(data) { 5 })
        assertEquals(ExifInterface.ORIENTATION_NORMAL, RawOrientation.displayOrientation(data) { 0 })
        assertEquals(ExifInterface.ORIENTATION_NORMAL, RawOrientation.displayOrientation(data) { null })
        assertEquals(-1, RawOrientation.libRawUserFlip(data))
    }

    @Test
    fun nonTiffContainerWithoutExifKeepsLibRawFlip() {
        assertNull(RawOrientation.exifOrientationOrNull(isoBmffStub))
        assertEquals(-1, RawOrientation.libRawUserFlip(isoBmffStub))
        assertEquals(
            ExifInterface.ORIENTATION_ROTATE_90,
            RawOrientation.displayOrientation(isoBmffStub) { 6 },
        )
    }
}
