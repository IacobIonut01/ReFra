package com.dot.gallery.domain.util

import android.net.TestUri
import com.dot.gallery.domain.model.UriMedia
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MediaTypeExtTest {

    private fun media(mimeType: String, duration: String?) = UriMedia(
        id = 1L,
        label = "clip.mp4",
        uri = TestUri("content://media/external/video/media/1"),
        path = "/storage/emulated/0/Movies/clip.mp4",
        relativePath = "Movies/",
        albumID = 2L,
        albumLabel = "Movies",
        timestamp = 10L,
        fullDate = "2026-01-01",
        mimeType = mimeType,
        favorite = 0,
        trashed = 0,
        size = 1234L,
        duration = duration,
    )

    @Test
    fun videoWithoutMediaStoreDurationIsStillAVideo() {
        assertTrue(media("video/mp4", duration = null).isVideo)
    }

    @Test
    fun videoWithDurationIsAVideo() {
        assertTrue(media("video/mp4", duration = "2000").isVideo)
    }

    @Test
    fun imageIsNotAVideo() {
        assertFalse(media("image/jpeg", duration = null).isVideo)
    }
}
