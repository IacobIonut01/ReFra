/*
 * SPDX-FileCopyrightText: 2023-2026 IacobIacob01
 * SPDX-License-Identifier: Apache-2.0
 */

package com.dot.gallery.core.decoder

import android.content.Context
import android.graphics.Bitmap
import android.os.Handler
import android.os.HandlerThread
import androidx.annotation.OptIn
import androidx.media3.common.MediaItem
import androidx.media3.common.util.UnstableApi
import androidx.media3.inspector.frame.FrameExtractor
import com.google.common.util.concurrent.ListenableFuture
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

private val media3Thread by lazy { HandlerThread("Media3VideoFrame").apply { start() } }
private val media3Handler by lazy { Handler(media3Thread.looper) }
private val media3Executor by lazy { Executor { command -> media3Handler.post(command) } }

private const val CANCEL_POLL_MILLIS = 100L

/**
 * Grabs the first frame of the video at [uri] with Media3 [FrameExtractor]. Unlike
 * MediaMetadataRetriever it accepts containers the platform rejects. Returns null when the frame
 * cannot be extracted, after [timeoutSeconds], or once [cancelled] is set.
 */
@OptIn(UnstableApi::class)
fun media3VideoFrame(
    context: Context,
    uri: String,
    timeoutSeconds: Long,
    cancelled: AtomicBoolean = AtomicBoolean(false),
): Bitmap? {
    val completed = CountDownLatch(1)
    val result = AtomicReference<Bitmap?>()
    val extractorRef = AtomicReference<FrameExtractor?>()
    val futureRef = AtomicReference<ListenableFuture<FrameExtractor.Frame>?>()
    if (!media3Handler.post {
            try {
                val extractor = FrameExtractor.Builder(
                    context.applicationContext,
                    MediaItem.fromUri(uri)
                ).build()
                extractorRef.set(extractor)
                val future = extractor.thumbnail
                futureRef.set(future)
                future.addListener(
                    {
                        result.set(runCatching { future.get().bitmap }.getOrNull())
                        runCatching { extractorRef.getAndSet(null)?.close() }
                        completed.countDown()
                    },
                    media3Executor
                )
            } catch (_: Exception) {
                runCatching { extractorRef.getAndSet(null)?.close() }
                completed.countDown()
            }
        }) return null
    val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(timeoutSeconds)
    var finished = false
    try {
        while (!finished && !cancelled.get()) {
            val remaining = deadline - System.nanoTime()
            if (remaining <= 0L) break
            finished = completed.await(
                minOf(remaining, TimeUnit.MILLISECONDS.toNanos(CANCEL_POLL_MILLIS)),
                TimeUnit.NANOSECONDS,
            )
        }
    } catch (_: InterruptedException) {
        Thread.currentThread().interrupt()
    }
    if (!finished) {
        media3Handler.post {
            futureRef.getAndSet(null)?.cancel(true)
            runCatching { extractorRef.getAndSet(null)?.close() }
        }
        return null
    }
    return result.get()
}
