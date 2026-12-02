/*
 * SPDX-FileCopyrightText: 2023-2026 IacobIacob01
 * SPDX-License-Identifier: Apache-2.0
 */

package com.dot.gallery.core.ocr

import com.dot.gallery.core.ocr.text.CtcDecoder
import com.dot.gallery.core.ocr.text.OcrScriptMask
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test

class OcrScriptMaskTest {
    private val dictionary = listOf("a", "é", "中", "か", "Ж", "1", "%")

    @Test
    fun latinScriptAllowsOnlyLatinAndNeutralClasses() {
        val mask = OcrScriptMask.allowedClasses(dictionary, classCount = 9, blankIndex = 0, scripts = listOf("Latn"))
        assertArrayEquals(booleanArrayOf(true, true, true, false, false, false, true, true, true), mask)
    }

    @Test
    fun chineseAndJapaneseAllowHanKanaAndNeutralClasses() {
        val mask = OcrScriptMask.allowedClasses(dictionary, classCount = 9, blankIndex = 0, scripts = listOf("Hans", "Jpan"))
        assertArrayEquals(booleanArrayOf(true, false, false, true, true, false, true, true, true), mask)
    }

    @Test
    fun decoderEmitsTheBestAllowedClassWhenTheTopOneIsMasked() {
        // Class 5 (Ж) is the top probability at the only step; Hans and Jpan do not allow it.
        val probabilities = floatArrayOf(0.01f, 0.01f, 0.01f, 0.6f, 0.01f, 0.9f, 0.01f, 0.01f, 0.01f)
        val mask = OcrScriptMask.allowedClasses(dictionary, classCount = 9, blankIndex = 0, scripts = listOf("Hans", "Jpan"))
        val result = CtcDecoder.decode(
            probabilities, 1, 9, dictionary, blankIndex = 0, probabilities = true, allowed = mask,
        )!!
        assertEquals("中", result.text)
        assertEquals(0.6f, result.tokens.single().confidence, 0.0001f)
    }
}
