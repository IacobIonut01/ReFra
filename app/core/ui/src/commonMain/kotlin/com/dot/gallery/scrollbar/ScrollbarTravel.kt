/*
 * SPDX-FileCopyrightText: 2023-2026 IacobIacob01
 * SPDX-License-Identifier: Apache-2.0
 */

package com.dot.gallery.scrollbar

/**
 * How far along its track the thumb is, 0 at the top and 1 at the bottom, for a grid showing items
 * [start] to [end] (item units, see the controller) of [totalItems]: the share of the hidden items
 * that lie above the viewport. It is exactly 0 on the first row and 1 on the last, whatever the
 * thumb's length, so the thumb's offset is this travel times the track left free by the thumb.
 */
fun scrollbarTravel(start: Float, end: Float, totalItems: Int): Float {
    val hidden = start + (totalItems - end).coerceAtLeast(0f)
    return if (hidden <= 0f) 0f else (start / hidden).coerceIn(0f, 1f)
}

/**
 * The grid position, in item units, that a thumb dragged to [travel] asks for, over a viewport that
 * holds [visibleSpan] items. The track's ends are the grid's ends: 0 is the first item and
 * [totalItems] the last row. [visibleSpan] changes between dense months and header-heavy ones, so a
 * share of `totalItems - visibleSpan` measured mid-drag would stop the grid short of either end.
 */
fun scrollbarTargetProgress(travel: Float, totalItems: Int, visibleSpan: Float): Float = when {
    travel <= 0f -> 0f
    travel >= 1f -> totalItems.toFloat()
    else -> travel * (totalItems - visibleSpan).coerceAtLeast(0f)
}
