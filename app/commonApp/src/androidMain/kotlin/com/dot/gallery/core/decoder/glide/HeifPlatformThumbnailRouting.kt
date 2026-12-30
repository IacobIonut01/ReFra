/*
 * SPDX-FileCopyrightText: 2023-2026 IacobIacob01
 * SPDX-License-Identifier: Apache-2.0
 */

package com.dot.gallery.core.decoder.glide

import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import android.provider.MediaStore
import com.dot.gallery.core.image.thumbnail.HeavyThumbFormat
import com.dot.gallery.core.image.thumbnail.HeavyThumbnailClassifier
import com.dot.gallery.core.logging.printWarn

/**
 * Whether a HEIF MIME decoder should step aside for [MediaStoreThumbnailModelLoader].
 *
 * `MimeInputStreamModelLoader` is the first `Uri` loader Glide consults, so without this every
 * grid-sized HEIC cell read the whole file and ran a full HEVC decode, while JPEG fell through to
 * the platform's cached thumbnail (#1385). Returning `null` from the decoder lets Glide move on to
 * the MediaStore loader.
 *
 * Only grid-sized requests on `content://media` URIs that the platform decodes correctly defer.
 * Platform-undecodable HEIF/AVIF ([HeavyThumbFormat.HEIF_SW]) keeps the software decode, because
 * the platform thumbnailer corrupts or fails on it. A request whose platform thumbnail was already
 * declined ([platformThumbnailDeclined], see [HeifThumbnailFallbackModelLoader]) never defers again.
 */
internal fun shouldDeferHeifToPlatformThumbnail(
    isMediaStoreUri: Boolean,
    width: Int,
    height: Int,
    heavyFormat: HeavyThumbFormat?,
    maxDimension: Int = MediaStoreThumbnailModelLoader.maxDimension,
    platformThumbnailDeclined: Boolean = false,
): Boolean = !platformThumbnailDeclined &&
    isMediaStoreUri &&
    heavyFormat == null &&
    MediaStoreThumbnailModelLoader.coversSize(width, height, maxDimension)

/** Applies [shouldDeferHeifToPlatformThumbnail] to a fetched [MimeInputStream]. */
internal fun MimeInputStream.defersToPlatformThumbnail(
    fallbackContext: Context,
    width: Int,
    height: Int,
): Boolean {
    // The platform thumbnail was already tried for this request and could not serve it.
    if (platformThumbnailDeclined) return false
    val uri = uri ?: return false
    return heifDefersToPlatformThumbnail((context ?: fallbackContext).contentResolver, uri, width, height)
}

/**
 * [shouldDeferHeifToPlatformThumbnail] for a HEIF [uri]. Shared by the MIME decoders and
 * [HeifThumbnailFallbackModelLoader], so the fallback reopens exactly the requests that deferred.
 */
internal fun heifDefersToPlatformThumbnail(
    resolver: ContentResolver,
    uri: Uri,
    width: Int,
    height: Int,
): Boolean {
    val isMediaStoreUri = uri.scheme == ContentResolver.SCHEME_CONTENT &&
        uri.authority == MediaStore.AUTHORITY
    // Cheap checks first: classification may probe the file header.
    if (!isMediaStoreUri || !MediaStoreThumbnailModelLoader.coversSize(width, height)) return false
    val heavyFormat = runCatching { HeavyThumbnailClassifier.classify(resolver, uri) }
        .getOrElse {
            // Unknown depth: keep the software decode, which is correct for every HEIF.
            printWarn(
                "decode.heif",
                "classification failed; keeping software decode",
                ctx = mapOf("uri" to uri.toString(), "error" to it.toString()),
            )
            return false
        }
    return shouldDeferHeifToPlatformThumbnail(isMediaStoreUri, width, height, heavyFormat)
}

/**
 * Fit-inside box that makes a HEIF decode cover [reqW]x[reqH] instead of fitting inside it: the
 * [origW]x[origH] original scaled by the larger axis ratio, the other edge rounded up, never above
 * the original. This is the size Glide's `Downsampler` decodes for `DownsampleStrategy.CENTER_OUTSIDE`
 * (centre-cropped cells), so a centre crop of the result is not upscaled. Returns the request
 * unchanged when a size is unknown.
 */
internal fun heifCoverBox(origW: Int, origH: Int, reqW: Int, reqH: Int): Pair<Int, Int> {
    if (origW <= 0 || origH <= 0 || reqW <= 0 || reqH <= 0) return reqW to reqH
    return if (reqW.toLong() * origH >= reqH.toLong() * origW) {
        if (reqW >= origW) origW to origH else reqW to ceilDiv(origH.toLong() * reqW, origW.toLong())
    } else {
        if (reqH >= origH) origW to origH else ceilDiv(origW.toLong() * reqH, origH.toLong()) to reqH
    }
}

private fun ceilDiv(numerator: Long, denominator: Long): Int =
    ((numerator + denominator - 1) / denominator).toInt()
