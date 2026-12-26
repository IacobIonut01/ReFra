/*
 * SPDX-FileCopyrightText: 2023-2026 IacobIacob01
 * SPDX-License-Identifier: Apache-2.0
 */

package com.dot.gallery.core.decoder.glide

import android.content.ContentResolver
import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.provider.MediaStore
import com.bumptech.glide.Priority
import com.bumptech.glide.load.DataSource
import com.bumptech.glide.load.Options
import com.bumptech.glide.load.data.DataFetcher
import com.bumptech.glide.load.model.ModelLoader
import com.bumptech.glide.load.model.ModelLoaderFactory
import com.bumptech.glide.load.model.MultiModelLoaderFactory
import com.bumptech.glide.signature.ObjectKey
import com.dot.gallery.core.decoder.media3VideoFrame
import com.dot.gallery.core.logging.printError
import java.io.IOException
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Last-resort video thumbnail loader for MediaStore videos that the platform thumbnailer and
 * MediaMetadataRetriever cannot read (for example a container that was indexed with no duration).
 * Registered with `append`, so it only runs after every other Uri to Bitmap loader has failed.
 * The frame comes from Media3, which parses those containers, and is scaled to cover the request.
 */
class VideoFrameFallbackModelLoader(private val context: Context) : ModelLoader<Uri, Bitmap> {

    override fun handles(model: Uri): Boolean =
        model.scheme == ContentResolver.SCHEME_CONTENT && model.authority == MediaStore.AUTHORITY

    override fun buildLoadData(
        model: Uri,
        width: Int,
        height: Int,
        options: Options
    ): ModelLoader.LoadData<Bitmap>? {
        if (!handles(model)) return null
        return ModelLoader.LoadData(
            ObjectKey("video-frame-fallback-v1:$model:${width}x$height"),
            VideoFrameFetcher(context, model, width, height),
        )
    }

    private class VideoFrameFetcher(
        private val context: Context,
        private val uri: Uri,
        private val width: Int,
        private val height: Int,
    ) : DataFetcher<Bitmap> {

        private val cancelled = AtomicBoolean(false)

        override fun loadData(priority: Priority, callback: DataFetcher.DataCallback<in Bitmap>) {
            if (cancelled.get()) {
                callback.onLoadFailed(IOException("cancelled"))
                return
            }
            val resolver = context.contentResolver
            val mime = runCatching { resolver.getType(uri) }.getOrNull()
            if (mime?.startsWith("video/") != true) {
                callback.onLoadFailed(IOException("not a video: $mime"))
                return
            }
            val frame = runCatching {
                media3VideoFrame(context, uri.toString(), FRAME_TIMEOUT_SECONDS, cancelled)
            }.onFailure {
                printError("decode.thumb", "video frame fallback failed", it, mapOf("uri" to uri.toString()))
            }.getOrNull()
            if (frame == null) {
                callback.onLoadFailed(IOException("no video frame for $uri"))
                return
            }
            if (cancelled.get()) {
                frame.recycle()
                callback.onLoadFailed(IOException("cancelled"))
                return
            }
            callback.onDataReady(coverTo(frame, width, height))
        }

        override fun cleanup() {
            // Frames are handed to Glide's engine, which owns and recycles them.
        }

        override fun cancel() {
            cancelled.set(true)
        }

        override fun getDataClass(): Class<Bitmap> = Bitmap::class.java

        override fun getDataSource(): DataSource = DataSource.LOCAL

        /** Scales [frame] to cover the request (grid cells are center-cropped), never upscaling it. */
        private fun coverTo(frame: Bitmap, reqWidth: Int, reqHeight: Int): Bitmap {
            // Target.SIZE_ORIGINAL is negative, so it is covered by the bounds check.
            if (reqWidth <= 0 || reqHeight <= 0) return frame
            val scale = minOf(
                maxOf(reqWidth.toFloat() / frame.width, reqHeight.toFloat() / frame.height),
                1f,
            )
            if (scale >= 1f) return frame
            val w = (frame.width * scale).toInt().coerceAtLeast(1)
            val h = (frame.height * scale).toInt().coerceAtLeast(1)
            val scaled = Bitmap.createScaledBitmap(frame, w, h, true)
            frame.recycle()
            return scaled
        }
    }

    class Factory(private val context: Context) : ModelLoaderFactory<Uri, Bitmap> {
        override fun build(multiFactory: MultiModelLoaderFactory): ModelLoader<Uri, Bitmap> =
            VideoFrameFallbackModelLoader(context.applicationContext)

        override fun teardown() {}
    }

    private companion object {
        const val FRAME_TIMEOUT_SECONDS = 15L
    }
}
