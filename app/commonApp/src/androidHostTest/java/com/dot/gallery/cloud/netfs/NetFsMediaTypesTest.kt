package com.dot.gallery.cloud.netfs

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class NetFsMediaTypesTest {

    @Test
    fun jxlIsMediaAndMimesToJxl() {
        assertTrue("jxl" in NETFS_MEDIA_EXTENSIONS)
        assertEquals("image/jxl", netFsMimeOf("a/b.JXL"))
    }

    @Test
    fun existingExtensionsAreUnchanged() {
        assertEquals(
            setOf(
                "jpg", "jpeg", "png", "gif", "webp", "bmp", "heif", "heic", "hif", "avif", "jxl",
                "mp4", "mkv", "mov", "avi", "webm", "3gp",
            ),
            NETFS_MEDIA_EXTENSIONS,
        )
        assertEquals("image/heif", netFsMimeOf("x/y.HEIC"))
        assertEquals("video/x-matroska", netFsMimeOf("clip.mkv"))
        assertEquals("application/octet-stream", netFsMimeOf("notes.txt"))
    }
}
