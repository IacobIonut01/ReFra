/*
 * SPDX-FileCopyrightText: 2023-2026 IacobIacob01
 * SPDX-License-Identifier: Apache-2.0
 */

package com.dot.gallery.core.ocr.model

import com.dot.gallery.core.ocr.catalog.OcrModelRole
import org.junit.Assert.assertEquals
import org.junit.Test

class OcrInstalledSizesTest {
    private val det = OcrInstalledSizes.Model("det", OcrModelRole.DETECTOR, 5)
    private val ori = OcrInstalledSizes.Model("ori", OcrModelRole.ORIENTATION, 1)
    private val shared = OcrInstalledSizes.Model("shared-rec", OcrModelRole.RECOGNIZER, 10)
    private val greek = OcrInstalledSizes.Model("greek-rec", OcrModelRole.RECOGNIZER, 8)

    @Test
    fun theFinderAndOrientationAreChargedOnceToTheFirstInstalledPack() {
        val charged = OcrInstalledSizes.charged(listOf(
            "english" to listOf(det, ori, shared),
            "cjk" to listOf(det, ori, shared),
        ))
        assertEquals(mapOf("english" to 16L, "cjk" to 0L), charged.mapValues { it.value })
    }

    @Test
    fun aRecognizerSharedByTwoPacksIsChargedOnce() {
        val charged = OcrInstalledSizes.charged(listOf(
            "english" to listOf(det, ori, shared),
            "latin" to listOf(det, ori, shared),
            "greek" to listOf(det, ori, greek),
        ))
        assertEquals(16L, charged["english"])
        assertEquals(0L, charged["latin"])
        assertEquals(8L, charged["greek"])
        assertEquals(24L, charged.values.sum())
    }

    @Test
    fun noInstalledPackMeansNoCarrier() {
        assertEquals(null, OcrInstalledSizes.finderCarrier(emptyList()))
    }
}
