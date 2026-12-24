/*
 * SPDX-FileCopyrightText: 2023-2026 IacobIacob01
 * SPDX-License-Identifier: Apache-2.0
 */

package com.dot.gallery.core.decoder

import android.graphics.Bitmap
import android.graphics.Matrix
import androidx.exifinterface.media.ExifInterface
import java.io.ByteArrayInputStream
import com.dot.gallery.core.util.and


/**
 * Single source of truth for RAW display orientation. Some RAW containers (notably certain DNGs)
 * carry a correct EXIF/TIFF `Orientation` tag while LibRaw's parsed `flip` is `0`, and the embedded
 * JPEG preview / native thumbnail are stored un-rotated, leaving those paths rotated 90° off. EXIF
 * wins whenever the container has the tag. LibRaw's parsed flip is used only when the container has
 * no readable tag (e.g. CR3, which ExifInterface cannot read).
 *
 * - LibRaw paths (demosaic / subsampling / TIFF export) receive [libRawUserFlip] so LibRaw itself
 *   rotates the output consistently; -1 keeps LibRaw's own flip when there is no EXIF tag.
 * - Kotlin-decoded bitmaps (embedded preview, native thumbnail) are rotated via [applyToBitmap] by
 *   [displayOrientation].
 */
object RawOrientation {

    /**
     * The container's EXIF orientation tag, or null when the tag is absent, unreadable or undefined.
     * ExifInterface reports "0" for a missing tag, which is not a valid orientation (1–8).
     */
    fun exifOrientationOrNull(data: ByteArray): Int? = runCatching {
        ByteArrayInputStream(data).use {
            ExifInterface(it).getAttribute(ExifInterface.TAG_ORIENTATION)?.toIntOrNull()
        }
    }.getOrNull()?.takeIf { it in 1..8 }

    /** Reads the container EXIF orientation, defaulting to [ExifInterface.ORIENTATION_NORMAL]. */
    fun exifOrientation(data: ByteArray): Int =
        exifOrientationOrNull(data) ?: ExifInterface.ORIENTATION_NORMAL

    /** Maps LibRaw's `user_flip` (0=none, 3=180°, 5=90° CCW, 6=90° CW) to an EXIF orientation. */
    fun fromLibRawFlip(flip: Int?): Int = when (flip) {
        3 -> ExifInterface.ORIENTATION_ROTATE_180
        5 -> ExifInterface.ORIENTATION_ROTATE_270
        6 -> ExifInterface.ORIENTATION_ROTATE_90
        else -> ExifInterface.ORIENTATION_NORMAL
    }

    /** EXIF orientation when the container has the tag, otherwise LibRaw's parsed flip via [libRawFlip]. */
    fun displayOrientation(data: ByteArray, libRawFlip: () -> Int?): Int =
        exifOrientationOrNull(data) ?: fromLibRawFlip(libRawFlip())

    /**
     * Maps the container's EXIF orientation to LibRaw's `user_flip` (0=none, 3=180°, 5=90° CCW,
     * 6=90° CW). Mirrored EXIF variants are approximated to their nearest pure rotation (rare in RAW).
     * Returns `-1` when the container has no readable tag, so LibRaw keeps its parsed orientation.
     */
    fun libRawUserFlip(data: ByteArray): Int {
        val orientation = exifOrientationOrNull(data) ?: return -1
        return when (orientation) {
            ExifInterface.ORIENTATION_ROTATE_180, ExifInterface.ORIENTATION_FLIP_VERTICAL -> 3
            ExifInterface.ORIENTATION_ROTATE_90, ExifInterface.ORIENTATION_TRANSPOSE -> 6
            ExifInterface.ORIENTATION_ROTATE_270, ExifInterface.ORIENTATION_TRANSVERSE -> 5
            else -> 0 // ORIENTATION_NORMAL / FLIP_HORIZONTAL / UNDEFINED
        }
    }

    /** True when the orientation swaps width and height (90° / 270°). */
    fun swapsDimensions(orientation: Int): Boolean = when (orientation) {
        ExifInterface.ORIENTATION_ROTATE_90,
        ExifInterface.ORIENTATION_ROTATE_270,
        ExifInterface.ORIENTATION_TRANSPOSE,
        ExifInterface.ORIENTATION_TRANSVERSE -> true
        else -> false
    }

    /** Rotates/mirrors [bitmap] to match [orientation]; returns the input unchanged when normal. */
    fun applyToBitmap(bitmap: Bitmap, orientation: Int): Bitmap {
        val matrix = Matrix()
        when (orientation) {
            ExifInterface.ORIENTATION_ROTATE_90 -> matrix.postRotate(90f)
            ExifInterface.ORIENTATION_ROTATE_180 -> matrix.postRotate(180f)
            ExifInterface.ORIENTATION_ROTATE_270 -> matrix.postRotate(270f)
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.postScale(-1f, 1f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.postScale(1f, -1f)
            ExifInterface.ORIENTATION_TRANSPOSE -> { matrix.postRotate(90f); matrix.postScale(-1f, 1f) }
            ExifInterface.ORIENTATION_TRANSVERSE -> { matrix.postRotate(270f); matrix.postScale(-1f, 1f) }
            else -> return bitmap
        }
        return runCatching {
            Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
        }.getOrDefault(bitmap)
    }
}
