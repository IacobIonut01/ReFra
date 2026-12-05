package com.dot.gallery.data

import android.content.ContentResolver
import android.content.Context
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import androidx.core.database.getLongOrNull
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.dot.gallery.core.presentation.components.util.hasMediaAccess
import com.dot.gallery.core.util.MediaStoreBuckets
import com.dot.gallery.core.util.PickerUtils
import com.dot.gallery.core.util.Query
import com.dot.gallery.core.util.SdkCompat
import com.dot.gallery.core.util.and
import com.dot.gallery.core.util.eq
import com.dot.gallery.core.util.ext.tryGetString
import com.dot.gallery.core.util.join
import com.dot.gallery.data.mediastore.MediaQuery
import com.dot.gallery.data.mediastore.queries.AlbumsFlow
import com.dot.gallery.domain.model.Album
import com.dot.gallery.domain.model.MediaType
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The two-pass [AlbumsFlow] (narrow bucket scan + per-cover lookups) must
 * produce exactly the same albums, in the same order, as the legacy
 * single-pass wide-projection scan it replaced.
 */
@RunWith(AndroidJUnit4::class)
class AlbumsFlowTwoPassTest {

    private lateinit var context: Context

    @Before
    fun setUp() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        context = instrumentation.targetContext
        instrumentation.uiAutomation.grantRuntimePermission(
            context.packageName, android.Manifest.permission.READ_MEDIA_IMAGES
        )
        instrumentation.uiAutomation.grantRuntimePermission(
            context.packageName, android.Manifest.permission.READ_MEDIA_VIDEO
        )
        assumeTrue("media permission required", context.hasMediaAccess())
    }

    @Test
    fun twoPassMatchesLegacyScan() = runBlocking {
        assertAlbumsEqual(referenceAlbums(null), AlbumsFlow(context).flowData().first())
    }

    @Test
    fun twoPassMatchesLegacyScanForImages() = runBlocking {
        assertAlbumsEqual(
            referenceAlbums("image/*"),
            AlbumsFlow(context, mimeType = "image/*").flowData().first()
        )
    }

    private fun assertAlbumsEqual(reference: List<Album>, actual: List<Album>) {
        assertEquals(reference.map { it.id }, actual.map { it.id })
        reference.zip(actual).forEach { (ref, got) ->
            assertEquals(ref.label, got.label)
            assertEquals(ref.uri, got.uri)
            assertEquals(ref.pathToThumbnail, got.pathToThumbnail)
            assertEquals(ref.relativePath, got.relativePath)
            assertEquals(ref.timestamp, got.timestamp)
            assertEquals(ref.count, got.count)
            assertEquals(ref.size, got.size)
            assertEquals(ref.storageVolume, got.storageVolume)
        }
    }

    /**
     * Independent re-implementation of the original single-pass accumulation:
     * one wide query, first row per bucket wins, subsequent rows only add to
     * count/size.
     */
    private fun referenceAlbums(mimeType: String?): List<Album> {
        val imageOrVideo = PickerUtils.mediaTypeFromGenericMimeType(mimeType)?.let {
            when (it) {
                MediaType.IMAGE -> MediaQuery.Selection.image
                MediaType.VIDEO -> MediaQuery.Selection.video
            }
        } ?: MediaQuery.Selection.imageOrVideo
        val rawMimeType = mimeType?.takeIf { PickerUtils.isMimeTypeNotGeneric(it) }
        val mimeTypeQuery = rawMimeType?.let {
            MediaStore.Files.FileColumns.MIME_TYPE eq Query.ARG
        }
        val selection = listOfNotNull(mimeTypeQuery, imageOrVideo).join(Query::and)
        val selectionArgs = listOfNotNull(rawMimeType).toTypedArray()
        val sortOrder =
            "COALESCE(${MediaStore.Files.FileColumns.DATE_TAKEN} / 1000, ${MediaStore.Files.FileColumns.DATE_MODIFIED}) DESC, ${MediaStore.Files.FileColumns._ID} DESC"
        val queryArgs = Bundle().apply {
            putString(ContentResolver.QUERY_ARG_SQL_SELECTION, selection?.build())
            putStringArray(ContentResolver.QUERY_ARG_SQL_SELECTION_ARGS, selectionArgs)
            putString(ContentResolver.QUERY_ARG_SQL_SORT_ORDER, sortOrder)
        }
        val cursor = context.contentResolver.query(
            MediaQuery.MediaStoreFileUri,
            MediaQuery.AlbumsProjection,
            queryArgs,
            null
        ) ?: return emptyList()
        return mutableMapOf<Long, Album>().apply {
            cursor.use {
                val idIndex = it.getColumnIndex(MediaStore.Files.FileColumns._ID)
                val volumeNameIndex = it.getColumnIndex(MediaStore.Files.FileColumns.VOLUME_NAME)
                val albumIdIndex = it.getColumnIndex(MediaStore.Files.FileColumns.BUCKET_ID)
                val labelIndex = it.getColumnIndex(MediaStore.Files.FileColumns.BUCKET_DISPLAY_NAME)
                val thumbnailPathIndex = it.getColumnIndex(MediaStore.Files.FileColumns.DATA)
                val thumbnailRelativePathIndex =
                    it.getColumnIndex(MediaStore.Files.FileColumns.RELATIVE_PATH)
                val thumbnailDateTakenIndex =
                    it.getColumnIndex(MediaStore.Files.FileColumns.DATE_TAKEN)
                val thumbnailDateIndex =
                    it.getColumnIndex(MediaStore.Files.FileColumns.DATE_MODIFIED)
                val sizeIndex = it.getColumnIndex(MediaStore.Files.FileColumns.SIZE)
                val mimeTypeIndex = it.getColumnIndex(MediaStore.Files.FileColumns.MIME_TYPE)
                while (it.moveToNext()) {
                    val bucket = it.getLong(albumIdIndex)
                    this[bucket]?.also { album ->
                        album.count += 1
                        album.size += it.getLong(sizeIndex)
                    } ?: run {
                        val id = it.getLong(idIndex)
                        val volumeName = it.tryGetString(volumeNameIndex).orEmpty()
                            .ifEmpty { MediaStore.VOLUME_EXTERNAL }
                        val label = it.tryGetString(labelIndex, Build.MODEL)
                        val thumbnailPath = it.tryGetString(thumbnailPathIndex).orEmpty()
                        val thumbnailRelativePath =
                            it.tryGetString(thumbnailRelativePathIndex).orEmpty()
                        val thumbnailDateTaken = it.getLongOrNull(thumbnailDateTakenIndex)
                        val thumbnailDate = it.getLong(thumbnailDateIndex)
                        val size = it.getLong(sizeIndex)
                        val rowMimeType = it.tryGetString(mimeTypeIndex).orEmpty()
                        this[bucket] = Album(
                            id = bucket,
                            label = label ?: Build.MODEL,
                            uri = MediaQuery.mediaStoreItemUri(id, rowMimeType, thumbnailPath, volumeName),
                            pathToThumbnail = thumbnailPath,
                            relativePath = thumbnailRelativePath,
                            timestamp = thumbnailDateTaken?.div(1000) ?: thumbnailDate,
                            storageVolume = volumeName
                        ).apply {
                            this.count += 1
                            this.size += size
                        }
                    }
                }
            }
        }.values.toList()
    }
}
