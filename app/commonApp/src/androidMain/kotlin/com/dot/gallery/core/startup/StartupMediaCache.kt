/*
 * SPDX-FileCopyrightText: 2023-2026 IacobIacob01
 * SPDX-License-Identifier: Apache-2.0
 */

package com.dot.gallery.core.startup

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import androidx.core.content.ContextCompat
import androidx.datastore.core.DataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import com.dot.gallery.core.encryption.EncryptedPreferencesSerializer
import com.dot.gallery.core.metrics.StartupTracer
import com.dot.gallery.domain.model.Album
import com.dot.gallery.feature.library.CachedLibrarySnapshot
import com.dot.gallery.feature.library.LibrarySnapshotCache
import com.dot.gallery.feature.library.ui.LibrarySnapshot
import com.dot.gallery.feature.library.isPersistableThumbnailUrl
import com.dot.gallery.feature.library.validateLibrarySnapshot
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import java.io.File
import java.net.URI
import java.net.URISyntaxException
import javax.inject.Inject
import com.dot.gallery.core.injection.Singleton
import com.dot.gallery.domain.model.UriMedia
import com.dot.gallery.core.presentation.util.remove
import com.dot.gallery.core.smart.FaceClusterPhaseProcessor
import com.dot.gallery.feature.library.MAX_CACHED_LIBRARY_CATEGORIES
import com.dot.gallery.core.presentation.util.mediaStoreVersion
import com.dot.gallery.domain.uri.path
import com.dot.gallery.domain.uri.scheme
import com.dot.gallery.core.logging.printWarning
import com.dot.gallery.feature.library.ui.libraryPreviewWindow


internal const val MAX_CACHED_MEDIA = 250
internal const val MAX_CACHED_ALBUMS = 8192
internal const val MAX_PAYLOAD_CHARS = 1_048_576
internal const val MAX_ALBUMS_PAYLOAD_CHARS = 4 * 1_048_576

@Serializable
internal data class CachedStartupAlbum(
    val id: Long,
    val label: String,
    val uri: String,
    val pathToThumbnail: String,
    val relativePath: String,
    val timestamp: Long,
    val count: Long,
    val size: Long,
    val storageVolume: String?
)

internal fun Album.toCachedStartupAlbum(): CachedStartupAlbum = CachedStartupAlbum(
    id = id,
    label = label,
    uri = uri.toString(),
    pathToThumbnail = pathToThumbnail,
    relativePath = relativePath,
    timestamp = timestamp,
    count = count,
    size = size,
    storageVolume = storageVolume
)

internal fun CachedStartupAlbum.toAlbum(): Album = Album(
    id = id,
    label = label,
    uri = Uri.parse(uri),
    pathToThumbnail = pathToThumbnail,
    relativePath = relativePath,
    timestamp = timestamp,
    count = count,
    size = size,
    storageVolume = storageVolume
)

internal fun isStampUsable(stored: StartupCacheStamp?, current: StartupCacheStamp?): Boolean =
    stored != null && stored == current

internal fun isStampUsableWhenStale(stored: StartupCacheStamp?, current: StartupCacheStamp?): Boolean =
    stored != null && current != null && stored.permissionMask == current.permissionMask

private suspend fun queryExistingMediaIds(context: Context, ids: List<Long>): Set<Long>? =
    withContext(Dispatchers.IO) {
        try {
            val existing = HashSet<Long>(ids.size)
            ids.chunked(500).forEach { chunk ->
                context.contentResolver.query(
                    MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL),
                    arrayOf(MediaStore.Files.FileColumns._ID),
                    "${MediaStore.Files.FileColumns._ID} IN (${chunk.joinToString(",")})",
                    null,
                    null
                )?.use { cursor ->
                    while (cursor.moveToNext()) existing.add(cursor.getLong(0))
                }
            }
            existing
        } catch (t: Throwable) {
            if (t is CancellationException) throw t
            printWarning("StartupMediaCache: album cover existence lookup failed (${t.javaClass.simpleName})")
            null
        }
    }

internal suspend fun readStartupCacheStamp(context: Context): StartupCacheStamp? {
    val permissionMask = fullReadPermissionMask(
        sdkInt = Build.VERSION.SDK_INT,
        imagesGranted = ContextCompat.checkSelfPermission(
            context, Manifest.permission.READ_MEDIA_IMAGES
        ) == PackageManager.PERMISSION_GRANTED,
        videosGranted = ContextCompat.checkSelfPermission(
            context, Manifest.permission.READ_MEDIA_VIDEO
        ) == PackageManager.PERMISSION_GRANTED,
        legacyGranted = ContextCompat.checkSelfPermission(
            context, Manifest.permission.READ_EXTERNAL_STORAGE
        ) == PackageManager.PERMISSION_GRANTED
    ) ?: return null
    val mediaVersion = try {
        context.mediaStoreVersion
    } catch (t: Throwable) {
        if (t is CancellationException) throw t
        printWarning("StartupMediaCache: media store version unavailable (${t.javaClass.simpleName})")
        return null
    }
    return StartupCacheStamp(mediaVersion, permissionMask)
}

