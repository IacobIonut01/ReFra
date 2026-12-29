/*
 * SPDX-FileCopyrightText: 2023-2026 IacobIacob01
 * SPDX-License-Identifier: Apache-2.0
 */

package com.dot.gallery.cloud.netfs

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import androidx.exifinterface.media.ExifInterface
import com.awxkee.jxlcoder.JxlCoder
import com.dot.gallery.cloud.core.CloudTrace
import com.dot.gallery.cloud.core.ThumbnailSize
import com.dot.gallery.core.decoder.JxlDecodePolicy
import com.dot.gallery.core.decoder.NativeJxlDecoder
import com.dot.gallery.core.decoder.SketchHeifDecoder
import com.dot.gallery.core.decoder.format.HeifDecodeEngine
import com.dot.gallery.core.decoder.format.ImageFormatSniffer
import com.dot.gallery.core.decoder.media3VideoFrame
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.util.concurrent.Semaphore
import com.dot.gallery.domain.uri.path
import com.dot.gallery.cloud.image.firstAvailableVideoFrame


/**
 * Generates JPEG thumbnails/previews on-device, since network filesystems expose no
 * server-side preview endpoint. Images are downscaled from a buffered read; videos use
 * [MediaMetadataRetriever] against the loopback original URL.
 */
internal object NetFsThumbnailer {

    private const val MAX_IMAGE_BYTES = 64L * 1024 * 1024 // skip decoding very large originals

    // Read network streams in large chunks: smbj issues one SMB2 READ per buffer fill (capped at the
    // negotiated max read size, typically ~1 MB), so the stdlib 8 KB default produced hundreds of
    // round-trips per file — slow enough that OkHttp timed out and thumbnails came back blank.
    private const val READ_BUFFER_BYTES = 1024 * 1024
    private const val MEDIA3_FRAME_TIMEOUT_SECONDS = 15L
    private const val SOFTWARE_CONCURRENT_DECODES = 2
    private val softwareDecodePermits = Semaphore(SOFTWARE_CONCURRENT_DECODES)

    // Held from the full read until the downscale finishes, so cache misses on different files can't
    // each buffer a whole original at once and exhaust the heap (#1587).
    private val fullReadBudget = NetFsReadBudget.forHeap()

    fun targetDimension(size: ThumbnailSize): Int =
        if (size == ThumbnailSize.THUMBNAIL) 256 else 1024

    fun fromImage(open: (wholeFile: Boolean) -> InputStream, declaredSize: Long, size: ThumbnailSize): ByteArray? {
        val target = targetDimension(size)
        // Fast path (grid thumbnails only): an embedded EXIF thumbnail (present in most camera
        // JPEGs) is decoded from just the file header, so we avoid streaming the entire multi-MB
        // original over the network for every grid cell — the read that was timing out and leaving
        // thumbnails blank. Skipped for PREVIEW since EXIF thumbnails (~160px) are always far below
        // its target and would only waste an extra network file-open.
        if (size == ThumbnailSize.THUMBNAIL) {
            runCatching {
                open(false).use { input ->
                    val exif = ExifInterface(input)
                    val thumb = if (exif.hasThumbnail()) exif.thumbnailBitmap else null
                    if (thumb != null && maxOf(thumb.width, thumb.height) >= target / 2) {
                        CloudTrace.d("NetFsThumbnailer EXIF fast-path hit (${thumb.width}x${thumb.height})")
                        return encode(scaleBitmap(thumb, target))
                    }
                }
            }
        }
        // Fallback: decode + downscale the full original (bounded to avoid OOM on huge files).
        if (declaredSize in 1..MAX_IMAGE_BYTES || declaredSize <= 0L) {
            CloudTrace.d("NetFsThumbnailer full-read fallback for $size (declared ${CloudTrace.bytes(declaredSize)})")
            return fullReadBudget.withReservation(declaredSize) {
                CloudTrace.time("NetFsThumbnailer read+decode $size") {
                    val raw = open(true).use { readFully(it, declaredSize, READ_BUFFER_BYTES) }
                    CloudTrace.d("NetFsThumbnailer read ${CloudTrace.bytes(raw.size.toLong())} from network")
                    downscale(raw, target)
                }
            }
        }
        return null
    }

