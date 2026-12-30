/*
 * SPDX-FileCopyrightText: 2023-2026 IacobIacob01
 * SPDX-License-Identifier: Apache-2.0
 */

package com.dot.gallery.core.workers

import android.net.TestUri
import com.dot.gallery.core.presentation.components.thumbnailSignature
import com.dot.gallery.core.util.MediaContentRevisionFile
import com.dot.gallery.domain.model.MediaContentRevisions
import com.dot.gallery.domain.model.UriMedia
import com.dot.gallery.feature.viewer.components.media.mediaPreviewVersion
import org.junit.After
import org.junit.Before
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/**
 * #1646: a lossless JPEG rotation keeps the file's timestamp and size, so the grid, month card
 * and viewer cache keys must change through the content revision the rotate worker records.
 */
class RotateCacheKeyTest {

    @get:Rule
    val temp = TemporaryFolder()

    @Before
    @After
    fun resetStore() {
        MediaContentRevisions.install(object : MediaContentRevisions.Store {
            override fun load(): Map<Long, Long> = emptyMap()
            override fun save(mediaId: Long, revision: Long) = Unit
        })
    }

    private fun jpeg(id: Long) = UriMedia(
        id = id,
        label = "IMG_$id.jpg",
        uri = TestUri("content://media/external/images/media/$id"),
        path = "/storage/emulated/0/DCIM/Camera/IMG_$id.jpg",
        relativePath = "DCIM/Camera/",
        albumID = 2L,
        albumLabel = "Camera",
        timestamp = 1_700_000_000L,
        fullDate = "2023-11-14",
        mimeType = "image/jpeg",
        favorite = 0,
        trashed = 0,
        size = 279_368L,
    )

    @Test
    fun mediaNeverRewrittenKeepsItsCacheKeys() {
        val media = jpeg(1_646_001L)
        assertEquals(
            "1646001:1700000000:279368:image/jpeg:IMG_1646001.jpg:/storage/emulated/0/DCIM/Camera/IMG_1646001.jpg",
            media.thumbnailSignature(),
        )
        assertEquals("1700000000:279368", mediaPreviewVersion(media))
    }

    @Test
    fun everyRotationRekeysGridCardAndViewerCaches() {
        val media = jpeg(1_646_002L)
        val gridKeys = mutableListOf(media.thumbnailSignature())
        val viewerKeys = mutableListOf(mediaPreviewVersion(media))

        // Timestamp and size never change; two rewrites in the same millisecond still differ.
        repeat(2) {
            MediaContentRevisions.markRewritten(media.id, timeMillis = 5_000L)
            gridKeys += media.thumbnailSignature()
            viewerKeys += mediaPreviewVersion(media)
        }

        assertEquals(3, gridKeys.distinct().size)
        assertEquals(3, viewerKeys.distinct().size)
    }

    @Test
    fun rotationIsPersisted() {
        val file = File(temp.root, "media_content_revisions")
        MediaContentRevisions.install(MediaContentRevisionFile(file))
        MediaContentRevisions.markRewritten(1_646_003L, timeMillis = 7_000L)

        assertEquals(7_000L, MediaContentRevisionFile(file).load()[1_646_003L])
    }

    @Test
    fun aNewProcessKeepsTheRotatedKeys() {
        val file = File(temp.root, "media_content_revisions")
        val media = jpeg(1_646_004L)
        val beforeRotation = media.thumbnailSignature()
        // Written by the process that rotated the photo.
        MediaContentRevisionFile(file).save(media.id, 9_000L)

        MediaContentRevisions.install(MediaContentRevisionFile(file))

        // Without the revision the grid would hit the pre-rotation disk-cache entry again.
        assertNotEquals(beforeRotation, media.thumbnailSignature())
        assertEquals("1700000000:279368:rev9000", mediaPreviewVersion(media))
    }

    @Test
    fun revisionFileKeepsTheNewestEntriesAndSkipsBrokenLines() {
        val file = File(temp.root, "revisions")
        file.writeText("garbage\n1=10\n=5\n")
        val store = MediaContentRevisionFile(file, maxEntries = 2)
        store.save(2L, 30L)
        store.save(3L, 20L)

        assertEquals(mapOf(2L to 30L, 3L to 20L), MediaContentRevisionFile(file).load())
    }

    @Test
    fun onlyMediaStoreUrisCarryARevisionId() {
        assertEquals(42L, mediaStoreIdOf("content://media/external/images/media/42"))
        assertEquals(7L, mediaStoreIdOf("content://media/external_primary/file/7?requireOriginal=1"))
        assertNull(mediaStoreIdOf("cloud://IMMICH/3/abc"))
        assertNull(mediaStoreIdOf("content://com.android.externalstorage.documents/document/primary%3AA.jpg"))
    }
}
