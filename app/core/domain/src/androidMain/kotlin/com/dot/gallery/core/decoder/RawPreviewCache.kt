/*
 * SPDX-FileCopyrightText: 2023-2026 IacobIacob01
 * SPDX-License-Identifier: Apache-2.0
 */

package com.dot.gallery.core.decoder

import android.content.Context
import android.net.Uri
import android.util.LruCache
import com.dot.gallery.core.image.thumbnail.ThumbnailSingleFlight
import com.dot.gallery.core.logging.printDebug
import com.dot.gallery.core.logging.printWarn
import java.io.File

/**
 * Process-wide, memory-only cache of the extracted embedded JPEGs of camera RAW files, keyed by file
 * identity (path or content URI with mtime and size). Each file is read once per process while it stays
 * cached, so the viewer's preview, screen-size base and zoom tiles share one read.
 */
class RawPreviewCache(private val maxBytes: Int) {

    private class Slot(val preview: RawPreview?)

    private val cache = object : LruCache<String, Slot>(maxBytes) {
        override fun sizeOf(key: String, value: Slot): Int = maxOf(1, value.preview?.byteCount ?: 1)
    }

    private val singleFlight = ThumbnailSingleFlight()

    /**
     * The cached preview for [identity], extracting it from one [read] when missing. Concurrent callers
     * for the same identity share one read. Null means the file has no decodable embedded JPEG (also
     * cached). Exceptions from [read] propagate and nothing is cached.
     */
    fun get(identity: String, read: () -> ByteArray): RawPreview? {
        cache.get(identity)?.let { return it.preview }
        return singleFlight.run(identity) {
            cache.get(identity)?.let { return@run it.preview }
            val started = System.nanoTime()
            val bytes = read()
            val preview = RawPreview.extract(bytes)
            val size = preview?.byteCount ?: 0
            val stored = preview == null || size <= maxBytes / 2
            if (stored) cache.put(identity, Slot(preview))
            printDebug(
                "decode.raw",
                "preview extracted file=${bytes.size / 1024} KB entry=${size / 1024} KB " +
                    "jpegs=${preview?.jpegs?.size ?: 0} stored=$stored ms=${(System.nanoTime() - started) / 1_000_000}",
            )
            preview
        }
    }

    companion object {

        val shared: RawPreviewCache by lazy {
            RawPreviewCache((Runtime.getRuntime().maxMemory() / 16).coerceIn(8L * 1024 * 1024, 32L * 1024 * 1024).toInt())
        }

        /**
         * Identity of a content URI: its URI plus the MediaStore modification time and size. Null when the
         * URI cannot be read or is empty. Never copies the content into a cache file.
         */
        fun identity(context: Context, uri: Uri): String? {
            if (uri.scheme == "file") return uri.path?.let { identity(File(it)) }
            return try {
                context.contentResolver.openFileDescriptor(uri, "r")?.use { pfd ->
                    val stat = android.system.Os.fstat(pfd.fileDescriptor)
                    if (stat.st_size <= 0) null else "$uri|${stat.st_mtime}|${stat.st_size}"
                }
            } catch (e: Exception) {
                printWarn("decode.raw", "RAW preview identity unavailable: ${e.message}", ctx = mapOf("uri" to uri.toString()))
                null
            }
        }

        /** Identity of a local file: its path, modification time and length. Null when it is not a file. */
        fun identity(file: File): String? =
            if (file.isFile) "${file.absolutePath}|${file.lastModified()}|${file.length()}" else null
    }
}
