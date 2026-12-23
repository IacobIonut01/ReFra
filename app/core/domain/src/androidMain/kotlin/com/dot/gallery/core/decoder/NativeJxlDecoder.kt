/*
 * SPDX-FileCopyrightText: 2023-2026 IacobIacob01
 * SPDX-License-Identifier: Apache-2.0
 */

package com.dot.gallery.core.decoder

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.util.Size
import androidx.annotation.Keep
import com.dot.gallery.core.logging.printWarn
import com.github.panpf.zoomimage.util.IntSizeCompat
import java.io.File
import java.util.concurrent.Semaphore

/**
 * Pure-Kotlin routing and sizing policy for JPEG XL decoding.
 *
 * Kept free of Android JNI state so it can be exercised directly by JVM unit tests.
 */
object JxlDecodePolicy {

    /** Hard per-axis dimension cap enforced by `awxkee/jxl-coder` (16384 px). */
    const val JXL_CODER_MAX_DIM = 16_384

    /**
     * Above this pixel count (~24 MP) a full-frame software decode allocates > 96 MiB (8-bit) or
     * > 192 MiB (16-bit) in native memory before downscaling. Route to streaming `libjxl` instead.
     */
    const val STREAMING_PIXEL_THRESHOLD = 24_000_000L

    /** Any image wider or taller than this uses streaming decode and disk-backed tiling. */
    const val STREAMING_DIM_THRESHOLD = 8_192

    /**
     * Compressed files above this threshold are never read into a Java `ByteArray` on the heap;
     * they stream directly from a file descriptor into `libjxl`.
     */
    const val STREAMING_FILE_BYTES_THRESHOLD = 16L * 1024 * 1024

    /** Thumbnail / small-preview threshold above which even mid-size files prefer streaming. */
    const val THUMBNAIL_STREAMING_FILE_BYTES = 4L * 1024 * 1024

    /** Maximum compressed size allowed for in-memory `JxlAnimatedImage` playback. */
    const val MAX_ANIMATED_JXL_BYTES = 64L * 1024 * 1024

    /**
     * Decides whether a static JXL decode should bypass `JxlCoder` (whole-file ByteArray + full-res
     * native buffer) and stream through [NativeJxlDecoder] instead.
     *
     * Small still JXLs stay on `JxlCoder` when possible so Android 14+ embedded gainmap HDR
     * rendering is preserved.
     */
    fun shouldUseStreamingDecode(
        width: Int,
        height: Int,
        fileBytes: Long,
        targetMaxDim: Int = 0,
    ): Boolean {
        if (fileBytes > STREAMING_FILE_BYTES_THRESHOLD) return true
        if (width > STREAMING_DIM_THRESHOLD || height > STREAMING_DIM_THRESHOLD) return true
        if (width > 0 && height > 0 && width.toLong() * height.toLong() > STREAMING_PIXEL_THRESHOLD) {
            return true
        }
        if (targetMaxDim in 1..1024 && fileBytes > THUMBNAIL_STREAMING_FILE_BYTES) return true
        return false
    }

    /**
     * Decides whether [JxlRegionDecoder] should build/open a disk-backed [JxlTilePack] instead of
     * keeping a full-resolution decoded `Bitmap` resident in RAM.
     */
    fun shouldUseTiledRegionCache(
        width: Int,
        height: Int,
        fileBytes: Long,
    ): Boolean {
        if (fileBytes > STREAMING_FILE_BYTES_THRESHOLD) return true
        if (width > STREAMING_DIM_THRESHOLD || height > STREAMING_DIM_THRESHOLD) return true
        return width > 0 && height > 0 && width.toLong() * height.toLong() > STREAMING_PIXEL_THRESHOLD
    }

    /**
     * Selects the tile edge length for streaming tile emission. Keeps the in-flight horizontal
     * pixel band bounded (~32 MiB) even for ultra-wide (> 16K) panoramas.
     */
    fun chooseTileSize(width: Int, height: Int): Int =
        if (width > 16_384 || height > 65_536) 256 else 512

    /**
     * Exact output tile dimensions zoomimage expects for `[left, top, right, bottom]` at
     * [sampleSize], matching [HeifRegionDecoder.regionTileSize].
     */
    fun regionTileSize(
        left: Int,
        top: Int,
        right: Int,
        bottom: Int,
        sampleSize: Int,
        origWidth: Int,
        origHeight: Int,
    ): IntSizeCompat {
        val step = sampleSize.coerceAtLeast(1)
        val l = left.coerceIn(0, origWidth)
        val t = top.coerceIn(0, origHeight)
        val r = right.coerceIn(l, origWidth)
        val b = bottom.coerceIn(t, origHeight)
        return IntSizeCompat(((r - l) / step).coerceAtLeast(1), ((b - t) / step).coerceAtLeast(1))
    }
}

