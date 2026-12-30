/*
 * SPDX-FileCopyrightText: 2023-2026 IacobIacob01
 * SPDX-License-Identifier: Apache-2.0
 */

package com.dot.gallery.core.decoder.glide

import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import android.provider.MediaStore
import com.bumptech.glide.Priority
import com.bumptech.glide.load.DataSource
import com.bumptech.glide.load.Options
import com.bumptech.glide.load.data.DataFetcher
import com.bumptech.glide.load.data.DataFetcher.DataCallback
import com.bumptech.glide.load.model.ModelLoader
import com.bumptech.glide.load.model.ModelLoader.LoadData
import com.bumptech.glide.load.model.ModelLoaderFactory
import com.bumptech.glide.load.model.MultiModelLoaderFactory
import com.bumptech.glide.signature.ObjectKey
import com.dot.gallery.core.logging.printWarn
import java.io.IOException
import java.io.InputStream

/**
 * Hands a deferred HEIF request back to the HEIF decoders when the platform thumbnail did not
 * serve it.
 *
 * [HeifMimeInputStreamDecoder] and [SandboxedHeifMimeDecoder] return `null` for grid-sized,
 * platform-decodable `content://media` HEIF so that [MediaStoreThumbnailModelLoader] serves the
 * platform's cached thumbnail ([shouldDeferHeifToPlatformThumbnail]). That fetcher still declines a
 * thumbnail a centre crop would stretch, and one the platform fails to make. A 2-column cell on a
 * 1080 px wide phone asks for about 538 px, while the cached thumbnail of a 4:3 photo is 405 px on
 * its short edge. Glide then moved on to its built-in `UriLoader` and `Downsampler`, a BitmapFactory
 * decode that no other HEIF request uses, and Samsung 64 MP HEIC came out as black blocks and
 * misplaced slices (#1644).
 *
 * Registered so Glide tries it right after [MediaStoreThumbnailModelLoader]. It reopens exactly the
 * HEIF requests the MIME decoders deferred (same [heifDefersToPlatformThumbnail] decision) as a
 * [MimeInputStream] marked [MimeInputStream.platformThumbnailDeclined], which they decode through
 * `HeifDecodeEngine` (or the sandbox) instead of deferring again. Every other request fails fast
 * and falls through unchanged.
 */
class HeifThumbnailFallbackModelLoader(
    private val context: Context,
) : ModelLoader<Uri, MimeInputStream> {

    override fun handles(model: Uri): Boolean =
        model.scheme == ContentResolver.SCHEME_CONTENT && model.authority == MediaStore.AUTHORITY

    override fun buildLoadData(
        model: Uri,
        width: Int,
        height: Int,
        options: Options,
    ): LoadData<MimeInputStream>? {
        // No I/O here: Glide builds LoadData before every cache lookup. Requests outside the
        // MediaStore loader's sizes were never deferred, so there is nothing to reclaim.
        if (!MediaStoreThumbnailModelLoader.coversSize(width, height)) return null
        return LoadData(
            ObjectKey("heif-thumb-fallback-v1:$model"),
            HeifThumbnailFallbackFetcher(context, model, width, height),
        )
    }

    private class HeifThumbnailFallbackFetcher(
        private val context: Context,
        private val uri: Uri,
        private val width: Int,
        private val height: Int,
    ) : DataFetcher<MimeInputStream> {

        private var stream: InputStream? = null

        override fun loadData(priority: Priority, callback: DataCallback<in MimeInputStream>) {
            try {
                val resolver = context.contentResolver
                val mime = resolver.getType(uri)
                // Classification is memoized, so this repeats the MIME decoder's decision for free.
                if (!HeifMime.isHeifMime(mime) || !heifDefersToPlatformThumbnail(resolver, uri, width, height)) {
                    callback.onLoadFailed(IOException("No deferred HEIF request for $uri"))
                    return
                }
                val s = resolver.openInputStream(uri)
                if (s == null) {
                    callback.onLoadFailed(IOException("Null InputStream for $uri"))
                    return
                }
                stream = s
                callback.onDataReady(
                    MimeInputStream(s, mime, uri, context, platformThumbnailDeclined = true)
                )
            } catch (e: Exception) {
                printWarn(
                    "decode.heif",
                    "thumbnail fallback stream failed",
                    ctx = mapOf("uri" to uri.toString(), "error" to e.toString()),
                )
                callback.onLoadFailed(e)
            }
        }

        override fun cleanup() {
            stream?.close()
        }

        override fun cancel() {
            // Nothing to interrupt: the stream is only opened, never read, here.
        }

        override fun getDataClass(): Class<MimeInputStream> = MimeInputStream::class.java

        override fun getDataSource(): DataSource = DataSource.LOCAL
    }

    class Factory(private val context: Context) : ModelLoaderFactory<Uri, MimeInputStream> {
        override fun build(multiFactory: MultiModelLoaderFactory): ModelLoader<Uri, MimeInputStream> =
            HeifThumbnailFallbackModelLoader(context.applicationContext)

        override fun teardown() {}
    }
}
