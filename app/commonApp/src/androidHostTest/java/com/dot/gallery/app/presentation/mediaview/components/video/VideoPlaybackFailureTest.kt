/*
 * SPDX-FileCopyrightText: 2023-2026 IacobIacob01
 * SPDX-License-Identifier: Apache-2.0
 */

package com.dot.gallery.app.presentation.mediaview.components.video

import androidx.media3.common.C
import androidx.media3.common.PlaybackException
import com.dot.gallery.feature.viewer.components.video.VideoPlaybackFailure
import com.dot.gallery.feature.viewer.components.video.classifyVideoPlaybackFailure
import com.dot.gallery.feature.viewer.components.video.hasUndecodableVideo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VideoPlaybackFailureTest {

    @Test
    fun decoderErrorOnTrackBeyondDecoderCapabilitiesIsUnsupportedFormat() {
        // 10-bit (High 10) H.264 MKV on a device whose AVC decoders only list 8-bit profiles.
        assertEquals(
            VideoPlaybackFailure.UNSUPPORTED_FORMAT,
            classifyVideoPlaybackFailure(
                PlaybackException.ERROR_CODE_DECODING_FAILED,
                C.FORMAT_EXCEEDS_CAPABILITIES
            )
        )
        assertEquals(
            VideoPlaybackFailure.UNSUPPORTED_FORMAT,
            classifyVideoPlaybackFailure(
                PlaybackException.ERROR_CODE_DECODER_INIT_FAILED,
                C.FORMAT_EXCEEDS_CAPABILITIES
            )
        )
    }

    @Test
    fun stalledLoadOfTrackBeyondDecoderCapabilitiesIsUnsupportedFormat() {
        assertEquals(
            VideoPlaybackFailure.UNSUPPORTED_FORMAT,
            classifyVideoPlaybackFailure(
                PlaybackException.ERROR_CODE_TIMEOUT,
                C.FORMAT_EXCEEDS_CAPABILITIES
            )
        )
    }

    @Test
    fun formatErrorCodesAreUnsupportedFormatWhateverTheTrackSupport() {
        listOf(
            PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED,
            PlaybackException.ERROR_CODE_DECODING_FORMAT_EXCEEDS_CAPABILITIES,
            PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED,
        ).forEach { code ->
            assertEquals(
                "errorCode=$code",
                VideoPlaybackFailure.UNSUPPORTED_FORMAT,
                classifyVideoPlaybackFailure(code)
            )
        }
    }

    @Test
    fun decoderErrorsOnSupportedTrackStayRetryableLoadFailures() {
        listOf(
            PlaybackException.ERROR_CODE_DECODER_INIT_FAILED,
            PlaybackException.ERROR_CODE_DECODING_FAILED,
            PlaybackException.ERROR_CODE_TIMEOUT,
        ).forEach { code ->
            assertEquals(
                "errorCode=$code",
                VideoPlaybackFailure.LOAD_FAILED,
                classifyVideoPlaybackFailure(code, C.FORMAT_HANDLED)
            )
        }
    }

    @Test
    fun ioAndContainerErrorsAreLoadFailures() {
        listOf(
            PlaybackException.ERROR_CODE_IO_UNSPECIFIED,
            PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND,
            PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED,
            PlaybackException.ERROR_CODE_PARSING_CONTAINER_MALFORMED,
            PlaybackException.ERROR_CODE_DECODING_RESOURCES_RECLAIMED,
        ).forEach { code ->
            assertEquals(
                "errorCode=$code",
                VideoPlaybackFailure.LOAD_FAILED,
                classifyVideoPlaybackFailure(code, C.FORMAT_EXCEEDS_CAPABILITIES)
            )
        }
    }

    @Test
    fun videoWithoutAnyDecoderIsUndecodable() {
        // e.g. Theora in MKV, which Media3 exposes as an unknown video MIME type.
        assertTrue(hasUndecodableVideo(listOf(C.FORMAT_UNSUPPORTED_SUBTYPE)))
        assertTrue(hasUndecodableVideo(listOf(C.FORMAT_UNSUPPORTED_TYPE, C.FORMAT_UNSUPPORTED_DRM)))
    }

    @Test
    fun videoWithAPlayableOrAttemptableTrackIsNotUndecodable() {
        assertFalse(hasUndecodableVideo(listOf(C.FORMAT_HANDLED)))
        assertFalse(hasUndecodableVideo(listOf(C.FORMAT_EXCEEDS_CAPABILITIES)))
        assertFalse(hasUndecodableVideo(listOf(C.FORMAT_UNSUPPORTED_SUBTYPE, C.FORMAT_HANDLED)))
    }

    @Test
    fun audioOnlyFilesAreNotUndecodableVideo() {
        assertFalse(hasUndecodableVideo(emptyList()))
    }
}
