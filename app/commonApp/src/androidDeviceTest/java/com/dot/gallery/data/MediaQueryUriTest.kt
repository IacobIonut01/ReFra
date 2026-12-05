package com.dot.gallery.data

import android.content.ContentUris
import android.net.Uri
import android.provider.MediaStore
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.dot.gallery.data.mediastore.MediaQuery
import com.dot.gallery.data.mediastore.MediaQuery.ExtraImageExtensions
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

/**
 * [MediaQuery.mediaStoreItemUri] caches the base collection URIs and checks
 * the extra-image extensions with dotted `endsWith` instead of
 * `substringAfterLast('.')`; every produced Uri must stay byte-identical to
 * what the previous implementation returned.
 */
@RunWith(AndroidJUnit4::class)
class MediaQueryUriTest {

    private fun referenceItemUri(
        id: Long,
        mimeType: String,
        pathOrDisplayName: String,
        volumeName: String
    ): Uri {
        val ext = pathOrDisplayName.substringAfterLast('.', "").lowercase()
        val base = when {
            ext in ExtraImageExtensions -> MediaStore.Files.getContentUri(volumeName)
            mimeType.contains("image") -> MediaStore.Images.Media.getContentUri(volumeName)
            mimeType.contains("video") -> MediaStore.Video.Media.getContentUri(volumeName)
            else -> MediaStore.Files.getContentUri(volumeName)
        }
        return ContentUris.withAppendedId(base, id)
    }

    @Test
    fun itemUriMatchesReferenceForEveryCombination() {
        val ids = listOf(1L, 42L, 9_876_543L)
        val mimeTypes = listOf("image/jpeg", "video/mp4", "application/octet-stream", "")
        val names = listOf("a.jpg", "a.JXL", "b.PsB", "c.apng", "noext", "x.tar.jxl")
        val volumes = listOf(
            MediaStore.VOLUME_EXTERNAL,
            MediaStore.VOLUME_EXTERNAL_PRIMARY,
            "1234-5678"
        )
        for (id in ids) for (mimeType in mimeTypes) for (name in names) for (volume in volumes) {
            assertEquals(
                "id=$id mime=$mimeType name=$name volume=$volume",
                referenceItemUri(id, mimeType, name, volume).toString(),
                MediaQuery.mediaStoreItemUri(id, mimeType, name, volume).toString()
            )
        }
    }
}