/**
 * Header metadata parsed from the first few KiB of a JPEG XL stream without decoding pixels.
 */
data class JxlHeaderInfo(
    val width: Int,
    val height: Int,
    val bitsPerSample: Int,
    val isAnimated: Boolean,
    val hasAlpha: Boolean,
) {
    val size: Size get() = Size(width, height)
}

/**
 * Kotlin binding for the `jxlstream` JNI library backed by static `libjxl` (decode-only) + `skcms`.
 *
 * Provides file-descriptor streaming header probes, bounded-memory downscaled decodes, and
 * streaming tile emission so arbitrarily large (> 16384 px / > 500 MB) JPEG XL files open and zoom
 * cleanly without allocating full-file `ByteArray`s or full-resolution pixel buffers in RAM.
 *
 * [isAvailable] is false when the native library failed to load or was compiled as a stub (an ABI
 * without prebuilt `jxlcodec`), in which case callers transparently fall back to `JxlCoder`.
 */
@Keep
object NativeJxlDecoder {

    private const val TAG = "decode.jxl"
    private const val PROBE_PREFIX_BYTES = 64 * 1024

    /**
     * Serialize heavy streaming decodes: each `libjxl` invocation already uses up to 4 internal
     * worker threads via `JxlThreadParallelRunner`, so running one at a time avoids thread
     * thrashing and halves peak native RSS when viewer base decode and tile streaming overlap.
     */
    private val decodePermits = Semaphore(1)

    val isAvailable: Boolean by lazy {
        runCatching {
            System.loadLibrary("jxlstream")
            nativeSelfTest()
        }.getOrElse {
            printWarn(TAG, "jxlstream native library unavailable: ${it.message}")
            false
        }
    }

    /**
     * Callback receiver invoked on the JNI calling thread as tiles finish streaming from `libjxl`.
     * The [Bitmap] passed to [onTile] may be reused between tiles; callers must consume or copy it
     * before returning. [onOverview] receives a newly allocated bitmap that the caller owns.
     */
    @Keep
    interface TileSink {
        fun onHeader(width: Int, height: Int, tileSize: Int, cols: Int, hasAlpha: Boolean)
        fun onTile(tx: Int, ty: Int, width: Int, height: Int, bitmap: Bitmap)
        fun onOverview(bitmap: Bitmap)
        fun isCancelled(): Boolean
    }

    /** Header-only probe from a content [uri] via a file descriptor (or bounded stream prefix). */
    fun probe(context: Context, uri: Uri): JxlHeaderInfo? {
        if (!isAvailable) return null
        val fromFd = runCatching {
            context.contentResolver.openFileDescriptor(uri, "r")?.use { pfd ->
                parseHeader(nativeProbeFd(pfd.fd))
            }
        }.getOrNull()
        if (fromFd != null) return fromFd

        // Fallback for non-seekable providers: read only a small bounded prefix.
        return runCatching {
            context.contentResolver.openInputStream(uri)?.use { stream ->
                val buf = ByteArray(PROBE_PREFIX_BYTES)
                var total = 0
                while (total < buf.size) {
                    val n = stream.read(buf, total, buf.size - total)
                    if (n < 0) break
                    total += n
                }
                if (total > 0) parseHeader(nativeProbeBytes(buf, total)) else null
            }
        }.getOrNull()
    }

