/*
 * SPDX-FileCopyrightText: 2023-2026 IacobIacob01
 * SPDX-License-Identifier: Apache-2.0
 */

package com.dot.gallery.app.presentation.settings.subsettings

import org.junit.Assert.assertEquals
import org.junit.Test

class OcrPackListUrlTest {
    @Test
    fun aReleaseLinksThePackListOfItsOwnCommit() {
        // The 6.0.0-60007 nightly bundled the PP-OCRv5 catalog while main already listed PP-OCRv6 (#1536).
        assertEquals(
            "https://github.com/IacobIonut01/ReFra/blob/d56747ada111193e1dab192b596b1838b1d48968/app/ml-models/catalog/PACKS.md",
            ocrPackListUrl("d56747ada111193e1dab192b596b1838b1d48968"),
        )
    }

    @Test
    fun aBuildWithoutACommitLinksMain() {
        val main = "https://github.com/IacobIonut01/ReFra/blob/main/app/ml-models/catalog/PACKS.md"
        assertEquals(main, ocrPackListUrl(""))
        assertEquals(main, ocrPackListUrl("fatal not a git repository"))
    }
}
