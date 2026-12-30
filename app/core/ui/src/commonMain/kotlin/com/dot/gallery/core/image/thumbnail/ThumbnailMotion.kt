/*
 * SPDX-FileCopyrightText: 2023-2026 IacobIacob01
 * SPDX-License-Identifier: Apache-2.0
 */

package com.dot.gallery.core.image.thumbnail

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest

/**
 * scroll-aware two-stage thumbnail scheduling.
 *
 * A grid publishes a debounced "is the list currently in motion" flag through
 * [LocalThumbnailMotion]. The shared image renderer reads it to decide the request tier:
 * during motion, thumbnails without a completed refined load use the cheap MOTION tier (small,
 * static — no full-size sibling and no animation); already-loaded thumbnails remain refined.
 * Once the list has been idle for [DEFAULT_IDLE_DEBOUNCE_MS], new thumbnails load the REFINED tier
 * at the cell size, reusing the already-cached MOTION bitmap as an instant placeholder.
 *
 * Null default means "treat as idle/refined" so any surface that does not publish motion state
 * keeps its previous full-quality behavior.
 */
val LocalThumbnailMotion = compositionLocalOf<State<Boolean>?> { null }

/** Idle debounce before a settled list is allowed to refine (tuned from device measurements). */
const val DEFAULT_IDLE_DEBOUNCE_MS = 200L

fun shouldUseMotionThumbnail(isMoving: Boolean, hasLoadedRefined: Boolean): Boolean =
    isMoving && !hasLoadedRefined

/**
 * How a REFINED request bridges from the MOTION bitmap already on screen.
 *
 * Every refined request needs a bridge: without one the image library clears the cell to its
 * placeholder while the refined bitmap loads, so every cell that refines when a scroll settles
 * flashes for a frame (#1385).
 */
enum class MotionThumbnailBridge {
    /** Reuse the cached MOTION bitmap, decoding it if it is missing. */
    DECODE,

    /**
     * Reuse the MOTION bitmap only when it is already cached. For expensive codecs, so a cell that
     * never showed the MOTION tier does not pay a second decode just to bridge.
     */
    CACHED_ONLY,
}

fun motionThumbnailBridge(isHeavyCodec: Boolean): MotionThumbnailBridge =
    if (isHeavyCodec) MotionThumbnailBridge.CACHED_ONLY else MotionThumbnailBridge.DECODE

/** Signature markers of a HEIF item: its MIME type or file extension. */
private val HEIF_SIGNATURE_MARKERS = listOf("image/heic", "image/heif", ".heic", ".heif", ".hif")

/** Appended to a HEIF item's REFINED signature; bump it to drop cached HEIF cells again. */
private const val HEIF_REFINED_SIGNATURE_VERSION = "|heif-refined-v2"

/**
 * Cache signature of a REFINED grid request. A HEIF cell the platform thumbnail could not fill was
 * decoded by Glide's built-in BitmapFactory path before #1644, and Glide's disk cache kept the
 * corrupted result some Samsung devices produced. HEIF signatures carry a version so those entries
 * are never served again; other formats keep their signature and cache.
 */
fun refinedThumbnailSignature(signature: String): String =
    if (HEIF_SIGNATURE_MARKERS.any { signature.contains(it, ignoreCase = true) }) {
        signature + HEIF_REFINED_SIGNATURE_VERSION
    } else {
        signature
    }

/**
 * Derive a debounced motion flag from a scroll container's `isScrollInProgress`.
 *
 * Motion turns on immediately when scrolling starts (so newly-visible, unloaded cells use the
 * cheap tier without delay) and turns off only after [idleDebounceMs] of no scrolling (so a pause
 * mid-fling does not thrash between tiers). [collectLatest] cancels the pending idle timer the
 * moment scrolling resumes.
 */
@Composable
fun rememberThumbnailMotionState(
    isScrollInProgress: () -> Boolean,
    idleDebounceMs: Long = DEFAULT_IDLE_DEBOUNCE_MS,
): State<Boolean> {
    val moving = remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        snapshotFlow { isScrollInProgress() }.collectLatest { scrolling ->
            if (scrolling) {
                moving.value = true
            } else {
                delay(idleDebounceMs)
                moving.value = false
            }
        }
    }
    return moving
}
