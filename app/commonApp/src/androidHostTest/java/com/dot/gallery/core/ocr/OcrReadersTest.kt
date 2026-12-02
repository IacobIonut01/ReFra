/*
 * SPDX-FileCopyrightText: 2023-2026 IacobIacob01
 * SPDX-License-Identifier: Apache-2.0
 */

package com.dot.gallery.core.ocr

import com.dot.gallery.core.ocr.catalog.OcrCatalogFixtures
import com.dot.gallery.core.ocr.engine.OcrReaders
import com.dot.gallery.core.ocr.engine.OcrRevision
import com.dot.gallery.core.ocr.text.OcrScriptMask
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class OcrReadersTest {
    private val recognizerOf = mapOf(
        "english" to "ppocrv6-small-rec", "latin" to "ppocrv6-small-rec", "cjk" to "ppocrv6-small-rec",
        "korean" to "pp-ocrv5-mobile-rec-korean",
    )

    @Test
    fun packsSharingARecognizerAreOneReader() {
        val readers = OcrReaders.plan(listOf("english", "cjk"), recognizerOf::getValue)
        assertEquals(1, readers.size)
        assertEquals("ppocrv6-small-rec", readers.single().id)
        assertEquals("english", readers.single().primary)
    }

    @Test
    fun aSharedReaderUnionsItsPacksScripts() {
        val catalog = OcrCatalogFixtures.catalog()
        val scripts = listOf("english", "cjk").flatMap { catalog.pack(it)!!.scripts }.distinct().sorted()
        assertEquals(listOf("Hans", "Hant", "Jpan", "Latn"), scripts)
        val mask = OcrScriptMask.allowedClasses(listOf("a", "中"), 4, 0, scripts)
        assertTrue(mask[2])
    }

    @Test
    fun differentRecognizersAreSeparateReaders() {
        val readers = OcrReaders.plan(listOf("korean", "latin"), recognizerOf::getValue)
        assertEquals(listOf("pp-ocrv5-mobile-rec-korean", "ppocrv6-small-rec"), readers.map { it.id })
    }

    @Test
    fun revisionChangesWithDetectorOrientationOrRecognizer() {
        val d = "d".repeat(64)
        val o = "o".repeat(64)
        val packs = listOf("english" to "a".repeat(64), "korean" to "b".repeat(64))
        val base = OcrRevision.of(d, o, packs)
        assertTrue(base.startsWith("ocr2:"))
        assertTrue(base.contains(":a1:"))
        assertNotEquals(base, OcrRevision.of("e".repeat(64), o, packs))
        assertNotEquals(base, OcrRevision.of(d, "p".repeat(64), packs))
        assertNotEquals(base, OcrRevision.of(d, null, packs))
        assertNotEquals(base, OcrRevision.of(d, o, listOf("english" to "c".repeat(64), "korean" to "b".repeat(64))))
    }
}
