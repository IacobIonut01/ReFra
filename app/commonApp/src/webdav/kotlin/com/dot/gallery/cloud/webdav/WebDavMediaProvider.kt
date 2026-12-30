/*
 * SPDX-FileCopyrightText: 2023-2026 IacobIacob01
 * SPDX-License-Identifier: Apache-2.0
 */

package com.dot.gallery.cloud.webdav

import android.content.Context
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.util.LruCache
import androidx.core.net.toUri
import com.dot.gallery.cloud.core.CloudAlbum
import com.dot.gallery.cloud.core.CloudAuthToken
import com.dot.gallery.cloud.core.CloudLibraryScope
import com.dot.gallery.cloud.core.CloudServerConfig
import com.dot.gallery.cloud.core.CloudServerInfo
import com.dot.gallery.cloud.core.CloudStorageInfo
import com.dot.gallery.cloud.core.ConnectionState
import com.dot.gallery.cloud.core.Disconnectable
import com.dot.gallery.cloud.core.ProviderCapability
import com.dot.gallery.cloud.core.ProviderType
import com.dot.gallery.cloud.core.SharedLinkInfo
import com.dot.gallery.cloud.core.SyncState
import com.dot.gallery.cloud.core.ThumbnailSize
import com.dot.gallery.cloud.core.auth.CloudConnectionErrorKind
import com.dot.gallery.cloud.core.auth.CloudConnectionException
import com.dot.gallery.cloud.core.capabilities.RemoteAlbumCopyResult
import com.dot.gallery.cloud.core.capabilities.RemoteAlbumCopyState
import com.dot.gallery.cloud.core.capabilities.RemoteAlbumWriteProvider
import com.dot.gallery.cloud.core.capabilities.RemoteMediaProvider
import com.dot.gallery.cloud.core.capabilities.RemoteNameConflictPolicy
import com.dot.gallery.cloud.core.capabilities.ShareLinkCapableProvider
import com.dot.gallery.cloud.core.capabilities.SyncDelta
import com.dot.gallery.cloud.core.capabilities.remoteAlbumFilePath
import com.dot.gallery.cloud.core.capabilities.remoteCopyFileName
import com.dot.gallery.cloud.core.cloudLibraryRoots
import com.dot.gallery.cloud.core.isInCloudLibrary
import com.dot.gallery.cloud.core.libraryScope
import com.dot.gallery.data.dao.CloudMediaDao
import com.dot.gallery.data.dao.CloudServerConfigDao
import com.dot.gallery.data.dao.CloudUploadPrefDao
import com.dot.gallery.data.entity.CloudMediaEntity
import com.dot.gallery.cloud.webdav.data.api.WebDavClient
import com.dot.gallery.cloud.webdav.data.api.WebDavException
import com.dot.gallery.cloud.webdav.data.api.WebDavResource
import com.dot.gallery.cloud.webdav.data.api.buildWebDavOkHttp
import com.dot.gallery.core.Resource
import com.dot.gallery.domain.model.Media
import com.dot.gallery.domain.util.getUri
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.job
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.net.SocketException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.time.ZoneId
import java.util.concurrent.ConcurrentHashMap
import javax.net.ssl.SSLException
import com.dot.gallery.core.presentation.util.add
import com.dot.gallery.core.presentation.util.clear
import com.dot.gallery.core.presentation.util.remove
import com.dot.gallery.cloud.sync.deleteAppLocalCopies
import com.dot.gallery.cloud.sync.withLocalOriginalDates
import com.dot.gallery.domain.uri.path
import com.dot.gallery.domain.uri.query
import com.dot.gallery.cloud.image.RangeBlockReader
import com.dot.gallery.cloud.image.RangeBudgetExceededException
import com.dot.gallery.cloud.image.RemoteVideoDataSource
import com.dot.gallery.cloud.image.firstAvailableVideoFrame
import com.dot.gallery.core.logging.printDebug
import com.dot.gallery.core.logging.printInfo
import com.dot.gallery.core.logging.printWarn
import com.dot.gallery.domain.model.parseCaptureTimestamp


internal fun canCacheWebDavChecksum(etag: String): Boolean = etag.isNotBlank()

/**
 * True when both sizes are known and differ, so the remote file cannot hold the local
 * bytes and downloading it to compare checksums would be wasted. Servers that omit
 * getcontentlength report 0, which never rules a match out.
 */
internal fun webDavSizeRulesOutMatch(localSize: Long, remoteSize: Long): Boolean =
    localSize > 0L && remoteSize > 0L && localSize != remoteSize

private const val VIDEO_POSTER_CACHE_BYTES = 8 * 1024 * 1024
private const val VIDEO_POSTER_TARGET_PX = 1024

internal fun shouldReconcileWebDavScan(page: Int, configId: Long, complete: Boolean): Boolean =
    page == 0 && configId > 0L && complete

internal data class WebDavCaptureTime(val takenTimestampMillis: Long?, val dateTimeOriginal: String?)

/**
 * Resolves the best provider-side capture time for a PROPFIND resource.
 *
 * Nextcloud's `creationdate` is the Unix epoch for every file, which surfaced
 * as 31 Dec 1969; its `nc:metadata-photos-original_date_time` prop (Unix
 * seconds, Nextcloud 28+) carries the real capture time — except when it
 * equals the file mtime, which is Nextcloud's no-EXIF fallback and must be
 * ignored. Nextcloud parses DateTimeOriginal with no offset in PHP's timezone,
 * pinned to UTC, so the prop is the EXIF wall clock encoded as UTC; re-reading
 * it in the device zone matches ReFra's own EXIF handling and the info sheet.
 * A null result lets [com.dot.gallery.data.entity.CloudMediaEntity.toUriMedia]
 * fall back to the filename date and lets the capture-time index probe
 * embedded EXIF.
 */
