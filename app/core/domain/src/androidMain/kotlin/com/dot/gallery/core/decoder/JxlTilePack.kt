/*
 * SPDX-FileCopyrightText: 2023-2026 IacobIacob01
 * SPDX-License-Identifier: Apache-2.0
 */

package com.dot.gallery.core.decoder

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Build
import com.dot.gallery.core.logging.printWarn
import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.channels.FileChannel
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap

/**
 * Disk-backed random-access tile pack (`.jtp`) built in a single streaming pass over a large
 * JPEG XL file via [NativeJxlDecoder].
 *
 * Binary layout (big-endian):
 *  - Header (48 bytes):
 *      - `0..3`   magic `"JXLT"`
 *      - `4..7`   version (`1`)
 *      - `8..11`  image width
 *      - `12..15` image height
 *      - `16..19` tile edge size (`256` or `512`)
 *      - `20..23` tile columns (`cols`)
 *      - `24..27` tile rows (`rows`)
 *      - `28..31` flags (`bit 0 = hasAlpha`)
 *      - `32..39` overview blob offset (`Long`, 0 if absent)
 *      - `40..43` overview blob length (`Int`)
 *      - `44..47` reserved (`0`)
 *  - Index table (`cols * rows * 12` bytes):
 *      - For tile index `ty * cols + tx`: `(offset: Long, length: Int)`
 *  - Payload:
 *      - Compressed tile blobs (JPEG Q95 when opaque; WebP lossy Q94 / PNG when alpha)
 *      - Compressed overview blob (~2048 px long edge)
 *
 * Tile reads use positional `FileChannel.read(buf, offset)` (`pread`), so multiple zoomimage
 * worker threads can decode tiles concurrently without blocking each other.
 */
