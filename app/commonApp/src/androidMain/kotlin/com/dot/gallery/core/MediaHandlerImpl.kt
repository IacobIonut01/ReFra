package com.dot.gallery.core

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.IntentSenderRequest
import androidx.compose.runtime.compositionLocalOf
import dev.brewkits.kmpworkmanager.background.domain.BackgroundTaskScheduler
import com.dot.gallery.cloud.core.CloudUri
import com.dot.gallery.cloud.core.ProviderType
import com.dot.gallery.cloud.core.remoteTrashPermitted
import com.dot.gallery.cloud.core.capabilities.RemoteMediaProvider
import com.dot.gallery.cloud.core.capabilities.SyncCapableProvider
import com.dot.gallery.data.dao.CloudMediaDao
import com.dot.gallery.data.dao.CloudServerConfigDao
import com.dot.gallery.cloud.sync.CloudMediaStoreWriter
import com.dot.gallery.core.decoder.format.ImageReencoder
import com.dot.gallery.core.metadata.MetadataCategory
import com.dot.gallery.core.metadata.MetadataSaveMode
import com.dot.gallery.core.metadata.SanitizationCapability
import com.dot.gallery.core.metadata.SanitizationResult
import com.dot.gallery.core.workers.enqueueVaultOperation
import com.dot.gallery.core.workers.rotateImage
import com.dot.gallery.domain.util.getUri
import com.dot.gallery.domain.model.Media
import com.dot.gallery.domain.model.Vault
import com.dot.gallery.data.repository.CaptureDateEditCapability
import com.dot.gallery.data.repository.CaptureDateEditResult
import com.dot.gallery.data.repository.MediaMutationResult
import com.dot.gallery.data.repository.MediaRepository
import com.dot.gallery.core.logging.withLogScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext
import javax.inject.Inject
import com.dot.gallery.domain.model.ClassifiedMedia
import com.dot.gallery.core.util.ext.overrideImage
import com.dot.gallery.core.util.ext.renameMedia
import com.dot.gallery.core.util.ext.saveImage
import com.dot.gallery.core.workers.copyMedia
import com.dot.gallery.cloud.core.ProviderRegistry
import com.dot.gallery.core.workers.VaultOperationWorker
import com.dot.gallery.domain.util.isCloud
import com.dot.gallery.domain.uri.path
import com.dot.gallery.core.logging.printError
import com.dot.gallery.core.logging.printWarn
import com.dot.gallery.handover.HandoverIndexMirror

