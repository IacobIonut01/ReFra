package com.dot.gallery.data.mediastore.queries

import android.content.ContentResolver
import android.content.Context
import android.database.Cursor
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import androidx.core.database.getLongOrNull
import com.dot.gallery.core.util.MediaStoreBuckets
import com.dot.gallery.core.util.PickerUtils
import com.dot.gallery.core.util.Query
import com.dot.gallery.core.util.SdkCompat
import com.dot.gallery.core.util.and
import com.dot.gallery.core.util.eq
import com.dot.gallery.core.util.ext.queryFlow
import com.dot.gallery.core.util.ext.tryGetString
import com.dot.gallery.core.util.join
import com.dot.gallery.data.mediastore.MediaQuery
import com.dot.gallery.domain.model.Album
import com.dot.gallery.domain.model.MediaType
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.mapLatest
import com.dot.gallery.core.logging.printError



private const val TAG = "db.mediastore"

private val NarrowAlbumsProjection = arrayOf(
    MediaStore.Files.FileColumns._ID,
    MediaStore.Files.FileColumns.BUCKET_ID,
    MediaStore.Files.FileColumns.SIZE,
)

// Order by date taken (falling back to date modified) so the album cover
// and timestamp match the first item shown inside the album, which is sorted
// by the media's definedTimestamp (DATE_TAKEN ?: DATE_MODIFIED) by default.
// DATE_TAKEN is stored in milliseconds while DATE_MODIFIED is in seconds.
// The _id tie-break keeps the cover choice deterministic.
private const val ALBUMS_SORT_ORDER =
    "COALESCE(${MediaStore.Files.FileColumns.DATE_TAKEN} / 1000, ${MediaStore.Files.FileColumns.DATE_MODIFIED}) DESC, ${MediaStore.Files.FileColumns._ID} DESC"

private class BucketAcc {
    var count = 0L
    var size = 0L
    var coverId = -1L
}

private class CoverColumns(cursor: Cursor) {
    val id = cursor.getColumnIndex(MediaStore.Files.FileColumns._ID)
    val volumeName = cursor.getColumnIndex(MediaStore.Files.FileColumns.VOLUME_NAME)
    val bucketId = cursor.getColumnIndex(MediaStore.Files.FileColumns.BUCKET_ID)
    val label = cursor.getColumnIndex(MediaStore.Files.FileColumns.BUCKET_DISPLAY_NAME)
    val thumbnailPath = cursor.getColumnIndex(MediaStore.Files.FileColumns.DATA)
    val thumbnailRelativePath = cursor.getColumnIndex(MediaStore.Files.FileColumns.RELATIVE_PATH)
    val thumbnailDateTaken = cursor.getColumnIndex(MediaStore.Files.FileColumns.DATE_TAKEN)
    val thumbnailDate = cursor.getColumnIndex(MediaStore.Files.FileColumns.DATE_MODIFIED)
    val mimeType = cursor.getColumnIndex(MediaStore.Files.FileColumns.MIME_TYPE)
}

private fun coverAlbum(c: Cursor, col: CoverColumns): Album {
    val id = c.getLong(col.id)
    val albumId = c.getLong(col.bucketId)
    val volumeName = c.tryGetString(col.volumeName).orEmpty()
        .ifEmpty { MediaStore.VOLUME_EXTERNAL }
    val label = c.tryGetString(col.label, Build.MODEL)
    val thumbnailPath = c.tryGetString(col.thumbnailPath).orEmpty()
    val thumbnailRelativePath = c.tryGetString(col.thumbnailRelativePath).orEmpty()
    val thumbnailDateTaken = c.getLongOrNull(col.thumbnailDateTaken)
    val thumbnailDate = c.getLong(col.thumbnailDate)
    val mimeType = c.tryGetString(col.mimeType).orEmpty()
    return Album(
        id = albumId,
        label = label ?: Build.MODEL,
        uri = MediaQuery.mediaStoreItemUri(id, mimeType, thumbnailPath, volumeName),
        pathToThumbnail = thumbnailPath,
        relativePath = thumbnailRelativePath,
        timestamp = thumbnailDateTaken?.div(1000) ?: thumbnailDate,
        storageVolume = volumeName
    )
}

