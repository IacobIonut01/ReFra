/*
 * SPDX-FileCopyrightText: 2026 IacobIacob01
 * SPDX-License-Identifier: Apache-2.0
 */

package com.dot.gallery.core.presentation.components

import androidx.compose.ui.geometry.Rect
import org.junit.Assert.assertEquals
import org.junit.Test

class ActionSegmentRectsTest {

    @Test
    fun oneRectPerVisibleSegmentSeparatedByTheGap() {
        assertEquals(
            listOf(
                Rect(0f, 0f, 137f, 137f),
                Rect(139f, 0f, 276f, 137f),
                Rect(278f, 0f, 415f, 137f),
            ),
            actionSegmentRects(listOf(137, 137, 137), height = 137, gap = 2),
        )
    }

    @Test
    fun zeroWidthChildrenTakeNoSegment() {
        assertEquals(
            listOf(Rect(0f, 0f, 117f, 117f), Rect(119f, 0f, 236f, 117f)),
            actionSegmentRects(listOf(0, 117, 0, 117), height = 117, gap = 2),
        )
    }

    @Test
    fun repeatedPassesNeverDuplicateSegments() {
        // Placement can run more than once per measure. A duplicated segment cancels itself
        // out in the even-odd cut-out and erased the whole group (viewer quick-action pill).
        val widths = listOf(137, 137, 137, 137, 137, 137)
        val first = actionSegmentRects(widths, height = 137, gap = 2)
        val second = actionSegmentRects(widths, height = 137, gap = 2)
        assertEquals(6, second.size)
        assertEquals(first, second)
    }

    private fun totalWidth(shapes: List<ActionSegmentShape>, gap: Float): Float =
        shapes.sumOf { it.rect.width.toDouble() }.toFloat() + gap * (shapes.size - 1)

    @Test
    fun pressedMiddleSegmentGrowsAndNeighboursPayHalfEach() {
        val shapes = actionSegmentShapes(
            widths = listOf(100f, 100f, 100f), height = 100f, gap = 2f, innerRadius = 4f,
            pressedIndex = 1, pressFraction = 1f,
        )
        assertEquals(92.5f, shapes[0].rect.width, 0.001f)
        assertEquals(115f, shapes[1].rect.width, 0.001f)
        assertEquals(92.5f, shapes[2].rect.width, 0.001f)
        assertEquals(304f, totalWidth(shapes, gap = 2f), 0.001f)
    }

    @Test
    fun pressedEndSegmentTakesAllTheGrowthFromItsOnlyNeighbour() {
        val shapes = actionSegmentShapes(
            widths = listOf(100f, 100f, 100f), height = 100f, gap = 2f, innerRadius = 4f,
            pressedIndex = 0, pressFraction = 1f,
        )
        assertEquals(115f, shapes[0].rect.width, 0.001f)
        assertEquals(85f, shapes[1].rect.width, 0.001f)
        assertEquals(100f, shapes[2].rect.width, 0.001f)
    }

    @Test
    fun totalWidthNeverChangesWhilePressed() {
        val widths = listOf(48f, 56f, 48f, 96f)
        val rest = actionSegmentShapes(widths, height = 56f, gap = 1f, innerRadius = 4f)
        for (pressed in widths.indices) {
            for (fraction in listOf(0.25f, 0.5f, 1f)) {
                val shapes = actionSegmentShapes(
                    widths, height = 56f, gap = 1f, innerRadius = 4f,
                    pressedIndex = pressed, pressFraction = fraction,
                )
                assertEquals(totalWidth(rest, 1f), totalWidth(shapes, 1f), 0.01f)
                shapes.zipWithNext().forEach { (a, b) -> assertEquals(a.rect.right + 1f, b.rect.left, 0.01f) }
            }
        }
    }

    @Test
    fun singleSegmentDoesNotGrow() {
        val shapes = actionSegmentShapes(
            widths = listOf(56f), height = 56f, gap = 1f, innerRadius = 4f,
            pressedIndex = 0, pressFraction = 1f,
        )
        assertEquals(56f, shapes.single().rect.width, 0.001f)
        assertEquals(28f, shapes.single().topLeft, 0.001f)
    }

    @Test
    fun pressedInnerCornersRoundUpWithTheFraction() {
        val rest = actionSegmentShapes(
            listOf(100f, 100f, 100f), height = 100f, gap = 2f, innerRadius = 4f,
            pressedIndex = 1, pressFraction = 0f,
        )
        assertEquals(4f, rest[1].topLeft, 0.001f)
        assertEquals(4f, rest[1].bottomRight, 0.001f)

        val pressed = actionSegmentShapes(
            listOf(100f, 100f, 100f), height = 100f, gap = 2f, innerRadius = 4f,
            pressedIndex = 1, pressFraction = 1f,
        )
        assertEquals(50f, pressed[1].topLeft, 0.001f)
        assertEquals(50f, pressed[1].bottomLeft, 0.001f)
        assertEquals(50f, pressed[1].topRight, 0.001f)
        assertEquals(50f, pressed[1].bottomRight, 0.001f)
        // The neighbours keep their inner corners; only the pressed segment rounds up.
        assertEquals(4f, pressed[0].topRight, 0.001f)
        assertEquals(4f, pressed[2].topLeft, 0.001f)
    }

    @Test
    fun outerEndsStayFullyRoundWhilePressed() {
        val shapes = actionSegmentShapes(
            listOf(100f, 100f, 100f), height = 100f, gap = 2f, innerRadius = 4f,
            pressedIndex = 0, pressFraction = 1f,
        )
        assertEquals(50f, shapes[0].topLeft, 0.001f)
        assertEquals(50f, shapes[2].topRight, 0.001f)
    }
}
