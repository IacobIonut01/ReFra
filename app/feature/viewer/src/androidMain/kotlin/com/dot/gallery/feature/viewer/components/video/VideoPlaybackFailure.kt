/*
 * SPDX-FileCopyrightText: 2023-2026 IacobIacob01
 * SPDX-License-Identifier: Apache-2.0
 */
@file:androidx.annotation.OptIn(markerClass = [androidx.media3.common.util.UnstableApi::class])

package com.dot.gallery.feature.viewer.components.video

import androidx.media3.common.C
import androidx.media3.common.PlaybackException

/** Why the viewer could not play a video, which picks the message on its error state. */
enum class VideoPlaybackFailure {
    /** Reading or preparing the file failed, or it never became ready. Retrying can help. */
    LOAD_FAILED,

    /** No decoder on this device can play the video, e.g. 10-bit (High 10) H.264. */
    UNSUPPORTED_FORMAT,
}

private val UNSUPPORTED_FORMAT_ERROR_CODES = setOf(
    PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED,
    PlaybackException.ERROR_CODE_DECODING_FORMAT_EXCEEDS_CAPABILITIES,
    PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED,
)

// Errors that mean "the format" only when the track was already beyond what the decoders
// advertise; on a supported track they can also come from a busy or reclaimed codec.
private val DECODER_ERROR_CODES = setOf(
    PlaybackException.ERROR_CODE_DECODER_INIT_FAILED,
    PlaybackException.ERROR_CODE_DECODING_FAILED,
    PlaybackException.ERROR_CODE_TIMEOUT,
)

/**
 * Classifies a playback failure. [formatSupport] is the renderer's [C.FormatSupport] for the
 * failing track (`ExoPlaybackException.rendererFormatSupport`, or the selected video track's
 * support when loading timed out). Media3 still selects a track that exceeds the advertised
 * decoder capabilities, so a High 10 H.264 stream on a device without a High 10 decoder fails
 * with a plain decoder error rather than a format error.
 */
fun classifyVideoPlaybackFailure(
    errorCode: Int,
    formatSupport: Int = C.FORMAT_HANDLED,
): VideoPlaybackFailure = when {
    errorCode in UNSUPPORTED_FORMAT_ERROR_CODES -> VideoPlaybackFailure.UNSUPPORTED_FORMAT
    errorCode in DECODER_ERROR_CODES && formatSupport != C.FORMAT_HANDLED ->
        VideoPlaybackFailure.UNSUPPORTED_FORMAT
    else -> VideoPlaybackFailure.LOAD_FAILED
}

/**
 * True when the file has video but no decoder on the device can take any of its video tracks.
 * Media3 then leaves video unselected and plays only the audio over a black surface, so the
 * viewer treats it as an unsupported format instead.
 */
fun hasUndecodableVideo(videoTrackSupport: List<Int>): Boolean =
    videoTrackSupport.isNotEmpty() && videoTrackSupport.none {
        it == C.FORMAT_HANDLED || it == C.FORMAT_EXCEEDS_CAPABILITIES
    }
