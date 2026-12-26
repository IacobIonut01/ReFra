package com.dot.gallery.app.data

import android.net.Uri
import android.provider.MediaStore
import com.dot.gallery.data.mediastore.MediaQuery
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test



class MediaStoreVolumeUriTest {

    @Test
    fun imageUsesExactVolume() {
        assertEquals(
            "content://media/5216-4f19/images/media/42",
            MediaQuery.mediaStoreItemUri(
                id = 42,
                mediaType = MediaStore.Files.FileColumns.MEDIA_TYPE_IMAGE,
                volumeName = "5216-4f19"
            ).toString()
        )
    }

    @Test
    fun videoUsesExactVolume() {
        assertEquals(
            "content://media/external_primary/video/media/7",
            MediaQuery.mediaStoreItemUri(
                id = 7,
                mediaType = MediaStore.Files.FileColumns.MEDIA_TYPE_VIDEO,
                volumeName = "external_primary"
            ).toString()
        )
    }

    @Test
    fun unclassifiedRowUsesFilesCollectionOnExactVolume() {
        assertEquals(
            "content://media/5216-4f19/file/11",
            MediaQuery.mediaStoreItemUri(
                id = 11,
                mediaType = MediaStore.Files.FileColumns.MEDIA_TYPE_NONE,
                volumeName = "5216-4f19"
            ).toString()
        )
    }

    @Test
    fun classifiedJxlImageUsesImagesCollection() {
        assertEquals(
            "content://media/external_primary/images/media/23",
            MediaQuery.mediaStoreItemUri(
                id = 23,
                mediaType = MediaStore.Files.FileColumns.MEDIA_TYPE_IMAGE,
                volumeName = "external_primary"
            ).toString()
        )
    }

    @Test
    fun identifiesFilesCollectionItemsForDirectMutation() {
        assertTrue(MediaQuery.isFilesCollectionUri(Uri.parse("content://media/external_primary/file/11")))
        assertTrue(MediaQuery.isFilesCollectionUri(Uri.parse("content://media/5216-4f19/file/11")))
        assertFalse(MediaQuery.isFilesCollectionUri(Uri.parse("content://media/external_primary/images/media/11")))
        assertFalse(MediaQuery.isFilesCollectionUri(Uri.parse("content://other/external_primary/file/11")))
    }

    @Test
    fun sameIdOnDifferentVolumesProducesDifferentUris() {
        val primary = MediaQuery.mediaStoreItemUri(
            9, MediaStore.Files.FileColumns.MEDIA_TYPE_IMAGE, "external_primary"
        )
        val removable = MediaQuery.mediaStoreItemUri(
            9, MediaStore.Files.FileColumns.MEDIA_TYPE_IMAGE, "5216-4f19"
        )

        assertEquals("content://media/external_primary/images/media/9", primary.toString())
        assertEquals("content://media/5216-4f19/images/media/9", removable.toString())
    }
}
