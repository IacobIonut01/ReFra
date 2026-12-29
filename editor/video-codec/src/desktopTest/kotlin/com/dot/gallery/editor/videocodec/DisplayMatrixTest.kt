package com.dot.gallery.editor.videocodec

import kotlin.math.roundToInt
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import org.bytedeco.ffmpeg.avcodec.AVCodecParameters
import org.bytedeco.ffmpeg.global.avcodec.AV_PKT_DATA_DISPLAYMATRIX
import org.bytedeco.ffmpeg.global.avcodec.av_packet_side_data_get
import org.bytedeco.ffmpeg.global.avcodec.avcodec_parameters_alloc
import org.bytedeco.ffmpeg.global.avcodec.avcodec_parameters_free
import org.bytedeco.ffmpeg.global.avutil.av_display_rotation_get
import org.bytedeco.javacpp.IntPointer

/**
 * #1630: a hardware encoder leaves the stream's coded side data empty, and
 * javacv's `setDisplayRotation` then hands FFmpeg a NULL list pointer
 * (SIGSEGV). [DisplayMatrix] must handle the empty list and write the angle
 * so the probe reads back the same degrees.
 */
class DisplayMatrixTest {

    @BeforeTest
    fun setUp() {
        FfmpegSupport.require()
    }

    private fun withEmptyParams(block: (AVCodecParameters) -> Unit) {
        val par = avcodec_parameters_alloc()
        try {
            assertNull(par.coded_side_data())
            block(par)
        } finally {
            avcodec_parameters_free(par)
        }
    }

    private fun probedRotation(par: AVCodecParameters): Int? {
        val sd = av_packet_side_data_get(
            par.coded_side_data(), par.nb_coded_side_data(),
            AV_PKT_DATA_DISPLAYMATRIX
        ) ?: return null
        val raw = av_display_rotation_get(IntPointer(sd.data()))
        return (((raw / 90.0).roundToInt() * 90) % 360 + 360) % 360
    }

    @Test
    fun `writes every quarter turn into empty side data`() {
        for (rotation in listOf(90, 180, 270)) {
            withEmptyParams { par ->
                DisplayMatrix.ensure(par, rotation)
                assertEquals(1, par.nb_coded_side_data())
                assertEquals(rotation, probedRotation(par))
            }
        }
    }

    @Test
    fun `leaves an existing matrix and upright streams alone`() {
        withEmptyParams { par ->
            DisplayMatrix.ensure(par, 0)
            assertNull(par.coded_side_data())
            DisplayMatrix.ensure(par, 90)
            DisplayMatrix.ensure(par, 270)
            assertEquals(1, par.nb_coded_side_data())
            assertEquals(90, probedRotation(par))
        }
    }
}
