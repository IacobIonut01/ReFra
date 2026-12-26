package com.dot.gallery.core.decoder

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SketchJxlAcceptTest {

    private val jxlCodestream = byteArrayOf(0xFF.toByte(), 0x0A, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00)
    private val jpeg = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte(), 0x00, 0x10, 0x4A, 0x46)

    @Test
    fun declinesJpegPreviewOfJxlSource() {
        assertFalse(SketchJxlDecoder.Factory.accepts("image/jxl", jpeg))
    }

    @Test
    fun acceptsRealJxlBytes() {
        assertTrue(SketchJxlDecoder.Factory.accepts("image/jxl", jxlCodestream))
    }

    @Test
    fun declinesWithoutJxlMime() {
        assertFalse(SketchJxlDecoder.Factory.accepts(null, jxlCodestream))
        assertFalse(SketchJxlDecoder.Factory.accepts("image/jpeg", jxlCodestream))
    }
}