class MediaHandlerImpl @Inject constructor(
    private val repository: MediaRepository,
    private val context: Context,
    private val scheduler: BackgroundTaskScheduler,
    private val providerRegistry: ProviderRegistry,
    private val cloudMediaDao: CloudMediaDao,
    private val cloudServerConfigDao: CloudServerConfigDao,
    private val indexMirror: HandoverIndexMirror,
    private val bulkRotateCoordinator: BulkRotateCoordinator,
) : MediaHandler {

    private fun <T : Media> extractCloudInfo(media: T): Triple<String, String, Long>? {
        if (!media.isCloud) return null
        val cloudUri = CloudUri.parse(media.getUri().toString()) ?: return null
        if (cloudUri.configId <= 0L) return null
        return Triple(cloudUri.providerType.name, cloudUri.remoteId, cloudUri.configId)
    }

    private fun getCloudProvider(providerName: String, configId: Long): RemoteMediaProvider? {
        val providerType = runCatching { ProviderType.valueOf(providerName) }.getOrNull() ?: return null
        return (providerRegistry.getByConfigId(configId) as? RemoteMediaProvider)
            ?.takeIf { it.providerType == providerType }
    }

    /**
     * Splits this list into items allowed to change and cloud items whose account is read-only.
     * Each account's config is looked up once per call.
     */
    private suspend fun <T : Media> List<T>.partitionReadOnlyCloud(operation: String): Pair<List<T>, List<T>> {
        val configIds = mapNotNull { extractCloudInfo(it)?.third }.distinct()
        val readOnly = configIds.filter { cloudServerConfigDao.getById(it)?.readOnlyMode == true }.toSet()
        if (readOnly.isEmpty()) return this to emptyList()
        val (blocked, allowed) = partition { media -> extractCloudInfo(media)?.third?.let { it in readOnly } == true }
        blocked.forEach { media ->
            printWarn(
                tag = "media-ops",
                message = "skipped $operation on read-only cloud item",
                ctx = mapOf("provider" to (extractCloudInfo(media)?.first ?: "unknown")),
            )
        }
        return allowed to blocked
    }

    override suspend fun <T : Media> toggleFavorite(
        result: ActivityResultLauncher<IntentSenderRequest>,
        mediaList: List<T>,
        favorite: Boolean
    ) = withLogScope("media-ops") {
        val (allowed, _) = mediaList.partitionReadOnlyCloud("favorite")
        val (cloudMedia, localMedia) = allowed.partition { it.isCloud }
        if (localMedia.isNotEmpty()) {
            repository.toggleFavorite(result, localMedia, favorite)
        }
        if (cloudMedia.isNotEmpty()) {
            withContext(Dispatchers.IO) {
                cloudMedia.forEach { media ->
                    val (providerName, remoteId, configId) = extractCloudInfo(media) ?: return@forEach
                    val providerType = try { ProviderType.valueOf(providerName) } catch (_: Exception) { return@forEach }
                    val provider = getCloudProvider(providerName, configId) ?: return@forEach
                    provider.toggleFavorite(remoteId, favorite).onFailure { e ->
                        printError(
                            tag = "MediaHandler",
                            message = "Cloud favorite failed",
                            throwable = e,
                            ctx = mapOf("provider" to providerName),
                        )
                    }
                    cloudMediaDao.updateFavorite(remoteId, providerType, configId, favorite)
                }
            }
        }
    }

    override suspend fun <T : Media> toggleFavorite(
        result: ActivityResultLauncher<IntentSenderRequest>,
        mediaList: List<T>
    ) {
        val turnToFavorite = mediaList.filter { it.favorite == 0 }
        val turnToNotFavorite = mediaList.filter { it.favorite == 1 }
        if (turnToFavorite.isNotEmpty()) {
            toggleFavorite(result, turnToFavorite, true)
        }
        if (turnToNotFavorite.isNotEmpty()) {
            toggleFavorite(result, turnToNotFavorite, false)
        }
    }

    override suspend fun <T : Media> trashMedia(
        result: ActivityResultLauncher<IntentSenderRequest>,
        mediaList: List<T>,
        trash: Boolean
    ): MediaMutationResult = withLogScope("media-ops") {
        val (allowed, blocked) = mediaList.partitionReadOnlyCloud(if (trash) "trash" else "restore")
        val (cloudMedia, localMedia) = allowed.partition { it.isCloud }

        if (cloudMedia.isNotEmpty()) {
            withContext(Dispatchers.IO) {
                cloudMedia.forEach { media ->
                    val (providerName, remoteId, configId) = extractCloudInfo(media) ?: return@forEach
                    val provider = getCloudProvider(providerName, configId) ?: return@forEach
                    // Never hard-delete under a trash label: providers without a
                    // real bin implement trashAsset as deleteAsset. Such
                    // items must reach deleteMedia through the warned path.
                    if (!remoteTrashPermitted(trash, provider.capabilities)) {
                        printWarn(
                            tag = "MediaHandler",
                            message = "Skipping trash for provider without a bin",
                            ctx = mapOf("provider" to providerName),
                        )
                        return@forEach
                    }
                    val outcome = if (trash) {
                        provider.trashAsset(remoteId)
                    } else {
                        provider.restoreAsset(remoteId)
                    }
                    outcome.onFailure { e ->
                        printError(
                            tag = "MediaHandler",
                            message = "Cloud ${if (trash) "trash" else "restore"} failed",
                            throwable = e,
                            ctx = mapOf("provider" to providerName),
                        )
                    }
                }
            }
        }

        val mutation = if (localMedia.isNotEmpty()) {
            repository.trashMedia(result, localMedia, trash).also { result_ ->
                // Trashed media leaves the feature pool — drop it from the
                // remote index too (restores re-index via the next scan).
                if (trash && result_ == MediaMutationResult.COMPLETED) {
                    indexMirror.onMediaDeleted(localMedia.map { it.id })
                }
            }
        } else {
            MediaMutationResult.COMPLETED
        }
        if (blocked.isNotEmpty()) MediaMutationResult.FAILED else mutation
    }

    override suspend fun <T : Media> addMedia(vault: Vault, media: T) {
        scheduler.enqueueVaultOperation(
            operation = VaultOperationWorker.OP_ENCRYPT,
            media = listOf(media.getUri()),
            vault = vault
        )
    }

    override suspend fun <T : Media> rotateImage(
        media: T,
        degrees: Int,
        forceCopy: Boolean
    ) = scheduler.rotateImage(media, degrees, forceCopy)

    override fun <T : Media> rotateImages(items: List<Pair<T, Boolean>>, degrees: Int): String? =
        bulkRotateCoordinator.rotate(items, degrees)

    override suspend fun <T : Media> copyMedia(
        from: T,
        path: String
    ) = repository.copyMedia(from, path)

    override suspend fun <T : Media> copyMedia(vararg sets: Pair<T, String>) =
        repository.copyMedia(*sets)

    override suspend fun <T : Media> deleteMedia(
        result: ActivityResultLauncher<IntentSenderRequest>,
        mediaList: List<T>
    ): MediaMutationResult = withLogScope("media-ops") {
        val (allowed, blocked) = mediaList.partitionReadOnlyCloud("delete")
        val (cloudMedia, localMedia) = allowed.partition { it.isCloud }
        val deletedCloudIds = mutableListOf<Long>()
        val cloudDeleted = withContext(Dispatchers.IO) {
            cloudMedia.map { media ->
                val (providerName, remoteId, configId) = extractCloudInfo(media)
                    ?: return@map false
                val providerType = runCatching { ProviderType.valueOf(providerName) }.getOrNull()
                    ?: return@map false
                val provider = getCloudProvider(providerName, configId) ?: return@map false
                provider.deleteAsset(remoteId).onFailure { e ->
                    printError(
                        tag = "MediaHandler",
                        message = "Cloud delete failed",
                        throwable = e,
                        ctx = mapOf("provider" to providerName),
                    )
                }.isSuccess.also { deleted ->
                    if (deleted) {
                        cloudMediaDao.delete(remoteId, providerType, configId)
                        deletedCloudIds += media.id
                    }
                }
            }.all { it }
        }
        val localResult = if (localMedia.isNotEmpty()) {
            repository.deleteMedia(result, localMedia)
        } else {
            MediaMutationResult.COMPLETED
        }
        val deletedIds = deletedCloudIds +
            if (localResult == MediaMutationResult.COMPLETED) localMedia.map { it.id }
            else emptyList()
        indexMirror.onMediaDeleted(deletedIds)
        if (cloudDeleted && blocked.isEmpty()) localResult else MediaMutationResult.FAILED
    }

    override suspend fun <T : Media> renameMedia(
        media: T,
        newName: String
    ): Boolean = repository.renameMedia(media, newName)

    override suspend fun <T : Media> moveMedia(
        media: T,
        newPath: String
    ): Boolean = withLogScope("media-ops") { repository.moveMedia(media, newPath) }

    override suspend fun <T : Media> copyMediaForMove(
        mediaList: List<T>,
        newPath: String,
        onProgress: suspend (Float) -> Unit
    ): List<Uri> = withLogScope("media-ops") {
        repository.copyMediaForMove(mediaList, newPath, onProgress)
    }

    override suspend fun discardMediaCopies(uris: List<Uri>) =
        repository.discardMediaCopies(uris)

    override suspend fun probeMetadataSanitization(
        media: Media
    ): SanitizationCapability = repository.probeMetadataSanitization(media)

    override suspend fun sanitizeMediaMetadata(
        media: Media,
        categories: Set<MetadataCategory>,
        saveMode: MetadataSaveMode
    ): SanitizationResult = repository.sanitizeMediaMetadata(media, categories, saveMode)

    override suspend fun probeCaptureDateEdit(media: Media): CaptureDateEditCapability =
        repository.probeCaptureDateEdit(media)

    override suspend fun updateMediaCaptureDate(
        media: Media,
        timestampMillis: Long
    ): CaptureDateEditResult = repository.updateMediaCaptureDate(media, timestampMillis)

    override suspend fun createDatedCopy(
        media: Media,
        timestampMillis: Long
    ): CaptureDateEditResult = repository.createDatedCopy(media, timestampMillis)

    override suspend fun <T : Media> updateMediaDescription(
        media: T,
        description: String
    ): Boolean = repository.updateMediaDescription(media, description)

    override suspend fun saveImage(
        bitmap: Bitmap,
        writeFormat: ImageReencoder.ImageWriteFormat,
        config: ImageReencoder.ReencodeConfig,
        mimeType: String,
        relativePath: String,
        displayName: String
    ): Uri? = repository.saveImage(bitmap, writeFormat, config, mimeType, relativePath, displayName)

    override suspend fun overrideImage(
        uri: Uri,
        bitmap: Bitmap,
        writeFormat: ImageReencoder.ImageWriteFormat,
        config: ImageReencoder.ReencodeConfig,
        mimeType: String,
        relativePath: String,
        displayName: String
    ): Boolean = repository.overrideImage(uri, bitmap, writeFormat, config, mimeType, relativePath, displayName)

    override suspend fun getCategoryForMediaId(mediaId: Long): String? =
        repository.getCategoryForMediaId(mediaId)

    override fun getClassifiedMediaCountAtCategory(category: String): Flow<Int> =
        repository.getClassifiedMediaCountAtCategory(category)

    override fun getClassifiedMediaThumbnailByCategory(category: String): Flow<ClassifiedMedia?> =
        repository.getClassifiedMediaThumbnailByCategory(category)

    override suspend fun deleteAlbumThumbnail(albumId: Long) =
        repository.deleteAlbumThumbnail(albumId)

    override suspend fun updateAlbumThumbnail(albumId: Long, newThumbnail: Uri) =
        repository.updateAlbumThumbnail(albumId, newThumbnail)

    override fun hasAlbumThumbnail(albumId: Long): Flow<Boolean> =
        repository.hasAlbumThumbnail(albumId)

    override suspend fun collectMetadataFor(media: Media) = repository.collectMetadataFor(media)

    override suspend fun <T : Media> downloadCloudMedia(mediaList: List<T>): Result<Int> =
        withLogScope("media-ops") {
            withContext(Dispatchers.IO) {
            val cloudMedia = mediaList.filter { it.isCloud }
            if (cloudMedia.isEmpty()) return@withContext Result.success(0)

            var successCount = 0
            for (media in cloudMedia) {
                val (providerName, remoteId, configId) = extractCloudInfo(media) ?: continue
                val providerType = try {
                    ProviderType.valueOf(providerName)
                } catch (_: Exception) {
                    continue
                }
                val provider = providerRegistry.getByConfigId(configId)
                    ?.takeIf { it.providerType == providerType }
                val syncProvider = provider as? SyncCapableProvider ?: continue

                val downloadResult = syncProvider.downloadAsset(remoteId)
                downloadResult.onFailure { e ->
                    printWarn(
                        tag = "MediaHandler",
                        message = "Cloud download failed",
                        ctx = mapOf(
                            "provider" to providerName,
                            "reason" to (e.message ?: e.javaClass.simpleName),
                        ),
                    )
                }
                val cacheUri = downloadResult.getOrNull() ?: continue

                // Same destination rule as the automatic worker: the provider picks the
                // sub-path (remote folder mirror for path stores, account/album for
                // Immich) instead of dumping everything under `Cloud/`.
                val accountLabel = cloudServerConfigDao.getById(configId)
                    ?.displayName?.takeIf { it.isNotBlank() } ?: providerType.displayName
                val entity = cloudMediaDao.getByRemoteId(remoteId, providerType, configId)
                val subPath = entity?.let {
                    runCatching { syncProvider.downloadSubPath(it, accountLabel) }.getOrNull()
                }?.takeIf { it.isNotBlank() } ?: accountLabel
                val insertUri = CloudMediaStoreWriter.write(
                    context = context,
                    source = cacheUri,
                    request = CloudMediaStoreWriter.Request(
                        displayName = media.label,
                        mimeType = media.mimeType,
                        relativeSubPath = subPath,
                        fallbackSubPath = accountLabel
                    )
                )
                if (insertUri != null) {
                    CloudMediaStoreWriter.deleteSource(context, cacheUri)
                    successCount++
                }
            }
            Result.success(successCount)
            }
        }

}