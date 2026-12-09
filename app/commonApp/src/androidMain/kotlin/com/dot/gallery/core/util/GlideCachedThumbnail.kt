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
import com.bumptech.glide.request.target.CustomTarget
import com.bumptech.glide.request.transition.Transition
import com.dot.gallery.core.presentation.components.ThumbnailLoadingTint
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Draws the grid thumbnail for [model] only if Glide can serve its MOTION-tier request from memory or
 * disk, never decoding the source. The request starts on the first draw and is cleared on detach.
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
            val cached = CachedTarget().also { target = it }
            inCall = true
            // optionalCenterCrop mirrors GlideImage's ContentScale.Crop transform so the key matches the grid's MOTION request.
            requestManager.load(model).optionalCenterCrop().gridBase().motionTier(signature)
                .onlyRetrieveFromCache(true).into(cached)   // a memory hit calls back before into() returns
            inCall = false
        }
        val bitmap = image
        if (bitmap != null) drawCenterCropped(bitmap) else drawRect(ThumbnailLoadingTint)
        drawContent()
    }

    override fun onDetach() = clear()

    private fun clear() {
        val cached = target ?: return
        target = null
        inCall = true
        requestManager.clear(cached)
        inCall = false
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