internal fun resolveWebDavCaptureTime(
    creationDate: String,
    photoCaptureTimeSeconds: Long?,
    lastModifiedMillis: Long,
    defaultZone: ZoneId = ZoneId.systemDefault()
): WebDavCaptureTime {
    if (photoCaptureTimeSeconds != null &&
        photoCaptureTimeSeconds != 0L &&
        photoCaptureTimeSeconds != lastModifiedMillis / 1000L
    ) {
        val dateTimeOriginal = java.time.Instant.ofEpochMilli(photoCaptureTimeSeconds * 1000L)
            .atZone(java.time.ZoneOffset.UTC)
            .format(
                java.time.format.DateTimeFormatter.ofPattern("yyyy:MM:dd HH:mm:ss", java.util.Locale.ROOT)
            )
        return WebDavCaptureTime(
            takenTimestampMillis = parseCaptureTimestamp(dateTimeOriginal, defaultZone = defaultZone),
            dateTimeOriginal = dateTimeOriginal
        )
    }
    parseCaptureTimestamp(creationDate)?.takeIf { it != 0L }?.let {
        return WebDavCaptureTime(takenTimestampMillis = it, dateTimeOriginal = null)
    }
    return WebDavCaptureTime(takenTimestampMillis = null, dateTimeOriginal = null)
}

/**
 * Generic WebDAV-backed [RemoteMediaProvider]. All server-agnostic behavior lives
 * here; per-server specialization is delegated to a [WebDavDialect]. ownCloud,
 * Nextcloud and plain WebDAV are all instances of this class with different dialects.
 */
