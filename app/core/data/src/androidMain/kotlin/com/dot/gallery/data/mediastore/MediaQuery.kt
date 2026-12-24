package com.dot.gallery.data.mediastore

import android.content.ContentUris
import android.net.Uri
import android.provider.MediaStore
import com.dot.gallery.core.util.Query
import com.dot.gallery.core.util.SdkCompat
import com.dot.gallery.core.util.and
import com.dot.gallery.core.util.eq
import com.dot.gallery.core.util.like
import com.dot.gallery.core.util.or
import com.dot.gallery.domain.model.Media
import com.dot.gallery.core.decoder.JxlRegionDecoder
import com.dot.gallery.core.decoder.SketchJxlDecoder
import com.dot.gallery.core.decoder.format.Jp2ImageDecoder
import com.dot.gallery.core.decoder.format.PsdImageDecoder
import com.dot.gallery.core.AppIdentity
import java.util.concurrent.ConcurrentHashMap





object MediaQuery {
    val MediaStoreFileUri: Uri = MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL)

    private val MediaProjectionBase = arrayOf(
        MediaStore.Files.FileColumns._ID,
        MediaStore.Files.FileColumns.VOLUME_NAME,
        MediaStore.Files.FileColumns.DATA,
        MediaStore.Files.FileColumns.RELATIVE_PATH,
        MediaStore.Files.FileColumns.DISPLAY_NAME,
        MediaStore.Files.FileColumns.BUCKET_ID,
        MediaStore.Files.FileColumns.BUCKET_DISPLAY_NAME,
        MediaStore.Files.FileColumns.DATE_TAKEN,
        MediaStore.Files.FileColumns.DATE_MODIFIED,
        MediaStore.Files.FileColumns.DURATION,
        MediaStore.Files.FileColumns.SIZE,
        MediaStore.Files.FileColumns.MIME_TYPE,
        MediaStore.Files.FileColumns.MEDIA_TYPE,
    )

    val MediaProjection: Array<String>
        get() = if (SdkCompat.supportsFavorites) {
            MediaProjectionBase + arrayOf(
                MediaStore.Files.FileColumns.IS_FAVORITE,
                MediaStore.Files.FileColumns.IS_TRASHED
            )
        } else {
            MediaProjectionBase
        }

    val MediaProjectionTrash: Array<String>
        get() = if (SdkCompat.supportsTrash) {
            MediaProjectionBase + arrayOf(
                MediaStore.Files.FileColumns.IS_FAVORITE,
                MediaStore.Files.FileColumns.IS_TRASHED,
                MediaStore.Files.FileColumns.DATE_EXPIRES
            )
        } else {
            // Trash is not supported on API 29; return base projection
            MediaProjectionBase
        }

    val MediaMetadataProjection: Array<String>
        get() {
            val base = arrayOf(
                MediaStore.Files.FileColumns._ID,
                MediaStore.Files.FileColumns.VOLUME_NAME,
                MediaStore.Files.FileColumns.DATA,
                MediaStore.Files.FileColumns.DATE_TAKEN,
                MediaStore.Files.FileColumns.DATE_MODIFIED,
                MediaStore.Files.FileColumns.DURATION,
                MediaStore.Files.FileColumns.SIZE,
                MediaStore.Files.FileColumns.MIME_TYPE,
            )
            return if (SdkCompat.supportsTrash) {
                base + arrayOf(MediaStore.Files.FileColumns.DATE_EXPIRES)
            } else {
                base
            }
        }

    val AlbumsProjection = arrayOf(
        MediaStore.Files.FileColumns._ID,
        MediaStore.Files.FileColumns.VOLUME_NAME,
        MediaStore.Files.FileColumns.DATA,
        MediaStore.Files.FileColumns.RELATIVE_PATH,
        MediaStore.Files.FileColumns.DISPLAY_NAME,
        MediaStore.Files.FileColumns.BUCKET_ID,
        MediaStore.Files.FileColumns.BUCKET_DISPLAY_NAME,
        MediaStore.Files.FileColumns.DATE_TAKEN,
        MediaStore.Files.FileColumns.DATE_MODIFIED,
        MediaStore.Files.FileColumns.SIZE,
        MediaStore.Files.FileColumns.MIME_TYPE,
        MediaStore.Files.FileColumns.MEDIA_TYPE,
    )

    /**
     * Image formats that Android's media scanner may leave as [MediaStore.Files.FileColumns.MEDIA_TYPE_NONE]
     * (it does not always classify them as images), but that ReFra can still decode and display via its
     * custom Sketch/Glide decoders. These rows exist in `MediaStore.Files` with full metadata
     * (bucket, dates, size, favorite/trash flags) — they're just not tagged as images — so surfacing
     * them keeps every MediaStore feature and the same query performance. Only used when
     * [includeUnclassifiedImages] is true (all-files access; never on the Google Play flavor).
     *
     * Bare, lower-case extensions (no leading dot). Every entry maps to a real ReFra decoder:
     *  - `jxl`                                  -> JXL coder (SketchJxlDecoder / Glide, JxlRegionDecoder)
     *  - `jp2 j2k jpf jpx j2c jpc`              -> JPEG 2000 (Jp2ImageDecoder, gemalto jp2)
     *  - `psd psb`                              -> Adobe Photoshop (PsdImageDecoder)
     *  - `apng`                                 -> animated PNG (supportApng); `.png`-named APNGs are
     *                                              already classified as images by MediaStore.
     *  - `cr3`                                  -> Canon CR3 (embedded preview via LibRaw / LibRaw develop)
     */
    val ExtraImageExtensions = listOf(
        // JPEG XL
        "jxl",
        // JPEG 2000 family
        "jp2", "j2k", "jpf", "jpx", "j2c", "jpc",
        // Adobe Photoshop
        "psd", "psb",
        // Animated PNG (only the `.apng`-named variant is unclassified)
        "apng",
        // Canon CR3 (ISO-BMFF RAW, filed as application/octet-stream)
        "cr3",
    )

    /**
     * Whether the current build + runtime state allows us to surface [ExtraImageExtensions] files
     * that MediaStore filed under `MEDIA_TYPE_NONE`.
     *
     * Both conditions are required:
     *  - [AppIdentity.allowAllFilesAccess]: compile-time flavor gate. The Google Play flavor
     *    strips `MANAGE_EXTERNAL_STORAGE` and sets this to `false`, so it is never widened there.
     *  - [SdkCompat.hasFullFileAccess]: the user actually granted All-files access at runtime. With
     *    only scoped `READ_MEDIA_IMAGES`, `MEDIA_TYPE_NONE` rows are invisible regardless of the
     *    query, so widening it would be a no-op (and we avoid the extra predicate entirely).
     *
     * When false, queries behave exactly as before (JXL stays hidden, zero performance impact).
     */
    val includeUnclassifiedImages: Boolean
        get() = AppIdentity.allowAllFilesAccess && SdkCompat.hasFullFileAccess

    /**
     * Normalizes the MIME type reported by MediaStore for unclassified image formats. MediaStore
     * frequently returns a blank or `application/octet-stream` MIME for files like JPEG-XL, which
     * would make downstream image-type checks (and content-URI resolution) treat them as non-images
     * (or worse, as videos). When the file's extension is a known [ExtraImageExtensions] entry and
     * the raw MIME isn't already an image or video type, this returns a canonical `image/<ext>`.
     */
    fun normalizeImageMimeType(pathOrDisplayName: String, rawMimeType: String): String {
        if (rawMimeType.startsWith("image/") || rawMimeType.startsWith("video/")) return rawMimeType
        val ext = pathOrDisplayName.substringAfterLast('.', "").lowercase()
        return when {
            ext == "cr3" -> "image/x-canon-cr3"
            ext in ExtraImageExtensions -> "image/$ext"
            else -> rawMimeType
        }
    }

    /**
     * Builds the content URI for a media row in the collection MediaStore filed it under.
     *
     * The collection follows [mediaType]: `MEDIA_TYPE_IMAGE` rows use `Images`, `MEDIA_TYPE_VIDEO`
     * rows use `Video`, and everything else (`MEDIA_TYPE_NONE`, audio) uses `Files`. Routing by file
     * extension is wrong because MediaStore classifies some extension-matched files (e.g. JPEG XL) as
     * images, and the MediaStore request APIs (trash, delete, favorite, write) reject `Files`-collection
     * URIs for image rows (#1600). Only `MEDIA_TYPE_NONE` rows exist solely in `Files`.
     */
    fun mediaStoreItemUri(
        id: Long,
        mediaType: Int,
        volumeName: String = MediaStore.VOLUME_EXTERNAL
    ): Uri {
        val kind = when (mediaType) {
            MediaStore.Files.FileColumns.MEDIA_TYPE_IMAGE -> MediaCollectionKind.IMAGES
            MediaStore.Files.FileColumns.MEDIA_TYPE_VIDEO -> MediaCollectionKind.VIDEO
            else -> MediaCollectionKind.FILES
        }
        return ContentUris.withAppendedId(collectionUri(kind, volumeName), id)
    }

    private enum class MediaCollectionKind { FILES, IMAGES, VIDEO }

    private val collectionUriCache = ConcurrentHashMap<Pair<MediaCollectionKind, String>, Uri>()

    private fun collectionUri(kind: MediaCollectionKind, volumeName: String): Uri =
        collectionUriCache.getOrPut(kind to volumeName) {
            when (kind) {
                MediaCollectionKind.FILES -> MediaStore.Files.getContentUri(volumeName)
                MediaCollectionKind.IMAGES -> MediaStore.Images.Media.getContentUri(volumeName)
                MediaCollectionKind.VIDEO -> MediaStore.Video.Media.getContentUri(volumeName)
            }
        }

    fun isFilesCollectionUri(uri: Uri): Boolean =
        uri.authority == MediaStore.AUTHORITY && uri.pathSegments.getOrNull(1) == "file"

    object Selection {
        private val imageType =
            MediaStore.Files.FileColumns.MEDIA_TYPE eq MediaStore.Files.FileColumns.MEDIA_TYPE_IMAGE
        val video =
            MediaStore.Files.FileColumns.MEDIA_TYPE eq MediaStore.Files.FileColumns.MEDIA_TYPE_VIDEO

        /**
         * `MEDIA_TYPE = NONE AND (DATA LIKE '%.jxl' OR ...)` — the unclassified image files we want
         * to pull back in. Null when there are no [ExtraImageExtensions] configured.
         */
        private val unclassifiedImages: Query?
            get() {
                val extClause = ExtraImageExtensions
                    .map { MediaStore.Files.FileColumns.DATA like "%.$it" }
                    .reduceOrNull { acc, q -> acc or q } ?: return null
                return (MediaStore.Files.FileColumns.MEDIA_TYPE eq
                        MediaStore.Files.FileColumns.MEDIA_TYPE_NONE) and extClause
            }

        /**
         * Image selection. Widened to also include [unclassifiedImages] (e.g. JPEG-XL) when
         * [includeUnclassifiedImages] is true; otherwise identical to the plain
         * `MEDIA_TYPE = IMAGE` filter.
         */
        val image: Query
            get() = if (includeUnclassifiedImages) {
                unclassifiedImages?.let { imageType or it } ?: imageType
            } else {
                imageType
            }

        val imageOrVideo: Query get() = image or video
    }
}