/*
 * SPDX-FileCopyrightText: 2023-2026 IacobIacob01
 * SPDX-License-Identifier: Apache-2.0
 */

package com.dot.gallery.app.presentation.settings.subsettings

import com.dot.gallery.core.ocr.catalog.OcrCatalogFixtures
import com.dot.gallery.core.ocr.catalog.OcrCatalogModel
import com.dot.gallery.core.ocr.catalog.OcrDependencyResolver
import com.dot.gallery.core.ocr.catalog.OcrModelRole
import com.dot.gallery.feature.settings.ui.OcrMissingFiles
import com.dot.gallery.feature.settings.ui.OcrPackStatus
import com.dot.gallery.feature.settings.ui.OcrVerifiedFile
import com.dot.gallery.feature.settings.ui.OcrVerifiedResult
import org.junit.Assert.assertEquals
import org.junit.Test

class OcrPackStatusMappingTest {
    private val catalog = OcrCatalogFixtures.catalog()
    private val resolver = OcrDependencyResolver(catalog)
    private val finder = catalog.model("ppocrv6-small-det")!!
    private val direction = catalog.model("pp-lcnet-x0-25-textline-ori")!!
    private val sharedRecognizer = catalog.model("ppocrv6-small-rec")!!
    private val greekRecognizer = catalog.model("pp-ocrv5-mobile-rec-greek")!!
    private val sharedPacks = listOf("latin", "english", "cjk")

    private fun missingWith(vararg available: OcrCatalogModel): (String) -> List<OcrCatalogModel> =
        { packId -> resolver.resolvePack(packId).filter { it !in available } }

    private fun offline(packId: String, vararg available: OcrCatalogModel) =
        ocrNotReadyStatus(catalog.pack(packId)!!, missingWith(*available)(packId), downloadsAllowed = false)

    private fun online(packId: String, vararg available: OcrCatalogModel) =
        ocrNotReadyStatus(catalog.pack(packId)!!, missingWith(*available)(packId), downloadsAllowed = true)

    @Test
    fun aPackWithOnlyItsRecognizerIsIncompleteNotNotAdded() {
        val roles = listOf(OcrModelRole.DETECTOR, OcrModelRole.ORIENTATION)
        assertEquals(OcrPackStatus.Incomplete(roles, null), offline("latin", sharedRecognizer))
        assertEquals(
            OcrPackStatus.Incomplete(roles, finder.onnx.sizeBytes + direction.onnx.sizeBytes),
            online("latin", sharedRecognizer),
        )
    }

    @Test
    fun aPackWithoutItsOwnFileIsNotAdded() {
        assertEquals(OcrPackStatus.NotAdded(null), offline("greek"))
        assertEquals(OcrPackStatus.NotAdded(null), offline("greek", finder, direction, sharedRecognizer))
        assertEquals(
            OcrPackStatus.NotAdded(greekRecognizer.onnx.sizeBytes),
            online("greek", finder, direction),
        )
    }

    @Test
    fun theSheetNamesTheFilesStillNeededByThePacksOfAnAddedRecognizer() {
        val files = listOf(
            OcrVerifiedFile("ppocrv6-small-rec-f16w.onnx", OcrVerifiedResult.ADDED, OcrModelRole.RECOGNIZER, sharedPacks),
            OcrVerifiedFile("greek.onnx", OcrVerifiedResult.ALTERED, OcrModelRole.RECOGNIZER, listOf("greek")),
            OcrVerifiedFile("notes.txt", OcrVerifiedResult.UNKNOWN),
        )
        assertEquals(
            listOf(OcrMissingFiles(sharedPacks, listOf(OcrModelRole.DETECTOR, OcrModelRole.ORIENTATION))),
            ocrStillNeeded(files, catalog, missingWith(sharedRecognizer)),
        )
    }

    @Test
    fun theSheetOnlyListsTouchedPacksThatAreNotReady() {
        val recognizer = OcrVerifiedFile("rec.onnx", OcrVerifiedResult.ADDED, OcrModelRole.RECOGNIZER, sharedPacks)
        val finderFile = OcrVerifiedFile("det.onnx", OcrVerifiedResult.ADDED, OcrModelRole.DETECTOR, catalog.packs.map { it.id })
        // The finder touches every pack, but only those with their own file on the device still need something.
        assertEquals(
            listOf(OcrMissingFiles(sharedPacks, listOf(OcrModelRole.ORIENTATION))),
            ocrStillNeeded(listOf(finderFile), catalog, missingWith(finder, sharedRecognizer)),
        )
        assertEquals(emptyList<OcrMissingFiles>(), ocrStillNeeded(listOf(finderFile), catalog, missingWith(finder)))
        assertEquals(emptyList<OcrMissingFiles>(), ocrStillNeeded(listOf(recognizer), catalog, missingWith(finder, direction, sharedRecognizer)))
        // A pack that is incomplete but untouched by this pick stays on its row only.
        assertEquals(emptyList<OcrMissingFiles>(), ocrStillNeeded(listOf(recognizer), catalog, missingWith(greekRecognizer)))
    }
}
