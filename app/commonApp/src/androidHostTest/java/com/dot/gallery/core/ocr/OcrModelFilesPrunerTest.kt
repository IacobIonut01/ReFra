/*
 * SPDX-FileCopyrightText: 2023-2026 IacobIacob01
 * SPDX-License-Identifier: Apache-2.0
 */

package com.dot.gallery.core.ocr

import com.dot.gallery.core.ocr.catalog.OcrCatalogFixtures
import com.dot.gallery.core.ocr.model.OcrModelFilesPruner
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class OcrModelFilesPrunerTest {
    @get:Rule
    val folder = TemporaryFolder()

    @Test
    fun removesRetiredModelsAndSupersededHashes() {
        val catalog = OcrCatalogFixtures.catalog()
        val root = folder.newFolder("ocr")
        val current = catalog.model("ppocrv6-small-det")!!.onnx.sha256
        val stale = "0".repeat(64)
        val currentDir = File(root, "ppocrv6-small-det/$current").apply { mkdirs() }
        File(currentDir, "ppocrv6-small-det-f16w.onnx").writeText("x")
        File(root, "ppocrv6-small-det/$stale").apply { mkdirs() }.resolve("old.onnx").writeText("y")
        File(root, "pp-ocrv5-mobile-det/${"1".repeat(64)}").apply { mkdirs() }.resolve("gone.onnx").writeText("z")

        val removed = OcrModelFilesPruner.prune(root, catalog).sorted()

        assertEquals(listOf("pp-ocrv5-mobile-det", "ppocrv6-small-det/$stale"), removed)
        assertTrue(File(currentDir, "ppocrv6-small-det-f16w.onnx").isFile)
    }

    @Test
    fun aMissingRootPrunesNothing() {
        assertEquals(emptyList<String>(), OcrModelFilesPruner.prune(folder.root.resolve("absent"), OcrCatalogFixtures.catalog()))
    }
}
