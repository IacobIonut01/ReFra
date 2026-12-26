/*
 * SPDX-FileCopyrightText: 2023-2026 IacobIacob01
 * SPDX-License-Identifier: Apache-2.0
 */

package com.dot.gallery.core.decoder

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ColorSpace
import android.graphics.ImageDecoder
import android.net.Uri
import com.awxkee.jxlcoder.JxlCoder
import com.dot.gallery.core.decoder.format.HeifDecodeEngine
import com.dot.gallery.core.decoder.format.ImageFormatSniffer
import com.dot.gallery.core.decoder.format.Jp2ImageDecoder
import com.dot.gallery.core.decoder.format.PsdImageDecoder
import com.dot.gallery.core.decoder.format.SvgImageDecoder
import com.dot.gallery.core.decoder.format.TiffImageDecoder
import com.dot.gallery.core.image.thumbnail.HeavyThumbFormat
import com.dot.gallery.core.image.thumbnail.HeavyThumbnailClassifier
import com.dot.gallery.core.logging.printWarn
import com.github.panpf.sketch.asBitmapOrNull
import com.github.panpf.sketch.cache.CachePolicy
import com.github.panpf.sketch.decode.BitmapColorSpace
import com.github.panpf.sketch.request.ImageRequest
import com.github.panpf.sketch.resize.Precision
import com.github.panpf.sketch.sketch
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

/**
 * Decode entry point for work outside the grid and the viewer: smart scan indexing, face crops,
 * widgets, rotation, people blur, dated copies and visual search. Those callers used to carry their
 * own decoders, which lacked the JPEG XL, PSD, JPEG 2000, TIFF, RAW and HEIF paths the timeline and
 * viewer use, so the same file could display in the app yet fail in the background. Both entry points
 * here use the same decoders as the timeline and viewer.
 *
 * Decoding runs in-process, not in the isolated decoder service, as these callers did before.
 */
object MediaBitmapDecoder {

    private const val TAG = "decode.media"
    private const val REAL_MIME_EXTRA = "realMimeType"

    /** Byte-array decoders refuse sources over this declared size, as the heavy thumbnail path does. */
    private const val MAX_SOURCE_BYTES = 160L * 1024 * 1024

    private val HEIF_MIMES = setOf(
        "image/heif", "image/heic", "image/heif-sequence", "image/heic-sequence",
        "image/avif", "image/avis",
    )
    private val HEIF_EXTENSIONS = setOf("heic", "heif", "hif", "avif", "avis")