internal fun validateCachedMediaEntries(entries: List<Pair<Long, String>>): Boolean =
    entries.size <= MAX_CACHED_MEDIA &&
        entries.all { (id, uri) -> id >= 0 && mediaStoreUriId(uri) == id } &&
        entries.mapTo(HashSet()) { it.first }.size == entries.size

internal fun validateCachedMedia(media: List<UriMedia>): Boolean =
    media.all { it.size >= 0 && it.trashed == 0 } &&
        validateCachedMediaEntries(media.map { it.id to it.uri.toString() })

internal fun validateCachedAlbums(albums: List<CachedStartupAlbum>): Boolean =
    albums.size <= MAX_CACHED_ALBUMS &&
        albums.all {
            it.count >= 0 && it.size >= 0 &&
                mediaStoreUriId(it.uri) != null && !it.relativePath.startsWith("cloud/")
        } &&
        albums.mapTo(HashSet()) { it.id }.size == albums.size

@Singleton
class StartupMediaCache internal constructor(
    private val context: Context,
    private val dataStoreFile: File,
    private val scope: CoroutineScope,
    private val stampProvider: suspend () -> StartupCacheStamp?,
    private val existingMediaIds: suspend (List<Long>) -> Set<Long>? = { ids ->
        queryExistingMediaIds(context, ids)
    }
) : LibrarySnapshotCache, StartupMediaSnapshotCache {

    @Inject
    constructor(context: Context) : this(
        context,
        File(context.filesDir, "datastore/startup_media_cache.pb"),
        CoroutineScope(SupervisorJob() + Dispatchers.IO),
        { readStartupCacheStamp(context) },
        { ids -> queryExistingMediaIds(context, ids) }
    )

    private val json = Json { ignoreUnknownKeys = true }

    private val albumsReadMemoLock = Any()
    private var albumsReadMemoKey: Pair<String, StartupCacheStamp>? = null
    private var albumsReadMemoDtos: List<CachedStartupAlbum>? = null

    private fun memoizedAlbumsRead(payload: String, stamp: StartupCacheStamp): List<CachedStartupAlbum>? =
        synchronized(albumsReadMemoLock) {
            albumsReadMemoDtos?.takeIf { albumsReadMemoKey == (payload to stamp) }
        }

    private fun memoizeAlbumsRead(payload: String, stamp: StartupCacheStamp, dtos: List<CachedStartupAlbum>) {
        synchronized(albumsReadMemoLock) {
            albumsReadMemoKey = payload to stamp
            albumsReadMemoDtos = dtos
        }
    }

    internal val store by lazy {
        DataStoreFactory.create(
            serializer = EncryptedPreferencesSerializer(context),
            scope = scope,
            produceFile = { dataStoreFile }
        )
    }

    internal fun close() = scope.cancel()

    override suspend fun currentStamp(): StartupCacheStamp? = stampProvider()

    private suspend fun <T> tracedRead(label: String, read: suspend () -> T?): T? {
        val span = StartupTracer.begin("Startup.cacheRead($label)")
        try {
            return read().also { result ->
                StartupTracer.trace(
                    if (result == null) "Startup.cacheMiss($label)" else "Startup.cacheHit($label)"
                ) { }
            }
        } finally {
            StartupTracer.end(span)
        }
    }

    override suspend fun readMedia(): List<UriMedia>? = tracedRead("media") {
        readEntry(
            payloadKey = MEDIA_PAYLOAD_KEY,
            stampKey = MEDIA_STAMP_KEY,
            label = "media",
            decode = {
                json.decodeFromString(ListSerializer(UriMedia.serializer()), it)
            },
            validate = { media -> validateCachedMedia(media) }
        )?.value
    }

    override suspend fun readAlbums(): List<Album>? = tracedRead("albums") {
        var memoHit = false
        val read = readEntry(
            payloadKey = ALBUMS_PAYLOAD_KEY,
            stampKey = ALBUMS_STAMP_KEY,
            label = "albums",
            maxPayloadChars = MAX_ALBUMS_PAYLOAD_CHARS,
            acceptStaleMediaVersion = true,
            memo = { payload, stamp ->
                memoizedAlbumsRead(payload, stamp)?.also { memoHit = true }
            },
            decode = {
                json.decodeFromString(ListSerializer(CachedStartupAlbum.serializer()), it)
            },
            validate = { dtos -> validateCachedAlbums(dtos) }
        ) ?: return@tracedRead null
        if (!read.isStale || memoHit) {
            if (!memoHit) memoizeAlbumsRead(read.payload, read.stampBefore, read.value)
            return@tracedRead read.value.map { it.toAlbum() }
        }
        if (read.value.isEmpty()) return@tracedRead null
        val coverIds = read.value.mapNotNull { mediaStoreUriId(it.uri) }
        val existing = existingMediaIds(coverIds) ?: return@tracedRead null
        val filtered = read.value.filter { mediaStoreUriId(it.uri) in existing }
        if (filtered.isEmpty()) return@tracedRead null
        memoizeAlbumsRead(read.payload, read.stampBefore, filtered)
        filtered.map { it.toAlbum() }
    }

    override suspend fun writeMedia(stamp: StartupCacheStamp?, media: List<UriMedia>) {
        if (stamp == null) return
        val bounded = media.take(MAX_CACHED_MEDIA)
        if (!validateCachedMedia(bounded)) return
        writeEntry(
            stamp = stamp,
            payloadKey = MEDIA_PAYLOAD_KEY,
            stampKey = MEDIA_STAMP_KEY,
            encodedPayload = json.encodeToString(
                ListSerializer(UriMedia.serializer()), bounded
            ),
            label = "media"
        )
    }

    override suspend fun writeAlbums(stamp: StartupCacheStamp?, albums: List<Album>) {
        if (stamp == null) return
        if (albums.size > MAX_CACHED_ALBUMS) {
            removeEntry(ALBUMS_PAYLOAD_KEY, ALBUMS_STAMP_KEY, "albums")
            return
        }
        val dtos = albums.map { it.toCachedStartupAlbum() }
        if (!validateCachedAlbums(dtos)) return
        val encoded = json.encodeToString(ListSerializer(CachedStartupAlbum.serializer()), dtos)
        if (encoded.length > MAX_ALBUMS_PAYLOAD_CHARS) {
            removeEntry(ALBUMS_PAYLOAD_KEY, ALBUMS_STAMP_KEY, "albums")
            return
        }
        writeEntry(
            stamp = stamp,
            payloadKey = ALBUMS_PAYLOAD_KEY,
            stampKey = ALBUMS_STAMP_KEY,
            encodedPayload = encoded,
            label = "albums",
            maxPayloadChars = MAX_ALBUMS_PAYLOAD_CHARS,
            allowMovedVersion = true
        )
    }

    private val faceThumbDir: String =
        File(context.filesDir, FaceClusterPhaseProcessor.FACE_THUMBNAIL_DIRECTORY).absolutePath

    override suspend fun readLibrary(privacyFingerprint: String): LibrarySnapshot? =
        tracedRead("library") {
            readEntry(
                payloadKey = LIBRARY_PAYLOAD_KEY,
                stampKey = LIBRARY_STAMP_KEY,
                label = "library",
                decode = { json.decodeFromString(CachedLibrarySnapshot.serializer(), it) },
                validate = {
                    it.version == 1 && it.privacyFingerprint == privacyFingerprint &&
                        validateLibrarySnapshot(it.snapshot, faceThumbDir)
                }
            )?.value?.snapshot
        }

    override suspend fun writeLibrary(
        stamp: StartupCacheStamp?,
        privacyFingerprint: String,
        snapshot: LibrarySnapshot
    ) {
        if (stamp == null) return
        val bounded = snapshot.copy(
            categories = snapshot.categories?.take(MAX_CACHED_LIBRARY_CATEGORIES),
            locations = snapshot.locations?.let { locations ->
                libraryPreviewWindow(locations, snapshot.viewport.locations) {
                    it.media.id.toString()
                }
            },
            cloud = snapshot.cloud.copy(
                isConnected = false,
                connectedCapabilities = emptySet(),
                people = libraryPreviewWindow(
                    snapshot.cloud.people,
                    snapshot.viewport.people
                ) { it.accountKey }.map { person ->
                    person.copy(
                        thumbnailUrl = person.thumbnailUrl?.takeIf {
                            isPersistableThumbnailUrl(it, person, faceThumbDir)
                        }
                    )
                }
            )
        )
        if (!validateLibrarySnapshot(bounded, faceThumbDir)) {
            printWarning("StartupMediaCache: library validation rejected write")
            return
        }
        writeEntry(
            stamp = stamp,
            payloadKey = LIBRARY_PAYLOAD_KEY,
            stampKey = LIBRARY_STAMP_KEY,
            encodedPayload = json.encodeToString(
                CachedLibrarySnapshot.serializer(),
                CachedLibrarySnapshot(
                    privacyFingerprint = privacyFingerprint,
                    snapshot = bounded
                )
            ),
            label = "library"
        )
    }

    private class EntryRead<T>(
        val value: T,
        val isStale: Boolean,
        val payload: String,
        val stampBefore: StartupCacheStamp
    )

    private suspend fun <T> readEntry(
        payloadKey: Preferences.Key<String>,
        stampKey: Preferences.Key<String>,
        label: String,
        maxPayloadChars: Int = MAX_PAYLOAD_CHARS,
        acceptStaleMediaVersion: Boolean = false,
        memo: ((String, StartupCacheStamp) -> T?)? = null,
        decode: (String) -> T,
        validate: (T) -> Boolean
    ): EntryRead<T>? {
        val stampBefore = currentStamp() ?: return null
        val prefs = try {
            store.data.first()
        } catch (t: Throwable) {
            if (t is CancellationException) throw t
            printWarning("StartupMediaCache: $label read failed (${t.javaClass.simpleName})")
            return null
        }
        val storedStamp = prefs[stampKey]?.let {
            try {
                json.decodeFromString(StartupCacheStamp.serializer(), it)
            } catch (e: Exception) {
                printWarning("StartupMediaCache: $label stamp decode failed (${e.javaClass.simpleName})")
                null
            }
        } ?: return null
        val usable = if (acceptStaleMediaVersion) {
            isStampUsableWhenStale(storedStamp, stampBefore)
        } else {
            isStampUsable(storedStamp, stampBefore)
        }
        if (!usable) return null
        val payload = prefs[payloadKey] ?: return null
        if (payload.length > maxPayloadChars) {
            printWarning("StartupMediaCache: $label payload oversized")
            return null
        }
        val decoded = memo?.invoke(payload, stampBefore) ?: try {
            decode(payload)
        } catch (e: Exception) {
            printWarning("StartupMediaCache: $label decode failed (${e.javaClass.simpleName})")
            return null
        }
        val stampAfter = currentStamp()
        val moved = if (acceptStaleMediaVersion) {
            stampAfter?.permissionMask != stampBefore.permissionMask
        } else {
            stampAfter != stampBefore
        }
        if (moved) return null
        if (!validate(decoded)) {
            printWarning("StartupMediaCache: $label failed validation")
            return null
        }
        return EntryRead(decoded, storedStamp != stampBefore, payload, stampBefore)
    }

    private suspend fun writeEntry(
        stamp: StartupCacheStamp,
        payloadKey: Preferences.Key<String>,
        stampKey: Preferences.Key<String>,
        encodedPayload: String,
        label: String,
        maxPayloadChars: Int = MAX_PAYLOAD_CHARS,
        allowMovedVersion: Boolean = false
    ) {
        if (encodedPayload.length > maxPayloadChars) {
            printWarning("StartupMediaCache: $label payload oversized, skipping write")
            return
        }
        try {
            store.edit { prefs ->
                val now = currentStamp()
                val skip = if (allowMovedVersion) {
                    now == null || now.permissionMask != stamp.permissionMask
                } else {
                    now != stamp
                }
                if (skip) {
                    printWarning("StartupMediaCache: $label stamp moved $stamp -> $now, skipping write")
                    return@edit
                }
                prefs[payloadKey] = encodedPayload
                prefs[stampKey] = json.encodeToString(StartupCacheStamp.serializer(), stamp)
            }
        } catch (t: Throwable) {
            if (t is CancellationException) throw t
            printWarning("StartupMediaCache: $label write failed (${t.javaClass.simpleName})")
        }
    }

    private suspend fun removeEntry(
        payloadKey: Preferences.Key<String>,
        stampKey: Preferences.Key<String>,
        label: String
    ) {
        try {
            store.edit { prefs ->
                prefs.remove(payloadKey)
                prefs.remove(stampKey)
            }
        } catch (t: Throwable) {
            if (t is CancellationException) throw t
            printWarning("StartupMediaCache: $label remove failed (${t.javaClass.simpleName})")
        }
    }

    private companion object {
        val MEDIA_PAYLOAD_KEY = stringPreferencesKey("startup_media")
        val MEDIA_STAMP_KEY = stringPreferencesKey("startup_media_stamp")
        val ALBUMS_PAYLOAD_KEY = stringPreferencesKey("startup_albums")
        val ALBUMS_STAMP_KEY = stringPreferencesKey("startup_albums_stamp")
        val LIBRARY_PAYLOAD_KEY = stringPreferencesKey("startup_library")
        val LIBRARY_STAMP_KEY = stringPreferencesKey("startup_library_stamp")
    }
}
