/*
 * SPDX-FileCopyrightText: 2023-2026 IacobIacob01
 * SPDX-License-Identifier: Apache-2.0
 */

package com.dot.gallery.core.decoder

import android.graphics.Bitmap
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.dot.gallery.core.decoder.format.HeifDecodeEngine
import com.dot.gallery.core.decoder.HeifRegionDecoder.SharedHeifRegion
import com.dot.gallery.core.logging.printInfo
import com.github.panpf.zoomimage.subsampling.ImageSource
import com.github.panpf.zoomimage.util.IntRectCompat
import kotlin.math.abs
import okio.Buffer
import okio.Source
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Grid HEIC files whose geometry is carried by transforms (irot, imir, clap). The tiles must be
 * placed at the displayed geometry, and the region decoder must match a full libheif decode.
 * The fixtures are written by testing/media-tools/make_grid_heic.py (3x2 grid of 512 tiles).
 */
@RunWith(AndroidJUnit4::class)
class NativeHeifTransformTest {

    private class Fixture(
        val asset: String,
        val displayedW: Int,
        val displayedH: Int,
        /** Expected (leftOffset, topOffset) of the displayed grid, or null to only log it. */
        val expectedOffset: Pair<Int, Int>?,
    )

    private val fixtures = listOf(
        Fixture("heif/grid_irot270_1400x1000.heic", 1000, 1400, 24 to 0),
        Fixture("heif/grid_irot90_1400x1000.heic", 1000, 1400, 0 to 136),
        Fixture("heif/grid_clap_1400x1000.heic", 1200, 900, 100 to 50),
        Fixture("heif/grid_clap_irot270_imir_1400x1000.heic", 900, 1200, null),
        Fixture("heif/grid_irot90_imir0_1400x1000.heic", 1000, 1400, null),
        Fixture("heif/grid_irot180_1400x1000.heic", 1400, 1000, null),
    )

    private fun assetBytes(asset: String): ByteArray =
        InstrumentationRegistry.getInstrumentation().context.assets.open(asset).use { it.readBytes() }

    private fun source(bytes: ByteArray): ImageSource = object : ImageSource {
        override val key: String = "test-${bytes.size}-${bytes.contentHashCode()}"
        override fun openSource(): Source = Buffer().write(bytes)
    }

    /** Full libheif decode with transforms applied (the software path HeifDecodeEngine uses). */
    private fun reference(bytes: ByteArray): Bitmap =
        requireNotNull(HeifDecodeEngine.decodeSoftware(bytes, 0, 0)).copy(Bitmap.Config.ARGB_8888, false)

    /** Mean absolute difference per channel (R, G, B) of two same-size ARGB bitmaps. */
    private fun meanDiff(a: Bitmap, b: Bitmap): DoubleArray {
        assertEquals("size", listOf(a.width, a.height), listOf(b.width, b.height))
        val pa = IntArray(a.width * a.height)
        val pb = IntArray(b.width * b.height)
        a.getPixels(pa, 0, a.width, 0, 0, a.width, a.height)
        b.getPixels(pb, 0, b.width, 0, 0, b.width, b.height)
        val sum = DoubleArray(3)
        for (i in pa.indices) {
            sum[0] += abs(((pa[i] shr 16) and 0xFF) - ((pb[i] shr 16) and 0xFF)).toDouble()
            sum[1] += abs(((pa[i] shr 8) and 0xFF) - ((pb[i] shr 8) and 0xFF)).toDouble()
            sum[2] += abs((pa[i] and 0xFF) - (pb[i] and 0xFF)).toDouble()
        }
        return DoubleArray(3) { sum[it] / pa.size }
    }

    private fun SharedHeifRegion.mode(): String {
        fun field(name: String): Any? =
            SharedHeifRegion::class.java.getDeclaredField(name).apply { isAccessible = true }.get(this)
        return when {
            (field("nativeHandle") as Long) != 0L -> "NATIVE"
            field("regionDecoder") != null -> "HARDWARE"
            else -> "SOFTWARE"
        }
    }

