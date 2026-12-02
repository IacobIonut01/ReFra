/*
 * SPDX-FileCopyrightText: 2023-2026 IacobIacob01
 * SPDX-License-Identifier: Apache-2.0
 */

package com.dot.gallery.core.ocr.catalog

import java.io.File
import java.security.MessageDigest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class OcrCatalogValidatorTest {
    private val catalog = OcrCatalogFixtures.catalog()

    @Test
    fun theCommittedCatalogIsValidAndHasTheNewModels() {
        assertEquals(OcrCatalogValidator.SCHEMA_VERSION, catalog.schemaVersion)
        val ids = catalog.models.map { it.id }.toSet()
        assertTrue(ids.containsAll(setOf("ppocrv6-small-det", "pp-lcnet-x0-25-textline-ori", "ppocrv6-small-rec")))
        assertTrue(ids.none { it in setOf("pp-ocrv5-mobile-det", "pp-ocrv5-mobile-rec-en", "pp-ocrv5-mobile-rec-latin", "pp-ocrv5-mobile-rec-cjk") })
    }

    @Test
    fun aHostedFileNeedsADerivedFrom() {
        val det = catalog.model("ppocrv6-small-det")!!
        assertRejected(replaceArtifact(det) { it.copy(derivedFrom = null) }, "is hosted but has no derivedFrom")
    }

    @Test
    fun derivedFromMustBeTheSameRepositoryAndCommit() {
        val det = catalog.model("ppocrv6-small-det")!!
        val otherCommit = det.onnx.derivedFrom!!.url.replace(det.commit, "0".repeat(40))
        assertRejected(replaceArtifact(det) { it.copy(derivedFrom = it.derivedFrom!!.copy(url = otherCommit)) }, "derived from a file outside")
        val otherRepo = det.onnx.derivedFrom!!.url.replace(det.repository, "PaddlePaddle/Other")
        assertRejected(replaceArtifact(det) { it.copy(derivedFrom = it.derivedFrom!!.copy(url = otherRepo)) }, "derived from a file outside")
    }

    @Test
    fun aHostedUrlOutsideTheHostedFolderIsRejected() {
        val det = catalog.model("ppocrv6-small-det")!!
        val elsewhere = replaceArtifact(det) { it.copy(url = "https://example.com/" + it.fileName) }
        assertRejected(elsewhere, "is not pinned to its commit")
    }

    @Test
    fun orientationModelNeedsTwoLabelsAndAFlipIndexInRange() {
        val ori = catalog.model("pp-lcnet-x0-25-textline-ori")!!
        assertRejected(replaceModel(ori) { it.copy(orientationContract = it.orientationContract!!.copy(labels = listOf("0", "90", "180"))) }, "invalid orientation contract")
        assertRejected(replaceModel(ori) { it.copy(orientationContract = it.orientationContract!!.copy(flipLabelIndex = 2)) }, "invalid orientation contract")
        assertRejected(replaceModel(ori) { it.copy(orientationContract = it.orientationContract!!.copy(threshold = 0.0)) }, "invalid orientation contract")
    }

    @Test
    fun aPackResolvesAtMostOneOrientationModel() {
        val second = catalog.model("pp-lcnet-x0-25-textline-ori")!!.copy(id = "pp-lcnet-x0-25-textline-ori-b")
        val withSecond = catalog.copy(
            models = catalog.models.map { model ->
                if (model.id == "ppocrv6-small-rec") model.copy(dependencies = model.dependencies + second.id) else model
            } + second,
        )
        assertRejected(withSecond, "at most one orientation model")
    }

    @Test
    fun hostedFilesMatchTheirCatalogSizeAndSha() {
        val hosted = File(OcrCatalogFixtures.catalogDir, "hosted/ocr")
        val artifacts = catalog.models.flatMap { it.artifacts }.filter { it.url.startsWith(OcrCatalogValidator.HOSTED_PREFIX) }
        assertEquals(2, artifacts.size)
        artifacts.forEach { artifact ->
            val file = File(hosted, artifact.fileName)
            assertTrue("missing ${file.path}", file.isFile)
            assertEquals("size of ${artifact.fileName}", artifact.sizeBytes, file.length())
            assertEquals("SHA-256 of ${artifact.fileName}", artifact.sha256, sha256(file.readBytes()))
        }
    }

    private fun replaceArtifact(model: OcrCatalogModel, change: (OcrArtifact) -> OcrArtifact): OcrModelCatalog =
        replaceModel(model) { m -> m.copy(artifacts = m.artifacts.map { a -> if (a.fileName.endsWith(".onnx")) change(a) else a }) }

    private fun replaceModel(model: OcrCatalogModel, change: (OcrCatalogModel) -> OcrCatalogModel): OcrModelCatalog =
        catalog.copy(models = catalog.models.map { if (it.id == model.id) change(it) else it })

    private fun assertRejected(candidate: OcrModelCatalog, expected: String) {
        try {
            OcrCatalogValidator.validate(candidate)
            fail("expected a rejection containing: $expected")
        } catch (e: OcrCatalogException) {
            assertTrue(e.message.orEmpty(), e.message.orEmpty().contains(expected))
        }
    }

    private fun sha256(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
}
