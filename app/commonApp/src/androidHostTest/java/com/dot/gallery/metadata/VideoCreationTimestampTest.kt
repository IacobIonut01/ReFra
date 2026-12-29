package com.dot.gallery.metadata

import com.dot.gallery.core.sandbox.videoCreationTimestamp
import com.drew.imaging.ImageMetadataReader
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.ByteArrayInputStream
import java.nio.ByteBuffer

class VideoCreationTimestampTest {

    @Test
    fun mp4_readsCreationTimeOfMovieHeader() {
        assertEquals(CREATED_MILLIS, creationTimestamp(video("mp42", CREATED_SINCE_1904)))
    }

    @Test
    fun mov_readsCreationTimeOfMovieHeader() {
        assertEquals(CREATED_MILLIS, creationTimestamp(video("qt  ", CREATED_SINCE_1904)))
    }

    @Test
    fun unsetCreationTime_returnsNull() {
        assertNull(creationTimestamp(video("mp42", 0L)))
        assertNull(creationTimestamp(video("qt  ", 0L)))
    }

    @Test
    fun creationTimeCountedFrom1970_returnsNull() {
        assertNull(creationTimestamp(video("mp42", CREATED_MILLIS / 1000L)))
    }

    private fun creationTimestamp(bytes: ByteArray): Long? =
        ImageMetadataReader.readMetadata(ByteArrayInputStream(bytes)).videoCreationTimestamp()

    /** A file with only the type box and a movie header, version 0. */
    private fun video(brand: String, secondsSince1904: Long): ByteArray {
        val type = box("ftyp", brand.toByteArray() + ByteArray(4) + brand.toByteArray())
        val header = ByteBuffer.allocate(100)
            .putInt(0)
            .putInt(secondsSince1904.toInt())
            .putInt(secondsSince1904.toInt())
            .putInt(1000)
            .putInt(2000)
            .array()
        return type + box("moov", box("mvhd", header))
    }

    private fun box(type: String, payload: ByteArray): ByteArray =
        ByteBuffer.allocate(8 + payload.size)
            .putInt(8 + payload.size)
            .put(type.toByteArray())
            .put(payload)
            .array()

    private companion object {
        /** 2024-07-14T15:30:15Z. */
        const val CREATED_MILLIS = 1_720_971_015_000L
        const val CREATED_SINCE_1904 = 1_720_971_015L + 2_082_844_800L
    }
}
