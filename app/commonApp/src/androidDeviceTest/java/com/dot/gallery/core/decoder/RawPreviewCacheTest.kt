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
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicInteger

/**
 * Embedded-JPEG extraction and the process-wide preview cache. The TIFF has two IFDs: a 1600x1200 red
 * JPEG and a 240x180 blue JPEG. LibRaw is not loaded in the test APK, so these cover the TIFF path only.
 */
@RunWith(AndroidJUnit4::class)
@SmallTest
class RawPreviewCacheTest {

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

    private val large = solidJpeg(1600, 1200, Color.RED)
    private val small = solidJpeg(240, 180, Color.BLUE)
    private val tiff = buildTiff(large, small)

    @Test
    fun extractOrdersJpegsAndPicksBySize() {
        val preview = requireNotNull(RawPreview.extract(tiff))
        assertEquals(2, preview.jpegs.size)
        assertEquals(1600, preview.screenJpeg.width)
        assertEquals(1200, preview.screenJpeg.height)

        val small = requireNotNull(preview.decode(200, 150))
        assertEquals(240, small.width)
        assertEquals(180, small.height)
        assertTrue(Color.blue(small.getPixel(120, 90)) > 200)

        val portrait = requireNotNull(preview.decode(1080, 2400))
        assertEquals(1600, portrait.width)
        assertEquals(1200, portrait.height)

        val zero = requireNotNull(preview.decode(0, 0))
        assertEquals(1600, zero.width)
        assertEquals(1200, zero.height)
    }

    @Test
    fun extractReturnsNullWithoutJpeg() {
        assertNull(RawPreview.extract(ByteArray(256) { it.toByte() }))
    }

    @Test
    fun repeatedGetReadsOnceAndReturnsSameInstance() {
        val cache = RawPreviewCache(maxBytes = 64 * 1024 * 1024)
        val reads = AtomicInteger(0)
        val first = cache.get("id-a") { reads.incrementAndGet(); tiff }
        val second = cache.get("id-a") { reads.incrementAndGet(); tiff }
        val third = cache.get("id-a") { reads.incrementAndGet(); tiff }
        assertEquals(1, reads.get())
        assertSame(first, second)
        assertSame(first, third)
    }

    @Test
    fun concurrentGetsShareOneRead() {
        val cache = RawPreviewCache(maxBytes = 64 * 1024 * 1024)
        val reads = AtomicInteger(0)
        val threads = 8
        val start = CountDownLatch(1)
        val results = arrayOfNulls<RawPreview>(threads)
        val workers = (0 until threads).map { i ->
            Thread {
                start.await()
                results[i] = cache.get("id-concurrent") {
                    reads.incrementAndGet()
                    Thread.sleep(100)
                    tiff
                }
            }.apply { start() }
        }
        start.countDown()
        workers.forEach { it.join() }
        assertEquals(1, reads.get())
        assertTrue(results.all { it != null && it === results[0] })
    }

    @Test
    fun differentIdentityReadsAgain() {
        val cache = RawPreviewCache(maxBytes = 64 * 1024 * 1024)
        val reads = AtomicInteger(0)
        cache.get("id-x") { reads.incrementAndGet(); tiff }
        cache.get("id-y") { reads.incrementAndGet(); tiff }
        assertEquals(2, reads.get())
    }

    @Test
    fun noJpegSourceIsCachedAsNull() {
        val cache = RawPreviewCache(maxBytes = 64 * 1024 * 1024)
        val reads = AtomicInteger(0)
        val noJpeg = ByteArray(256) { it.toByte() }
        assertNull(cache.get("id-none") { reads.incrementAndGet(); noJpeg })
        assertNull(cache.get("id-none") { reads.incrementAndGet(); noJpeg })
        assertEquals(1, reads.get())
    }

    @Test
    fun oversizeEntryIsNotCached() {
        val cache = RawPreviewCache(maxBytes = 1)
        val reads = AtomicInteger(0)
        cache.get("id-big") { reads.incrementAndGet(); tiff }
        cache.get("id-big") { reads.incrementAndGet(); tiff }
        assertEquals(2, reads.get())
    }

    @Test
    fun fileIdentityChangesOnAppendAndOnModificationTime() {
        val file = File.createTempFile("raw-identity", ".tif")
        try {
            file.writeBytes(tiff)
            val before = RawPreviewCache.identity(file)
            assertNotNull(before)
            file.appendBytes(byteArrayOf(0))
            val afterAppend = RawPreviewCache.identity(file)
            assertTrue(before != afterAppend)
            assertTrue(file.setLastModified(file.lastModified() + 10_000L))
            val afterTouch = RawPreviewCache.identity(file)
            assertTrue(afterAppend != afterTouch)
        } finally {
            file.delete()
        }
    }

    @Test
    fun missingFileHasNoIdentity() {
        assertNull(RawPreviewCache.identity(File("/nonexistent/raw-preview-cache-test.dng")))
    }
}
