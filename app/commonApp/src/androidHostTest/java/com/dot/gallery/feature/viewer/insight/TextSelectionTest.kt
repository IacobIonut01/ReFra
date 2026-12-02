/*
 * SPDX-FileCopyrightText: 2023-2026 IacobIacob01
 * SPDX-License-Identifier: Apache-2.0
 */

package com.dot.gallery.feature.viewer.insight

import androidx.compose.ui.geometry.Offset
import com.dot.gallery.core.insight.ImageQuad
import com.dot.gallery.core.insight.TextInsight
import com.dot.gallery.core.insight.TextLine
import com.dot.gallery.core.insight.TextWord
import org.junit.Assert.assertEquals
import org.junit.Test

class TextSelectionTest {
    private val insight = TextInsight.of(
        listOf(
            TextLine(
                text = "The quick fox",
                quad = box(0f, 0f, 0.5f, 0.1f),
                confidence = 0.9f,
                packId = "latin",
                words = listOf(
                    word("The", 0, box(0f, 0f, 0.1f, 0.1f)),
                    word("quick", 4, box(0.15f, 0f, 0.3f, 0.1f)),
                    word("fox", 10, box(0.35f, 0f, 0.5f, 0.1f)),
                ),
            ),
            TextLine(
                text = "Hello world",
                quad = box(0f, 0.2f, 0.5f, 0.3f),
                confidence = 0.9f,
                packId = "latin",
                words = listOf(
                    word("Hello", 0, box(0f, 0.2f, 0.2f, 0.3f)),
                    word("world", 6, box(0.25f, 0.2f, 0.45f, 0.3f)),
                ),
            ),
            TextLine(
                text = "Tail",
                quad = box(0f, 0.4f, 0.2f, 0.5f),
                confidence = 0.9f,
                packId = "latin",
            ),
        )
    )!!

    @Test
    fun singleWordIsItsOwnText() {
        assertEquals("quick", TextSelection.single(1).text(insight))
    }

    @Test
    fun rangeAcrossLinesJoinsEachLinesSpanWithNewlines() {
        assertEquals("fox\nHello", TextSelection(2, 3).text(insight))
    }

    @Test
    fun lineWithoutWordsIsSelectedWhole() {
        assertEquals(TextSelection(5, 5), TextSelection.line(insight, 2))
        assertEquals("Tail", TextSelection.line(insight, 2)!!.text(insight))
    }

    @Test
    fun allIsTheWholeText() {
        assertEquals("The quick fox\nHello world\nTail", TextSelection.all(insight).text(insight))
    }

    @Test
    fun convexHullOfAdjacentBoxesIsTheirOuterRectangle() {
        val points = listOf(box(0f, 0f, 1f, 1f), box(1f, 0f, 2f, 1f), box(2f, 0f, 3f, 1f)).flatMap(::corners)

        val hull = convexHull(points)

        assertEquals(4, hull.size)
        assertEquals(setOf(Offset(0f, 0f), Offset(3f, 0f), Offset(3f, 1f), Offset(0f, 1f)), hull.toSet())
    }

    @Test
    fun convexHullOfVerticalStackIsTheirOuterRectangle() {
        val points = listOf(box(0f, 2f, 1f, 3f), box(0f, 0f, 1f, 1f), box(0f, 1f, 1f, 2f)).flatMap(::corners)

        val hull = convexHull(points)

        assertEquals(setOf(Offset(0f, 0f), Offset(1f, 0f), Offset(1f, 3f), Offset(0f, 3f)), hull.toSet())
    }

    private fun box(left: Float, top: Float, right: Float, bottom: Float) =
        ImageQuad(left, top, right, top, right, bottom, left, bottom)

    private fun word(text: String, start: Int, quad: ImageQuad) = TextWord(text, start, start + text.length, quad)

    private fun corners(quad: ImageQuad) = (0..3).map { Offset(quad.x(it), quad.y(it)) }
}
