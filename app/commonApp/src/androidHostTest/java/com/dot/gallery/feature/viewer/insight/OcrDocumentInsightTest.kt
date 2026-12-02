/*
 * SPDX-FileCopyrightText: 2023-2026 IacobIacob01
 * SPDX-License-Identifier: Apache-2.0
 */

package com.dot.gallery.feature.viewer.insight

import com.dot.gallery.core.insight.ImageQuad
import com.dot.gallery.core.insight.TextUnit
import com.dot.gallery.core.insight.TextWord
import com.dot.gallery.core.ocr.domain.NormalizedQuad
import com.dot.gallery.core.ocr.domain.OcrDocument
import com.dot.gallery.core.ocr.domain.OcrLine
import com.dot.gallery.core.ocr.domain.OcrWord
import org.junit.Assert.assertEquals
import org.junit.Test

class OcrDocumentInsightTest {
    @Test
    fun eachLineKeepsThePackThatReadIt() {
        val document = OcrDocument(
            sourceWidth = 100,
            sourceHeight = 100,
            fullText = "Hello\nمرحبا\nold",
            lines = listOf(
                line("a", 0, "Hello", 0, "latin"),
                line("b", 1, "مرحبا", 6, "arabic"),
                // Stored before lines recorded their pack.
                line("c", 2, "old", 12, null),
            ),
        )
        val insight = document.toInsight(packId = "latin")!!
        assertEquals(listOf("latin", "arabic", "latin"), insight.lines.map { it.packId })
    }

    @Test
    fun wordsCarryOffsetsRelativeToTheirLine() {
        val document = OcrDocument(
            sourceWidth = 100,
            sourceHeight = 100,
            fullText = "Hello\nworld",
            lines = listOf(
                line("a", 0, "Hello", 0, "latin", listOf(word("a0", 0, "Hello", 0))),
                line("b", 1, "world", 6, "latin", listOf(word("b0", 1, "world", 6))),
            ),
        )
        val insight = document.toInsight(packId = "latin")!!
        assertEquals(listOf(TextWord("world", 0, 5, insight.lines[1].words[0].quad)), insight.lines[1].words)
        assertEquals(listOf(TextUnit(0, 0, 5, insight.lines[0].words[0].quad), TextUnit(1, 0, 5, insight.lines[1].words[0].quad)), insight.units)
    }

    @Test
    fun lineWithoutWordsIsOneWholeLineUnit() {
        val document = OcrDocument(
            sourceWidth = 100,
            sourceHeight = 100,
            fullText = "Hello there",
            lines = listOf(line("a", 0, "Hello there", 0, "latin")),
        )
        val insight = document.toInsight(packId = "latin")!!
        assertEquals(listOf(TextUnit(0, 0, 11, insight.lines[0].quad)), insight.units)
    }

    private fun word(id: String, readingIndex: Int, text: String, start: Int) = OcrWord(
        id = id,
        readingIndex = readingIndex,
        text = text,
        startOffset = start,
        endOffset = start + text.length,
        quad = NormalizedQuad.axisAligned(0.1f, 0.1f, 0.2f, 0.15f),
        confidence = 0.9f,
    )

    private fun line(
        id: String,
        index: Int,
        text: String,
        start: Int,
        packId: String?,
        words: List<OcrWord> = emptyList(),
    ) = OcrLine(
        id = id,
        readingIndex = index,
        text = text,
        startOffset = start,
        endOffset = start + text.length,
        quad = NormalizedQuad.axisAligned(0.1f, 0.1f * (index + 1), 0.5f, 0.1f * (index + 1) + 0.05f),
        confidence = 0.9f,
        words = words,
        packId = packId,
    )
}
