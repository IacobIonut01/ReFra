/*
 * SPDX-FileCopyrightText: 2023-2026 IacobIacob01
 * SPDX-License-Identifier: Apache-2.0
 */

package com.dot.gallery.core.ocr

import com.dot.gallery.core.ocr.engine.OcrLineAcceptance
import com.dot.gallery.core.ocr.engine.OcrPackRouter
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OcrLineAcceptanceTest {
    @Test
    fun shortLinesNeedAVeryConfidentRead() {
        assertTrue(OcrLineAcceptance.accepts("3", 0.95f))
        assertFalse(OcrLineAcceptance.accepts("3", 0.85f))
        assertFalse(OcrLineAcceptance.accepts("*", 0.99f))
        assertFalse(OcrLineAcceptance.accepts("ab", 0.89f))
        assertTrue(OcrLineAcceptance.accepts("ab", 0.90f))
    }

    @Test
    fun longerLinesNeedOnlyTheMinimumConfidence() {
        assertTrue(OcrLineAcceptance.accepts("abc", 0.61f))
        assertFalse(OcrLineAcceptance.accepts("abc", 0.59f))
    }

    @Test
    fun cjkCharactersCountAsTwoColumns() {
        assertTrue(OcrLineAcceptance.accepts("出口", 0.80f))
        assertFalse(OcrLineAcceptance.accepts("口", 0.85f))
        assertTrue(OcrLineAcceptance.accepts("口", 0.92f))
    }

    @Test
    fun otherNumbersCountAsText() {
        assertTrue(OcrLineAcceptance.accepts("½", 0.95f))
    }

    @Test
    fun flippedReadsNeedAClearMarginAndConfidence() {
        assertFalse(OcrPackRouter.prefersFlipped(0.50f, 0.84f))
        assertTrue(OcrPackRouter.prefersFlipped(0.50f, 0.86f))
        assertFalse(OcrPackRouter.prefersFlipped(0.83f, 0.87f))
    }
}