class JxlTilePack private constructor(
    val file: File,
    val width: Int,
    val height: Int,
    val tileSize: Int,
    val cols: Int,
    val rows: Int,
    val hasAlpha: Boolean,
    private val overviewOffset: Long,
    private val overviewLength: Int,
    private val offsets: LongArray,
    private val lengths: IntArray,
    private val raf: RandomAccessFile,
    private val channel: FileChannel,
) : Closeable {

    private val overviewLock = Any()
    private var overviewBitmap: Bitmap? = null
    private var overviewLoaded = false

    /** Decodes tile `(tx, ty)` at the given [inSampleSize] (power-of-two downscale). */
    fun decodeTile(tx: Int, ty: Int, inSampleSize: Int = 1): Bitmap? {
        if (tx !in 0 until cols || ty !in 0 until rows) return null
        val idx = ty * cols + tx
        val offset = offsets[idx]
        val length = lengths[idx]
        if (offset <= 0L || length <= 0) return null
        val blob = readBlob(offset, length) ?: return null
        val opts = BitmapFactory.Options().apply {
            this.inSampleSize = inSampleSize.coerceAtLeast(1)
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        return runCatching { BitmapFactory.decodeByteArray(blob, 0, blob.size, opts) }.getOrNull()
    }

    /** Lazily decodes and retains the ~2048 px overview bitmap for fast zoomed-out tile crops. */
    fun getOverview(): Bitmap? = synchronized(overviewLock) {
        if (overviewLoaded) return overviewBitmap
        overviewLoaded = true
        if (overviewOffset <= 0L || overviewLength <= 0) return null
        val blob = readBlob(overviewOffset, overviewLength) ?: return null
        val opts = BitmapFactory.Options().apply { inPreferredConfig = Bitmap.Config.ARGB_8888 }
        overviewBitmap = runCatching {
            BitmapFactory.decodeByteArray(blob, 0, blob.size, opts)
        }.getOrNull()
        overviewBitmap
    }

    private fun readBlob(offset: Long, length: Int): ByteArray? {
        val data = ByteArray(length)
        val buf = ByteBuffer.wrap(data)
        var pos = offset
        while (buf.hasRemaining()) {
            val n = runCatching { channel.read(buf, pos) }.getOrDefault(-1)
            if (n <= 0) return null
            pos += n
        }
        return data
    }

    override fun close() {
        synchronized(overviewLock) {
            overviewBitmap?.let { if (!it.isRecycled) it.recycle() }
            overviewBitmap = null
            overviewLoaded = false
        }
        runCatching { channel.close() }
        runCatching { raf.close() }
    }

    companion object {
        private const val TAG = "decode.jxl.pack"
        private const val MAGIC = 0x4A584C54 // "JXLT"
        private const val VERSION = 1
        private const val HEADER_BYTES = 48
        private const val INDEX_ENTRY_BYTES = 12
        private const val CACHE_DIR_NAME = "jxl_tiles"
        private const val MAX_CACHE_BYTES = 256L * 1024 * 1024
        const val OVERVIEW_MAX_DIM = 2048
        private const val JPEG_TILE_QUALITY = 95
        private const val WEBP_TILE_QUALITY = 94

        /** Per-cache-key locks to prevent redundant concurrent builds of the same image. */
        private val buildLocks = ConcurrentHashMap<String, Any>()

        fun cacheDir(baseCacheDir: File): File = File(baseCacheDir, CACHE_DIR_NAME).apply { mkdirs() }

        /**
         * Stable identity key for a local file or content URI. Prefers POSIX `(st_dev, st_ino,
         * st_mtime, st_size)` when `fstat` succeeds so the same physical file hits the same pack
         * regardless of whether it was opened via `external`, `external_primary`, or `file://`.
         */
        fun identityForUri(context: android.content.Context, uri: android.net.Uri, fallbackSize: Long): String {
            val stat = runCatching {
                context.contentResolver.openFileDescriptor(uri, "r")?.use {
                    android.system.Os.fstat(it.fileDescriptor)
                }
            }.getOrNull()
            if (stat != null && stat.st_size > 0L && stat.st_ino > 0L) {
                return "jxl-v1:ino:${stat.st_dev}:${stat.st_ino}:${stat.st_mtime}:${stat.st_size}"
            }
            return "jxl-v1:uri:$uri:$fallbackSize"
        }

        fun identityForFile(file: File): String {
            val stat = runCatching { android.system.Os.stat(file.absolutePath) }.getOrNull()
            if (stat != null && stat.st_size > 0L && stat.st_ino > 0L) {
                return "jxl-v1:ino:${stat.st_dev}:${stat.st_ino}:${stat.st_mtime}:${stat.st_size}"
            }
            return "jxl-v1:file:${file.absolutePath}:${file.lastModified()}:${file.length()}"
        }

        /**
         * Fast-path overview lookup: if a valid tile pack already exists on disk for [identityKey]
         * and its overview covers at least `(minW, minH)`, returns a fresh copy/bitmap in < 5 ms
         * without re-decoding the source JXL.
         */
        fun readCachedOverview(baseCacheDir: File, identityKey: String): Bitmap? {
            val file = cacheFileForKey(baseCacheDir, identityKey)
            if (!file.isFile) return null
            val pack = open(file) ?: return null
            return try {
                val ov = pack.getOverview() ?: return null
                // Copy before close() recycles the pack's owned overview bitmap.
                ov.copy(Bitmap.Config.ARGB_8888, false)
            } finally {
                pack.close()
            }
        }

        fun cacheFileForKey(baseCacheDir: File, identityKey: String): File {
            val digest = MessageDigest.getInstance("SHA-256")
                .digest(identityKey.toByteArray(Charsets.UTF_8))
                .joinToString("") { "%02x".format(it) }
                .take(32)
            return File(cacheDir(baseCacheDir), "$digest.jtp")
        }

        /**
         * Opens an existing valid tile pack for [identityKey], or builds one atomically via
         * [streamInto] under a per-key single-flight lock.
         */
        fun openOrBuild(
            baseCacheDir: File,
            identityKey: String,
            isCancelled: () -> Boolean,
            streamInto: (NativeJxlDecoder.TileSink) -> Boolean,
        ): JxlTilePack? {
            val target = cacheFileForKey(baseCacheDir, identityKey)
            open(target)?.let {
                // Touch mtime so LRU eviction keeps recently viewed packs.
                target.setLastModified(System.currentTimeMillis())
                return it
            }

            val lock = buildLocks.computeIfAbsent(identityKey) { Any() }
            synchronized(lock) {
                try {
                    open(target)?.let {
                        target.setLastModified(System.currentTimeMillis())
                        return it
                    }
                    if (isCancelled()) return null
                    if (!buildAtomic(target, isCancelled, streamInto)) {
                        return null
                    }
                    evictIfNeeded(cacheDir(baseCacheDir), keepFile = target)
                    return open(target)
                } finally {
                    buildLocks.remove(identityKey, lock)
                }
            }
        }

        /** Opens and validates an existing `.jtp` file, returning null if missing or corrupt. */
        fun open(file: File): JxlTilePack? {
            if (!file.isFile || file.length() < HEADER_BYTES) return null
            var raf: RandomAccessFile? = null
            return try {
                raf = RandomAccessFile(file, "r")
                val channel = raf.channel
                val fileSize = channel.size()
                val headerBuf = ByteBuffer.allocate(HEADER_BYTES).order(ByteOrder.BIG_ENDIAN)
                if (readFully(channel, headerBuf, 0L) != HEADER_BYTES) {
                    raf.close()
                    return null
                }
                headerBuf.flip()
                val magic = headerBuf.int
                val version = headerBuf.int
                val width = headerBuf.int
                val height = headerBuf.int
                val tileSize = headerBuf.int
                val cols = headerBuf.int
                val rows = headerBuf.int
                val flags = headerBuf.int
                val ovOffset = headerBuf.long
                val ovLength = headerBuf.int
                headerBuf.int // reserved

                val tileCountLong = cols.toLong() * rows.toLong()
                if (magic != MAGIC || version != VERSION ||
                    width <= 0 || height <= 0 || tileSize <= 0 ||
                    cols <= 0 || rows <= 0 || tileCountLong > 1_000_000L
                ) {
                    raf.close()
                    return null
                }
                val tileCount = tileCountLong.toInt()
                val indexBytes = tileCount * INDEX_ENTRY_BYTES
                if (HEADER_BYTES.toLong() + indexBytes > fileSize) {
                    raf.close()
                    return null
                }
                val indexBuf = ByteBuffer.allocate(indexBytes).order(ByteOrder.BIG_ENDIAN)
                if (readFully(channel, indexBuf, HEADER_BYTES.toLong()) != indexBytes) {
                    raf.close()
                    return null
                }
                indexBuf.flip()
                val offsets = LongArray(tileCount)
                val lengths = IntArray(tileCount)
                for (i in 0 until tileCount) {
                    val off = indexBuf.long
                    val len = indexBuf.int
                    if (off < 0L || len < 0 || off + len > fileSize) {
                        raf.close()
                        return null
                    }
                    offsets[i] = off
                    lengths[i] = len
                }
                if (ovOffset < 0L || ovLength < 0 || ovOffset + ovLength > fileSize) {
                    raf.close()
                    return null
                }

                JxlTilePack(
                    file = file,
                    width = width,
                    height = height,
                    tileSize = tileSize,
                    cols = cols,
                    rows = rows,
                    hasAlpha = (flags and 1) != 0,
                    overviewOffset = ovOffset,
                    overviewLength = ovLength,
                    offsets = offsets,
                    lengths = lengths,
                    raf = raf,
                    channel = channel,
                )
            } catch (t: Throwable) {
                runCatching { raf?.close() }
                printWarn(TAG, "corrupt tile pack ${file.name}; removing: ${t.message}")
                runCatching { file.delete() }
                null
            }
        }

        private fun buildAtomic(
            target: File,
            isCancelled: () -> Boolean,
            streamInto: (NativeJxlDecoder.TileSink) -> Boolean,
        ): Boolean {
            target.parentFile?.mkdirs()
            val tmp = File(target.parentFile, "${target.name}.${Thread.currentThread().id}.tmp")
            var raf: RandomAccessFile? = null
            var ok = false
            try {
                raf = RandomAccessFile(tmp, "rw")
                raf.setLength(0L)
                val sink = PackWriterSink(raf, isCancelled)
                ok = streamInto(sink) && sink.finalizeHeader()
                raf.fd.sync()
                raf.close()
                raf = null
                if (ok) {
                    if (target.exists()) target.delete()
                    if (!tmp.renameTo(target)) {
                        // Rename can fail across mount/race; clean up gracefully.
                        ok = false
                    }
                }
            } catch (t: Throwable) {
                printWarn(TAG, "failed building JXL tile pack: ${t.message}")
                ok = false
            } finally {
                runCatching { raf?.close() }
                if (!ok) runCatching { tmp.delete() }
            }
            return ok
        }

        /** Evicts oldest `.jtp` packs (and stray `.tmp` files) to stay within [MAX_CACHE_BYTES]. */
        fun evictIfNeeded(dir: File, keepFile: File? = null, maxBytes: Long = MAX_CACHE_BYTES) {
            val files = dir.listFiles() ?: return
            val packs = ArrayList<File>()
            var totalBytes = 0L
            for (f in files) {
                if (!f.isFile) continue
                if (f.name.endsWith(".tmp")) {
                    // Clean up stale temp files older than 5 minutes.
                    if (System.currentTimeMillis() - f.lastModified() > 5 * 60_000L) {
                        runCatching { f.delete() }
                    }
                    continue
                }
                if (f.name.endsWith(".jtp")) {
                    packs.add(f)
                    totalBytes += f.length()
                }
            }
            if (totalBytes <= maxBytes) return
            packs.sortBy { it.lastModified() }
            for (f in packs) {
                if (totalBytes <= maxBytes) break
                if (keepFile != null && f == keepFile) continue
                val len = f.length()
                if (runCatching { f.delete() }.getOrDefault(false)) {
                    totalBytes -= len
                }
            }
        }

        private fun readFully(channel: FileChannel, dst: ByteBuffer, offset: Long): Int {
            var pos = offset
            var total = 0
            while (dst.hasRemaining()) {
                val n = channel.read(dst, pos)
                if (n <= 0) break
                pos += n
                total += n
            }
            return total
        }

        private class PackWriterSink(
            private val raf: RandomAccessFile,
            private val cancelledCheck: () -> Boolean,
        ) : NativeJxlDecoder.TileSink {

            private var width = 0
            private var height = 0
            private var tileSize = 512
            private var cols = 0
            private var rows = 0
            private var hasAlpha = false
            private var offsets = LongArray(0)
            private var lengths = IntArray(0)
            private var writeOffset = 0L
            private var overviewOffset = 0L
            private var overviewLength = 0
            private var headerInitialized = false
            private val compressBuf = ByteArrayOutputStream(64 * 1024)

            override fun onHeader(width: Int, height: Int, tileSize: Int, cols: Int, hasAlpha: Boolean) {
                this.width = width
                this.height = height
                this.tileSize = tileSize
                this.cols = cols
                this.rows = (height + tileSize - 1) / tileSize
                this.hasAlpha = hasAlpha
                val count = cols * rows
                offsets = LongArray(count)
                lengths = IntArray(count)
                writeOffset = HEADER_BYTES.toLong() + count.toLong() * INDEX_ENTRY_BYTES
                raf.seek(writeOffset)
                headerInitialized = true
            }

            override fun onTile(tx: Int, ty: Int, width: Int, height: Int, bitmap: Bitmap) {
                if (!headerInitialized || tx !in 0 until cols || ty !in 0 until rows) return
                val encoded = compressBitmap(bitmap, hasAlpha) ?: return
                val idx = ty * cols + tx
                offsets[idx] = writeOffset
                lengths[idx] = encoded.size
                raf.write(encoded)
                writeOffset += encoded.size
            }

            override fun onOverview(bitmap: Bitmap) {
                try {
                    if (!headerInitialized) return
                    val encoded = compressBitmap(bitmap, hasAlpha) ?: return
                    overviewOffset = writeOffset
                    overviewLength = encoded.size
                    raf.write(encoded)
                    writeOffset += encoded.size
                } finally {
                    if (!bitmap.isRecycled) bitmap.recycle()
                }
            }

            override fun isCancelled(): Boolean = cancelledCheck()

            fun finalizeHeader(): Boolean {
                if (!headerInitialized || width <= 0 || height <= 0) return false
                val header = ByteBuffer.allocate(HEADER_BYTES).order(ByteOrder.BIG_ENDIAN).apply {
                    putInt(MAGIC)
                    putInt(VERSION)
                    putInt(width)
                    putInt(height)
                    putInt(tileSize)
                    putInt(cols)
                    putInt(rows)
                    putInt(if (hasAlpha) 1 else 0)
                    putLong(overviewOffset)
                    putInt(overviewLength)
                    putInt(0)
                }
                val index = ByteBuffer.allocate(offsets.size * INDEX_ENTRY_BYTES)
                    .order(ByteOrder.BIG_ENDIAN)
                for (i in offsets.indices) {
                    index.putLong(offsets[i])
                    index.putInt(lengths[i])
                }
                raf.seek(0L)
                raf.write(header.array())
                raf.write(index.array())
                return true
            }

            private fun compressBitmap(bitmap: Bitmap, alpha: Boolean): ByteArray? {
                compressBuf.reset()
                val ok = if (!alpha) {
                    bitmap.compress(Bitmap.CompressFormat.JPEG, JPEG_TILE_QUALITY, compressBuf)
                } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    bitmap.compress(Bitmap.CompressFormat.WEBP_LOSSY, WEBP_TILE_QUALITY, compressBuf)
                } else {
                    bitmap.compress(Bitmap.CompressFormat.PNG, 100, compressBuf)
                }
                return if (ok) compressBuf.toByteArray() else null
            }
        }
    }
}
