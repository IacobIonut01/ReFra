/*
 * SPDX-FileCopyrightText: 2023-2026 IacobIacob01
 * SPDX-License-Identifier: Apache-2.0
 */

package com.dot.gallery.core.decoder

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.net.Uri
import android.system.Os
import android.util.Size as AndroidSize
import com.awxkee.jxlcoder.JxlAnimatedImage
import com.awxkee.jxlcoder.JxlCoder
import com.awxkee.jxlcoder.PreferredColorConfig
import com.dot.gallery.core.decoder.SketchJxlDecoder.Factory.Companion.JXL_MIMETYPE
import com.dot.gallery.core.logging.printWarn
import com.github.panpf.zoomimage.subsampling.ContentImageSource
import com.github.panpf.zoomimage.subsampling.ImageInfo
import com.github.panpf.zoomimage.subsampling.ImageSource
import com.github.panpf.zoomimage.subsampling.RegionDecoder
import com.github.panpf.zoomimage.subsampling.SubsamplingImage
import com.github.panpf.zoomimage.subsampling.TileBitmap
import com.github.panpf.zoomimage.util.IntRectCompat
import okio.buffer
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.locks.ReentrantReadWriteLock
import kotlin.concurrent.read
import kotlin.concurrent.write
import kotlin.math.roundToInt

/**
 * A zoomimage [RegionDecoder] for JPEG XL images.
 *
 * Android's [android.graphics.BitmapRegionDecoder] cannot decode JXL, so without this decoder JXL
 * images fall back to the screen-resolution base painter and look blurry when zoomed.
 *
 * Two decode modes, chosen once per shared source in [SharedJxlRegion.ensureProbed]:
 *  1. **Streaming disk-tiled ([JxlTilePack])** — used for large images (> 24 MP, > 8192 px on
 *     either axis, or > 16 MiB compressed) whenever [NativeJxlDecoder] (`libjxl`) and a cache
 *     directory are available. A single bounded-memory streaming pass writes compressed tiles plus
 *     a 2048 px overview into `cacheDir/jxl_tiles/`, and subsequent tile requests decode only the
 *     overlapping tiles from disk — allowing arbitrarily large (> 16384 px / > 500 MB) JXL images
 *     to zoom to crisp 1:1 native detail without OOM.
 *  2. **In-memory full bitmap** — used for small static JXL files (or when `jxlstream` is built as
 *     a stub): decodes once at native resolution into a shared reference-counted bitmap and crops
 *     each tile from it.
 *
 * Animated JXL is rejected in [prepare] (via a cheap header probe when [NativeJxlDecoder] is
 * available) so playback is handled by the animated base painter instead.
 */
