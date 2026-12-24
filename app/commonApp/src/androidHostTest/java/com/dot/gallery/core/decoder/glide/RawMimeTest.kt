/*
 * SPDX-FileCopyrightText: 2023-2026 IacobIacob01
 * SPDX-License-Identifier: Apache-2.0
 */

package com.dot.gallery.core.decoder.glide

import android.net.TestUri
import com.dot.gallery.domain.model.UriMedia
import com.dot.gallery.domain.util.isRaw
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RawMimeTest {

    private fun media(label: String, mimeType: String) = UriMedia(
        id = 1L,
        label = label,
        uri = TestUri("content://media/external/images/media/1"),
        path = "/storage/emulated/0/DCIM/$label",
        relativePath = "DCIM/",
        albumID = 2L,
        albumLabel = "DCIM",
        timestamp = 10L,
        fullDate = "2026-01-01",
        mimeType = mimeType,
        favorite = 0,
        trashed = 0,
        size = 1234L,
        duration = null,
    )

    @Test
    fun cameraRawMimesAreRaw() {
        assertTrue(RawMime.isCameraRaw("image/x-sony-arw"))
        assertTrue(RawMime.isCameraRaw("image/x-canon-cr2"))
        assertTrue(RawMime.isCameraRaw("image/x-adobe-dng"))
        assertTrue(RawMime.isCameraRaw("image/x-nikon-nef"))
        assertTrue(RawMime.isCameraRaw("image/x-fuji-raf"))
        assertTrue(RawMime.isCameraRaw("image/x-panasonic-rw2"))
    }

    @Test
    fun mimeIsNormalisedBeforeMatching() {
        assertTrue(RawMime.isCameraRaw("IMAGE/X-SONY-ARW; foo=bar"))
        assertTrue(RawMime.isCameraRaw("  image/x-sony-arw  "))
    }

    @Test
    fun excludedMimesAreNotRaw() {
        listOf(
            "image/vnd.adobe.photoshop",
            "image/x-photoshop",
            "image/x-ms-bmp",
            "image/x-bmp",
            "image/x-windows-bmp",
            "image/vnd.wap.wbmp",
            "image/x-icon",
            "image/vnd.microsoft.icon",
            "image/vnd.ms-photo",
            "image/x-jxl",
            "image/x-tiff",
        ).forEach { assertFalse(it, RawMime.isCameraRaw(it)) }
    }

    @Test
    fun nonRawMimesAreNotRaw() {
        assertFalse(RawMime.isCameraRaw("image/jpeg"))
        assertFalse(RawMime.isCameraRaw("image/tiff"))
        assertFalse(RawMime.isCameraRaw(""))
        assertFalse(RawMime.isCameraRaw(null))
    }

    @Test
    fun mediaIsRawUsesSharedMimeRule() {
        assertFalse(media("a.psd", "image/x-photoshop").isRaw)
        assertFalse(media("a.bmp", "image/x-ms-bmp").isRaw)
        assertTrue(media("a.arw", "image/x-sony-arw").isRaw)
    }

    @Test
    fun mediaIsRawFallsBackToExtension() {
        assertTrue(media("a.dng", "image/dng").isRaw)
    }
}
