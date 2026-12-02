/*
 * SPDX-FileCopyrightText: 2023-2026 IacobIacob01
 * SPDX-License-Identifier: Apache-2.0
 */

package com.dot.gallery.core.ocr.model

import com.dot.gallery.core.ocr.catalog.OcrModelRole
import org.junit.Assert.assertEquals
import org.junit.Test

class OcrPackStateRuleTest {
    private val installed = OcrModelAvailability.INSTALLED
    private val linked = OcrModelAvailability.LINKED
    private val missing = OcrModelAvailability.MISSING

    @Test
    fun failedProgressGivesWayWhenEveryModelIsPresent() {
        assertEquals(OcrPackState.Installed, OcrPackStateRule.resolve(OcrPackState.Failed("network"), listOf(installed, installed)))
        assertEquals(OcrPackState.Linked, OcrPackStateRule.resolve(OcrPackState.Failed("network"), listOf(installed, linked)))
    }

    @Test
    fun needsReaddingGivesWayWhenEveryModelIsPresent() {
        assertEquals(OcrPackState.Installed, OcrPackStateRule.resolve(OcrPackState.NeedsReadding, listOf(installed)))
    }

    @Test
    fun downloadingProgressStaysWhileModelsAreMissing() {
        val downloading = OcrPackState.Downloading(10, 100)
        assertEquals(downloading, OcrPackStateRule.resolve(downloading, listOf(installed, missing)))
    }

    @Test
    fun failedProgressStaysWhileAModelIsMissing() {
        val failed = OcrPackState.Failed("network")
        assertEquals(failed, OcrPackStateRule.resolve(failed, listOf(installed, missing)))
    }

    @Test
    fun withoutProgressAMissingOrBrokenModelDecides() {
        assertEquals(OcrPackState.NotInstalled, OcrPackStateRule.resolve(null, listOf(installed, missing)))
        assertEquals(OcrPackState.NeedsReadding, OcrPackStateRule.resolve(null, listOf(installed, OcrModelAvailability.BROKEN_LINK)))
        assertEquals(OcrPackState.Installed, OcrPackStateRule.resolve(null, listOf(installed)))
    }
}
