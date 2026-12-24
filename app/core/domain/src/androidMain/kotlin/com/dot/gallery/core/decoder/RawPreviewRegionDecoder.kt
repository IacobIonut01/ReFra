/*
 * SPDX-FileCopyrightText: 2023-2026 IacobIacob01
 * SPDX-License-Identifier: Apache-2.0
 */

package com.dot.gallery.core.decoder

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapRegionDecoder
import android.graphics.Rect
import com.dot.gallery.core.decoder.format.TiffImageDecoder
import com.dot.gallery.core.logging.printWarn
import com.github.panpf.zoomimage.subsampling.ImageInfo
import com.github.panpf.zoomimage.subsampling.ImageSource
import com.github.panpf.zoomimage.subsampling.RegionDecoder
import com.github.panpf.zoomimage.subsampling.SubsamplingImage
import com.github.panpf.zoomimage.subsampling.TileBitmap
import com.github.panpf.zoomimage.subsampling.internal.ExifOrientationHelper
import com.github.panpf.zoomimage.util.IntRectCompat
import com.github.panpf.zoomimage.util.IntSizeCompat
import okio.buffer

/**
 * Tiles a camera RAW's embedded JPEG for the Preview zoom. The JPEG is the same one the screen-size
 * base decodes ([TiffImageDecoder.largestEmbeddedJpeg], or LibRaw's JPEG thumbnail), so zoom and fit
 * never mix renders. Region decodes go through [BitmapRegionDecoder] and never materialise the
 * whole JPEG. Other RAW containers, or a RAW with no readable JPEG, report 0x0 and skip subsampling.
 */
class RawPreviewRegionDecoder(
    private val subsamplingImage: SubsamplingImage,
    private val imageSource: ImageSource,
    private val shared: SharedPreview = SharedPreview(imageSource),
) : RegionDecoder {

    private var regionDecoder: BitmapRegionDecoder? = null

    private val cachedImageInfo: ImageInfo by lazy {
        val preview = shared.preview()
        val size = preview?.let { IntSizeCompat(it.width, it.height) } ?: IntSizeCompat(0, 0)
        val oriented = preview?.let { ExifOrientationHelper(it.orientation).applyToSize(size) } ?: size
        ImageInfo(oriented, RawRegionDecoder.RAW_MIMETYPE)
    }

    override fun getImageInfo(): ImageInfo = cachedImageInfo

    override fun prepare() {
        if (regionDecoder != null) return
        val preview = shared.preview() ?: throw IllegalStateException("No embedded JPEG for RAW preview tiles")
        regionDecoder = BitmapRegionDecoder.newInstance(preview.jpeg, 0, preview.jpeg.size, false)
            ?: throw IllegalStateException("BitmapRegionDecoder rejected the embedded JPEG")
    }

    override fun decodeRegion(region: IntRectCompat, sampleSize: Int): TileBitmap {
        prepare()
        val preview = shared.preview() ?: throw IllegalStateException("No embedded JPEG for RAW preview tiles")
        val orientation = ExifOrientationHelper(preview.orientation)
        val source = orientation.applyToRect(region, cachedImageInfo.size, reverse = true)
        val options = BitmapFactory.Options().apply { inSampleSize = sampleSize }
        val bitmap = regionDecoder!!.decodeRegion(
            Rect(source.left, source.top, source.right, source.bottom),
            options,
        ) ?: throw IllegalStateException("Invalid RAW preview region: decode returned null")
        return orientation.applyToBitmap(bitmap)
    }

    override fun copy(): RegionDecoder = RawPreviewRegionDecoder(
        subsamplingImage = subsamplingImage,
        imageSource = imageSource,
        shared = shared,
    )

    override fun close() {
        regionDecoder?.recycle()
        regionDecoder = null
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other == null || this::class != other::class) return false
        other as RawPreviewRegionDecoder
        return subsamplingImage == other.subsamplingImage && imageSource == other.imageSource
    }

    override fun hashCode(): Int {
        var result = subsamplingImage.hashCode()
        result = 31 * result + imageSource.hashCode()
        return result
    }

    override fun toString(): String = "RawPreviewRegionDecoder(imageSource=$imageSource)"

    /** The embedded JPEG bytes and its orientation, extracted once and shared by pooled copies. */
    class SharedPreview(private val imageSource: ImageSource) {

        class Preview(val jpeg: ByteArray, val width: Int, val height: Int, val orientation: Int)

        private var cached: Preview? = null
        private var extracted = false
        private val lock = Any()

        fun preview(): Preview? = synchronized(lock) {
            if (!extracted) {
                cached = runCatching { extract() }.onFailure {
                    printWarn(TAG, "RAW preview extraction failed: ${it.message}")
                }.getOrNull()
                extracted = true
            }
            cached
        }

        private fun extract(): Preview? {
            val bytes = imageSource.openSource().buffer().use { it.readByteArray() }
            val (jpeg, orientation) = embeddedJpeg(bytes) ?: return null
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size, bounds)
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
            return Preview(jpeg, bounds.outWidth, bounds.outHeight, orientation())
        }

        /**
         * The screen-size JPEG bytes and a lazy orientation. LibRaw is asked for its flip only when the
         * container has no readable EXIF Orientation tag.
         */
        private fun embeddedJpeg(bytes: ByteArray): Pair<ByteArray, () -> Int>? {
            TiffImageDecoder.largestEmbeddedJpeg(bytes)?.let { (off, len) ->
                val jpeg = bytes.copyOfRange(off, off + len)
                return jpeg to { RawOrientation.displayOrientation(bytes) { NativeRawDecoder.libRawFlip(bytes) } }
            }
            val (thumb, flip) = NativeRawDecoder.thumbnailJpeg(bytes) ?: return null
            return thumb to { RawOrientation.displayOrientation(bytes) { flip } }
        }

        companion object {
            private const val TAG = "decode.raw"
        }
    }

    class Factory : RegionDecoder.Factory {
        override suspend fun accept(subsamplingImage: SubsamplingImage): Boolean = true

        override fun checkSupport(mimeType: String): Boolean? =
            if (mimeType == RawRegionDecoder.RAW_MIMETYPE) true else null

        override suspend fun create(
            subsamplingImage: SubsamplingImage,
            imageSource: ImageSource,
        ): RegionDecoder = RawPreviewRegionDecoder(subsamplingImage, imageSource)

        override fun equals(other: Any?): Boolean = other != null && this::class == other::class

        override fun hashCode(): Int = this::class.hashCode()

        override fun toString(): String = "RawPreviewRegionDecoder.Factory"
    }
}
