/*
 * SPDX-FileCopyrightText: 2023-2026 IacobIacob01
 * SPDX-License-Identifier: Apache-2.0
 */

package com.dot.gallery.data.mediastore

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SmallTest
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

/** Device tier: [MediaQuery] reads Android constants on init, which JVM stubs cannot provide. */
@RunWith(AndroidJUnit4::class)
@SmallTest
class MediaQueryNormalizeTest {

    @Test
    fun cr3FiledAsOctetStreamBecomesCanonCr3() {
        assertEquals(
            "image/x-canon-cr3",
            MediaQuery.normalizeImageMimeType("IMG_1.CR3", "application/octet-stream"),
        )
    }

    @Test
    fun otherExtraExtensionsKeepImageSlashExtension() {
        assertEquals("image/jxl", MediaQuery.normalizeImageMimeType("a.jxl", "application/octet-stream"))
    }

    @Test
    fun imageMimeIsUntouched() {
        assertEquals("image/jpeg", MediaQuery.normalizeImageMimeType("a.jpg", "image/jpeg"))
    }

    @Test
    fun unknownExtensionIsUntouched() {
        assertEquals("application/octet-stream", MediaQuery.normalizeImageMimeType("a.txt", "application/octet-stream"))
    }
}
