/*
 * SPDX-FileCopyrightText: 2023-2026 IacobIacob01
 * SPDX-License-Identifier: Apache-2.0
 */

package com.dot.gallery.core.presentation.components

/** Most slides a month recap plays. */
const val RECAP_MAX_SLIDES = 12

/**
 * The recap's slides: the card's [hero] first, then the rest of the month's best [picks] in date
 * order, at most [max] in total.
 */
fun <T> recapSlides(
    hero: T?,
    picks: List<T>,
    timestampOf: (T) -> Long,
    max: Int = RECAP_MAX_SLIDES,
): List<T> {
    val rest = picks.filter { it != hero }.sortedBy(timestampOf)
    return (listOfNotNull(hero) + rest).take(max)
}

/** One tile of the month collage on a three-column grid: [index] into the picks, and its cell. */
data class CollageCell(
    val index: Int,
    val column: Int,
    val row: Int,
    val columnSpan: Int,
    val rowSpan: Int,
)

/**
 * Where the top [count] picks sit in the collage, for up to six: the hero 2x2 on the left, two
 * stacked on the right, then a row of the rest. Fewer picks drop tiles from the end, and a single
 * pick fills the whole collage.
 */
fun collageCells(count: Int): List<CollageCell> = when (count.coerceIn(0, 6)) {
    0 -> emptyList()
    1 -> listOf(CollageCell(0, 0, 0, 3, 1))
    2 -> listOf(CollageCell(0, 0, 0, 2, 2), CollageCell(1, 2, 0, 1, 2))
    3 -> listOf(CollageCell(0, 0, 0, 2, 2), CollageCell(1, 2, 0, 1, 1), CollageCell(2, 2, 1, 1, 1))
    4 -> listOf(
        CollageCell(0, 0, 0, 2, 2),
        CollageCell(1, 2, 0, 1, 1),
        CollageCell(2, 2, 1, 1, 1),
        CollageCell(3, 0, 2, 3, 1),
    )
    5 -> listOf(
        CollageCell(0, 0, 0, 2, 2),
        CollageCell(1, 2, 0, 1, 1),
        CollageCell(2, 2, 1, 1, 1),
        CollageCell(3, 0, 2, 2, 1),
        CollageCell(4, 2, 2, 1, 1),
    )
    else -> listOf(
        CollageCell(0, 0, 0, 2, 2),
        CollageCell(1, 2, 0, 1, 1),
        CollageCell(2, 2, 1, 1, 1),
        CollageCell(3, 0, 2, 1, 1),
        CollageCell(4, 1, 2, 1, 1),
        CollageCell(5, 2, 2, 1, 1),
    )
}
