/*
 * SPDX-FileCopyrightText: 2023-2026 IacobIacob01
 * SPDX-License-Identifier: Apache-2.0
 */

package com.dot.gallery.core.decoder.glide

import com.bumptech.glide.request.target.Target
import com.dot.gallery.core.decoder.SketchHeifDecoder
import com.dot.gallery.core.decoder.format.planSharedDecode
import com.dot.gallery.core.image.thumbnail.HeavyThumbFormat
import com.dot.gallery.feature.viewer.components.media.HEIF_PLATFORM_PREVIEW_EXTRA
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Regression tests for #1385 (grid-sized HEIC must reach the platform thumbnail) and #1644 (a
 * platform thumbnail too small for the cell must hand the HEIC back to the HEIF decoders).
 */
class HeifPlatformThumbnailRoutingTest {

    @Test
    fun gridSizedPlatformDecodableHeicDefersToPlatformThumbnail() {
        assertTrue(defer(width = 256, height = 256))
        assertTrue(defer(width = 360, height = 512))
    }

    @Test
    fun overTenBitHeifKeepsSoftwareDecode() {
        assertFalse(defer(width = 256, height = 256, heavyFormat = HeavyThumbFormat.HEIF_SW))
    }

    @Test
    fun largeOrUnboundedRequestsKeepFullDecode() {
        assertFalse(defer(width = 513, height = 256))
        assertFalse(defer(width = 1080, height = 1080))
        assertFalse(defer(width = Target.SIZE_ORIGINAL, height = Target.SIZE_ORIGINAL))
        assertFalse(defer(width = 0, height = 256))
    }

    @Test
    fun nonMediaStoreUrisKeepFullDecode() {
        assertFalse(defer(width = 256, height = 256, isMediaStoreUri = false))
    }

    @Test
    fun deferralMatchesMediaStoreLoaderScope() {
        // A deferred request must be one the MediaStore loader accepts, or nothing serves it.
        for (size in listOf(1, 256, 512, 513, Target.SIZE_ORIGINAL)) {
            assertEquals(
                MediaStoreThumbnailModelLoader.coversSize(size, size, maxDimension = CAP),
                defer(width = size, height = size),
            )
        }
    }

    @Test
    fun twoColumnCellIsDeferredToAPlatformThumbnailThatCannotFillIt() {
        // #1644: the window the fallback loader covers. On a 1080x2340 phone the platform caches
        // thumbnails in a 540 px box, so the 4:3 photo's thumbnail is 405 px on its short edge.
        val cap = MediaStoreThumbnailModelLoader.platformThumbnailCap(1080, 2340)
        val twoColumnCell = 538
        val threeColumnCell = 358
        assertTrue(defer(width = twoColumnCell, height = twoColumnCell, maxDimension = cap))
        assertFalse(MediaStoreThumbnailModelLoader.platformThumbnailFills(405, 540, twoColumnCell, twoColumnCell))
        assertTrue(MediaStoreThumbnailModelLoader.platformThumbnailFills(405, 540, threeColumnCell, threeColumnCell))
    }

    @Test
    fun declinedPlatformThumbnailIsDecodedInsteadOfDeferredAgain() {
        // #1644: deferring the reopened stream again sent the cell to Glide's BitmapFactory decode.
        for (size in listOf(1, 256, 360, 512)) {
            assertTrue(defer(width = size, height = size))
            assertFalse(defer(width = size, height = size, platformThumbnailDeclined = true))
        }
    }

    @Test
    fun coverBoxDecodeCoversTheCenterCroppedCell() {
        // Samsung 64 MP HEIC: 9248x6936 coded, displayed 6936x9248 after irot. Fitting the decode
        // inside the 538 px cell gave 404x538, which the centre crop then stretched by 1.33x.
        assertEquals(538 to 718, heifCoverBox(6936, 9248, 538, 538))
        assertEquals(718 to 538, heifCoverBox(9248, 6936, 538, 538))
        val plan = planSharedDecode(6936, 9248, 538, 718)!!
        assertEquals(538, plan.targetW)
        assertEquals(717, plan.targetH)
        assertEquals(404, planSharedDecode(6936, 9248, 538, 538)!!.targetW)
    }

    @Test
    fun coverBoxScalesByTheLargerAxisRatio() {
        val originals = listOf(6936 to 9248, 9248 to 6936, 4000 to 3000, 12000 to 3000, 3000 to 12000, 4032 to 4032)
        val cells = listOf(1 to 1, 256 to 256, 405 to 405, 538 to 538, 300 to 500, 500 to 300)
        for ((origW, origH) in originals) {
            for ((reqW, reqH) in cells) {
                val (boxW, boxH) = heifCoverBox(origW, origH, reqW, reqH)
                val case = "${origW}x$origH -> ${reqW}x$reqH: ${boxW}x$boxH"
                // A fit inside the box covers the cell on both axes...
                assertTrue(case, boxW >= reqW && boxH >= reqH)
                assertTrue(case, boxW.toLong() * origH >= reqH.toLong() * origW)
                assertTrue(case, boxH.toLong() * origW >= reqW.toLong() * origH)
                // ...and is no larger than needed: one edge is the cell's.
                assertTrue(case, boxW == reqW || boxH == reqH)
            }
        }
    }

    @Test
    fun coverBoxNeverUpscalesAndKeepsUnknownSizes() {
        assertEquals(400 to 300, heifCoverBox(400, 300, 1080, 1080))
        assertEquals(538 to 538, heifCoverBox(0, 0, 538, 538))
        assertEquals(0 to 538, heifCoverBox(6936, 9248, 0, 538))
    }

    @Test
    fun viewerPreviewExtraMatchesHeifDecoderKey() {
        assertEquals(SketchHeifDecoder.Factory.PLATFORM_PREVIEW_EXTRA, HEIF_PLATFORM_PREVIEW_EXTRA)
    }

    private fun defer(
        width: Int,
        height: Int,
        isMediaStoreUri: Boolean = true,
        heavyFormat: HeavyThumbFormat? = null,
        maxDimension: Int = CAP,
        platformThumbnailDeclined: Boolean = false,
    ) = shouldDeferHeifToPlatformThumbnail(
        isMediaStoreUri,
        width,
        height,
        heavyFormat,
        maxDimension,
        platformThumbnailDeclined,
    )

    private companion object {
        // Explicit cap: the device-derived default reads display metrics, unavailable on the JVM.
        const val CAP = 512
    }
}