open class WebDavMediaProvider(
    private val context: Context,
    private val cloudMediaDao: CloudMediaDao,
    private val configDao: CloudServerConfigDao,
    private val uploadPrefDao: CloudUploadPrefDao,
    private val dialect: WebDavDialect
) : RemoteMediaProvider,
    ShareLinkCapableProvider,
    RemoteAlbumWriteProvider,
    Disconnectable {

    override val providerType: ProviderType get() = dialect.providerType
    override val displayName: String get() = dialect.displayName

    private val _connectionState = MutableStateFlow(ConnectionState.DISCONNECTED)
    override val connectionState: StateFlow<ConnectionState> = _connectionState.asStateFlow()

    private var currentConfig: CloudServerConfig? = null
    private var session: WebDavSession? = null
    private val webDavClient: WebDavClient? get() = session?.webDavClient
    private val checksumLocks = ConcurrentHashMap<String, Mutex>()
    private val copyMutex = Mutex()
    private val remoteChecksumCache = ConcurrentHashMap<String, CachedRemoteChecksum>()
    private val indexScanCache = WebDavIndexScanCache<WebDavMediaScan>()

    // Locally-decoded video posters, keyed by remoteId + remote size so a
    // re-uploaded file re-extracts. Byte-sized LRU plus a per-key mutex: a second
    // request for the same video waits for the first and then hits the cache,
    // while a cancelled first attempt lets the waiter extract for itself.
    private val videoPosterCache = object : LruCache<String, ByteArray>(VIDEO_POSTER_CACHE_BYTES) {
        override fun sizeOf(key: String, value: ByteArray): Int = value.size
    }
    private val videoPosterLocks = ConcurrentHashMap<String, Mutex>()

    private data class CachedRemoteChecksum(
        val revision: String,
        val hash: String
    )

    override val isAvailable: Boolean
        get() = currentConfig != null && _connectionState.value == ConnectionState.CONNECTED

    override val capabilities: Set<ProviderCapability> = buildSet {
        add(ProviderCapability.REMOTE_ASSETS)
        add(ProviderCapability.REMOTE_ALBUMS)
        add(ProviderCapability.SYNC)
        add(ProviderCapability.ALBUM_WRITE)
        if (WebDavFeatureKey.SHARE_LINK in dialect.features) add(ProviderCapability.SHARE_CREATE)
        // Server-side favorites (Nextcloud). ownCloud/generic WebDAV don't expose the flag.
        if (WebDavFeatureKey.FAVORITES in dialect.features) add(ProviderCapability.FAVORITE)
        // No ProviderCapability.TRASH: WebDAV trashAsset == deleteAsset (hard-delete, no restore).
    }

    override fun disconnect() {
        _connectionState.value = ConnectionState.DISCONNECTED
        currentConfig = null
        session = null
        remoteChecksumCache.clear()
        checksumLocks.clear()
        indexScanCache.invalidate()
    }

    override fun configure(config: CloudServerConfig) {
        currentConfig = config
        remoteChecksumCache.clear()
        checksumLocks.clear()
        indexScanCache.invalidate()
        val baseUrl = config.serverUrl.trimEnd('/')
        val username = config.username ?: ""
        val password = config.password ?: ""
        val okHttp = buildWebDavOkHttp(60)
        val client = WebDavClient(
            okHttp, baseUrl, username, password, dialect.filesEndpoint(username),
            requestPhotoCaptureTime = WebDavFeatureKey.PHOTO_CAPTURE_TIME in dialect.features
        )
        session = WebDavSession(context, okHttp, baseUrl, username, password, config, client)
        printDebug("${dialect.displayName}Provider: Configured with server $baseUrl")
    }

    // === Auth ===

    override suspend fun testConnection(config: CloudServerConfig): Result<CloudServerInfo> =
        withContext(Dispatchers.IO) {
            try {
                val okHttp = buildWebDavOkHttp(15)
                val username = config.username ?: ""
                val client = WebDavClient(
                    okHttp, config.serverUrl, username, config.password ?: "",
                    dialect.filesEndpoint(username),
                    requestPhotoCaptureTime = WebDavFeatureKey.PHOTO_CAPTURE_TIME in dialect.features
                )
                val tempSession = WebDavSession(
                    context, okHttp, config.serverUrl.trimEnd('/'), username,
                    config.password ?: "", config, client
                )
                client.checkConnection()
                Result.success(dialect.serverInfo(tempSession))
            } catch (e: Exception) {
                Result.failure(e.toConnectionException())
            }
        }

    override suspend fun authenticate(config: CloudServerConfig): Result<CloudAuthToken> =
        withContext(Dispatchers.IO) {
            try {
                _connectionState.value = ConnectionState.AUTHENTICATING
                configure(config)
                val s = session ?: throw IllegalStateException("Not configured")
                s.webDavClient.checkConnection()
                _connectionState.value = ConnectionState.CONNECTED
                Result.success(
                    CloudAuthToken(
                        accessToken = "",
                        userId = dialect.currentUserId(s) ?: config.username,
                        userEmail = dialect.currentUserEmail(s)
                    )
                )
            } catch (e: Exception) {
                _connectionState.value = ConnectionState.ERROR
                Result.failure(e.toConnectionException())
            }
        }

    override suspend fun getServerVersion(): Result<String> = withContext(Dispatchers.IO) {
        val s = session ?: return@withContext Result.failure(IllegalStateException("Not configured"))
        dialect.serverVersion(s)
    }


    override fun getRemoteAssets(page: Int, pageSize: Int): Flow<Resource<List<CloudMediaEntity>>> = flow {
        try {
            val client = webDavClient ?: throw IllegalStateException("Not configured")
            val configId = currentConfig?.id ?: 0L
            val roots = libraryRoots(configId)
            if (page == 0) pruneOutsideLibrary(configId, roots)
            val scan = indexScanCache.scanForPage(page, roots) { scanLibrary(client, roots) }
            if (shouldReconcileWebDavScan(page, configId, scan.complete)) {
                val pruned = cloudMediaDao.deleteMissingRemoteMedia(
                    configId,
                    dialect.providerType,
                    scan.files.map { client.relativePath(it.href) }
                )
                if (currentConfig?.syncRemoteDeletions == true && pruned.isNotEmpty()) {
                    deleteAppLocalCopies(context, pruned)
                }
            }
            val paged = scan.files.drop(page * pageSize).take(pageSize)
            val entities = paged.map { it.toCloudMediaEntity(configId) }
            cloudMediaDao.insertAll(entities)
            emit(Resource.Success(entities))
        } catch (e: CancellationException) {
            // The consumer cancelled (e.g. a `first()`/`take()` prefetch). Re-throw so the
            // cancellation propagates cleanly — emitting from this catch would violate flow
            // exception transparency (AbortFlowException) and abort the whole prefetch.
            throw e
        } catch (e: Exception) {
            emit(Resource.Error(e.message ?: "Unknown error"))
        }
    }.flowOn(Dispatchers.IO)

    override fun getRemoteFavorites(): Flow<Resource<List<CloudMediaEntity>>> = flow {
        if (!dialect.readsFavoriteFlag) {
            emit(Resource.Success(emptyList<CloudMediaEntity>()))
            return@flow
        }
        try {
            val client = webDavClient ?: throw IllegalStateException("Not configured")
            val configId = currentConfig?.id ?: 0L
            val favorites = scanLibrary(client, libraryRoots(configId)).files
                .filter { it.favorite }
                .map { it.toCloudMediaEntity(configId) }
            emit(Resource.Success(favorites))
        } catch (e: CancellationException) {
            // The consumer cancelled (e.g. a `first()`/`take()` prefetch). Re-throw so the
            // cancellation propagates cleanly — emitting from this catch would violate flow
            // exception transparency (AbortFlowException) and abort the whole prefetch.
            throw e
        } catch (e: Exception) {
            emit(Resource.Error(e.message ?: "Unknown error"))
        }
    }.flowOn(Dispatchers.IO)

    override fun getRemoteTrashed(): Flow<Resource<List<CloudMediaEntity>>> =
        flow { emit(Resource.Success(emptyList<CloudMediaEntity>())) }

    // === Albums / Folders ===

    override fun getRemoteAlbums(): Flow<Resource<List<CloudAlbum>>> = flow {
        try {
            val client = webDavClient ?: throw IllegalStateException("Not configured")
            val configId = currentConfig?.id ?: 0L
            val roots = libraryRoots(configId)
            val folders = if (roots == listOf("")) {
                client.propFind("", depth = 1).mapNotNull { res ->
                    if (!res.isCollection) return@mapNotNull null
                    // Folder remoteId is the relative path: getRemoteAlbumMedia() uses it
                    // directly as the PROPFIND path, so it must never be the numeric fileid.
                    val relativePath = client.relativePath(res.href)
                    // A blank relative path is the files-collection root itself (the PROPFIND
                    // target), not a child album — skip it so the whole tree isn't listed as
                    // one giant album (which would also double the path and fetch nothing).
                    if (relativePath.isBlank()) return@mapNotNull null
                    CloudAlbum(
                        remoteId = relativePath,
                        providerType = dialect.providerType,
                        serverConfigId = configId,
                        name = res.displayName,
                        assetCount = 0,
                        isShared = false
                    )
                }
            } else {
                val seen = mutableSetOf<String>()
                val albums = mutableListOf<CloudAlbum>()
                for (root in roots) {
                    val resources = try {
                        client.propFind(root, depth = 1)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        printWarn(
                            "cloud.sync",
                            "${dialect.displayName} album listing failed for '$root'",
                            ctx = mapOf(
                                "configId" to configId.toString(),
                                "error" to e.toString()
                            )
                        )
                        continue
                    }
                    for (res in resources) {
                        if (!res.isCollection) continue
                        val relativePath = client.relativePath(res.href)
                        if (relativePath.isBlank() || !seen.add(relativePath)) continue
                        albums += CloudAlbum(
                            remoteId = relativePath,
                            providerType = dialect.providerType,
                            serverConfigId = configId,
                            name = res.displayName,
                            assetCount = 0,
                            isShared = false
                        )
                    }
                }
                albums
            }
            emit(Resource.Success(folders))
        } catch (e: CancellationException) {
            // The consumer cancelled (e.g. a `first()`/`take()` prefetch). Re-throw so the
            // cancellation propagates cleanly — emitting from this catch would violate flow
            // exception transparency (AbortFlowException) and abort the whole prefetch.
            throw e
        } catch (e: Exception) {
            emit(Resource.Error(e.message ?: "Unknown error"))
        }
    }.flowOn(Dispatchers.IO)

    override fun getRemoteAlbumMedia(albumId: String): Flow<Resource<List<CloudMediaEntity>>> = flow {
        try {
            val client = webDavClient ?: throw IllegalStateException("Not configured")
            val configId = currentConfig?.id ?: 0L
            val mediaFiles = scanMediaFiles(client, albumId).files
            emit(Resource.Success(mediaFiles.map { it.toCloudMediaEntity(configId) }))
        } catch (e: CancellationException) {
            // The consumer cancelled (e.g. a `first()`/`take()` prefetch). Re-throw so the
            // cancellation propagates cleanly — emitting from this catch would violate flow
            // exception transparency (AbortFlowException) and abort the whole prefetch.
            throw e
        } catch (e: Exception) {
            emit(Resource.Error(e.message ?: "Unknown error"))
        }
    }.flowOn(Dispatchers.IO)

    override suspend fun createAlbum(name: String): Result<CloudAlbum> =
        withContext(Dispatchers.IO) {
            try {
                webDavClient?.mkdir(name) ?: throw IllegalStateException("Not configured")
                Result.success(
                    CloudAlbum(
                        remoteId = name,
                        providerType = dialect.providerType,
                        serverConfigId = currentConfig?.id ?: 0L,
                        name = name,
                        assetCount = 0
                    )
                )
            } catch (e: Exception) {
                Result.failure(e)
            }
        }

    override suspend fun addToAlbum(albumId: String, assetIds: List<String>): Result<Unit> =
        Result.failure(UnsupportedOperationException("WebDAV folders don't support adding by asset ID"))

    override suspend fun toggleFavorite(remoteId: String, favorite: Boolean): Result<Unit> =
        withContext(Dispatchers.IO) {
            val s = session ?: return@withContext Result.failure(IllegalStateException("Not configured"))
            if (WebDavFeatureKey.FAVORITES !in dialect.features) {
                return@withContext Result.failure(
                    UnsupportedOperationException("${dialect.displayName} does not support favorites")
                )
            }
            dialect.toggleFavorite(s, remoteId, favorite)
        }

    override suspend fun trashAsset(remoteId: String): Result<Unit> = deleteAsset(remoteId)

    override suspend fun restoreAsset(remoteId: String): Result<Unit> =
        Result.failure(UnsupportedOperationException("${dialect.displayName} does not support restoring from trash"))

    override suspend fun deleteAsset(remoteId: String): Result<Unit> =
        withContext(Dispatchers.IO) {
            try {
                val client = webDavClient ?: throw IllegalStateException("Not configured")
                val configId = currentConfig?.id ?: throw IllegalStateException("Not configured")
                client.delete(resolveRemotePath(remoteId))
                cloudMediaDao.delete(remoteId, dialect.providerType, configId)
                Result.success(Unit)
            } catch (e: Exception) {
                Result.failure(e)
            }
        }

    override suspend fun search(query: String): Result<List<CloudMediaEntity>> {
        return try {
            val client = webDavClient ?: throw IllegalStateException("Not configured")
            val configId = currentConfig?.id ?: 0L
            val matched = scanLibrary(client, libraryRoots(configId)).files
                .filter { it.displayName.contains(query, ignoreCase = true) }
                .map { it.toCloudMediaEntity(configId) }
            Result.success(matched)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    override suspend fun getStorageInfo(): Result<CloudStorageInfo> = withContext(Dispatchers.IO) {
        val s = session ?: return@withContext Result.failure(IllegalStateException("Not configured"))
        if (WebDavFeatureKey.QUOTA !in dialect.features) {
            return@withContext Result.failure(
                UnsupportedOperationException("${dialect.displayName} does not report storage info")
            )
        }
        dialect.storageInfo(s)
    }

    override fun getThumbnailUrl(remoteId: String, size: ThumbnailSize): String =
        getThumbnailUrl(remoteId, size, null)

    override fun getThumbnailUrl(remoteId: String, size: ThumbnailSize, fileId: String?): String {
        val s = session ?: return ""
        val remotePath = resolveRemotePath(remoteId)
        val previewUrl = dialect.previewUrl(
            s,
            fileId = fileId?.takeIf { it.isNotBlank() } ?: remoteId,
            remotePath = remotePath,
            size = size
        )
        if (previewUrl != null) return previewUrl
        // No server preview is available for this item. For videos we must NOT fall
        // back to the full original download (it isn't a decodable still image and
        // only produces noisy decode failures); signal "no preview" with an empty
        // string instead. Images always resolve a preview URL above.
        return if (isVideoPath(remotePath)) "" else getOriginalUrl(remoteId)
    }

    override fun getOriginalUrl(remoteId: String): String =
        webDavClient?.getDownloadUrl(resolveRemotePath(remoteId)) ?: ""

    override fun getAuthHeaders(): Map<String, String> =
        webDavClient?.getAuthHeaders() ?: emptyMap()

    /**
     * WebDAV has no server-side preview for videos, so decode a poster frame locally.
     * MediaMetadataRetriever reads through a [RangeBlockReader] backed by bounded
     * ranged GETs ([RemoteMediaProvider.fetchRange]), so it touches only the moov
     * atom and the frames it decodes — never the whole remote file — and the read
     * stops as soon as the requesting coroutine is cancelled. Posters are always
     * extracted at [VIDEO_POSTER_TARGET_PX] and cached per provider instance.
     */
    override suspend fun getVideoThumbnailBytes(remoteId: String, size: ThumbnailSize): ByteArray? =
        withContext(Dispatchers.IO) {
            val remotePath = resolveRemotePath(remoteId)
            if (!isVideoPath(remotePath)) return@withContext null
            val client = webDavClient ?: return@withContext null
            val configId = currentConfig?.id ?: -1L
            val fileSize = remoteFileSize(client, remotePath, remoteId, configId)
                ?: return@withContext null
            val cacheKey = "$remoteId|$fileSize"
            videoPosterCache.get(cacheKey)?.let { return@withContext it }
            val lock = videoPosterLocks.getOrPut(cacheKey) { Mutex() }
            lock.withLock {
                videoPosterCache.get(cacheKey)?.let { return@withContext it }
                extractVideoPoster(remoteId, fileSize, cacheKey)
            }
        }

    /** Remote byte size for [remoteId]: the synced entity first, then a PROPFIND. */
    private suspend fun remoteFileSize(
        client: WebDavClient,
        remotePath: String,
        remoteId: String,
        configId: Long
    ): Long? {
        if (configId > 0L) {
            cloudMediaDao.getByRemoteId(remoteId, providerType, configId)
                ?.size?.takeIf { it > 0L }?.let { return it }
        }
        val propSize = runCatching {
            client.propFind(remotePath, depth = 0).firstOrNull()
                ?.takeUnless { it.isCollection }?.contentLength
        }.onFailure {
            printWarn(
                "cloud.thumbnail",
                "video size lookup failed",
                mapOf(
                    "remoteId" to remoteId,
                    "error" to (it.message ?: it.javaClass.simpleName)
                )
            )
        }.getOrNull()
        if ((propSize ?: 0L) > 0L) return propSize
        printWarn(
            "cloud.thumbnail",
            "video size unknown; cannot bound poster extraction",
            mapOf("remoteId" to remoteId)
        )
        return null
    }

    private suspend fun extractVideoPoster(
        remoteId: String,
        fileSize: Long,
        cacheKey: String
    ): ByteArray? {
        val job = currentCoroutineContext().job
        var reader: RangeBlockReader? = null
        val retriever = MediaMetadataRetriever()
        return try {
            val rangeReader = RangeBlockReader(
                size = fileSize,
                isCancelled = { !job.isActive },
                fetch = { offset, length ->
                    runBlocking { fetchRange(remoteId, offset, length.toLong()) }
                }
            )
            reader = rangeReader
            retriever.setDataSource(RemoteVideoDataSource(rangeReader))
            val durationMillis = retriever
                .extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                ?.toLongOrNull()
            val frame = firstAvailableVideoFrame(durationMillis) { timeUs ->
                runCatching {
                    retriever.getFrameAtTime(timeUs, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                }.getOrNull()
            } ?: return null
            val scaled = scaleBitmap(frame, VIDEO_POSTER_TARGET_PX)
            ByteArrayOutputStream().use { out ->
                scaled.compress(Bitmap.CompressFormat.JPEG, 85, out)
                out.toByteArray()
            }.also { videoPosterCache.put(cacheKey, it) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // A cancelled extraction fails quietly — the caller is already gone.
            if (!job.isActive) return null
            val fetched = reader?.fetchedBytes ?: 0L
            if (e is RangeBudgetExceededException) {
                printWarn(
                    "cloud.thumbnail",
                    "video poster range budget exceeded",
                    mapOf("remoteId" to remoteId, "fetchedBytes" to fetched.toString())
                )
            } else {
                printWarn(
                    "cloud.thumbnail",
                    "video poster extraction failed: ${e.message ?: e.javaClass.simpleName}",
                    mapOf("remoteId" to remoteId, "fetchedBytes" to fetched.toString())
                )
            }
            null
        } finally {
            runCatching { retriever.release() }
        }
    }

    private fun scaleBitmap(bitmap: Bitmap, target: Int): Bitmap {
        val max = maxOf(bitmap.width, bitmap.height)
        if (max <= target) return bitmap
        val scale = target.toFloat() / max
        val w = (bitmap.width * scale).toInt().coerceAtLeast(1)
        val h = (bitmap.height * scale).toInt().coerceAtLeast(1)
        return Bitmap.createScaledBitmap(bitmap, w, h, true)
    }


    override suspend fun createShareLink(assetIds: List<String>, expiresAt: Long?): Result<String> =
        withContext(Dispatchers.IO) {
            val s = session ?: return@withContext Result.failure(IllegalStateException("Not configured"))
            if (WebDavFeatureKey.SHARE_LINK !in dialect.features) {
                return@withContext Result.failure(
                    UnsupportedOperationException("${dialect.displayName} does not support share links")
                )
            }
            val path = assetIds.firstOrNull()
                ?: return@withContext Result.failure(Exception("No path"))
            dialect.createShareLink(s, resolveRemotePath(path), expiresAt)
        }

    // === Sync ===

    override fun deterministicRemoteId(localMedia: Media, targetPath: String?): String =
        (targetPath?.trimEnd('/') ?: dialect.defaultUploadFolder) + "/${localMedia.label}"

    override suspend fun uploadAsset(localMedia: Media, targetPath: String?): Result<CloudMediaEntity> =
        withContext(Dispatchers.IO) {
            try {
                val client = webDavClient ?: throw IllegalStateException("Not configured")
                val configId = currentConfig?.id ?: 0L
                val inputStream = context.contentResolver.openInputStream(localMedia.getUri())
                    ?: return@withContext Result.failure(Exception("Cannot open media file"))
                val fileName = localMedia.label
                val remotePath = deterministicRemoteId(localMedia, targetPath)
                val mimeType = localMedia.mimeType
                val tempFile = File(context.cacheDir, "wd_upload_${System.currentTimeMillis()}_$fileName")
                try {
                    inputStream.use { i -> tempFile.outputStream().use { o -> i.copyTo(o) } }
                    // Servers reject a PUT into a missing collection (often 403/409), so
                    // create the target folder chain before uploading.
                    client.ensureParentCollections(remotePath)
                    client.upload(remotePath, tempFile, mimeType)
                    val entity = CloudMediaEntity(
                        remoteId = remotePath,
                        providerType = dialect.providerType,
                        serverConfigId = configId,
                        label = fileName,
                        path = remotePath,
                        relativePath = remotePath.substringBeforeLast('/'),
                        mimeType = mimeType,
                        timestamp = System.currentTimeMillis(),
                        size = tempFile.length(),
                        syncState = SyncState.SYNCED,
                        localCopyPath = localMedia.getUri().toString()
                    ).withLocalOriginalDates(localMedia)
                    cloudMediaDao.insert(entity)
                    Result.success(entity)
                } finally {
                    tempFile.delete()
                }
            } catch (e: Exception) {
                Result.failure(e)
            }
        }

    override suspend fun copyToAlbum(
        media: Media,
        remoteAlbumId: String,
        conflictPolicy: RemoteNameConflictPolicy,
        checksum: String?,
        continuationRemoteId: String?
    ): RemoteAlbumCopyResult = withContext(Dispatchers.IO) {
        copyMutex.withLock {
            try {
                val client = webDavClient ?: throw IllegalStateException("Not configured")
                val initialPath = remoteAlbumFilePath(remoteAlbumId, media.label)
                if (remoteFileExists(client, initialPath) && checksum != null &&
                    client.sha1(initialPath).equals(checksum, ignoreCase = true)
                ) {
                    return@withLock RemoteAlbumCopyResult(
                        state = RemoteAlbumCopyState.ALREADY_PRESENT,
                        remoteId = initialPath
                    )
                }
                var remotePath = initialPath
                var copyNumber = 1
                while (remoteFileExists(client, remotePath)) {
                    remotePath = remoteAlbumFilePath(
                        remoteAlbumId,
                        remoteCopyFileName(media.label, copyNumber++)
                    )
                }
                writeCopyAsset(client, media, remotePath, checksum).fold(
                    onSuccess = {
                        RemoteAlbumCopyResult(
                            state = RemoteAlbumCopyState.COPIED,
                            remoteId = it.remoteId
                        )
                    },
                    onFailure = {
                        RemoteAlbumCopyResult(
                            state = RemoteAlbumCopyState.FAILED,
                            message = it.message ?: "Remote copy failed",
                            retryable = isRetryableCopyFailure(it)
                        )
                    }
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                RemoteAlbumCopyResult(
                    state = RemoteAlbumCopyState.FAILED,
                    message = e.message ?: "Remote copy failed",
                    retryable = isRetryableCopyFailure(e)
                )
            }
        }
    }

    private suspend fun writeCopyAsset(
        client: WebDavClient,
        media: Media,
        remotePath: String,
        checksum: String?
    ): Result<CloudMediaEntity> = try {
        val configId = currentConfig?.id ?: throw IllegalStateException("Not configured")
        val input = context.contentResolver.openInputStream(media.getUri())
            ?: return Result.failure(Exception("Cannot open media file"))
        val tempFile = File(context.cacheDir, "wd_copy_${System.currentTimeMillis()}_${media.label}")
        try {
            input.use { source -> tempFile.outputStream().use { source.copyTo(it) } }
            client.ensureParentCollections(remotePath)
            try {
                client.upload(remotePath, tempFile, media.mimeType, overwrite = false)
            } catch (e: Exception) {
                val verified = checksum != null && runCatching {
                    client.sha1(remotePath).equals(checksum, ignoreCase = true)
                }.getOrDefault(false)
                if (!verified) throw e
            }
            if (checksum != null && !client.sha1(remotePath).equals(checksum, ignoreCase = true)) {
                runCatching { client.delete(remotePath) }
                return Result.failure(Exception("Remote copy verification failed"))
            }
            val entity = CloudMediaEntity(
                remoteId = remotePath,
                providerType = dialect.providerType,
                serverConfigId = configId,
                label = remotePath.substringAfterLast('/'),
                path = remotePath,
                relativePath = remotePath.substringBeforeLast('/'),
                mimeType = media.mimeType,
                timestamp = System.currentTimeMillis(),
                size = tempFile.length(),
                syncState = SyncState.SYNCED,
                localCopyPath = media.getUri().toString(),
                contentHash = checksum
            ).withLocalOriginalDates(media)
            cloudMediaDao.insert(entity)
            Result.success(entity)
        } finally {
            tempFile.delete()
        }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Result.failure(e)
    }

    private fun remoteFileExists(client: WebDavClient, remotePath: String): Boolean = try {
        client.propFind(remotePath, depth = 0).any { !it.isCollection }
    } catch (e: WebDavException) {
        if (e.statusCode == 404) false else throw e
    }

    private fun isRetryableCopyFailure(error: Throwable): Boolean = when (error) {
        is WebDavException -> error.statusCode == 408 || error.statusCode == 429 ||
            error.statusCode in 500..599
        is IOException -> true
        else -> false
    }

    override suspend fun downloadAsset(remoteId: String): Result<Uri> = withContext(Dispatchers.IO) {
        try {
            val client = webDavClient ?: throw IllegalStateException("Not configured")
            val path = resolveRemotePath(remoteId)
            val bytes = client.download(path)
            val ext = path.substringAfterLast('.', "")
            val cacheFile = File(context.cacheDir, "wd_download_${remoteId.hashCode()}.$ext")
            cacheFile.writeBytes(bytes)
            Result.success(cacheFile.toUri())
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    override suspend fun getSyncDelta(timestamp: Long, reconcileIndex: Boolean): Result<SyncDelta> {
        return try {
            val client = webDavClient ?: throw IllegalStateException("Not configured")
            val configId = currentConfig?.id ?: 0L
            // WebDAV has no delta endpoint — the "delta" is a full recursive scan. Report
            // the complete remote index whenever the scan finished cleanly so the caller
            // can prune vanished files; an incomplete scan must not prune (see AGENTS.md).
            val roots = libraryRoots(configId)
            pruneOutsideLibrary(configId, roots)
            val scan = scanLibrary(client, roots)
            Result.success(
                SyncDelta(
                    items = scan.files.map { it.toCloudMediaEntity(configId) },
                    completeRemoteIds = if (scan.complete) {
                        scan.files.map { client.relativePath(it.href) }
                    } else {
                        null
                    }
                )
            )
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    override suspend fun bulkUploadCheck(hashes: List<String>): Result<Map<String, Boolean>> =
        Result.success(hashes.indices.associate { it.toString() to false })

    override suspend fun verifyRemoteContent(
        localMedia: Media,
        targetPath: String?,
        contentHash: String
    ): Result<Boolean> = withContext(Dispatchers.IO) {
        try {
            val client = webDavClient ?: throw IllegalStateException("Not configured")
            val configId = currentConfig?.id ?: throw IllegalStateException("Not configured")
            val remotePath = deterministicRemoteId(localMedia, targetPath)
            val resource = client.findResource(remotePath)
                ?.takeUnless { it.isCollection }
                ?: return@withContext Result.success(false)
            if (webDavSizeRulesOutMatch(localMedia.size, resource.contentLength)) {
                return@withContext Result.success(false)
            }
            currentCoroutineContext().ensureActive()
            val revision = "${resource.etag}|${resource.contentLength}|${resource.lastModified}"
            val canCache = canCacheWebDavChecksum(resource.etag)
            // Per-file lock: concurrent checks of the same file share one download, while
            // different files download in parallel.
            val remoteHash = checksumLocks.computeIfAbsent(remotePath) { Mutex() }.withLock {
                val cached = remoteChecksumCache[remotePath]
                    ?.takeIf { canCache && it.revision == revision }
                    ?.hash
                cached ?: runInterruptible { client.sha1(remotePath) }.also { hash ->
                    if (canCache) {
                        remoteChecksumCache[remotePath] = CachedRemoteChecksum(revision, hash)
                    } else {
                        remoteChecksumCache.remove(remotePath)
                    }
                }
            }
            if (cloudMediaDao.updateContentHash(remotePath, dialect.providerType, configId, remoteHash) == 0) {
                cloudMediaDao.insert(resource.toCloudMediaEntity(configId).copy(contentHash = remoteHash))
            }
            Result.success(remoteHash.equals(contentHash, ignoreCase = true))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    /**
     * Plain WebDAV has no content-hash index, so an asset is "already uploaded" when a
     * file with the same name (and matching size, when the server reports it) already
     * exists at the deterministic upload target (mirrors the path built by [uploadAsset]).
     * Lets the backup worker skip files it already pushed instead of re-transferring
     * the whole album every run.
     */
    override suspend fun remoteExists(localMedia: Media, targetPath: String?): Boolean =
        withContext(Dispatchers.IO) {
            try {
                val client = webDavClient ?: return@withContext false
                val remotePath = deterministicRemoteId(localMedia, targetPath)
                val resource = runCatching { client.propFind(remotePath, depth = 0) }
                    .getOrNull()?.firstOrNull() ?: return@withContext false
                if (resource.isCollection) return@withContext false
                val localSize = runCatching {
                    context.contentResolver.openAssetFileDescriptor(localMedia.getUri(), "r")?.use { it.length }
                }.getOrNull() ?: return@withContext true // present remotely; can't stat local, treat as done
                // Some servers omit getcontentlength; if unknown, trust name-match presence.
                resource.contentLength <= 0L || resource.contentLength == localSize
            } catch (_: Exception) {
                false
            }
        }

    // === Unsupported across all WebDAV flavors ===

    override suspend fun toggleArchive(remoteId: String, archived: Boolean): Result<Unit> =
        Result.failure(UnsupportedOperationException("${dialect.displayName} does not support archive"))

    override fun getRemoteArchived(): Flow<Resource<List<CloudMediaEntity>>> =
        flow { emit(Resource.Success(emptyList())) }

    override suspend fun emptyTrash(): Result<Unit> =
        Result.failure(UnsupportedOperationException("${dialect.displayName} does not support empty trash"))

    override suspend fun restoreAllTrash(): Result<Unit> =
        Result.failure(UnsupportedOperationException("${dialect.displayName} does not support restore all trash"))

    override fun getSharedLinks(): Flow<Resource<List<SharedLinkInfo>>> =
        flow { emit(Resource.Success(emptyList())) }

    override suspend fun deleteSharedLink(linkId: String): Result<Unit> =
        Result.failure(UnsupportedOperationException("${dialect.displayName} does not support shared link deletion"))

    override suspend fun updateSharedLink(linkId: String, updates: Map<String, Any>): Result<Unit> =
        Result.failure(UnsupportedOperationException("${dialect.displayName} does not support shared link updates"))

    // === Helpers ===

    private fun Exception.toConnectionException(): CloudConnectionException {
        if (this is CloudConnectionException) return this
        val kind = webDavConnectionErrorKind(this)
        val message = when (kind) {
            CloudConnectionErrorKind.AUTHENTICATION -> "Authentication failed. Use an app password when two-factor authentication is enabled."
            CloudConnectionErrorKind.NOT_FOUND -> "Nextcloud WebDAV endpoint was not found. Check the server address."
            CloudConnectionErrorKind.NETWORK -> "The server could not be reached."
            CloudConnectionErrorKind.TLS -> "The secure connection could not be verified."
            CloudConnectionErrorKind.SERVER -> "The server returned an error."
            CloudConnectionErrorKind.UNKNOWN -> this.message ?: "Connection failed."
        }
        return CloudConnectionException(kind, message, this)
    }

    /**
     * Maps a stored remoteId to the value WebDAV/preview calls expect. For plain
     * WebDAV the remoteId already *is* the relative path; for ownCloud/Nextcloud
     * it is the stable file id consumed by the preview endpoint. Both are passed
     * through unchanged, matching each dialect's URL builders.
     */
    private fun resolveRemotePath(remoteId: String): String = remoteId

    private val mediaExtensions = setOf(
        "jpg", "jpeg", "png", "gif", "webp", "bmp", "heif", "heic", "avif",
        "mp4", "mkv", "mov", "avi", "webm", "3gp"
    )

    private val videoExtensions = setOf("mp4", "mkv", "mov", "avi", "webm", "3gp")

    private fun isVideoPath(path: String): Boolean =
        path.substringAfterLast('.', "").lowercase() in videoExtensions

    private data class WebDavMediaScan(
        val files: List<WebDavResource>,
        val complete: Boolean
    )

    private fun scanMediaFiles(client: WebDavClient, path: String, depth: Int = 0): WebDavMediaScan {
        if (depth > 3) return WebDavMediaScan(emptyList(), false)
        return try {
            val files = mutableListOf<WebDavResource>()
            var complete = true
            client.propFind(path, depth = 1).drop(1).forEach { resource ->
                if (resource.isCollection) {
                    val subPath = client.relativePath(resource.href)
                    if (subPath.isNotBlank()) {
                        val nested = scanMediaFiles(client, subPath, depth + 1)
                        files += nested.files
                        complete = complete && nested.complete
                    }
                } else {
                    val ext = resource.displayName.substringAfterLast('.', "").lowercase()
                    if (ext in mediaExtensions) files += resource
                }
            }
            WebDavMediaScan(files, complete)
        } catch (e: Exception) {
            printWarn(
                "cloud.sync",
                "${dialect.displayName} folder scan failed",
                mapOf(
                    "path" to path,
                    "error" to (e.message ?: e.javaClass.simpleName)
                )
            )
            WebDavMediaScan(emptyList(), false)
        }
    }

    /**
     * Remote folder roots this account's library is limited to. Read fresh on
     * every scan — `configure()` is not re-run when the library-folder setting
     * changes, so the scope must come from the DAO each time.
     */
    private suspend fun libraryRoots(configId: Long): List<String> {
        if (configId <= 0L) return listOf("")
        val entity = configDao.getById(configId) ?: return listOf("")
        val scope = entity.libraryScope
        if (scope == CloudLibraryScope.WholeAccount) return listOf("")
        return cloudLibraryRoots(
            scope,
            entity,
            uploadPrefDao.getEnabledByConfigList(configId),
            dialect.defaultUploadFolder
        )
    }

    private fun scanLibrary(client: WebDavClient, roots: List<String>): WebDavMediaScan {
        val files = mutableListOf<WebDavResource>()
        var complete = true
        for (root in roots) {
            val scan = scanMediaFiles(client, root)
            files += scan.files
            complete = complete && scan.complete
        }
        return WebDavMediaScan(files.distinctBy { it.href }, complete)
    }

    /**
     * Drops cached rows outside the configured library roots. Works on stored
     * ids only, so it runs even when a scan is incomplete, and deliberately
     * bypasses the remote-deletion path: leaving the library scope is not a
     * remote deletion, so app-local copies and backup revisions stay.
     */
    private suspend fun pruneOutsideLibrary(configId: Long, roots: List<String>) {
        if (configId <= 0L || roots == listOf("")) return
        val stale = cloudMediaDao.getRemoteIds(dialect.providerType, configId)
            .filterNot { isInCloudLibrary(it, roots) }
        if (stale.isEmpty()) return
        stale.chunked(900).forEach { chunk ->
            cloudMediaDao.deleteByRemoteIdsRaw(dialect.providerType, configId, chunk)
        }
        printInfo(
            "cloud.sync",
            "pruned ${stale.size} ${dialect.displayName} row(s) outside the library folder (configId=$configId)"
        )
    }

    private fun WebDavResource.toCloudMediaEntity(configId: Long): CloudMediaEntity {
        val ext = displayName.substringAfterLast('.', "").lowercase()
        val mimeType = when (ext) {
            "jpg", "jpeg" -> "image/jpeg"
            "png" -> "image/png"
            "gif" -> "image/gif"
            "webp" -> "image/webp"
            "heif", "heic" -> "image/heif"
            "avif" -> "image/avif"
            "mp4" -> "video/mp4"
            "mkv" -> "video/x-matroska"
            "mov" -> "video/quicktime"
            "avi" -> "video/x-msvideo"
            "webm" -> "video/webm"
            else -> contentType.ifBlank { "application/octet-stream" }
        }
        val remotePath = webDavClient?.relativePath(href) ?: href
        val ts = try {
            java.time.ZonedDateTime.parse(
                lastModified,
                java.time.format.DateTimeFormatter.RFC_1123_DATE_TIME
            ).toInstant().toEpochMilli()
        } catch (_: Exception) {
            System.currentTimeMillis()
        }
        // Nextcloud returns `creationdate` as the Unix epoch for every file, so the
        // nc:metadata-photos-original_date_time prop (Nextcloud 28+) is preferred
        // when the dialect asks for it; a null result falls back to the filename
        // date and lets the capture-time index probe embedded EXIF.
        val captureTime = resolveWebDavCaptureTime(creationDate, photoCaptureTimeSeconds, ts)
        // Use the file path as the stable remoteId for all WebDAV flavors. The
        // path is what every WebDAV/OCS call expects (preview, delete, favorite,
        // download); the numeric `oc:fileid` is only reliably present on some
        // servers and the path-based preview endpoint does not need it.
        val remoteId = remotePath
        // The server's numeric file id (oc:fileid) is required to request video
        // frame previews via core/preview; pass it to the dialect and persist it so
        // the image pipelines can rebuild the same preview URL on demand.
        val serverFileId = fileId
        val s = session
        val thumbUrl = if (s != null) {
            dialect.previewUrl(
                s,
                fileId = serverFileId.ifBlank { remoteId },
                remotePath = remotePath,
                size = ThumbnailSize.PREVIEW
            )
        } else null

        return CloudMediaEntity(
            remoteId = remoteId,
            providerType = dialect.providerType,
            serverConfigId = configId,
            label = displayName,
            path = remotePath,
            relativePath = remotePath.substringBeforeLast('/'),
            mimeType = mimeType,
            timestamp = ts,
            takenTimestamp = captureTime.takenTimestampMillis,
            dateTimeOriginal = captureTime.dateTimeOriginal,
            size = contentLength,
            syncState = SyncState.REMOTE_ONLY,
            favorite = dialect.readsFavoriteFlag && favorite,
            thumbnailUrl = thumbUrl ?: (webDavClient?.getDownloadUrl(remotePath) ?: ""),
            originalUrl = webDavClient?.getDownloadUrl(remotePath) ?: "",
            fileId = serverFileId
        )
    }
}

internal fun webDavConnectionErrorKind(error: Exception): CloudConnectionErrorKind = when (error) {
    is WebDavException -> when (error.statusCode) {
        401, 403 -> CloudConnectionErrorKind.AUTHENTICATION
        404 -> CloudConnectionErrorKind.NOT_FOUND
        in 500..599 -> CloudConnectionErrorKind.SERVER
        else -> CloudConnectionErrorKind.UNKNOWN
    }
    is SSLException -> CloudConnectionErrorKind.TLS
    is UnknownHostException, is SocketTimeoutException, is SocketException ->
        CloudConnectionErrorKind.NETWORK
    else -> CloudConnectionErrorKind.UNKNOWN
}
