package com.dot.gallery.data

import android.content.ContentUris
import android.net.Uri
import android.provider.MediaStore
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.dot.gallery.data.mediastore.MediaQuery
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

/**
 * [MediaQuery.mediaStoreItemUri] routes each row by the MEDIA_TYPE MediaStore assigned to it
 * (Images for image rows, Video for video rows, Files for everything else), never by file
 * extension (#1600). Every produced Uri must match this reference table.
 */
@RunWith(AndroidJUnit4::class)
class MediaQueryUriTest {

    private fun referenceItemUri(
        id: Long,
        mediaType: Int,
        volumeName: String
    ): Uri {
        val base = when (mediaType) {
            MediaStore.Files.FileColumns.MEDIA_TYPE_IMAGE -> MediaStore.Images.Media.getContentUri(volumeName)
            MediaStore.Files.FileColumns.MEDIA_TYPE_VIDEO -> MediaStore.Video.Media.getContentUri(volumeName)
            else -> MediaStore.Files.getContentUri(volumeName)
        }
        return ContentUris.withAppendedId(base, id)
    }

    @Test
    fun itemUriMatchesReferenceForEveryCombination() {
        val ids = listOf(1L, 42L, 9_876_543L)
        val mediaTypes = listOf(
            MediaStore.Files.FileColumns.MEDIA_TYPE_IMAGE,
            MediaStore.Files.FileColumns.MEDIA_TYPE_VIDEO,
            MediaStore.Files.FileColumns.MEDIA_TYPE_NONE,
            MediaStore.Files.FileColumns.MEDIA_TYPE_AUDIO,
        )
        val volumes = listOf(
            MediaStore.VOLUME_EXTERNAL,
            MediaStore.VOLUME_EXTERNAL_PRIMARY,
            "1234-5678"
        )
        for (id in ids) for (mediaType in mediaTypes) for (volume in volumes) {
            assertEquals(
                "id=$id mediaType=$mediaType volume=$volume",
                referenceItemUri(id, mediaType, volume).toString(),
                MediaQuery.mediaStoreItemUri(id, mediaType, volume).toString()
            )
        }
    }
}
