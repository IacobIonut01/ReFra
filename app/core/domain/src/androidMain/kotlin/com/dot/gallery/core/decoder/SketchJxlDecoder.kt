/*
 * SPDX-FileCopyrightText: 2023-2026 IacobIacob01
 * SPDX-License-Identifier: Apache-2.0
 */

package com.dot.gallery.core.decoder

import android.content.Context
import android.net.Uri
import android.system.Os
import android.util.Size as AndroidSize
import com.awxkee.jxlcoder.JxlCoder
import com.dot.gallery.core.decoder.SketchJxlDecoder.Factory.Companion.JXL_MIMETYPE
import com.dot.gallery.core.decoder.format.ImageFormatSniffer
import com.github.panpf.sketch.ComponentRegistry
import com.github.panpf.sketch.asImage
import com.github.panpf.sketch.decode.Decoder
import com.github.panpf.sketch.decode.ImageInfo
import com.github.panpf.sketch.decode.internal.createScaledTransformed
import com.github.panpf.sketch.fetch.FetchResult
import com.github.panpf.sketch.request.ImageData
import com.github.panpf.sketch.request.RequestContext
import com.github.panpf.sketch.request.get
import com.github.panpf.sketch.source.ContentDataSource
import com.github.panpf.sketch.source.DataSource
import com.github.panpf.sketch.source.getFileOrNull
import com.github.panpf.sketch.util.Size
import com.github.panpf.sketch.util.calculateScaleMultiplierWithOneSide
import okio.buffer
import java.io.File
import java.io.FileOutputStream
import kotlin.math.roundToInt

fun ComponentRegistry.Builder.supportJxlDecoder(): ComponentRegistry.Builder = apply {
    add(SketchJxlDecoder.Factory())
}

