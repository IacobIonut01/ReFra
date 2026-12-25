/*
 * SPDX-FileCopyrightText: 2023-2026 IacobIacob01
 * SPDX-License-Identifier: Apache-2.0
 */

package com.dot.gallery.core.decoder

import android.graphics.Bitmap
import android.os.Build
import androidx.core.graphics.scale
import com.dot.gallery.core.decoder.format.ImageFormatSniffer
import com.dot.gallery.core.decoder.format.Jp2ImageDecoder
import com.dot.gallery.core.decoder.format.PsdImageDecoder
import com.dot.gallery.core.decoder.format.TiffImageDecoder
import com.dot.gallery.core.decoder.glide.RawMime
import com.dot.gallery.core.logging.printDebug
import com.dot.gallery.core.logging.printWarn
import com.github.panpf.sketch.ComponentRegistry
import com.github.panpf.sketch.asImage
import com.github.panpf.sketch.decode.Decoder
import com.github.panpf.sketch.decode.ImageInfo
import com.github.panpf.sketch.fetch.FetchResult
import com.github.panpf.sketch.request.ImageData
import com.github.panpf.sketch.request.RequestContext
import com.github.panpf.sketch.request.get
import com.github.panpf.sketch.source.ContentDataSource
import com.github.panpf.sketch.source.DataSource
import com.github.panpf.sketch.source.FileDataSource
import com.github.panpf.sketch.source.getFileOrNull
import com.github.panpf.sketch.util.Size
import okio.buffer
import java.io.File
import com.dot.gallery.core.util.and
import com.dot.gallery.domain.util.isJp2
import com.dot.gallery.domain.util.isPsd
import kotlin.math.roundToInt

/** Request extra carrying a [RawDevelopParams]; asks for a full LibRaw develop instead of the embedded preview. */
const val RAW_FULL_DEVELOP_EXTRA = "rawFullDevelop"

/** Request extra asking for a base sized to fill the target (zoom tiles cover the rest). */
const val RAW_FIT_TO_TARGET_EXTRA = "rawFitToTarget"

/**
 * Decodes camera-RAW files (CR2/NEF/ARW/DNG/ORF/PEF/RW2/SRW/…) by extracting their largest
 * embedded JPEG preview via [TiffImageDecoder.decodePreview]. Android has no native decoder for
 * these, so without this Sketch reports "Invalid image size -1x-1" for every RAW asset (timeline
 * grid, viewer, and the ML search indexer). Gated on the RAW MIME (`realMimeType` extra when set,
 * otherwise the fetcher's resolved MIME) so it never hijacks formats handled elsewhere. A request
 * carrying [RAW_FULL_DEVELOP_EXTRA] renders the LibRaw develop instead, falling back to the
 * embedded preview if LibRaw cannot render it.
 */
class SketchRawDecoder(
    private val requestContext: RequestContext,
    private val dataSource: DataSource,
) : Decoder {

    class Factory : Decoder.Factory {
        override val key: String get() = "RawDecoder"
        override val sortWeight: Int = 0

        override fun create(requestContext: RequestContext, fetchResult: FetchResult): Decoder? {
            val realMime = requestContext.request.extras?.get("realMimeType") as String?
            val mime = realMime ?: fetchResult.mimeType ?: return null
            if (!RawMime.isCameraRaw(mime)) return null
            // MediaStore sometimes reports a RAW MIME (image/x-* / image/vnd.*) for a file
            // that is really a standard JPEG/PNG/WebP/GIF/BMP. Routing it here extracts only the
            // small embedded/EXIF thumbnail. Peek the header and defer to Sketch's native decoder
            // when the bytes are a natively-decodable image.
            val (head, read) = fetchResult.dataSource.peekHeader(32)
            if (read > 0 && ImageFormatSniffer.isNativelyDecodable(head, read)) return null
            return SketchRawDecoder(requestContext, fetchResult.dataSource)
        }

        override fun equals(other: Any?): Boolean = this === other || other is Factory
        override fun hashCode(): Int = this@Factory::class.hashCode()
        override fun toString(): String = key
    }

    override suspend fun decode(): ImageData {
        val (w, h) = requestContext.targetDims()
        val fullDevelop = requestContext.request.extras?.get(RAW_FULL_DEVELOP_EXTRA) as? RawDevelopParams
        val bitmap = if (fullDevelop != null && NativeRawDecoder.isAvailable) {
            val bytes = readBytes()
            developFull(bytes, fullDevelop, w, h) ?: TiffImageDecoder.decodePreview(bytes, w, h)
        } else {
            // Preview: the embedded JPEG from the process-wide cache when the file has a stable identity,
            // otherwise a fresh read. Falls back to LibRaw's thumbnail for non-TIFF RAW (CR3/RAF/CRW/X3F).
            cachedPreview()?.decode(w, h, fitToTarget = requestContext.request.extras?.get(RAW_FIT_TO_TARGET_EXTRA) == true)
                ?: TiffImageDecoder.decodePreview(readBytes(), w, h)
        } ?: throw IllegalStateException("Unable to decode RAW preview")
        return dataSource.toImageData(bitmap, RAW_MIMETYPE, requestContext)
    }

    private fun readBytes(): ByteArray = dataSource.openSource().buffer().use { it.readByteArray() }

    /** The cached preview for this file, or null when it has no stable identity (or is vault media). */
    private fun cachedPreview(): RawPreview? {
        if (requestContext.request.extras?.get("mediaKeyPreviewEnc") != null) return null
        val identity = when (val source = dataSource) {
            is ContentDataSource -> RawPreviewCache.identity(source.context, source.contentUri)
            is FileDataSource -> RawPreviewCache.identity(File(source.path.toString()))
            else -> null
        } ?: return null
        return RawPreviewCache.shared.get(identity) { readBytes() }
    }

    /** LibRaw develop at half size, fitted to the target; null (logged) when LibRaw fails. */
    private fun developFull(bytes: ByteArray, params: RawDevelopParams, reqW: Int, reqH: Int): Bitmap? {
        val started = System.nanoTime()
        val full = NativeRawDecoder.demosaic(bytes, params.copy(halfSize = true), RawOrientation.libRawUserFlip(bytes))
        if (full == null) {
            printWarn("decode.raw", "full RAW develop failed; using embedded preview")
            return null
        }
        val result = if (reqW <= 0 || reqH <= 0 || (full.width <= reqW && full.height <= reqH)) {
            full
        } else {
            val ratio = minOf(reqW.toFloat() / full.width, reqH.toFloat() / full.height)
            full.scale(
                (full.width * ratio).roundToInt().coerceAtLeast(1),
                (full.height * ratio).roundToInt().coerceAtLeast(1),
            ).also { full.recycle() }
        }
        printDebug("decode.raw", "full develop ${result.width}x${result.height} in ${(System.nanoTime() - started) / 1_000_000} ms")
        return result
    }

    override suspend fun getImageInfo(): ImageInfo {
        val bytes = dataSource.openSource().buffer().use { it.readByteArray() }
        val size = TiffImageDecoder.getSize(bytes)
            ?: NativeRawDecoder.getSize(bytes)?.let { android.util.Size(it.width, it.height) }
        return ImageInfo(size?.width ?: 0, size?.height ?: 0, RAW_MIMETYPE)
    }
}
