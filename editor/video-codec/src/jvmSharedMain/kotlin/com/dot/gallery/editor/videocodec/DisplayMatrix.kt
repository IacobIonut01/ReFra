package com.dot.gallery.editor.videocodec

import java.io.IOException
import org.bytedeco.ffmpeg.avcodec.AVCodecParameters
import org.bytedeco.ffmpeg.avcodec.AVPacketSideData
import org.bytedeco.ffmpeg.avformat.AVStream
import org.bytedeco.ffmpeg.global.avcodec.AV_PKT_DATA_DISPLAYMATRIX
import org.bytedeco.ffmpeg.global.avcodec.av_packet_side_data_get
import org.bytedeco.ffmpeg.global.avcodec.av_packet_side_data_new
import org.bytedeco.ffmpeg.global.avutil.av_display_rotation_set
import org.bytedeco.javacpp.IntPointer
import org.bytedeco.javacpp.Pointer
import org.bytedeco.javacpp.PointerPointer
import org.bytedeco.javacv.FFmpegFrameRecorder

/**
 * Writes a stream's display rotation as `AV_PKT_DATA_DISPLAYMATRIX` coded
 * side data, in the degrees [FfmpegProbe] reports (`av_display_rotation_get`
 * normalized to `[0, 360)`), so a probed rotation round-trips unchanged.
 *
 * `FFmpegFrameRecorder.setDisplayRotation` must not be used: javacv passes
 * the stream's `coded_side_data` straight to `av_packet_side_data_new`, and
 * when the encoder left that list empty (`h264_mediacodec` adds no CPB side
 * data, unlike `libopenh264`) the pointer is NULL and FFmpeg dereferences it,
 * killing the process with SIGSEGV (#1630).
 */
internal object DisplayMatrix {

    private val recorderVideoStream by lazy {
        FFmpegFrameRecorder::class.java.getDeclaredField("video_st")
            .apply { isAccessible = true }
    }

    /**
     * Adds the display matrix to the started [recorder]'s video stream. The
     * MP4 muxer writes the track header, and with it the matrix, only when
     * the `moov` box is written at `stop()`, so this must run between
     * `start()` and `stop()`.
     */
    fun applyToRecorder(recorder: FFmpegFrameRecorder, rotationDegrees: Int) {
        if (rotationDegrees % 360 == 0) return
        val stream = recorderVideoStream.get(recorder) as AVStream?
            ?: throw IOException("recorder has no video stream for the display matrix")
        ensure(stream.codecpar(), rotationDegrees)
    }

    /** Adds the matrix unless [par] already carries one. */
    fun ensure(par: AVCodecParameters, rotationDegrees: Int) {
        if (rotationDegrees % 360 == 0) return
        val existing = av_packet_side_data_get(
            par.coded_side_data(), par.nb_coded_side_data(),
            AV_PKT_DATA_DISPLAYMATRIX
        )
        if (existing != null) return
        // PointerPointer(size) is malloc'd, not zeroed: store the list (or an
        // explicit NULL) so FFmpeg never reallocs an uninitialized pointer.
        val holder = PointerPointer<AVPacketSideData>(1L)
            .put(0, par.coded_side_data() ?: Pointer())
        val count = IntPointer(par.nb_coded_side_data())
        val entry = av_packet_side_data_new(
            holder, count, AV_PKT_DATA_DISPLAYMATRIX, 9L * 4, 0
        ) ?: throw IOException("cannot allocate display matrix side data")
        par.coded_side_data(AVPacketSideData(holder.get()))
        par.nb_coded_side_data(count.get())
        // av_display_rotation_get returns the negated angle of
        // av_display_rotation_set, so the probed degrees go in negated.
        av_display_rotation_set(IntPointer(entry.data()), -rotationDegrees.toDouble())
    }
}