    /** Header-only probe from a local [file]. */
    fun probe(file: File): JxlHeaderInfo? {
        if (!isAvailable || !file.isFile) return null
        return runCatching {
            ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
                parseHeader(nativeProbeFd(pfd.fd))
            }
        }.getOrNull()
    }

    /** Header-only probe from in-memory [bytes] (a header prefix of ~64 KiB suffices). */
    fun probe(bytes: ByteArray, length: Int = bytes.size): JxlHeaderInfo? {
        if (!isAvailable || bytes.isEmpty() || length <= 0) return null
        return runCatching {
            parseHeader(nativeProbeBytes(bytes, minOf(bytes.size, length)))
        }.getOrNull()
    }

    /**
     * Streaming downscaled decode from a content [uri]. Never loads the compressed file onto the
     * Java heap and never allocates a full-resolution uncompressed buffer in native memory.
     */
    fun decodeSampled(
        context: Context,
        uri: Uri,
        maxW: Int,
        maxH: Int,
        fastDc: Boolean = false,
    ): Bitmap? {
        if (!isAvailable) return null
        return withPermit {
            runCatching {
                context.contentResolver.openFileDescriptor(uri, "r")?.use { pfd ->
                    nativeDecodeSampledFd(pfd.fd, maxW, maxH, fastDc)
                }
            }.onFailure {
                printWarn(TAG, "decodeSampled(uri) failed: ${it.message}")
            }.getOrNull()
        }
    }

    /** Streaming downscaled decode from a local [file]. */
    fun decodeSampled(
        file: File,
        maxW: Int,
        maxH: Int,
        fastDc: Boolean = false,
    ): Bitmap? {
        if (!isAvailable || !file.isFile) return null
        return withPermit {
            runCatching {
                ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
                    nativeDecodeSampledFd(pfd.fd, maxW, maxH, fastDc)
                }
            }.onFailure {
                printWarn(TAG, "decodeSampled(file) failed: ${it.message}")
            }.getOrNull()
        }
    }

    /** Streaming downscaled decode from an already-loaded [ByteArray]. */
    fun decodeSampled(
        bytes: ByteArray,
        maxW: Int,
        maxH: Int,
        fastDc: Boolean = false,
    ): Bitmap? {
        if (!isAvailable || bytes.isEmpty()) return null
        return withPermit {
            runCatching {
                nativeDecodeSampledBytes(bytes, maxW, maxH, fastDc)
            }.onFailure {
                printWarn(TAG, "decodeSampled(bytes) failed: ${it.message}")
            }.getOrNull()
        }
    }

    /**
     * Streams a JXL from a content [uri] into [tileSize]x[tileSize] tiles plus an optional
     * downscaled overview bitmap (when [overviewMaxDim] > 0) in a single bounded-memory pass.
     */
    fun streamTiles(
        context: Context,
        uri: Uri,
        tileSize: Int,
        overviewMaxDim: Int,
        sink: TileSink,
    ): Boolean {
        if (!isAvailable) return false
        return withPermit {
            runCatching {
                context.contentResolver.openFileDescriptor(uri, "r")?.use { pfd ->
                    nativeStreamTilesFd(pfd.fd, tileSize, overviewMaxDim, sink)
                } ?: false
            }.onFailure {
                printWarn(TAG, "streamTiles(uri) failed: ${it.message}")
            }.getOrDefault(false)
        }
    }

    /** Streams a JXL from a local [file] into tiles + overview in a single bounded-memory pass. */
    fun streamTiles(
        file: File,
        tileSize: Int,
        overviewMaxDim: Int,
        sink: TileSink,
    ): Boolean {
        if (!isAvailable || !file.isFile) return false
        return withPermit {
            runCatching {
                ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
                    nativeStreamTilesFd(pfd.fd, tileSize, overviewMaxDim, sink)
                }
            }.onFailure {
                printWarn(TAG, "streamTiles(file) failed: ${it.message}")
            }.getOrDefault(false)
        }
    }

    /** Streams a JXL from in-memory [bytes] into tiles + overview in a single pass. */
    fun streamTiles(
        bytes: ByteArray,
        tileSize: Int,
        overviewMaxDim: Int,
        sink: TileSink,
    ): Boolean {
        if (!isAvailable || bytes.isEmpty()) return false
        return withPermit {
            runCatching {
                nativeStreamTilesBytes(bytes, tileSize, overviewMaxDim, sink)
            }.onFailure {
                printWarn(TAG, "streamTiles(bytes) failed: ${it.message}")
            }.getOrDefault(false)
        }
    }

    private inline fun <T> withPermit(block: () -> T): T {
        decodePermits.acquire()
        return try {
            block()
        } finally {
            decodePermits.release()
        }
    }

    private fun parseHeader(raw: IntArray?): JxlHeaderInfo? {
        if (raw == null || raw.size < 5) return null
        val w = raw[0]
        val h = raw[1]
        if (w <= 0 || h <= 0) return null
        return JxlHeaderInfo(
            width = w,
            height = h,
            bitsPerSample = raw[2].coerceAtLeast(8),
            isAnimated = raw[3] != 0,
            hasAlpha = raw[4] != 0,
        )
    }

    private external fun nativeSelfTest(): Boolean
    private external fun nativeProbeFd(fd: Int): IntArray?
    private external fun nativeProbeBytes(data: ByteArray, length: Int): IntArray?
    private external fun nativeDecodeSampledFd(
        fd: Int,
        targetW: Int,
        targetH: Int,
        fastDc: Boolean,
    ): Bitmap?

    private external fun nativeDecodeSampledBytes(
        data: ByteArray,
        targetW: Int,
        targetH: Int,
        fastDc: Boolean,
    ): Bitmap?

    private external fun nativeStreamTilesFd(
        fd: Int,
        tileSize: Int,
        overviewMaxDim: Int,
        sink: TileSink,
    ): Boolean

    private external fun nativeStreamTilesBytes(
        data: ByteArray,
        tileSize: Int,
        overviewMaxDim: Int,
        sink: TileSink,
    ): Boolean
}