    fun fromVideoUrl(context: Context, url: String, size: ThumbnailSize): ByteArray? {
        val retriever = MediaMetadataRetriever()
        val platformFrame = try {
            retriever.setDataSource(url, emptyMap())
            val durationMillis = retriever
                .extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                ?.toLongOrNull()
            firstAvailableVideoFrame(durationMillis) { timeUs ->
                runCatching {
                    retriever.getFrameAtTime(timeUs, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                }.getOrNull()
            }
        } catch (_: Exception) {
            null
        } finally {
            runCatching { retriever.release() }
        }
        val frame = platformFrame ?: CloudTrace.time("NetFsThumbnailer Media3 video frame") {
            media3VideoFrame(context, url, MEDIA3_FRAME_TIMEOUT_SECONDS)
        }
        return frame?.let { encode(scaleBitmap(it, targetDimension(size))) }
    }

    private fun downscale(bytes: ByteArray, target: Int): ByteArray? {
        if (SketchHeifDecoder.Factory.sniffHeifMimeType(bytes) != null) return downscaleHeif(bytes, target)
        if (ImageFormatSniffer.isJxl(bytes, bytes.size)) return downscaleJxl(bytes, target)
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeStream(ByteArrayInputStream(bytes), null, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

        val opts = BitmapFactory.Options().apply {
            inSampleSize = sampleSize(bounds.outWidth, bounds.outHeight, target)
        }
        val decoded = BitmapFactory.decodeStream(ByteArrayInputStream(bytes), null, opts) ?: return null
        val scaled = scaleBitmap(decoded, target)
        return encode(scaled)
    }

    /**
     * HEIF/AVIF originals go through [HeifDecodeEngine], which uses the platform only when it can
     * decode the file and otherwise the bundled software coder. Each software decode of a
     * multi-megapixel file holds hundreds of MB of native memory, so at most [SOFTWARE_CONCURRENT_DECODES]
     * run at once across HEIF and JPEG XL; the loopback server handles each request on its own thread.
     */
    private fun downscaleHeif(bytes: ByteArray, target: Int): ByteArray? {
        val decoded = runCatching {
            softwareDecodePermits.acquire()
            try {
                HeifDecodeEngine.decode(bytes, target, target)
            } finally {
                softwareDecodePermits.release()
            }
        }.onFailure { CloudTrace.w("NetFsThumbnailer HEIF decode failed", it) }.getOrNull()
        if (decoded == null) {
            CloudTrace.d("NetFsThumbnailer HEIF decode returned no bitmap for ${CloudTrace.bytes(bytes.size.toLong())}")
            return null
        }
        return encode(scaleBitmap(decoded, target))
    }

    private fun downscaleJxl(bytes: ByteArray, target: Int): ByteArray? {
        val decoded = runCatching {
            softwareDecodePermits.acquire()
            try {
                val nativeHeader = NativeJxlDecoder.probe(bytes)
                val size = nativeHeader?.size ?: runCatching { JxlCoder.getSize(bytes) }.getOrNull()
                    ?: return null
                val scale = minOf(1f, target.toFloat() / maxOf(size.width, size.height))
                val tw = maxOf(1, (size.width * scale).toInt())
                val th = maxOf(1, (size.height * scale).toInt())
                if (NativeJxlDecoder.isAvailable &&
                    JxlDecodePolicy.shouldUseStreamingDecode(size.width, size.height, bytes.size.toLong(), target)
                ) {
                    NativeJxlDecoder.decodeSampled(bytes, tw, th, fastDc = target <= 512)
                        ?: runCatching { JxlCoder.decodeSampled(bytes, tw, th) }.getOrNull()
                } else {
                    runCatching { JxlCoder.decodeSampled(bytes, tw, th) }.getOrNull()
                        ?: NativeJxlDecoder.decodeSampled(bytes, tw, th, fastDc = target <= 512)
                }
            } finally {
                softwareDecodePermits.release()
            }
        }.onFailure { CloudTrace.w("NetFsThumbnailer JXL decode failed", it) }.getOrNull()
        if (decoded == null) {
            CloudTrace.d("NetFsThumbnailer JXL decode returned no bitmap for ${CloudTrace.bytes(bytes.size.toLong())}")
            return null
        }
        return encode(scaleBitmap(decoded, target))
    }

    private fun sampleSize(width: Int, height: Int, target: Int): Int {
        var sample = 1
        var w = width
        var h = height
        while (w / 2 >= target && h / 2 >= target) {
            w /= 2; h /= 2; sample *= 2
        }
        return sample
    }

    private fun scaleBitmap(bitmap: Bitmap, target: Int): Bitmap {
        val max = maxOf(bitmap.width, bitmap.height)
        if (max <= target) return bitmap
        val scale = target.toFloat() / max
        val w = (bitmap.width * scale).toInt().coerceAtLeast(1)
        val h = (bitmap.height * scale).toInt().coerceAtLeast(1)
        return Bitmap.createScaledBitmap(bitmap, w, h, true)
    }

    private fun encode(bitmap: Bitmap): ByteArray =
        ByteArrayOutputStream().use { out ->
            bitmap.compress(Bitmap.CompressFormat.JPEG, 85, out)
            out.toByteArray()
        }
}
