/*
 * SPDX-FileCopyrightText: 2023-2026 IacobIacob01
 * SPDX-License-Identifier: Apache-2.0
 */

package com.dot.gallery.core.ocr.model

import com.dot.gallery.core.ocr.catalog.OcrCatalogFixtures
import com.dot.gallery.core.ocr.catalog.OcrCatalogModel
import com.dot.gallery.core.ocr.catalog.OcrDependencyResolver
import com.dot.gallery.core.ocr.catalog.OcrModelRole
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class OcrPackCompletenessTest {
    private val catalog = OcrCatalogFixtures.catalog()
    private val resolver = OcrDependencyResolver(catalog)
    private val finder = "ppocrv6-small-det"
    private val direction = "pp-lcnet-x0-25-textline-ori"
    private val sharedRecognizer = "ppocrv6-small-rec"
    private val greekRecognizer = "pp-ocrv5-mobile-rec-greek"

    private fun missingWith(vararg available: String): (String) -> List<OcrCatalogModel> =
        { packId -> resolver.resolvePack(packId).filter { it.id !in available } }

    private fun missingRoles(packId: String, vararg available: String) =
        OcrPackCompleteness.missingRoles(catalog.pack(packId)!!, missingWith(*available)(packId))

    @Test
    fun aRecognizerAloneLeavesItsPacksNeedingTheSharedFiles() {
        // #1652: only the recognizer shared by Latin, English only and Chinese and Japanese was added.
        assertEquals(listOf(OcrModelRole.DETECTOR, OcrModelRole.ORIENTATION), missingRoles("latin", sharedRecognizer))
        assertEquals(
            mapOf(listOf(OcrModelRole.DETECTOR, OcrModelRole.ORIENTATION) to listOf("latin", "english", "cjk")),
            OcrPackCompleteness.stillNeeded(catalog.packs, missingWith(sharedRecognizer)),
        )
    }

    @Test
    fun onlyTheFilesStillMissingAreListed() {
        assertEquals(listOf(OcrModelRole.ORIENTATION), missingRoles("latin", finder, sharedRecognizer))
        assertEquals(listOf(OcrModelRole.DETECTOR), missingRoles("greek", direction, greekRecognizer))
    }

    @Test
    fun sharedFilesAloneMakeNoPackIncomplete() {
        assertNull(missingRoles("greek", finder, direction))
        assertNull(missingRoles("greek", finder))
        assertEquals(emptyMap<List<OcrModelRole>, List<String>>(), OcrPackCompleteness.stillNeeded(catalog.packs, missingWith(finder, direction)))
    }

    @Test
    fun readyAndUntouchedPacksAreNotIncomplete() {
        assertNull(missingRoles("latin", finder, direction, sharedRecognizer))
        assertNull(missingRoles("latin"))
        assertEquals(
            emptyMap<List<OcrModelRole>, List<String>>(),
            OcrPackCompleteness.stillNeeded(catalog.packs, missingWith(finder, direction, sharedRecognizer)),
        )
    }

    @Test
    fun packsNeedingTheSameFilesShareOneEntryInCatalogOrder() {
        assertEquals(
            mapOf(listOf(OcrModelRole.DETECTOR, OcrModelRole.ORIENTATION) to listOf("latin", "english", "cjk", "greek")),
            OcrPackCompleteness.stillNeeded(catalog.packs, missingWith(sharedRecognizer, greekRecognizer)),
        )
    }
}
