package com.dot.gallery.core.decoder.format

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SmallTest
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Platform-undecodable HEIF/AVIF must be routed to the software decoder rather than the platform.
 *
 * [heic_hevc422_10bit_64.heic] is a 64x64 10-bit 4:2:2 HEVC Range Extensions HEIC (libheif
 * heif-enc, chroma=422). [avif_av1_420_8bit_7728x5152.avif] is a flat 8-bit 4:2:0 AV1 AVIF
 * (libaom) at 40 MP; the platform AV1 decoders reject that coded size on the lab Pixel 6.
 */
@RunWith(AndroidJUnit4::class)
@SmallTest
class HeifPlatformRoutingDeviceTest {

    private fun asset(name: String): ByteArray =
        InstrumentationRegistry.getInstrumentation().context.assets.open(name)
            .use { it.readBytes() }

    @Test
    fun hevc422TenBitIsRoutedToSoftwareAndDecodes() {
        val bytes = asset("heic_hevc422_10bit_64.heic")
        val coding = HeifBitstreamProbe.coding(bytes)
        assertEquals(HeifCodec.HEVC, coding.codec)
        assertEquals(10, coding.maxBitDepth)
        assertEquals(true, coding.unsupportedProfile)
        assertEquals(true, HeifBitstreamProbe.needsSoftwareDecode(bytes))

        val decoded = HeifDecodeEngine.decode(bytes, 0, 0)
        assertNotNull(decoded)
        assertEquals(64, decoded!!.width)
        assertEquals(64, decoded.height)
    }

    @Test
    fun av1BeyondPlatformDecoderSizeIsRoutedToSoftwareAndDecodes() {
        val bytes = asset("avif_av1_420_8bit_7728x5152.avif")
        val coding = HeifBitstreamProbe.coding(bytes)
        assertEquals(HeifCodec.AV1, coding.codec)
        assertEquals(7728, coding.maxCodedWidth)
        assertEquals(5152, coding.maxCodedHeight)

        val platformSupports = PlatformHeifCodecs.supportsCodedSize(HeifCodec.AV1, 7728, 5152)
        assertEquals(!platformSupports, HeifBitstreamProbe.needsSoftwareDecode(bytes))

        val decoded = HeifDecodeEngine.decode(bytes, 512, 512)
        assertNotNull(decoded)
    }
}
