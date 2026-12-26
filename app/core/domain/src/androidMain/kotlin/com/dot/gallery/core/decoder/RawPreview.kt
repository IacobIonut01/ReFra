/*
 * SPDX-FileCopyrightText: 2023-2026 IacobIacob01
 * SPDX-License-Identifier: Apache-2.0
 */

package com.dot.gallery.core.decoder

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import com.dot.gallery.core.decoder.format.TiffImageDecoder

/**
 * The embedded JPEG previews of one camera RAW file, copied out of the file, with the display
 * orientation. Screen-size requests and the zoom tiles both use [screenJpeg], so their aspect ratios
 * match and zoomimage can subsample.
 */
class RawPreview(val jpegs: List<Jpeg>, val orientation: Int) {

    class Jpeg(val bytes: ByteArray, val width: Int, val height: Int)

    val byteCount: Int = jpegs.sumOf { it.bytes.size }

    val screenJpeg: Jpeg get() = jpegs.first()

    /**
     * Decodes for [reqW]x[reqH] (see [TiffImageDecoder.decodeJpegs]) and rotates it to [orientation]. With
     * [fitToTarget], always decodes [screenJpeg] at the size that fills the target, since zoom tiles come
     * from it too.
     */
    fun decode(reqW: Int, reqH: Int, fitToTarget: Boolean = false): Bitmap? {
        if (!fitToTarget) {
            val bitmap = TiffImageDecoder.decodeJpegs(jpegs, reqW, reqH) ?: return null
            return RawOrientation.applyToBitmap(bitmap, orientation)
        }
        val swapped = RawOrientation.swapsDimensions(orientation)
        val bitmap = TiffImageDecoder.decodeJpegs(
            jpegs = jpegs,
            reqW = reqW,
            reqH = reqH,
            order = jpegs,
            sampleSize = { j ->
                val (w, h) = if (swapped) j.height to j.width else j.width to j.height
                TiffImageDecoder.computeFitSampleSize(w, h, reqW, reqH)
            },
        ) ?: return null
        return RawOrientation.applyToBitmap(bitmap, orientation)
    }

    companion object {

        /**
         * The decodable embedded JPEGs of [bytes] and their orientation, or null when there is none.
         * TIFF-family containers use their own JPEG candidates; other RAW containers use LibRaw's JPEG
         * thumbnails, whose orientation is LibRaw's flip.
         */
        fun extract(bytes: ByteArray): RawPreview? {
            val tiffJpegs = TiffImageDecoder.embeddedJpegs(bytes)
            if (tiffJpegs.isNotEmpty()) {
                val orientation = RawOrientation.displayOrientation(bytes) { NativeRawDecoder.libRawFlip(bytes) }
                return RawPreview(tiffJpegs, orientation)
            }
            val (thumbs, flip) = NativeRawDecoder.jpegThumbnails(bytes) ?: return null
            val jpegs = thumbs.mapNotNull { thumb ->
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeByteArray(thumb, 0, thumb.size, bounds)
                if (bounds.outWidth > 0 && bounds.outHeight > 0) Jpeg(thumb, bounds.outWidth, bounds.outHeight) else null
            }.sortedByDescending { it.bytes.size }
            if (jpegs.isEmpty()) return null
            return RawPreview(jpegs, RawOrientation.displayOrientation(bytes) { flip })
        }
    }
}