    /**
     * Sketch decode bounded to [maxSize] on the long edge, through the same Sketch singleton and
     * components as the timeline and viewer. The caller owns the returned bitmap, which is a software
     * ARGB_8888 bitmap no larger than [maxSize] on its long edge. Returns null when nothing decodes.
     *
     * [mimeType] is passed to the format decoders as the real MIME; when null, a `content://` [model]
     * resolves its MIME from the ContentResolver.
     */
    suspend fun decode(
        context: Context,
        model: String,
        mimeType: String?,
        maxSize: Int,
        colorSpace: ColorSpace.Named? = null,
    ): Bitmap? = withContext(Dispatchers.IO) {
        try {
            val appContext = context.applicationContext
            val realMimeType = mimeType?.takeIf { it.isNotBlank() }
                ?: model.takeIf { it.startsWith("content://") }
                    ?.let { appContext.contentResolver.getType(Uri.parse(it)) }
            val request = ImageRequest(appContext, model) {
                size(maxSize, maxSize)
                precision(Precision.SMALLER_SIZE)
                realMimeType?.let { setExtra(REAL_MIME_EXTRA, it) }
                setExtra(SketchHeifDecoder.Factory.PLATFORM_PREVIEW_EXTRA, false)
                colorSpace?.let { this.colorSpace(BitmapColorSpace(it)) }
                memoryCachePolicy(CachePolicy.DISABLED)
                resultCachePolicy(CachePolicy.DISABLED)
            }
            val bitmap = appContext.sketch.execute(request).image?.asBitmapOrNull()
            bitmap?.let { finish(it, maxSize, forceArgb = true) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            printWarn(
                TAG,
                "sketch decode failed: ${e.message}",
                ctx = mapOf("model" to model, "maxSize" to maxSize.toString()),
            )
            null
        }
    }

    /**
     * Blocking full-resolution decode for work that writes pixels back (rotation, people blur, dated
     * copies, visual search conversion). Call it from an IO dispatcher; it decodes on the calling thread.
     * [maxDimension] > 0 downscales the result so its long edge is at most that size; 0 keeps the
     * intrinsic size. Output is never HARDWARE, and otherwise keeps the decoder's config.
     */
    fun decodeFullResolution(
        context: Context,
        uri: Uri,
        mimeType: String?,
        displayName: String? = null,
        maxDimension: Int = 0,
    ): Bitmap? = try {
        val mime = mimeType.normalizedMime()
        val ext = displayName.extensionOf()
        val kind = HeavyThumbnailClassifier.classifyMime(mimeType)
            ?: HeavyThumbnailClassifier.classify(context.contentResolver, uri)
        val decoded = when {
            kind == HeavyThumbFormat.JXL -> decodeJxl(context, uri, maxDimension)
            kind == HeavyThumbFormat.TIFF -> TiffImageDecoder.decode(context, uri, maxDimension, maxDimension)
            kind != null -> readBounded(context, uri)?.let { decodeHeavyBytes(it, kind, maxDimension) }
            isHeifFamily(mime, ext) -> readBounded(context, uri)?.let(::decodeHeif)
            isSvg(mime, ext) -> readBounded(context, uri)?.let(::decodeSvg)
            else -> decodeGeneric(context, uri)
        }
        decoded?.let { finish(it, maxDimension, forceArgb = false) }
    } catch (e: Throwable) {
        printWarn(TAG, "full-resolution decode failed: ${e.message}", ctx = mapOf("uri" to uri.toString()))
        null
    }

    private fun decodeHeavyBytes(bytes: ByteArray, kind: HeavyThumbFormat, maxDimension: Int): Bitmap? =
        when (kind) {
            HeavyThumbFormat.PSD -> PsdImageDecoder.decode(bytes, 0, 0)
            HeavyThumbFormat.JP2 -> Jp2ImageDecoder.decode(bytes, 0, 0)
            HeavyThumbFormat.RAW -> NativeRawDecoder.demosaic(
                bytes,
                RawDevelopParams.AUTO.copy(halfSize = maxDimension > 0),
            ) ?: NativeRawDecoder.getThumbnail(bytes)
            HeavyThumbFormat.HEIF_SW -> decodeHeif(bytes)
            HeavyThumbFormat.JXL, HeavyThumbFormat.TIFF -> null
        }

    private fun decodeJxl(context: Context, uri: Uri, maxDimension: Int): Bitmap? {
        if (NativeJxlDecoder.isAvailable) {
            val header = NativeJxlDecoder.probe(context, uri)
            val streaming = maxDimension > 0 || (
                header != null &&
                    JxlDecodePolicy.shouldUseStreamingDecode(header.width, header.height, declaredLength(context, uri))
                )
            val target = when {
                !streaming -> null
                header != null -> fitWithin(header.width, header.height, maxDimension)
                else -> maxDimension to maxDimension
            }
            if (target != null) {
                NativeJxlDecoder.decodeSampled(context, uri, target.first, target.second)?.let { return it }
            }
        }
        val bytes = readBounded(context, uri) ?: return null
        val size = runCatching { JxlCoder.getSize(bytes) }
            .onFailure { printWarn(TAG, "JxlCoder size probe failed: ${it.message}") }
            .getOrNull() ?: return null
        runCatching { JxlCoder.decodeSampled(bytes, size.width, size.height) }
            .onFailure { printWarn(TAG, "JxlCoder decode failed: ${it.message}") }
            .getOrNull()?.let { return it }
        return NativeJxlDecoder.decodeSampled(bytes, size.width, size.height)
    }

    private fun decodeHeif(bytes: ByteArray): Bitmap? {
        val size = HeifDecodeEngine.getSize(bytes) ?: return null
        return HeifDecodeEngine.decode(bytes, size.width, size.height)
    }

    private fun decodeSvg(bytes: ByteArray): Bitmap? =
        SvgImageDecoder.decode(bytes, SvgImageDecoder.REGION_MAX_DIM, SvgImageDecoder.REGION_MAX_DIM)

    /** Everything else: software ImageDecoder (applies EXIF orientation), then BitmapFactory on bytes. */
    private fun decodeGeneric(context: Context, uri: Uri): Bitmap? {
        val viaImageDecoder = runCatching {
            ImageDecoder.decodeBitmap(ImageDecoder.createSource(context.contentResolver, uri)) { decoder, _, _ ->
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            }
        }.onFailure {
            printWarn(TAG, "ImageDecoder failed, falling back to bytes: ${it.message}")
        }.getOrNull()
        if (viaImageDecoder != null) return viaImageDecoder
        val bytes = readBounded(context, uri) ?: return null
        if (ImageFormatSniffer.isSvg(bytes)) return decodeSvg(bytes)
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
    }

    /**
     * Makes the output owned, software and bounded: HARDWARE is copied to ARGB_8888; [forceArgb]
     * converts any other config; [maxDimension] > 0 downscales the long edge. Intermediates are recycled.
     */
    private fun finish(source: Bitmap, maxDimension: Int, forceArgb: Boolean): Bitmap? {
        val toArgb = source.config == Bitmap.Config.HARDWARE ||
            (forceArgb && source.config != Bitmap.Config.ARGB_8888)
        val needsFit = maxDimension > 0 && maxOf(source.width, source.height) > maxDimension
        if (!toArgb && !needsFit) return source
        val converted = if (toArgb) {
            val copy = source.copy(Bitmap.Config.ARGB_8888, false)
            source.recycle()
            copy ?: return null
        } else {
            source
        }
        if (!needsFit) return converted
        val (w, h) = fitWithin(converted.width, converted.height, maxDimension)
        val scaled = Bitmap.createScaledBitmap(converted, w, h, true)
        converted.recycle()
        return scaled
    }

    private fun fitWithin(width: Int, height: Int, maxDimension: Int): Pair<Int, Int> {
        val longEdge = maxOf(width, height)
        if (maxDimension <= 0 || longEdge <= maxDimension) return width to height
        val scale = maxDimension.toFloat() / longEdge
        return (width * scale).roundToInt().coerceAtLeast(1) to
            (height * scale).roundToInt().coerceAtLeast(1)
    }

    private fun declaredLength(context: Context, uri: Uri): Long =
        runCatching {
            context.contentResolver.openAssetFileDescriptor(uri, "r")?.use { it.declaredLength }
        }.onFailure {
            printWarn(TAG, "declared length unavailable: ${it.message}")
        }.getOrNull() ?: -1L

    private fun readBounded(context: Context, uri: Uri): ByteArray? {
        val declared = declaredLength(context, uri)
        if (declared > MAX_SOURCE_BYTES) {
            printWarn(
                TAG,
                "source skipped: ${declared / 1048576}MB exceeds ${MAX_SOURCE_BYTES / 1048576}MB cap",
            )
            return null
        }
        return runCatching { context.contentResolver.openInputStream(uri)?.use { it.readBytes() } }
            .onFailure { printWarn(TAG, "source read failed: ${it.message}") }
            .getOrNull()
    }

    private fun String?.normalizedMime(): String = this?.lowercase()?.substringBefore(';')?.trim().orEmpty()

    private fun String?.extensionOf(): String = this?.substringAfterLast('.', "")?.lowercase().orEmpty()

    private fun isHeifFamily(mime: String, ext: String): Boolean = mime in HEIF_MIMES || ext in HEIF_EXTENSIONS

    private fun isSvg(mime: String, ext: String): Boolean = mime == "image/svg+xml" || ext == "svg"
}
