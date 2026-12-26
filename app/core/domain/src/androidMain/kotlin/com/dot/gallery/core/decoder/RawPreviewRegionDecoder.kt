/*
 * SPDX-FileCopyrightText: 2023-2026 IacobIacob01
 * SPDX-License-Identifier: Apache-2.0
 */

package com.dot.gallery.core.decoder

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapRegionDecoder
import android.graphics.Rect
import com.dot.gallery.core.logging.printWarn
import com.github.panpf.zoomimage.subsampling.ContentImageSource
import com.github.panpf.zoomimage.subsampling.FileImageSource
import com.github.panpf.zoomimage.subsampling.ImageInfo
import com.github.panpf.zoomimage.subsampling.ImageSource
import com.github.panpf.zoomimage.subsampling.RegionDecoder
import com.github.panpf.zoomimage.subsampling.SubsamplingImage
import com.github.panpf.zoomimage.subsampling.TileBitmap
import com.github.panpf.zoomimage.subsampling.internal.ExifOrientationHelper
import com.github.panpf.zoomimage.util.IntRectCompat
import com.github.panpf.zoomimage.util.IntSizeCompat
import okio.buffer
import java.io.File

/**
 * Tiles a camera RAW's embedded JPEG for the Preview zoom. The JPEG is [RawPreview.screenJpeg], the same
 * one the screen-size base decodes, so zoom and fit never mix renders. Region decodes go through
 * [BitmapRegionDecoder] and never materialise the whole JPEG. A RAW with no readable JPEG reports 0x0
 * and skips subsampling.
 */
class RawPreviewRegionDecoder(
    private val subsamplingImage: SubsamplingImage,
    private val imageSource: ImageSource,
    private val shared: SharedPreview = SharedPreview(imageSource),
) : RegionDecoder {

    private var regionDecoder: BitmapRegionDecoder? = null

    private val cachedImageInfo: ImageInfo by lazy {
        val preview = shared.preview()
        val size = preview?.let { IntSizeCompat(it.screenJpeg.width, it.screenJpeg.height) } ?: IntSizeCompat(0, 0)
        val oriented = preview?.let { ExifOrientationHelper(it.orientation).applyToSize(size) } ?: size
        ImageInfo(oriented, RawRegionDecoder.RAW_MIMETYPE)
    }

    override fun getImageInfo(): ImageInfo = cachedImageInfo

    override fun prepare() {
        if (regionDecoder != null) return
        val preview = shared.preview() ?: throw IllegalStateException("No embedded JPEG for RAW preview tiles")
        val jpeg = preview.screenJpeg.bytes
        regionDecoder = BitmapRegionDecoder.newInstance(jpeg, 0, jpeg.size, false)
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

    /**
     * The file's embedded previews, shared by pooled copies. Read through [RawPreviewCache] for files with
     * a stable identity, so the same file is not re-read on every tile request.
     */
    class SharedPreview(private val imageSource: ImageSource) {

        private val lock = Any()
        private var resolved = false
        private var cached: RawPreview? = null

        fun preview(): RawPreview? = synchronized(lock) {
            if (!resolved) {
                cached = runCatching { load() }.onFailure {
                    printWarn(TAG, "RAW preview extraction failed: ${it.message}")
                }.getOrNull()
                resolved = true
            }
            cached
        }

        private fun load(): RawPreview? {
            val identity = when (val s = imageSource) {
                is ContentImageSource -> RawPreviewCache.identity(s.context, s.uri)
                is FileImageSource -> RawPreviewCache.identity(File(s.path.toString()))
                else -> null
            }
            return if (identity != null) RawPreviewCache.shared.get(identity, ::readBytes) else RawPreview.extract(readBytes())
        }

        private fun readBytes(): ByteArray = imageSource.openSource().buffer().use { it.readByteArray() }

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