/**
 * Albums flow
 *
 * This class is responsible for fetching albums from the media store
 *
 * @property context
 * @property mimeType
 */
class AlbumsFlow(
    private val context: Context,
    private val mimeType: String? = null,
    private val bucketId: Long? = null
) : QueryFlow<Album>() {
    /**
     * Selection/args shared by the narrow scan and the fallback wide scan.
     * Null when Trash or Favorites are requested on API 29 (no cursor).
     */
    private fun albumQueryArgs(): Bundle? {
        // Trash and Favorites are not supported on API 29
        if (!SdkCompat.supportsTrash && bucketId == MediaStoreBuckets.MEDIA_STORE_BUCKET_TRASH.id) {
            return null
        }
        if (!SdkCompat.supportsFavorites && bucketId == MediaStoreBuckets.MEDIA_STORE_BUCKET_FAVORITES.id) {
            return null
        }

        val imageOrVideo = PickerUtils.mediaTypeFromGenericMimeType(mimeType)?.let {
            when (it) {
                MediaType.IMAGE -> MediaQuery.Selection.image
                MediaType.VIDEO -> MediaQuery.Selection.video
            }
        } ?: when (bucketId) {
            MediaStoreBuckets.MEDIA_STORE_BUCKET_PHOTOS.id -> MediaQuery.Selection.image
            MediaStoreBuckets.MEDIA_STORE_BUCKET_VIDEOS.id -> MediaQuery.Selection.video
            else -> MediaQuery.Selection.imageOrVideo
        }
        val rawMimeType = mimeType?.takeIf { PickerUtils.isMimeTypeNotGeneric(it) }
        val mimeTypeQuery = rawMimeType?.let {
            MediaStore.Files.FileColumns.MIME_TYPE eq Query.ARG
        }
        val albumFilter = when (bucketId) {
            MediaStoreBuckets.MEDIA_STORE_BUCKET_FAVORITES.id ->
                if (SdkCompat.supportsFavorites)
                    MediaStore.Files.FileColumns.IS_FAVORITE eq 1
                else null

            MediaStoreBuckets.MEDIA_STORE_BUCKET_TRASH.id ->
                if (SdkCompat.supportsTrash)
                    MediaStore.Files.FileColumns.IS_TRASHED eq 1
                else null

            MediaStoreBuckets.MEDIA_STORE_BUCKET_TIMELINE.id,
            MediaStoreBuckets.MEDIA_STORE_BUCKET_PHOTOS.id,
            MediaStoreBuckets.MEDIA_STORE_BUCKET_VIDEOS.id -> null

            null -> null

            else -> MediaStore.Files.FileColumns.BUCKET_ID eq Query.ARG
        }

        // Join all the non-null queries
        val selection = listOfNotNull(
            mimeTypeQuery,
            albumFilter,
            imageOrVideo,
        ).join(Query::and)

        val selectionArgs = listOfNotNull(
            bucketId.takeIf {
                MediaStoreBuckets.entries.toTypedArray().none { bucket -> it == bucket.id }
            }?.toString(),
            rawMimeType,
        ).toTypedArray()

        return Bundle().apply {
            putString(ContentResolver.QUERY_ARG_SQL_SELECTION, selection?.build())
            putStringArray(ContentResolver.QUERY_ARG_SQL_SELECTION_ARGS, selectionArgs)
            putString(ContentResolver.QUERY_ARG_SQL_SORT_ORDER, ALBUMS_SORT_ORDER)
        }
    }

    override fun flowCursor(): Flow<Cursor?> {
        val queryArgs = albumQueryArgs() ?: return flowOf(null)
        return context.contentResolver.queryFlow(
            MediaQuery.MediaStoreFileUri,
            NarrowAlbumsProjection,
            queryArgs,
        )
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    override fun flowData() = flowCursor().mapLatest { cursor ->
        val buckets = LinkedHashMap<Long, BucketAcc>()
        cursor?.use {
            val idIndex = it.getColumnIndex(MediaStore.Files.FileColumns._ID)
            val bucketIndex = it.getColumnIndex(MediaStore.Files.FileColumns.BUCKET_ID)
            val sizeIndex = it.getColumnIndex(MediaStore.Files.FileColumns.SIZE)
            while (true) {
                try {
                    if (!it.moveToNext()) break
                } catch (e: Exception) {
                    // Handle any exceptions that may occur while moving to the next row
                    printError(TAG, "Failed to move to next row", e)
                    break
                }
                val bucketId = it.getLong(bucketIndex)
                val acc = buckets.getOrPut(bucketId) { BucketAcc() }
                if (acc.count == 0L) acc.coverId = it.getLong(idIndex)
                acc.count += 1
                acc.size += it.getLong(sizeIndex)
            }
        }
        buildAlbums(buckets)
    }

    /**
     * Resolves each bucket's cover row (the first media row seen in the narrow
     * scan) with the full projection, then stamps the accumulated count/size.
     * Falls back to the legacy single-pass wide scan when a cover row was
     * deleted between the two passes, so no album is silently dropped.
     */
    private fun buildAlbums(buckets: LinkedHashMap<Long, BucketAcc>): List<Album> {
        if (buckets.isEmpty()) return emptyList()
        val covers = HashMap<Long, Album>(buckets.size)
        buckets.values.map { it.coverId }.chunked(500).forEach { chunk ->
            val args = Bundle().apply {
                putString(
                    ContentResolver.QUERY_ARG_SQL_SELECTION,
                    "${MediaStore.Files.FileColumns._ID} IN (${chunk.joinToString(",")})"
                )
                if (SdkCompat.supportsTrash) {
                    putInt(MediaStore.QUERY_ARG_MATCH_TRASHED, MediaStore.MATCH_INCLUDE)
                }
            }
            val cursor = try {
                context.contentResolver.query(
                    MediaQuery.MediaStoreFileUri,
                    MediaQuery.AlbumsProjection,
                    args,
                    null
                )
            } catch (t: Throwable) {
                if (t is CancellationException) throw t
                printError(TAG, "Album cover lookup failed", t)
                null
            }
            if (cursor == null) return legacyAlbumScan()
            cursor.use {
                val col = CoverColumns(it)
                while (it.moveToNext()) {
                    covers[it.getLong(col.id)] = coverAlbum(it, col)
                }
            }
        }
        val albums = ArrayList<Album>(buckets.size)
        for (acc in buckets.values) {
            val album = covers[acc.coverId] ?: return legacyAlbumScan()
            album.count = acc.count
            album.size = acc.size
            albums.add(album)
        }
        return albums
    }

    /**
     * Single-pass wide-projection scan used as a fallback when a cover row
     * disappears between the narrow scan and the cover lookups.
     */
    private fun legacyAlbumScan(): List<Album> {
        val queryArgs = albumQueryArgs() ?: return emptyList()
        val cursor = try {
            context.contentResolver.query(
                MediaQuery.MediaStoreFileUri,
                MediaQuery.AlbumsProjection,
                queryArgs,
                null
            )
        } catch (t: Throwable) {
            if (t is CancellationException) throw t
            printError(TAG, "Album fallback scan failed", t)
            null
        } ?: return emptyList()
        return mutableMapOf<Long, Album>().apply {
            cursor.use {
                val col = CoverColumns(it)
                val sizeIndex = it.getColumnIndex(MediaStore.Files.FileColumns.SIZE)
                while (true) {
                    try {
                        if (!it.moveToNext()) break
                    } catch (e: Exception) {
                        // Handle any exceptions that may occur while moving to the next row
                        printError(TAG, "Failed to move to next row", e)
                        break
                    }
                    val bucket = it.getLong(col.bucketId)
                    this[bucket]?.also { album ->
                        album.count += 1
                        album.size += it.getLong(sizeIndex)
                    } ?: run {
                        this[bucket] = coverAlbum(it, col).apply {
                            this.count += 1
                            this.size += it.getLong(sizeIndex)
                        }
                    }
                }
            }
        }.values.toList()
    }
}