class SketchJxlDecoder(
    private val requestContext: RequestContext,
    private val dataSource: DataSource,
) : Decoder {

    class Factory : Decoder.Factory {

        override val key: String
            get() = "JxlDecoder"

        override val sortWeight: Int = 0

        override fun create(requestContext: RequestContext, fetchResult: FetchResult): Decoder? {
            val mimeType = requestContext.request.extras?.get("realMimeType") as String?
            return if (accepts(mimeType, fetchResult.headerBytes)) {
                SketchJxlDecoder(requestContext, fetchResult.dataSource)
            } else {
                null
            }
        }

        override fun equals(other: Any?): Boolean {
            if (this === other) return true
            return other is Factory
        }

        override fun hashCode(): Int {
            return this@Factory::class.hashCode()
        }

        override fun toString(): String = key

        companion object {
            const val JXL_MIMETYPE = "image/jxl"

            /**
             * Accepts a request only when the caller says JXL and the bytes are JXL. A remote
             * preview carries the original's MIME but is generated as JPEG, so it falls through
             * to Sketch's default decoder.
             */
            fun accepts(realMimeType: String?, header: ByteArray): Boolean =
                realMimeType?.contains(JXL_MIMETYPE) == true &&
                    ImageFormatSniffer.isJxl(header, header.size)
        }
    }

    override suspend fun decode(): ImageData = decodeStaticJxl(requestContext, dataSource)

    override suspend fun getImageInfo(): ImageInfo = getJxlImageInfo(requestContext, dataSource)

    companion object {

        /** Upper cap on the base painter long edge when [Size.Origin] is requested on a huge JXL. */
        private const val ORIGIN_STREAMING_MAX_EDGE = 4096

        /** Header-only probe via file descriptor/file/prefix — never loads the full file onto heap. */
        internal fun probeHeader(requestContext: RequestContext, dataSource: DataSource): JxlHeaderInfo? {
            val context = requestContext.request.context
            if (NativeJxlDecoder.isAvailable) {
                (dataSource as? ContentDataSource)?.let { src ->
                    NativeJxlDecoder.probe(context, src.contentUri)?.let { return it }
                }
                dataSource.getFileOrNull(requestContext.sketch)?.let { path ->
                    NativeJxlDecoder.probe(path.toFile())?.let { return it }
                }
                val (head, read) = dataSource.peekHeader(64 * 1024)
                if (read > 0) {
                    NativeJxlDecoder.probe(head, read)?.let { return it }
                }
            }
            // Fallback when native libjxl is unavailable: header-only JxlCoder probe on bounded prefix.
            val (head, read) = dataSource.peekHeader(256 * 1024)
            if (read > 0) {
                val slice = if (read == head.size) head else head.copyOf(read)
                runCatching { JxlCoder.getSize(slice) }.getOrNull()
                    ?.takeIf { it.width > 0 && it.height > 0 }
                    ?.let { size ->
                        return JxlHeaderInfo(
                            width = size.width,
                            height = size.height,
                            bitsPerSample = 8,
                            isAnimated = false,
                            hasAlpha = false,
                        )
                    }
            }
            return null
        }

        internal fun queryFileLength(requestContext: RequestContext, dataSource: DataSource): Long {
            val context = requestContext.request.context
            (dataSource as? ContentDataSource)?.let { src ->
                return queryUriLength(context, src.contentUri)
            }
            dataSource.getFileOrNull(requestContext.sketch)?.let { path ->
                val f = path.toFile()
                if (f.isFile) return f.length()
            }
            return -1L
        }

        private fun queryUriLength(context: Context, uri: Uri): Long {
            runCatching {
                context.contentResolver.openFileDescriptor(uri, "r")?.use { pfd ->
                    val st = Os.fstat(pfd.fileDescriptor)
                    if (st.st_size > 0L) return st.st_size
                }
            }
            return runCatching {
                context.contentResolver.openAssetFileDescriptor(uri, "r")?.use { it.declaredLength }
            }.getOrNull() ?: -1L
        }

        internal fun getJxlImageInfo(
            requestContext: RequestContext,
            dataSource: DataSource,
        ): ImageInfo {
            val header = probeHeader(requestContext, dataSource)
            if (header != null) {
                val orig = Size(header.width, header.height)
                val size = if (requestContext.size == Size.Origin) {
                    orig
                } else {
                    val scale = calculateScaleMultiplierWithOneSide(orig, requestContext.size)
                    Size(
                        width = (orig.width * scale).roundToInt().coerceAtLeast(1),
                        height = (orig.height * scale).roundToInt().coerceAtLeast(1),
                    )
                }
                return ImageInfo(size.width, size.height, JXL_MIMETYPE)
            }
            return dataSource.getImageInfo(
                requestContext = requestContext,
                mimeType = JXL_MIMETYPE,
                getSize = JxlCoder::getSize,
            )
        }

        /**
         * Decodes a static JXL image into Sketch [ImageData].
         *
         * Large files (> 16 MiB, > 8192 px on either axis, or > 24 MP) stream directly from their
         * file descriptor through [NativeJxlDecoder] without ever copying the compressed file onto
         * the Java heap or allocating a full-resolution native pixel buffer. Small files continue
         * to use [JxlCoder] (preserving Android 14+ gainmap HDR) and fall back to
         * [NativeJxlDecoder] if [JxlCoder] rejects the stream.
         */
        internal fun decodeStaticJxl(
            requestContext: RequestContext,
            dataSource: DataSource,
        ): ImageData {
            val context = requestContext.request.context
            val header = probeHeader(requestContext, dataSource)
            val fileBytes = queryFileLength(requestContext, dataSource)

            val targetSize = requestContext.size
            val targetMaxDim = if (targetSize == Size.Origin) {
                0
            } else {
                maxOf(targetSize.width, targetSize.height)
            }

            val preferStreaming = NativeJxlDecoder.isAvailable && (
                header == null && fileBytes > JxlDecodePolicy.STREAMING_FILE_BYTES_THRESHOLD ||
                    (header != null && JxlDecodePolicy.shouldUseStreamingDecode(
                        header.width, header.height, fileBytes, targetMaxDim
                    ))
                )

            if (preferStreaming && header != null) {
                decodeViaNativeStreaming(context, requestContext, dataSource, header)?.let { return it }
            }

            // Small-file fast path (preserves Android 14+ Gainmap HDR via JxlCoder).
            if (fileBytes <= JxlDecodePolicy.STREAMING_FILE_BYTES_THRESHOLD || !NativeJxlDecoder.isAvailable) {
                val jxlCoderResult = runCatching {
                    dataSource.withCustomDecoder(
                        requestContext = requestContext,
                        mimeType = JXL_MIMETYPE,
                        getSize = JxlCoder::getSize,
                        decodeSampled = JxlCoder::decodeSampled,
                    )
                }.getOrNull()
                if (jxlCoderResult != null) return jxlCoderResult
            }

            // Fallback to native streaming decoder whenever JxlCoder fails or is skipped.
            if (NativeJxlDecoder.isAvailable) {
                val resolvedHeader = header ?: probeHeader(requestContext, dataSource)
                if (resolvedHeader != null) {
                    decodeViaNativeStreaming(context, requestContext, dataSource, resolvedHeader)
                        ?.let { return it }
                }
            }

            throw IllegalStateException("Unable to decode JXL image")
        }

        private fun decodeViaNativeStreaming(
            context: Context,
            requestContext: RequestContext,
            dataSource: DataSource,
            header: JxlHeaderInfo,
        ): ImageData? {
            val origSize = Size(header.width, header.height)
            val targetSize = requestContext.size
            val dstW: Int
            val dstH: Int
            val transformeds: List<String>?
            if (targetSize == Size.Origin) {
                val longEdge = maxOf(origSize.width, origSize.height)
                if (longEdge > ORIGIN_STREAMING_MAX_EDGE) {
                    val scale = ORIGIN_STREAMING_MAX_EDGE.toFloat() / longEdge
                    dstW = (origSize.width * scale).roundToInt().coerceAtLeast(1)
                    dstH = (origSize.height * scale).roundToInt().coerceAtLeast(1)
                    transformeds = listOf(createScaledTransformed(scale))
                } else {
                    dstW = origSize.width
                    dstH = origSize.height
                    transformeds = null
                }
            } else {
                val scale = calculateScaleMultiplierWithOneSide(origSize, targetSize)
                dstW = (origSize.width * scale).roundToInt().coerceAtLeast(1)
                dstH = (origSize.height * scale).roundToInt().coerceAtLeast(1)
                transformeds = if (scale != 1f) listOf(createScaledTransformed(scale)) else null
            }

            val fastDc = maxOf(dstW, dstH) <= 512
            // Fast path: if a disk tile pack is already cached for this file and its overview is
            // large enough for the requested viewer/thumbnail size, serve it in < 5 ms instead of
            // re-streaming a multi-hundred-MB JXL from disk.
            val bitmap = tryCachedPackOverview(context, requestContext, dataSource, dstW, dstH)
                ?: decodeBitmapFromDataSource(context, requestContext, dataSource, dstW, dstH, fastDc)
                ?: return null

            val imageInfo = ImageInfo(
                width = bitmap.width,
                height = bitmap.height,
                mimeType = JXL_MIMETYPE,
            )
            val resize = requestContext.computeResize(imageInfo.size)
            return ImageData(
                image = bitmap.asImage(),
                imageInfo = imageInfo,
                dataFrom = dataSource.dataFrom,
                resize = resize,
                transformeds = transformeds,
                extras = null,
            )
        }

        private fun tryCachedPackOverview(
            context: Context,
            requestContext: RequestContext,
            dataSource: DataSource,
            dstW: Int,
            dstH: Int,
        ): android.graphics.Bitmap? {
            if (maxOf(dstW, dstH) > JxlTilePack.OVERVIEW_MAX_DIM) return null
            val cacheDir = context.cacheDir ?: return null
            val identity = when (dataSource) {
                is ContentDataSource -> JxlTilePack.identityForUri(context, dataSource.contentUri, -1L)
                else -> dataSource.getFileOrNull(requestContext.sketch)?.toFile()
                    ?.takeIf { it.isFile }?.let { JxlTilePack.identityForFile(it) }
            } ?: return null
            val ov = JxlTilePack.readCachedOverview(cacheDir, identity) ?: return null
            if (ov.width >= dstW && ov.height >= dstH) {
                if (ov.width == dstW && ov.height == dstH) return ov
                val scaled = android.graphics.Bitmap.createScaledBitmap(ov, dstW, dstH, true)
                if (scaled !== ov) ov.recycle()
                return scaled
            }
            ov.recycle()
            return null
        }

        private fun decodeBitmapFromDataSource(
            context: Context,
            requestContext: RequestContext,
            dataSource: DataSource,
            dstW: Int,
            dstH: Int,
            fastDc: Boolean,
        ) = when {
            dataSource is ContentDataSource ->
                NativeJxlDecoder.decodeSampled(context, dataSource.contentUri, dstW, dstH, fastDc)
            else -> dataSource.getFileOrNull(requestContext.sketch)?.let { path ->
                NativeJxlDecoder.decodeSampled(path.toFile(), dstW, dstH, fastDc)
            } ?: decodeNonFileSource(context, dataSource, dstW, dstH, fastDc)
        }

        /**
         * Streams a non-file [DataSource] (such as a network/cloud stream) to a temporary file
         * before decoding so oversized remote JXL files never allocate a full-file Java ByteArray.
         */
        private fun decodeNonFileSource(
            context: Context,
            dataSource: DataSource,
            dstW: Int,
            dstH: Int,
            fastDc: Boolean,
        ): android.graphics.Bitmap? {
            val tmp = runCatching {
                File.createTempFile("jxl_stream_", ".tmp", context.cacheDir)
            }.getOrNull() ?: return null
            return try {
                dataSource.openSource().buffer().use { src ->
                    FileOutputStream(tmp).use { out ->
                        val buf = ByteArray(128 * 1024)
                        while (true) {
                            val n = src.read(buf)
                            if (n < 0) break
                            out.write(buf, 0, n)
                        }
                    }
                }
                NativeJxlDecoder.decodeSampled(tmp, dstW, dstH, fastDc)
            } finally {
                runCatching { tmp.delete() }
            }
        }
    }
}