class JxlRegionDecoder(
    val subsamplingImage: SubsamplingImage,
    val imageSource: ImageSource,
    private val appContext: Context? = null,
    private val shared: SharedJxlRegion = SharedJxlRegion(imageSource, appContext),
) : RegionDecoder {

    private val cachedImageInfo: ImageInfo by lazy {
        val size = shared.originalSize() ?: AndroidSize(0, 0)
        ImageInfo(size.width, size.height, JXL_MIMETYPE)
    }

    override fun getImageInfo(): ImageInfo = cachedImageInfo

    override fun prepare() {
        shared.acquire()
    }

    override fun decodeRegion(region: IntRectCompat, sampleSize: Int): TileBitmap {
        return shared.decodeRegion(region, sampleSize)
    }

    override fun copy(): RegionDecoder {
        return JxlRegionDecoder(
            subsamplingImage = subsamplingImage,
            imageSource = imageSource,
            appContext = appContext,
            shared = shared,
        )
    }

    override fun close() {
        shared.release()
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other == null || this::class != other::class) return false
        other as JxlRegionDecoder
        if (subsamplingImage != other.subsamplingImage) return false
        if (imageSource != other.imageSource) return false
        return true
    }

    override fun hashCode(): Int {
        var result = subsamplingImage.hashCode()
        result = 31 * result + imageSource.hashCode()
        return result
    }

    override fun toString(): String {
        return "JxlRegionDecoder(subsamplingImage=$subsamplingImage, imageSource=$imageSource)"
    }

    /**
     * Reference-counted holder shared across pooled [JxlRegionDecoder] copies. Owns either the
     * disk-backed [JxlTilePack] (streaming tiled mode) or the in-memory full [Bitmap] (small-file
     * mode), and releases resources once the last copy is closed.
     */
    class SharedJxlRegion(
        private val imageSource: ImageSource,
        private val appContext: Context? = null,
    ) {
        private val rwLock = ReentrantReadWriteLock()
        private val lock = Any()
        private val cancelled = AtomicBoolean(false)

        private var refCount = 0
        private var probed = false
        private var prepared = false
        private var origWidth = 0
        private var origHeight = 0
        private var isAnimated = false
        private var fileSizeBytes = -1L

        // Mode 1: disk-backed streaming tile pack.
        private var useTiledPack = false
        private var tilePack: JxlTilePack? = null
        // Temporary local copy used only when a large non-ContentImageSource (e.g. SMB) is opened.
        private var stagedTempFile: File? = null

        // Mode 2: in-memory full bitmap for small files.
        private var smallBytes: ByteArray? = null
        private var fullBitmap: Bitmap? = null

        private fun resolveContext(): Context? =
            appContext?.applicationContext ?: (imageSource as? ContentImageSource)?.context?.applicationContext

        private fun contentUri(): Uri? = (imageSource as? ContentImageSource)?.uri

        fun originalSize(): AndroidSize? = synchronized(lock) {
            ensureProbed()
            if (origWidth > 0 && origHeight > 0) AndroidSize(origWidth, origHeight) else null
        }

        fun acquire() {
            var shouldBuildPack = false
            synchronized(lock) {
                cancelled.set(false)
                ensureProbed()
                check(!isAnimated) { "Animated JXL is not supported for subsampling" }
                check(origWidth > 0 && origHeight > 0) { "Invalid JXL: unable to read size" }
                refCount++
                if (!prepared) {
                    if (useTiledPack) {
                        shouldBuildPack = tilePack == null
                    } else {
                        ensureInMemoryBitmapLocked()
                        prepared = true
                    }
                }
            }
            if (shouldBuildPack) {
                ensureTilePackReady()
            }
        }

        fun release() = rwLock.write {
            cancelled.set(true)
            synchronized(lock) {
                refCount--
                if (refCount <= 0) {
                    tileCache.removeAll { it.owner === this }
                    runCatching { tilePack?.close() }
                    tilePack = null
                    fullBitmap?.let { if (!it.isRecycled) it.recycle() }
                    fullBitmap = null
                    smallBytes = null
                    stagedTempFile?.let { runCatching { it.delete() } }
                    stagedTempFile = null
                    refCount = 0
                    probed = false
                    prepared = false
                }
            }
        }

        /**
         * Header-only one-time probe. Reads at most a few KiB via file descriptor when possible so
         * opening a 500+ MB JXL never allocates a full-file `ByteArray`.
         */
        private fun ensureProbed() {
            if (probed) return
            probed = true

            val ctx = resolveContext()
            val uri = contentUri()

            if (ctx != null && uri != null) {
                fileSizeBytes = queryContentLength(ctx, uri)
                if (NativeJxlDecoder.isAvailable) {
                    val header = NativeJxlDecoder.probe(ctx, uri)
                    if (header != null) {
                        origWidth = header.width
                        origHeight = header.height
                        isAnimated = header.isAnimated
                        useTiledPack = JxlDecodePolicy.shouldUseTiledRegionCache(
                            origWidth, origHeight, fileSizeBytes
                        )
                        return
                    }
                }
                // Fallback when native libjxl is unavailable (stub ABI): only read small files.
                if (fileSizeBytes in 1..MAX_FALLBACK_HEAP_BYTES || fileSizeBytes <= 0L) {
                    probeFromBytesLocked(readSourceBytes())
                }
                return
            }

            // Non-content ImageSource (e.g. cloud/SMB stream): spill to a temp file when native
            // libjxl and a cache directory are available so oversized remote JXLs never blow heap.
            val cacheDir = ctx?.cacheDir
            if (NativeJxlDecoder.isAvailable && cacheDir != null) {
                val staged = stageSourceToTempFile(cacheDir)
                if (staged != null) {
                    stagedTempFile = staged
                    fileSizeBytes = staged.length()
                    val header = NativeJxlDecoder.probe(staged)
                    if (header != null) {
                        origWidth = header.width
                        origHeight = header.height
                        isAnimated = header.isAnimated
                        useTiledPack = JxlDecodePolicy.shouldUseTiledRegionCache(
                            origWidth, origHeight, fileSizeBytes
                        )
                        return
                    }
                }
            }

            probeFromBytesLocked(readSourceBytes())
        }

        private fun probeFromBytesLocked(bytes: ByteArray?) {
            if (bytes == null || bytes.isEmpty()) return
            smallBytes = bytes
            fileSizeBytes = bytes.size.toLong()
            if (NativeJxlDecoder.isAvailable) {
                val header = NativeJxlDecoder.probe(bytes)
                if (header != null) {
                    origWidth = header.width
                    origHeight = header.height
                    isAnimated = header.isAnimated
                    useTiledPack = resolveContext()?.cacheDir != null &&
                        JxlDecodePolicy.shouldUseTiledRegionCache(origWidth, origHeight, fileSizeBytes)
                    return
                }
            }
            val size = runCatching { JxlCoder.getSize(bytes) }.getOrNull() ?: return
            origWidth = size.width
            origHeight = size.height
            isAnimated = runCatching {
                val anim = JxlAnimatedImage(bytes)
                val frames = anim.numberOfFrames
                anim.close()
                frames > 1
            }.getOrDefault(false)
            useTiledPack = false
        }

        private fun ensureTilePackReady(): JxlTilePack? {
            synchronized(lock) {
                tilePack?.let { return it }
            }
            val ctx = resolveContext() ?: return null
            val cacheDir = ctx.cacheDir ?: return null
            val uri = contentUri()
            val staged = synchronized(lock) { stagedTempFile }
            val fallbackBytes = synchronized(lock) { smallBytes }
            val w = synchronized(lock) { origWidth }
            val h = synchronized(lock) { origHeight }
            val tileSize = JxlDecodePolicy.chooseTileSize(w, h)
            val identity = buildCacheIdentity(ctx, uri, staged, w, h)

            val pack = JxlTilePack.openOrBuild(
                baseCacheDir = cacheDir,
                identityKey = identity,
                isCancelled = { cancelled.get() },
            ) { sink ->
                when {
                    uri != null -> NativeJxlDecoder.streamTiles(
                        ctx, uri, tileSize, JxlTilePack.OVERVIEW_MAX_DIM, sink
                    )
                    staged != null -> NativeJxlDecoder.streamTiles(
                        staged, tileSize, JxlTilePack.OVERVIEW_MAX_DIM, sink
                    )
                    fallbackBytes != null -> NativeJxlDecoder.streamTiles(
                        fallbackBytes, tileSize, JxlTilePack.OVERVIEW_MAX_DIM, sink
                    )
                    else -> false
                }
            }

            synchronized(lock) {
                if (cancelled.get() || refCount <= 0) {
                    runCatching { pack?.close() }
                    return null
                }
                if (tilePack == null && pack != null) {
                    tilePack = pack
                    prepared = true
                } else if (pack != null && pack !== tilePack) {
                    runCatching { pack.close() }
                }
                return tilePack
            }
        }

        private fun ensureInMemoryBitmapLocked(): Bitmap {
            fullBitmap?.let { if (!it.isRecycled) return it }
            val ctx = resolveContext()
            val uri = contentUri()
            val staged = stagedTempFile

            val decoded = runCatching {
                val bytes = smallBytes ?: readSourceBytes()?.also { smallBytes = it }
                if (bytes != null) {
                    JxlCoder.decodeSampled(
                        byteArray = bytes,
                        width = origWidth,
                        height = origHeight,
                        preferredColorConfig = PreferredColorConfig.RGBA_8888,
                    )
                } else null
            }.getOrNull() ?: run {
                // Fallback to libjxl (e.g. if JxlCoder rejected the bitstream).
                when {
                    ctx != null && uri != null -> NativeJxlDecoder.decodeSampled(ctx, uri, origWidth, origHeight)
                    staged != null -> NativeJxlDecoder.decodeSampled(staged, origWidth, origHeight)
                    smallBytes != null -> NativeJxlDecoder.decodeSampled(smallBytes!!, origWidth, origHeight)
                    else -> null
                }
            } ?: throw IllegalStateException("Unable to decode JXL image for subsampling")

            fullBitmap = decoded
            // Compressed bytes are no longer needed once the full bitmap is materialized.
            smallBytes = null
            return decoded
        }

        fun decodeRegion(region: IntRectCompat, sampleSize: Int): Bitmap = rwLock.read {
            val tiled = synchronized(lock) {
                ensureProbed()
                check(!isAnimated) { "Animated JXL is not supported for subsampling" }
                useTiledPack
            }
            if (tiled) {
                val pack = ensureTilePackReady()
                    ?: throw IllegalStateException("Unable to build JXL tile cache for subsampling")
                decodeRegionFromPack(pack, region, sampleSize)
            } else {
                synchronized(lock) {
                    val full = ensureInMemoryBitmapLocked()
                    cropFromBitmap(full, region, sampleSize, origWidth, origHeight)
                }
            }
        }

        private fun decodeRegionFromPack(
            pack: JxlTilePack,
            region: IntRectCompat,
            sampleSize: Int,
        ): Bitmap {
            val step = sampleSize.coerceAtLeast(1)
            val left = region.left.coerceIn(0, pack.width)
            val top = region.top.coerceIn(0, pack.height)
            val right = region.right.coerceIn(left, pack.width)
            val bottom = region.bottom.coerceIn(top, pack.height)
            val targetSize = JxlDecodePolicy.regionTileSize(
                region.left, region.top, region.right, region.bottom, step, pack.width, pack.height
            )

            // Fast path for zoomed-out tiles: if the 2048 px overview has >= requested density,
            // crop straight from it in < 1 ms instead of reading dozens of full-res tiles.
            val overview = pack.getOverview()
            if (overview != null && !overview.isRecycled && overview.width > 0 && overview.height > 0) {
                val overviewStepX = pack.width.toFloat() / overview.width
                val overviewStepY = pack.height.toFloat() / overview.height
                if (step >= maxOf(overviewStepX, overviewStepY) * 0.9f) {
                    return cropScaledOverview(overview, left, top, right, bottom, targetSize.width, targetSize.height, pack.width, pack.height)
                }
            }

            val out = Bitmap.createBitmap(targetSize.width, targetSize.height, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(out)
            val paint = Paint(Paint.FILTER_BITMAP_FLAG)

            // Use power-of-two inSampleSize when decoding JPEG/WebP tiles for mid-zoom steps.
            var tileSample = 1
            while (tileSample * 2 <= step && tileSample < 4) tileSample *= 2

            val ts = pack.tileSize
            val c0 = (left / ts).coerceIn(0, pack.cols - 1)
            val c1 = ((right - 1).coerceAtLeast(left) / ts).coerceIn(c0, pack.cols - 1)
            val r0 = (top / ts).coerceIn(0, pack.rows - 1)
            val r1 = ((bottom - 1).coerceAtLeast(top) / ts).coerceIn(r0, pack.rows - 1)

            for (ty in r0..r1) {
                val tileTop = ty * ts
                val tileFullH = minOf(ts, pack.height - tileTop)
                for (tx in c0..c1) {
                    val tileLeft = tx * ts
                    val tileFullW = minOf(ts, pack.width - tileLeft)
                    val tileBmp = loadPackTile(pack, tx, ty, tileSample) ?: continue
                    if (tileBmp.isRecycled || tileBmp.width <= 0 || tileBmp.height <= 0) continue

                    val ix0 = maxOf(left, tileLeft)
                    val iy0 = maxOf(top, tileTop)
                    val ix1 = minOf(right, tileLeft + tileFullW)
                    val iy1 = minOf(bottom, tileTop + tileFullH)
                    if (ix1 <= ix0 || iy1 <= iy0) continue

                    val sx = tileBmp.width.toFloat() / tileFullW
                    val sy = tileBmp.height.toFloat() / tileFullH
                    val srcRect = Rect(
                        ((ix0 - tileLeft) * sx).roundToInt().coerceIn(0, tileBmp.width - 1),
                        ((iy0 - tileTop) * sy).roundToInt().coerceIn(0, tileBmp.height - 1),
                        ((ix1 - tileLeft) * sx).roundToInt().coerceIn(1, tileBmp.width),
                        ((iy1 - tileTop) * sy).roundToInt().coerceIn(1, tileBmp.height),
                    )
                    val dstRect = RectF(
                        (ix0 - left).toFloat() / step,
                        (iy0 - top).toFloat() / step,
                        (ix1 - left).toFloat() / step,
                        (iy1 - top).toFloat() / step,
                    )
                    canvas.drawBitmap(tileBmp, srcRect, dstRect, paint)
                }
            }
            return out
        }

        private fun loadPackTile(pack: JxlTilePack, tx: Int, ty: Int, tileSample: Int): Bitmap? {
            val key = TileCacheKey(this, tx, ty, tileSample)
            tileCache.get(key)?.takeIf { !it.isRecycled }?.let { return it }
            val decoded = pack.decodeTile(tx, ty, tileSample) ?: return null
            tileCache.put(key, decoded)
            return decoded
        }

        private fun cropScaledOverview(
            overview: Bitmap,
            left: Int,
            top: Int,
            right: Int,
            bottom: Int,
            targetW: Int,
            targetH: Int,
            fullW: Int,
            fullH: Int,
        ): Bitmap {
            val sx = overview.width.toFloat() / fullW
            val sy = overview.height.toFloat() / fullH
            val ol = (left * sx).roundToInt().coerceIn(0, overview.width - 1)
            val ot = (top * sy).roundToInt().coerceIn(0, overview.height - 1)
            val or = (right * sx).roundToInt().coerceIn(ol + 1, overview.width)
            val ob = (bottom * sy).roundToInt().coerceIn(ot + 1, overview.height)

            val out = Bitmap.createBitmap(targetW, targetH, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(out)
            val paint = Paint(Paint.FILTER_BITMAP_FLAG)
            canvas.drawBitmap(
                overview,
                Rect(ol, ot, or, ob),
                Rect(0, 0, targetW, targetH),
                paint,
            )
            return out
        }

        private fun cropFromBitmap(
            full: Bitmap,
            region: IntRectCompat,
            sampleSize: Int,
            fullW: Int,
            fullH: Int,
        ): Bitmap {
            val left = region.left.coerceIn(0, full.width)
            val top = region.top.coerceIn(0, full.height)
            val right = region.right.coerceIn(left, full.width)
            val bottom = region.bottom.coerceIn(top, full.height)
            val width = (right - left).coerceAtLeast(1)
            val height = (bottom - top).coerceAtLeast(1)
            val target = JxlDecodePolicy.regionTileSize(
                region.left, region.top, region.right, region.bottom, sampleSize, fullW, fullH
            )

            val regionBitmap = Bitmap.createBitmap(full, left, top, width, height)
            if (regionBitmap.width == target.width && regionBitmap.height == target.height) {
                return if (regionBitmap === full) {
                    full.copy(Bitmap.Config.ARGB_8888, false)
                } else {
                    regionBitmap
                }
            }
            val scaled = Bitmap.createScaledBitmap(regionBitmap, target.width, target.height, true)
            if (regionBitmap !== full && regionBitmap !== scaled) {
                regionBitmap.recycle()
            }
            return scaled
        }

        private fun queryContentLength(ctx: Context, uri: Uri): Long {
            runCatching {
                ctx.contentResolver.openFileDescriptor(uri, "r")?.use { pfd ->
                    val st = Os.fstat(pfd.fileDescriptor)
                    if (st.st_size > 0L) return st.st_size
                }
            }
            return runCatching {
                ctx.contentResolver.openAssetFileDescriptor(uri, "r")?.use { it.declaredLength }
            }.getOrNull() ?: -1L
        }

        private fun buildCacheIdentity(
            ctx: Context,
            uri: Uri?,
            staged: File?,
            w: Int,
            h: Int,
        ): String {
            if (uri != null) {
                return JxlTilePack.identityForUri(ctx, uri, fileSizeBytes)
            }
            if (staged != null) {
                return "jxl-v1:${imageSource.key}:${staged.length()}:${w}x$h"
            }
            return "jxl-v1:${imageSource.key}:$fileSizeBytes:${w}x$h"
        }

        private fun stageSourceToTempFile(cacheDir: File): File? = runCatching {
            val dir = JxlTilePack.cacheDir(cacheDir)
            val tmp = File.createTempFile("jxl_src_", ".tmp", dir)
            try {
                imageSource.openSource().buffer().use { src ->
                    FileOutputStream(tmp).use { out ->
                        val buf = ByteArray(128 * 1024)
                        while (true) {
                            val n = src.read(buf)
                            if (n < 0) break
                            out.write(buf, 0, n)
                        }
                    }
                }
                tmp
            } catch (t: Throwable) {
                runCatching { tmp.delete() }
                throw t
            }
        }.onFailure {
            printWarn(TAG, "failed staging JXL source to temp file: ${it.message}")
        }.getOrNull()

        private fun readSourceBytes(): ByteArray? = runCatching {
            imageSource.openSource().buffer().use { it.readByteArray() }
        }.onFailure {
            printWarn(TAG, "failed reading JXL source bytes: ${it.message}")
        }.getOrNull()
    }

    class Factory(private val context: Context? = null) : RegionDecoder.Factory {

        private val appContext: Context? = context?.applicationContext

        override suspend fun accept(subsamplingImage: SubsamplingImage): Boolean = true

        override fun checkSupport(mimeType: String): Boolean? = when (mimeType) {
            JXL_MIMETYPE -> true
            else -> null
        }

        override suspend fun create(
            subsamplingImage: SubsamplingImage,
            imageSource: ImageSource,
        ): JxlRegionDecoder = JxlRegionDecoder(
            subsamplingImage = subsamplingImage,
            imageSource = imageSource,
            appContext = appContext,
        )

        override fun equals(other: Any?): Boolean {
            if (this === other) return true
            return other != null && this::class == other::class
        }

        override fun hashCode(): Int {
            return this::class.hashCode()
        }

        override fun toString(): String {
            return "JxlRegionDecoder"
        }
    }

    companion object {
        private const val TAG = "decode.jxl.region"
        private const val MIB = 1L shl 20

        /** Upper cap on reading a JXL into Java heap when the native streaming library is absent. */
        private const val MAX_FALLBACK_HEAP_BYTES = 128L * MIB

        private data class TileCacheKey(
            val owner: SharedJxlRegion,
            val tx: Int,
            val ty: Int,
            val sample: Int,
        )

        /** Bounded process-wide LRU cache of decoded JXL tiles (at most 1/4 heap, clamped 32–128 MiB). */
        private val TILE_CACHE_BUDGET_BYTES =
            (Runtime.getRuntime().maxMemory() / 4).coerceIn(32 * MIB, 128 * MIB)

        private val tileCache = ByteBudgetLruCache<TileCacheKey, Bitmap>(
            budgetBytes = TILE_CACHE_BUDGET_BYTES,
            sizeOf = { it.allocationByteCount.toLong() },
        )
    }
}
