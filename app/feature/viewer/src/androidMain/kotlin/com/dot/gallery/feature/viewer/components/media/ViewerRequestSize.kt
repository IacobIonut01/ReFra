/*
 * SPDX-FileCopyrightText: 2023-2026 IacobIacob01
 * SPDX-License-Identifier: Apache-2.0
 */

package com.dot.gallery.feature.viewer.components.media

import androidx.compose.ui.unit.IntSize
import kotlin.math.sqrt

/**
 * Android's hardware canvas refuses to draw a bitmap larger than this and throws "Canvas: trying to
 * draw too large bitmap" (`RecordingCanvas.MAX_BITMAP_SIZE`).
 */
const val MAX_DRAWABLE_BITMAP_BYTES = 100L * 1024 * 1024

/** RGBA_F16, the widest config a viewer decode can return (a 10-bit HDR HEIF base, for example). */
private const val MAX_BYTES_PER_PIXEL = 8

/**
 * Shrinks this size, keeping its aspect ratio, until a bitmap with as many pixels stays under
 * [MAX_DRAWABLE_BITMAP_BYTES] at [MAX_BYTES_PER_PIXEL]. A LESS_PIXELS request for the result never
 * decodes more pixels than that. Sizes already under the limit are returned unchanged.
 */
fun IntSize.coerceToDrawableBitmap(): IntSize {
    val maxPixels = MAX_DRAWABLE_BITMAP_BYTES / MAX_BYTES_PER_PIXEL
    val pixels = width.toLong() * height
    if (pixels <= maxPixels) return this
    val scale = sqrt(maxPixels.toDouble() / pixels)
    return IntSize(
        width = (width * scale).toInt().coerceAtLeast(1),
        height = (height * scale).toInt().coerceAtLeast(1),
    )
}
