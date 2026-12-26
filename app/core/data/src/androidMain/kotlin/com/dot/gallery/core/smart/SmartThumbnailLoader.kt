/*
 * SPDX-FileCopyrightText: 2023-2026 IacobIacob01
 * SPDX-License-Identifier: Apache-2.0
 */

package com.dot.gallery.core.smart

import android.content.Context
import android.graphics.Bitmap
import android.graphics.ColorSpace
import android.net.Uri
import android.os.CancellationSignal
import android.util.Size
import com.dot.gallery.core.decoder.MediaBitmapDecoder
import com.dot.gallery.core.image.thumbnail.HeavyThumbnailClassifier
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import javax.inject.Inject
import com.dot.gallery.core.injection.Singleton
import com.dot.gallery.domain.model.UriMedia
import com.dot.gallery.domain.util.isCloud
import com.dot.gallery.core.logging.printWarn


@Singleton
class SmartThumbnailLoader @Inject constructor(
    private val context: Context
) {
    private val localDecodeMutex = Mutex()
    private val cloudDecodeMutex = Mutex()

    suspend fun load(media: UriMedia, size: Int): Bitmap? {
        val decodeMutex = if (media.isCloud) cloudDecodeMutex else localDecodeMutex
        return decodeMutex.withLock {
            val result = withTimeoutOrNull(FETCH_TIMEOUT_MILLIS) {
                DecodeResult(
                    withContext(Dispatchers.IO) {
                        // The platform thumbnailer has no decoder for JXL/PSD/JP2/TIFF/RAW or platform-undecodable
                        // HEIF, so those and cloud items go through the shared Sketch decode the timeline uses.
                        val platform = !media.isCloud && runCatching {
                            HeavyThumbnailClassifier.classify(context.contentResolver, media.uri) == null
                        }.onFailure {
                            printWarn("ml.smart", "heavy classification failed, using decoder: ${it.message}")
                        }.getOrDefault(false)
                        val bitmap = (if (platform) loadPlatformThumbnail(media.uri, size)?.let(::ensureArgb) else null)
                            ?: MediaBitmapDecoder.decode(
                                context,
                                media.uri.toString(),
                                media.mimeType,
                                size,
                                ColorSpace.Named.SRGB
                            )
                        if (bitmap == null) return@withContext null
                        if (bitmap.width !in 1..MAX_DIMENSION || bitmap.height !in 1..MAX_DIMENSION) {
                            bitmap.recycle()
                            return@withContext null
                        }
                        bitmap
                    }
                )
            }
            if (result == null) {
                printWarn(
                    "ml.smart",
                    "smart thumbnail fetch timed out",
                    ctx = mapOf(
                        "id" to media.id.toString(),
                        "cloud" to media.isCloud.toString()
                    )
                )
                null
            } else {
                result.bitmap
            }
        }
    }

    private suspend fun loadPlatformThumbnail(uri: Uri, size: Int): Bitmap? =
        suspendCancellableCoroutine { continuation ->
            val cancellationSignal = CancellationSignal()
            continuation.invokeOnCancellation { cancellationSignal.cancel() }
            val bitmap = runCatching {
                context.contentResolver.loadThumbnail(uri, Size(size, size), cancellationSignal)
            }.onFailure {
                printWarn("ml.smart", "platform thumbnail failed, falling back to decoder: ${it.message}")
            }.getOrNull()
            if (continuation.isActive) {
                continuation.resume(bitmap) { _, cancelledBitmap, _ -> cancelledBitmap?.recycle() }
            } else {
                bitmap?.recycle()
            }
        }

    private fun ensureArgb(bitmap: Bitmap): Bitmap? {
        if (bitmap.config == Bitmap.Config.ARGB_8888) return bitmap
        val copy = bitmap.copy(Bitmap.Config.ARGB_8888, false)
        bitmap.recycle()
        return copy
    }

    private class DecodeResult(val bitmap: Bitmap?)

    private companion object {
        const val MAX_DIMENSION = 1024
        const val FETCH_TIMEOUT_MILLIS = 60_000L
    }
}
