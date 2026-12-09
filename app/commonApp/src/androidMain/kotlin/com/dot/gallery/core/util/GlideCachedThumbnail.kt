/*
 * SPDX-FileCopyrightText: 2023-2026 IacobIacob01
 * SPDX-License-Identifier: Apache-2.0
 */

package com.dot.gallery.core.util

import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.node.DrawModifierNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.node.invalidateDraw
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import com.bumptech.glide.RequestManager
import com.bumptech.glide.load.engine.DiskCacheStrategy
import com.bumptech.glide.request.target.CustomTarget
import com.bumptech.glide.request.transition.Transition
import com.dot.gallery.core.presentation.components.ThumbnailLoadingTint
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * How long a mid-scrub cell must stay on screen before it asks Glide's disk cache. A fast drag
 * replaces its cells within a frame or two, so their disk reads would only queue up and be
 * cancelled; the cells of a slow drag stay long enough to fill in from disk.
 */
private const val DISK_LOOKUP_DWELL_MS = 50L

/**
 * Draws the grid thumbnail for [model] only if Glide can serve its MOTION-tier request from memory or
 * disk, never decoding the source. Memory is checked on the first draw; Glide's disk cache is asked
 * only after the cell has stayed for [DISK_LOOKUP_DWELL_MS]. The request is cleared on detach.
 */
internal fun Modifier.glideCachedThumbnail(requestManager: RequestManager, model: Any?, signature: String?): Modifier =
    this then GlideCachedThumbnailElement(requestManager, model, signature)

private data class GlideCachedThumbnailElement(
    val requestManager: RequestManager,
    val model: Any?,
    val signature: String?,
) : ModifierNodeElement<GlideCachedThumbnailNode>() {
    override fun create() = GlideCachedThumbnailNode(requestManager, model, signature)
    override fun update(node: GlideCachedThumbnailNode) = node.update(requestManager, model, signature)
}

private class GlideCachedThumbnailNode(
    private var requestManager: RequestManager,
    private var model: Any?,
    private var signature: String?,
) : Modifier.Node(), DrawModifierNode {
    private var target: CachedTarget? = null
    private var image: ImageBitmap? = null
    private var diskLookup: Job? = null

    /** True while this node starts or clears its own request: Glide may call back synchronously. */
    private var inCall = false

    fun update(requestManager: RequestManager, model: Any?, signature: String?) {
        if (requestManager === this.requestManager && model == this.model && signature == this.signature) return
        clear()
        this.requestManager = requestManager
        this.model = model
        this.signature = signature
        if (isAttached) invalidateDraw()
    }

    override fun ContentDrawScope.draw() {
        // Start on the first draw: cells composed for one scrub frame but never drawn request nothing.
        if (target == null && model != null) {
            // Memory first: a hit calls back before into() returns, so it is drawn in this frame.
            request(fromDisk = false)
            if (image == null) diskLookup = coroutineScope.launch {
                delay(DISK_LOOKUP_DWELL_MS)
                request(fromDisk = true)
            }
        }
        val bitmap = image
        if (bitmap != null) drawCenterCropped(bitmap) else drawRect(ThumbnailLoadingTint)
        drawContent()
    }

    private fun request(fromDisk: Boolean) {
        cancelRequest()
        val cached = CachedTarget().also { target = it }
        inCall = true
        // optionalCenterCrop mirrors GlideImage's ContentScale.Crop transform so the key matches the grid's MOTION request.
        val request = requestManager.load(model).optionalCenterCrop().gridBase().motionTier(signature)
            .onlyRetrieveFromCache(true)
        // DiskCacheStrategy is not part of Glide's memory-cache key, so NONE still finds the grid's bitmap in memory.
        (if (fromDisk) request else request.diskCacheStrategy(DiskCacheStrategy.NONE)).into(cached)
        inCall = false
    }

    private fun cancelRequest() {
        val cached = target ?: return
        target = null
        inCall = true
        requestManager.clear(cached)
        inCall = false
    }

    override fun onDetach() = clear()

    private fun clear() {
        diskLookup?.cancel()
        diskLookup = null
        cancelRequest()
        image = null
    }

    private inner class CachedTarget : CustomTarget<Drawable>() {
        override fun onResourceReady(resource: Drawable, transition: Transition<in Drawable>?) {
            if (target !== this) return
            image = (resource as? BitmapDrawable)?.bitmap?.asImageBitmap() ?: return
            if (!inCall && isAttached) invalidateDraw()
        }

        override fun onLoadCleared(placeholder: Drawable?) {
            // Glide may recycle the bitmap from here on, so stop drawing it.
            if (target !== this) return
            image = null
            if (!inCall && isAttached) invalidateDraw()
        }
    }
}

private fun DrawScope.drawCenterCropped(image: ImageBitmap) {
    if (size.width <= 0f || size.height <= 0f || image.width == 0 || image.height == 0) return
    val scale = max(size.width / image.width, size.height / image.height)
    val srcWidth = (size.width / scale).roundToInt().coerceIn(1, image.width)
    val srcHeight = (size.height / scale).roundToInt().coerceIn(1, image.height)
    drawImage(
        image = image,
        srcOffset = IntOffset((image.width - srcWidth) / 2, (image.height - srcHeight) / 2),
        srcSize = IntSize(srcWidth, srcHeight),
        dstSize = IntSize(size.width.roundToInt(), size.height.roundToInt()),
    )
}
