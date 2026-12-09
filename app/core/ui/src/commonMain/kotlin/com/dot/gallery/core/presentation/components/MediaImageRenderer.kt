/*
 * SPDX-FileCopyrightText: 2023-2026 IacobIacob01
 * SPDX-License-Identifier: Apache-2.0
 */

package com.dot.gallery.core.presentation.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale

/** Tint drawn while a thumbnail has no image; matches the Glide renderer's loading placeholder. */
val ThumbnailLoadingTint = Color(0x4D444444)

/**
 * Abstraction for rendering media/album thumbnails.
 *
 * Android provides a Glide-backed renderer today ([SketchMediaImageRenderer] is
 * the KMP implementation used on shared code paths); previews/docs scenes use
 * [MockedMediaImageRenderer]. Override via CompositionLocalProvider.
 *
 * [model] is the image source — typically a Uri string. [signature] is an
 * optional cache-invalidation key (e.g. the media/album object itself).
 */
interface MediaImageRenderer {
    @Composable
    fun RenderImage(
        modifier: Modifier,
        model: Any?,
        contentScale: ContentScale,
        contentDescription: String?,
        signature: Any? = null
    )

    /**
     * Draws [model] center-cropped only if it is already cached, never decoding the source, and
     * [ThumbnailLoadingTint] otherwise. The timeline uses it for cells that appear while its scroller
     * is dragged, which may live for a single frame. Renderers without such a cache draw only the tint.
     */
    @Composable
    fun RenderCachedImage(modifier: Modifier, model: Any?, signature: Any?) {
        Box(modifier.background(ThumbnailLoadingTint))
    }
}

val LocalMediaImageRenderer = staticCompositionLocalOf<MediaImageRenderer> {
    error("No MediaImageRenderer provided! Ensure it is set up via SetupMediaProviders or CompositionLocalProvider.")
}