    @Test
    fun nativeGeometryMatchesReferenceAndOffsets() {
        assertTrue("native HEIF tiler unavailable", NativeHeifTiler.isAvailable)
        val errors = mutableListOf<String>()
        for (f in fixtures) {
            val bytes = assetBytes(f.asset)
            val ref = reference(bytes)
            val handle = NativeHeifTiler.open(bytes)
            if (handle == 0L) {
                errors += "${f.asset}: NativeHeifTiler.open failed"
                continue
            }
            try {
                val info = NativeHeifTiler.getInfo(handle)
                if (info == null) {
                    errors += "${f.asset}: getInfo null"
                    continue
                }
                val left = info.getOrElse(7) { -1 }
                val top = info.getOrElse(8) { -1 }
                printInfo(TAG, "${f.asset}: info=${info.toList()} ref=${ref.width}x${ref.height}")
                if (info[0] != ref.width || info[1] != ref.height) {
                    errors += "${f.asset}: native dims ${info[0]}x${info[1]} != reference ${ref.width}x${ref.height}"
                }
                if (ref.width != f.displayedW || ref.height != f.displayedH) {
                    errors += "${f.asset}: reference ${ref.width}x${ref.height} != expected ${f.displayedW}x${f.displayedH}"
                }
                f.expectedOffset?.let { (el, et) ->
                    if (left != el || top != et) {
                        errors += "${f.asset}: offset ($left,$top) != expected ($el,$et)"
                    }
                }
            } finally {
                NativeHeifTiler.close(handle)
            }
        }
        assertTrue(errors.joinToString("\n"), errors.isEmpty())
    }

    @Test
    fun sharedRegionMatchesReferenceCrops() {
        val errors = mutableListOf<String>()
        for (f in fixtures) {
            val bytes = assetBytes(f.asset)
            val ref = reference(bytes)
            val w = ref.width
            val h = ref.height
            val region = SharedHeifRegion(source(bytes), hdrDisplay = false)
            region.acquire()
            try {
                val size = region.originalSize()
                val mode = region.mode()
                printInfo(TAG, "${f.asset}: mode=$mode originalSize=${size?.width}x${size?.height}")
                if (size == null || size.width != w || size.height != h) {
                    errors += "${f.asset}: originalSize $size != ${w}x$h"
                    continue
                }
                val full = region.decodeRegion(IntRectCompat(0, 0, w, h), 1)
                val crop = region.decodeRegion(IntRectCompat(0, 0, 600, 600), 1)
                val half = region.decodeRegion(IntRectCompat(0, 0, w, h), 2)
                val refCrop = Bitmap.createBitmap(ref, 0, 0, 600, 600)
                val refHalf = Bitmap.createScaledBitmap(ref, w / 2, h / 2, true)
                val checks = listOf(
                    "full" to meanDiff(full, ref),
                    "crop600" to meanDiff(crop, refCrop),
                    "half" to meanDiff(half, refHalf),
                )
                for ((name, d) in checks) {
                    printInfo(TAG, "${f.asset}: $name meanDiff R=${"%.2f".format(d[0])} G=${"%.2f".format(d[1])} B=${"%.2f".format(d[2])}")
                    if (d.any { it >= MEAN_DIFF_LIMIT }) errors += "${f.asset} $name ($mode): meanDiff ${d.toList()}"
                }
                if (mode != "NATIVE") errors += "${f.asset}: expected NATIVE, got $mode"
            } finally {
                region.release()
            }
        }
        assertTrue(errors.joinToString("\n"), errors.isEmpty())
    }

    @Test
    fun portraitBaseDownscalesWithCorrectOrientation() {
        val bytes = assetBytes("heif/grid_irot270_1400x1000.heic")
        val decoded = HeifDecodeEngine.decode(bytes, 256, 256)
        assertNotNull("HeifDecodeEngine.decode returned null", decoded)
        assertEquals("width", 183, decoded!!.width)
        assertEquals("height", 256, decoded.height)
        val refScaled = Bitmap.createScaledBitmap(reference(bytes), 183, 256, true)
        val d = meanDiff(decoded, refScaled)
        printInfo(TAG, "portrait downscale meanDiff R=${"%.2f".format(d[0])} G=${"%.2f".format(d[1])} B=${"%.2f".format(d[2])}")
        assertTrue("portrait downscale meanDiff ${d.toList()}", d.all { it < MEAN_DIFF_LIMIT })
    }

    private companion object {
        const val TAG = "NativeHeifTransformTest"
        const val MEAN_DIFF_LIMIT = 4.0
    }
}
