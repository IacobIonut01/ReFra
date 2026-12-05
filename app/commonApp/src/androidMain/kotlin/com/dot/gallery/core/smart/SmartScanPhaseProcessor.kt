/*
 * SPDX-FileCopyrightText: 2023-2026 IacobIacob01
 * SPDX-License-Identifier: Apache-2.0
 */

package com.dot.gallery.core.smart

import android.content.Context
import android.graphics.Bitmap
import androidx.core.net.toUri
import androidx.room3.withWriteTransaction
import dev.brewkits.kmpworkmanager.background.domain.BackgroundTaskScheduler
import dev.brewkits.kmpworkmanager.background.domain.ExistingPolicy
import com.dot.gallery.core.Resource
import com.dot.gallery.core.Settings
import com.dot.gallery.cloud.core.CloudUri
import com.dot.gallery.data.dao.DetectedFaceDao
import com.dot.gallery.data.dao.DetectedFaceHeader
import com.dot.gallery.data.entity.CloudMediaEntity
import com.dot.gallery.data.entity.DetectedFaceEntity
import com.dot.gallery.core.ml.FaceHelper
import com.dot.gallery.core.ml.FaceModel
import com.dot.gallery.core.workers.enqueueMetadataLocationRepair
import com.dot.gallery.data.InternalDatabase
import com.dot.gallery.data.entity.MediaFeature
import com.dot.gallery.data.entity.MediaFeatureStateEntity
import com.dot.gallery.data.entity.MediaFeatureStatus
import com.dot.gallery.data.entity.SmartScanPhase
import com.dot.gallery.domain.model.Category
import com.dot.gallery.domain.model.ImageEmbedding
import com.dot.gallery.domain.model.Media
import com.dot.gallery.domain.model.MediaCategory
import com.dot.gallery.domain.model.MediaVersion
import com.dot.gallery.data.repository.MediaRepository
import com.dot.gallery.data.FloatVectorCodec
import com.dot.gallery.app.presentation.search.helpers.SearchVisionHelper
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.yield
import java.io.File
import java.util.UUID
import javax.inject.Inject
import com.dot.gallery.domain.model.UriMedia
import com.dot.gallery.cloud.core.matches
import com.dot.gallery.core.presentation.util.add
import com.dot.gallery.core.ml.ModelManager
import com.dot.gallery.core.ml.SearchModel
import com.dot.gallery.core.ml.classifyWithFeedback
import com.dot.gallery.core.presentation.util.mediaStoreVersion
import com.dot.gallery.domain.uri.path
import com.dot.gallery.handover.HandoverClient
import com.dot.gallery.handover.HandoverConfig
import com.dot.gallery.handover.HandoverException
import com.dot.gallery.handover.HandoverIndexMirror
import com.dot.gallery.handover.HandoverIndexRunner
import com.dot.gallery.handover.resolveHandoverEngine
import com.dot.gallery.BuildConfig


sealed interface SmartScanPhaseResult {
    val progress: SmartScanProgress

    data class Completed(
        override val progress: SmartScanProgress,
        val sourceSnapshot: String? = null
    ) : SmartScanPhaseResult

    data class Partial(
        val errorCode: String,
        override val progress: SmartScanProgress
    ) : SmartScanPhaseResult

    data class Blocked(
        val errorCode: String,
        override val progress: SmartScanProgress = SmartScanProgress.EMPTY
    ) : SmartScanPhaseResult

    data class Failed(
        val errorCode: String,
        val retryable: Boolean,
        override val progress: SmartScanProgress = SmartScanProgress.EMPTY
    ) : SmartScanPhaseResult
}

data class SmartScanPhaseContext(
    val runId: String,
    val owner: String,
    val sourceSnapshot: String,
    val fullRefresh: Boolean,
    val reportProgress: suspend (SmartScanProgress) -> Unit
)

interface SmartScanPhaseProcessor {
    val phase: SmartScanPhase
    val revision: String
    suspend fun process(context: SmartScanPhaseContext): SmartScanPhaseResult
}

internal data class FeatureWorkDecision(
    val shouldProcess: Boolean,
    val stateToPersist: MediaFeatureStateEntity? = null
)

internal fun prepareFeatureWork(
    existing: MediaFeatureStateEntity?,
    mediaId: Long,
    feature: MediaFeature,
    sourceRevision: String,
    resultRevision: String,
    fullRefresh: Boolean,
    now: Long,
    terminalOutputPresent: Boolean = true
): FeatureWorkDecision {
    if (existing == null) {
        return FeatureWorkDecision(
            shouldProcess = true,
            stateToPersist = MediaFeatureStateEntity(
                mediaId = mediaId,
                feature = feature,
                sourceRevision = sourceRevision,
                updatedAt = now
            )
        )
    }
    if (existing.status == MediaFeatureStatus.PROCESSING &&
        existing.leaseExpiresAt?.let { it > now } == true
    ) return FeatureWorkDecision(false)

    val sameSource = existing.sourceRevision == sourceRevision
    val sameResult = existing.resultRevision == resultRevision
    if (!fullRefresh && sameSource) {
        when (existing.status) {
            MediaFeatureStatus.PENDING -> return FeatureWorkDecision(true)
            MediaFeatureStatus.FAILED -> if (sameResult) {
                return FeatureWorkDecision(existing.nextRetryAt?.let { it <= now } != false)
            }
            MediaFeatureStatus.SUCCEEDED,
            MediaFeatureStatus.SKIPPED,
            MediaFeatureStatus.BLOCKED -> if (sameResult && terminalOutputPresent) return FeatureWorkDecision(false)
            MediaFeatureStatus.PROCESSING -> Unit
        }
    }

    return FeatureWorkDecision(
        shouldProcess = true,
        stateToPersist = existing.copy(
            status = MediaFeatureStatus.PENDING,
            sourceRevision = sourceRevision,
            resultRevision = "",
            attemptCount = if (sameSource && !fullRefresh) existing.attemptCount else 0,
            updatedAt = now,
            lastAttemptAt = if (sameSource && !fullRefresh) existing.lastAttemptAt else null,
            nextRetryAt = null,
            leaseOwner = null,
            leaseExpiresAt = null,
            runId = null,
            lastErrorCode = null
        )
    )
}

class SmartScanProcessorRegistry @Inject constructor(
    processors: Set<@JvmSuppressWildcards SmartScanPhaseProcessor>
) {
    private val processorsByPhase = processors.associateBy { it.phase }.also {
        require(it.size == processors.size) { "Only one Smart Scan processor may handle each phase" }
    }

    fun processorFor(phase: SmartScanPhase): SmartScanPhaseProcessor =
        requireNotNull(processorsByPhase[phase]) { "No Smart Scan processor registered for $phase" }
}

abstract class MediaPhaseProcessor(
    protected val repository: MediaRepository,
    protected val database: InternalDatabase
) : SmartScanPhaseProcessor {
    protected suspend fun localMedia(): List<UriMedia> {
        val result = repository.getCompleteMedia().firstOrNull()
            ?: throw IllegalStateException("media_source_unavailable")
        if (result !is Resource.Success) throw IllegalStateException("media_source_failed")
        val media = result.data ?: throw IllegalStateException("media_source_missing")
        if (media.isEmpty() && database.getMediaDao().getMedia().isNotEmpty()) {
            throw IllegalStateException("media_source_incomplete")
        }
        return media
    }

    protected suspend fun media(): List<UriMedia> =
        database.getMediaDao().getMedia() + database.getCloudMediaDao().getAllCachedAsync().map { it.toUriMedia() }

    protected fun sourceRevision(media: Media): String = smartMediaSourceRevision(media)

    protected suspend fun progress(
        context: SmartScanPhaseContext,
        total: Int,
        processed: Int,
        succeeded: Int,
        skipped: Int,
        failed: Int
    ): SmartScanProgress = SmartScanProgress(total, processed, succeeded, skipped, failed).also {
        context.reportProgress(it)
    }

    protected companion object {
        const val ITEM_LEASE_MILLIS = 240_000L
        const val ITEM_TIMEOUT_MILLIS = 60_000L
        /** Multi-frame video embeds run several vision passes per item. */
        const val VIDEO_ITEM_TIMEOUT_MILLIS = 180_000L
        const val RETRY_DELAY_MILLIS = 6 * 60 * 60 * 1000L
    }
}

internal fun <T> smartFeatureMediaPool(
    media: List<T>,
    includeIgnoredAlbums: Boolean,
    isIgnored: (T) -> Boolean,
    isLocked: (T) -> Boolean
): List<T> = media.filterNot { isLocked(it) || !includeIgnoredAlbums && isIgnored(it) }

internal fun shouldRefreshSmartLocalSource(fullRefresh: Boolean, mediaVersionCurrent: Boolean): Boolean =
    fullRefresh || !mediaVersionCurrent

internal fun smartMediaSourceRevision(media: Media): String =
    "${media.timestamp}:${media.size}:${media.mimeType}:${media.path}"

internal fun smartCloudSourceRevision(media: CloudMediaEntity): String {
    val displayName = media.providerType.displayName
    val displayPath = if (media.path.isNotBlank()) "$displayName/${media.path}" else "$displayName/${media.label}"
    return "${media.timestamp / 1000L}:${media.size}:${media.mimeType}:$displayPath"
}

/**
 * Whether [uri] may be processed by on-device smart-scan phases. Local media is always
 * allowed; cloud media is only processed when the owning provider type was explicitly
 * opted in via Settings.SmartFeatures.indexOnDeviceProviders — providers that declare
 * SMART_SEARCH (Immich) are delegated to the server instead of being re-indexed here,
 * and other remote providers default to off because indexing them costs one thumbnail
 * download per asset.
 */
internal fun cloudIndexingAllowed(uri: String, enabledProviderNames: Set<String>): Boolean {
    val cloud = CloudUri.parse(uri) ?: return true
    return cloud.providerType.name in enabledProviderNames
}

internal fun smartSourceSnapshot(
    mediaStoreVersion: String,
    media: List<UriMedia>,
    cloud: List<CloudMediaEntity>
): String {
    val cloudFingerprint = smartSourceFingerprint(cloud.map {
        "${it.providerType.name}/${it.serverConfigId}/${it.remoteId}:${smartCloudSourceRevision(it)}"
    })
    return "$mediaStoreVersion:${media.size}:${cloud.size}:" +
        "${media.maxOfOrNull { it.timestamp } ?: 0L}:${cloud.maxOfOrNull { it.timestamp } ?: 0L}:$cloudFingerprint"
}

class SourceSyncProcessor @Inject constructor(
    repository: MediaRepository,
    database: InternalDatabase,
    private val appContext: Context,
    private val indexMirror: HandoverIndexMirror,
) : MediaPhaseProcessor(repository, database) {
    override val phase = SmartScanPhase.SOURCE_SYNC
    override val revision = "source-v2"

    override suspend fun process(context: SmartScanPhaseContext): SmartScanPhaseResult {
        val mediaStoreVersion = appContext.mediaStoreVersion
        val mediaDao = database.getMediaDao()
        val existingMedia = mediaDao.getMedia()
        val mediaVersionCurrent = mediaDao.isMediaVersionUpToDate(mediaStoreVersion)
        val localSource = if (shouldRefreshSmartLocalSource(context.fullRefresh, mediaVersionCurrent)) {
            localMedia()
        } else {
            existingMedia
        }
        val ignoredAlbums = repository.getBlacklistedAlbumsAsync()
        val lockedAlbumIds = repository.getLockedAlbums().first().mapTo(hashSetOf()) { it.id }
        val media = smartFeatureMediaPool(
            media = localSource,
            includeIgnoredAlbums = Settings.SmartFeatures.includeIgnoredAlbums(appContext).first(),
            isIgnored = { item -> ignoredAlbums.any { it.matchesMedia(item) } },
            isLocked = { item -> item.albumID in lockedAlbumIds }
        )
        val cloud = database.getCloudMediaDao().getAllCachedAsync()
        val existing = existingMedia.associateBy { it.id }
        val changed = media.filter { existing[it.id] != it }
        val currentIds = media.mapTo(hashSetOf()) { it.id }
        val removedIds = existing.keys.filterNot(currentIds::contains)
        val total = changed.size + removedIds.size
        progress(context, total, 0, 0, 0, 0)
        database.withWriteTransaction {
            if (changed.isNotEmpty()) mediaDao.addMediaList(changed)
            removedIds.chunked(MEDIA_DELETE_BATCH_SIZE).forEach { mediaDao.deleteMediaByIds(it) }
            mediaDao.setMediaVersion(MediaVersion(mediaStoreVersion))
        }
        // Media removed from the pool must also leave the remote index — the
        // mirror persists the ids first so an unreachable server retries later.
        indexMirror.onMediaDeleted(removedIds)
        val snapshot = smartSourceSnapshot(mediaStoreVersion, media, cloud)
        val summary = progress(context, total, total, total, 0, 0)
        return SmartScanPhaseResult.Completed(summary, snapshot)
    }
}

class MetadataPhaseProcessor @Inject constructor(
    repository: MediaRepository,
    database: InternalDatabase,
    private val scheduler: BackgroundTaskScheduler
) : MediaPhaseProcessor(repository, database) {
    override val phase = SmartScanPhase.METADATA
    override val revision = "metadata-v1"

    override suspend fun process(context: SmartScanPhaseContext): SmartScanPhaseResult {
        val scanDao = database.getSmartScanDao()
        val metadataDao = database.getMetadataDao()
        metadataDao.deleteOrphans()
        val now = System.currentTimeMillis()
        val states = scanDao.getFeatureStates(MediaFeature.METADATA).associateBy { it.mediaId }
        val completeIds = if (context.fullRefresh) emptySet() else metadataDao.getCompleteMetadataIds().toHashSet()
        val statesToPersist = mutableListOf<MediaFeatureStateEntity>()
        val candidates = media().filter { item ->
            val source = sourceRevision(item)
            val state = states[item.id]
            val activeLease = state?.status == MediaFeatureStatus.PROCESSING &&
                state.leaseExpiresAt?.let { it > now } == true
            val current = !context.fullRefresh && item.id in completeIds &&
                state?.status == MediaFeatureStatus.SUCCEEDED && state.sourceRevision == source &&
                state.resultRevision == revision
            if (activeLease || current) {
                false
            } else if (item.id in completeIds && state?.sourceRevision == source) {
                statesToPersist += state.copy(
                    status = MediaFeatureStatus.SUCCEEDED,
                    sourceRevision = source,
                    resultRevision = revision,
                    updatedAt = now,
                    nextRetryAt = null,
                    leaseOwner = null,
                    leaseExpiresAt = null,
                    runId = null,
                    lastErrorCode = null
                )
                false
            } else {
                val decision = prepareFeatureWork(
                    state,
                    item.id,
                    MediaFeature.METADATA,
                    source,
                    revision,
                    context.fullRefresh,
                    now,
                    terminalOutputPresent = item.id in completeIds
                )
                decision.stateToPersist?.let(statesToPersist::add)
                decision.shouldProcess
            }
        }
        if (statesToPersist.isNotEmpty()) scanDao.upsertFeatureStates(statesToPersist)
        var succeeded = 0
        var skipped = 0
        var failed = 0
        progress(context, candidates.size, 0, 0, 0, 0)
        candidates.forEachIndexed { index, item ->
            currentCoroutineContext().ensureActive()
            val owner = "${context.owner}:metadata:${item.id}"
            val attemptAt = System.currentTimeMillis()
            if (scanDao.claimFeatureLease(
                    item.id,
                    MediaFeature.METADATA,
                    context.runId,
                    owner,
                    attemptAt,
                    attemptAt + ITEM_LEASE_MILLIS
                ) != 1
            ) {
                skipped++
                progress(context, candidates.size, index + 1, succeeded, skipped, failed)
                return@forEachIndexed
            }
            runCatching {
                withTimeout(ITEM_TIMEOUT_MILLIS) { repository.collectMetadataFor(item, bulk = true) }
            }
                .onSuccess {
                    scanDao.finishFeature(
                        item.id,
                        MediaFeature.METADATA,
                        owner,
                        MediaFeatureStatus.SUCCEEDED,
                        revision,
                        System.currentTimeMillis()
                    )
                    succeeded++
                }
                .onFailure {
                    if (it is CancellationException && it !is TimeoutCancellationException) throw it
                    scanDao.finishFeature(
                        item.id,
                        MediaFeature.METADATA,
                        owner,
                        MediaFeatureStatus.FAILED,
                        revision,
                        System.currentTimeMillis(),
                        nextRetryAt = System.currentTimeMillis() + RETRY_DELAY_MILLIS,
                        lastErrorCode = "parse_failed"
                    )
                    failed++
                }
            progress(context, candidates.size, index + 1, succeeded, skipped, failed)
            yield()
        }
        scheduler.enqueueMetadataLocationRepair(ExistingPolicy.REPLACE)
        val summary = SmartScanProgress(candidates.size, candidates.size, succeeded, skipped, failed)
        return when {
            failed == candidates.size && candidates.isNotEmpty() ->
                SmartScanPhaseResult.Failed("metadata_processing_failed", retryable = true, summary)
            failed > 0 -> SmartScanPhaseResult.Partial("metadata_partially_failed", summary)
            else -> SmartScanPhaseResult.Completed(summary)
        }
    }
}

private const val MEDIA_DELETE_BATCH_SIZE = 500
private const val PREPARATION_BATCH_SIZE = 500

private const val FACE_OWNER_MATCH_IOU = 0.5f

internal fun smartSourceFingerprint(revisions: Iterable<String>): String {
    var hash = -3750763034362895579L
    revisions.sorted().forEach { revision ->
        revision.forEach { value -> hash = (hash xor value.code.toLong()) * 1099511628211L }
        hash = (hash xor 0xffffL) * 1099511628211L
    }
    return hash.toULong().toString(16)
}

internal fun isValidEmbeddingVector(values: FloatArray, expectedSize: Int): Boolean {
    if (values.size != expectedSize || values.any { !it.isFinite() }) return false
    val normSquared = values.fold(0.0) { sum, value -> sum + value * value }
    return normSquared in 0.9..1.1
}

internal fun canAdoptExistingSearchEmbedding(
    embedding: ImageEmbedding?,
    timestamp: Long,
    revision: String,
    dimension: Int,
): Boolean = embedding != null && embedding.date == timestamp &&
    (embedding.resultRevision.isBlank() || embedding.resultRevision == revision) &&
    isValidEmbeddingVector(embedding.embedding, dimension)

class SearchIndexPhaseProcessor @Inject constructor(
    repository: MediaRepository,
    database: InternalDatabase,
    private val modelManager: ModelManager,
    private val thumbnailLoader: SmartThumbnailLoader,
    private val videoFrameSampler: VideoFrameSampler,
    private val handoverClient: HandoverClient,
    private val indexRunner: HandoverIndexRunner,
    private val indexMirror: HandoverIndexMirror,
    private val appContext: Context
) : MediaPhaseProcessor(repository, database) {
    override val phase = SmartScanPhase.SEARCH_INDEX

    /** The engine this scan embeds with — revision/dimension/thresholds all key off it. */
    private val searchModel get() = modelManager.activeSearchModel

    override val revision: String
        get() = "${searchModel.indexRevisionTag}:${modelManager.processorRevision(searchModel)}"

    override suspend fun process(context: SmartScanPhaseContext): SmartScanPhaseResult {
        if (!BuildConfig.ENABLE_INDEXING) return SmartScanPhaseResult.Blocked("indexing_disabled")
        val handover = handoverClient.config()
        // Remote mode gets its inference from the handover server — the local
        // ONNX files only gate the on-device path.
        if (handover == null && !modelManager.isReady(searchModel)) {
            return SmartScanPhaseResult.Blocked("search_model_unavailable")
        }
        val remoteMode = handover != null
        val dimension = searchModel.embeddingDimension
        val thumbnailSize = searchModel.indexDecodeSize
        val scanDao = database.getSmartScanDao()
        val imageEmbeddingDao = database.getImageEmbeddingDao()
        carrySearchEmbeddingsToCloudCopies(database)
        imageEmbeddingDao.deleteOrphans()
        val now = System.currentTimeMillis()
        val states = scanDao.getFeatureStates(MediaFeature.SEARCH_EMBEDDING).associateBy { it.mediaId }
        val headers = imageEmbeddingDao.getHeaders().associateBy { it.id }
        val statesToPersist = mutableListOf<MediaFeatureStateEntity>()
        val adoptedIds = mutableListOf<Long>()
        val candidates = mutableListOf<UriMedia>()
        val indexableProviders =
            Settings.SmartFeatures.indexOnDeviceProviders(appContext).first()
        val searchMedia = media().filter {
            it.mimeType.startsWith("image/") ||
                (searchModel.supportsVideo && it.mimeType.startsWith("video/"))
        }.filter { cloudIndexingAllowed(it.uri.toString(), indexableProviders) }
        searchMedia.chunked(PREPARATION_BATCH_SIZE).forEach { batch ->
            val adoptionIds = if (context.fullRefresh) emptyList() else batch.mapNotNull { item ->
                val source = sourceRevision(item)
                val state = states[item.id]
                val header = headers[item.id]
                // Remote sink=server stores a marker row (empty vector) — any row
                // with a matching date means the item is indexed remotely.
                val outputPresent = if (remoteMode) header?.date == item.timestamp
                    else header?.embeddingBytes == dimension * Float.SIZE_BYTES
                val activeLease = state?.status == MediaFeatureStatus.PROCESSING &&
                    state.leaseExpiresAt?.let { it > now } == true
                val current = outputPresent && header != null &&
                    header.date == item.timestamp &&
                    header.resultRevision == revision && state?.status == MediaFeatureStatus.SUCCEEDED &&
                    state.sourceRevision == source && state.resultRevision == revision
                item.id.takeIf { !activeLease && !current && header?.date == item.timestamp }
            }
            val adoptionRecords = if (adoptionIds.isEmpty()) emptyMap()
            else imageEmbeddingDao.getRecords(adoptionIds).associateBy { it.id }
            batch.forEach { item ->
                val source = sourceRevision(item)
                val state = states[item.id]
                val header = headers[item.id]
                val activeLease = state?.status == MediaFeatureStatus.PROCESSING &&
                    state.leaseExpiresAt?.let { it > now } == true
                val outputPresent = if (remoteMode) header?.date == item.timestamp
                    else header?.embeddingBytes == dimension * Float.SIZE_BYTES
                val current = !context.fullRefresh && outputPresent && header != null &&
                    header.date == item.timestamp &&
                    header.resultRevision == revision && state?.status == MediaFeatureStatus.SUCCEEDED &&
                    state.sourceRevision == source && state.resultRevision == revision
                if (activeLease || current) return@forEach
                if (!context.fullRefresh && header?.date == item.timestamp &&
                    canAdoptExistingSearchEmbedding(adoptionRecords[item.id], item.timestamp, revision, dimension)
                ) {
                    adoptedIds += item.id
                    statesToPersist += state?.copy(
                        status = MediaFeatureStatus.SUCCEEDED,
                        sourceRevision = source,
                        resultRevision = revision,
                        updatedAt = now,
                        nextRetryAt = null,
                        leaseOwner = null,
                        leaseExpiresAt = null,
                        runId = null,
                        lastErrorCode = null
                    ) ?: MediaFeatureStateEntity(
                        mediaId = item.id,
                        feature = MediaFeature.SEARCH_EMBEDDING,
                        status = MediaFeatureStatus.SUCCEEDED,
                        sourceRevision = source,
                        resultRevision = revision,
                        updatedAt = now
                    )
                } else {
                    val decision = prepareFeatureWork(
                        state,
                        item.id,
                        MediaFeature.SEARCH_EMBEDDING,
                        source,
                        revision,
                        context.fullRefresh,
                        now,
                        terminalOutputPresent = outputPresent
                    )
                    decision.stateToPersist?.let(statesToPersist::add)
                    if (decision.shouldProcess) candidates += item
                }
            }
        }
        database.withWriteTransaction {
            adoptedIds.chunked(PREPARATION_BATCH_SIZE).forEach { ids ->
                check(imageEmbeddingDao.updateResultRevisions(ids, revision) == ids.size)
            }
            if (statesToPersist.isNotEmpty()) scanDao.upsertFeatureStates(statesToPersist)
        }
        var succeeded = 0
        var skipped = 0
        var failed = 0
        progress(context, candidates.size, 0, 0, 0, 0)
        if (candidates.isEmpty()) return SmartScanPhaseResult.Completed(SmartScanProgress.EMPTY)
        if (remoteMode) return processRemote(context, handover, candidates)
        val helper = SearchVisionHelper(modelManager)
        helper.setupVisionSession().use { session ->
            candidates.forEachIndexed { index, item ->
                currentCoroutineContext().ensureActive()
                val owner = "${context.owner}:embedding:${item.id}"
                val isVideo = item.mimeType.startsWith("video/")
                val itemTimeout = if (isVideo) VIDEO_ITEM_TIMEOUT_MILLIS else ITEM_TIMEOUT_MILLIS
                val attemptAt = System.currentTimeMillis()
                if (scanDao.claimFeatureLease(
                        item.id,
                        MediaFeature.SEARCH_EMBEDDING,
                        context.runId,
                        owner,
                        attemptAt,
                        attemptAt + ITEM_LEASE_MILLIS
                    ) != 1
                ) {
                    skipped++
                    progress(context, candidates.size, index + 1, succeeded, skipped, failed)
                    return@forEachIndexed
                }
                val result = runCatching {
                    val bitmap = if (!isVideo || !searchModel.supportsVideo) {
                        thumbnailLoader.load(item, thumbnailSize) ?: error("decode_failed")
                    } else {
                        null
                    }
                    try {
                        withTimeout(itemTimeout) {
                            val embedding = if (isVideo && searchModel.supportsVideo) {
                                val frames = videoFrameSampler.sampleFrames(item.uri)
                                if (frames.isNotEmpty()) {
                                    try {
                                        helper.getVideoEmbedding(session, frames)
                                    } finally {
                                        frames.forEach { it.recycle() }
                                    }
                                } else {
                                    // Undecodable video track (e.g. remote stream): fall back to a
                                    // poster-frame image embed rather than leaving it unindexed.
                                    val posterBitmap = thumbnailLoader.load(item, thumbnailSize)
                                        ?: error("decode_failed")
                                    try {
                                        helper.getImageEmbedding(session, posterBitmap)
                                    } finally {
                                        posterBitmap.recycle()
                                    }
                                }
                            } else {
                                helper.getImageEmbedding(session, bitmap ?: error("decode_failed"))
                            }
                            check(isValidEmbeddingVector(embedding, dimension))
                            repository.addImageEmbedding(
                                ImageEmbedding(
                                    item.id,
                                    item.timestamp,
                                    embedding,
                                    resultRevision = revision
                                )
                            )
                            scanDao.finishFeature(
                                item.id,
                                MediaFeature.SEARCH_EMBEDDING,
                                owner,
                                MediaFeatureStatus.SUCCEEDED,
                                revision,
                                System.currentTimeMillis()
                            )
                        }
                    } finally {
                        bitmap?.recycle()
                    }
                }
                if (result.isSuccess) succeeded++ else {
                    val error = result.exceptionOrNull()
                    if (error is CancellationException && error !is TimeoutCancellationException) throw error
                    scanDao.finishFeature(
                        item.id,
                        MediaFeature.SEARCH_EMBEDDING,
                        owner,
                        MediaFeatureStatus.FAILED,
                        revision,
                        System.currentTimeMillis(),
                        nextRetryAt = System.currentTimeMillis() + RETRY_DELAY_MILLIS,
                        lastErrorCode = "decode_or_inference_failed"
                    )
                    failed++
                }
                progress(context, candidates.size, index + 1, succeeded, skipped, failed)
                yield()
            }
        }
        val summary = SmartScanProgress(candidates.size, candidates.size, succeeded, skipped, failed)
        return when {
            failed == candidates.size && candidates.isNotEmpty() ->
                SmartScanPhaseResult.Failed("search_index_failed", retryable = true, summary)
            failed > 0 -> SmartScanPhaseResult.Partial("search_index_partially_failed", summary)
            else -> SmartScanPhaseResult.Completed(summary)
        }
    }

    /**
     * Remote SEARCH_INDEX — prepared media is JPEG-encoded into HPKG envelopes and
     * inferred by the handover server. Per the configured sink the server returns the
     * vectors ("client"/"both" → stored locally too) and/or keeps them in the caller's
     * server-side index namespace ("server"/"both" → a zero-length marker row records
     * the item as indexed so later scans skip it).
     */
    private suspend fun processRemote(
        context: SmartScanPhaseContext,
        config: HandoverConfig,
        candidates: List<UriMedia>,
    ): SmartScanPhaseResult {
        val dimension = searchModel.embeddingDimension
        val scanDao = database.getSmartScanDao()
        val info = try {
            handoverClient.info(config)
        } catch (e: HandoverException) {
            return if (e.retryable) SmartScanPhaseResult.Blocked("handover_unreachable")
            else SmartScanPhaseResult.Failed("handover_${e.code}", retryable = false)
        }
        val engine = resolveHandoverEngine(info, searchModel, config.engine)
            ?: return SmartScanPhaseResult.Blocked("handover_engine_missing")
        if (!engine.loaded || engine.embeddingDim != dimension) {
            return SmartScanPhaseResult.Blocked("handover_engine_mismatch")
        }
        // Piggyback pending index deletes on the same connection.
        indexMirror.flush(config)

        var succeeded = 0
        var skipped = 0
        var failed = 0
        val claimed = mutableListOf<Pair<HandoverIndexRunner.PreparedItem, String>>()
        candidates.forEachIndexed { index, item ->
            currentCoroutineContext().ensureActive()
            val owner = "${context.owner}:remote:${item.id}"
            val attemptAt = System.currentTimeMillis()
            if (scanDao.claimFeatureLease(
                    item.id,
                    MediaFeature.SEARCH_EMBEDDING,
                    context.runId,
                    owner,
                    attemptAt,
                    attemptAt + REMOTE_ITEM_LEASE_MILLIS
                ) != 1
            ) {
                skipped++
                progress(context, candidates.size, index + 1, succeeded, skipped, failed)
                return@forEachIndexed
            }
            try {
                claimed += indexRunner.prepareItem(item, searchModel) to owner
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                scanDao.finishFeature(
                    item.id,
                    MediaFeature.SEARCH_EMBEDDING,
                    owner,
                    MediaFeatureStatus.FAILED,
                    revision,
                    System.currentTimeMillis(),
                    nextRetryAt = System.currentTimeMillis() + RETRY_DELAY_MILLIS,
                    lastErrorCode = "decode_failed"
                )
                failed++
            }
            progress(context, candidates.size, index + 1, succeeded, skipped, failed)
        }
        if (claimed.isEmpty()) {
            val summary = SmartScanProgress(
                candidates.size, candidates.size, succeeded, skipped, failed)
            return if (failed > 0) SmartScanPhaseResult.Partial(
                "search_index_partially_failed", summary)
            else SmartScanPhaseResult.Completed(summary)
        }
        val reported = HashSet<String>()
        var aborted: HandoverException? = null
        try {
            indexRunner.submit(
                handoverClient,
                config,
                info.limits,
                claimed.map { it.first },
                onItem = { item, vector, errorCode ->
                    val owner = claimed.first { it.first.wire.id == item.wire.id }.second
                    if (errorCode == null) {
                        // sink=server yields no vector — a marker row still proves the
                        // item was indexed so the `current` check skips it next run.
                        repository.addImageEmbedding(
                            ImageEmbedding(
                                item.media.id,
                                item.media.timestamp,
                                vector ?: FloatArray(0),
                                resultRevision = revision
                            )
                        )
                        scanDao.finishFeature(
                            item.media.id,
                            MediaFeature.SEARCH_EMBEDDING,
                            owner,
                            MediaFeatureStatus.SUCCEEDED,
                            revision,
                            System.currentTimeMillis()
                        )
                        succeeded++
                    } else {
                        scanDao.finishFeature(
                            item.media.id,
                            MediaFeature.SEARCH_EMBEDDING,
                            owner,
                            MediaFeatureStatus.FAILED,
                            revision,
                            System.currentTimeMillis(),
                            nextRetryAt = System.currentTimeMillis() + RETRY_DELAY_MILLIS,
                            lastErrorCode = errorCode
                        )
                        failed++
                    }
                    reported += item.wire.id
                    progress(
                        context, candidates.size,
                        claimed.size - (claimed.size - reported.size),
                        succeeded, skipped, failed
                    )
                },
                onProgress = { },
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: HandoverException) {
            aborted = e
        }
        // Unreported items — the run aborted mid-flight or the server dropped them.
        claimed.forEach { (item, owner) ->
            if (item.wire.id !in reported) {
                scanDao.finishFeature(
                    item.media.id,
                    MediaFeature.SEARCH_EMBEDDING,
                    owner,
                    MediaFeatureStatus.FAILED,
                    revision,
                    System.currentTimeMillis(),
                    nextRetryAt = System.currentTimeMillis() + RETRY_DELAY_MILLIS,
                    lastErrorCode = aborted?.code ?: "no_result"
                )
                failed++
            }
        }
        val summary = SmartScanProgress(
            candidates.size, candidates.size, succeeded, skipped, failed)
        return when {
            aborted != null -> SmartScanPhaseResult.Failed(
                "handover_${aborted.code}", retryable = aborted.retryable, summary)
            failed == candidates.size && candidates.isNotEmpty() ->
                SmartScanPhaseResult.Failed("search_index_failed", retryable = true, summary)
            failed > 0 -> SmartScanPhaseResult.Partial("search_index_partially_failed", summary)
            else -> SmartScanPhaseResult.Completed(summary)
        }
    }

    private companion object {
        /** Remote items ride multi-minute server jobs — a longer lease avoids
         *  another run re-claiming them while a job is in flight. */
        const val REMOTE_ITEM_LEASE_MILLIS = 30 * 60 * 1000L
    }
}

internal fun canAdoptExistingCategoryResults(
    mappings: List<MediaCategory>,
    validMediaIds: Set<Long>,
    revision: String
): Boolean = mappings.isNotEmpty() && mappings.all {
    it.mediaId in validMediaIds && it.similarityScore.isFinite() &&
        (it.resultRevision.isBlank() || it.resultRevision == revision)
}

/**
 * Old automatic memberships may be stamped as the current result only when they were produced
 * for this source. A changed description, threshold, reference image or embedding set is a
 * different source, and adopting the old rows would record that source as done without
 * classifying it.
 */
internal fun shouldAdoptExistingCategoryResults(
    fullRefresh: Boolean,
    storedSourceRevision: String?,
    source: String,
    mappings: List<MediaCategory>,
    validMediaIds: Set<Long>,
    revision: String
): Boolean = !fullRefresh &&
    storedSourceRevision == source &&
    canAdoptExistingCategoryResults(mappings, validMediaIds, revision)

/** Revision of category scores for [model]: the categories tag plus the model files that produce the embeddings. */
internal fun categoryScoringRevision(model: SearchModel, processorRevision: String): String =
    "${model.categoriesRevisionTag}:$processorRevision"

class CategoryClassificationPhaseProcessor @Inject constructor(
    repository: MediaRepository,
    database: InternalDatabase,
    private val modelManager: ModelManager,
    private val anchorStore: CategoryAnchorStore,
) : MediaPhaseProcessor(repository, database) {
    override val phase = SmartScanPhase.CATEGORY_CLASSIFICATION

    private val searchModel get() = modelManager.activeSearchModel

    override val revision: String
        get() = categoryScoringRevision(searchModel, modelManager.processorRevision(searchModel))

    override suspend fun process(context: SmartScanPhaseContext): SmartScanPhaseResult {
        if (!BuildConfig.ENABLE_INDEXING) return SmartScanPhaseResult.Blocked("indexing_disabled")
        if (!modelManager.isReady(searchModel)) return SmartScanPhaseResult.Blocked("search_model_unavailable")
        val dimension = searchModel.embeddingDimension
        val categoryDao = database.getCategoryDao()
        categoryDao.cleanupCategoriesForDeletedMedia()
        var categories = categoryDao.getAllCategoriesAsync()
        if (categories.isEmpty()) {
            categoryDao.insertCategories(Category.DEFAULT_CATEGORIES)
            categories = categoryDao.getAllCategoriesAsync()
        }
        val imageEmbeddingDao = database.getImageEmbeddingDao()
        val embeddingIds = imageEmbeddingDao.getIds().toHashSet()
        if (embeddingIds.isEmpty()) return SmartScanPhaseResult.Blocked("embeddings_unavailable")
        val scanDao = database.getSmartScanDao()
        val states = scanDao.getFeatureStates(MediaFeature.CATEGORY_CLASSIFICATION).associateBy { it.mediaId }
        val mappingsByCategory = categoryDao.getAllAutomaticMediaCategories().groupBy { it.categoryId }
        val embeddingGeneration =
            "${embeddingIds.size}:${scanDao.getFeatureGeneration(MediaFeature.SEARCH_EMBEDDING)}:$revision"
        val now = System.currentTimeMillis()
        val statesToPersist = mutableListOf<MediaFeatureStateEntity>()
        categories = categories.filter { category ->
            val labels = categoryDao.getLabelFingerprint(category.id)
            val source = "$embeddingGeneration:${category.updatedAt}:${category.searchTerms}:" +
                "${category.threshold}:${category.referenceImageIds.joinToString(",")}:" +
                "${labels.exclusionCount}:${labels.lastExcludedAt}:${labels.manualCount}:${labels.lastAddedAt}"
            val state = states[category.id]
            val activeLease = state?.status == MediaFeatureStatus.PROCESSING &&
                state.leaseExpiresAt?.let { it > now } == true
            val current = !context.fullRefresh && state?.status == MediaFeatureStatus.SUCCEEDED &&
                state.sourceRevision == source && state.resultRevision == revision
            val mappings = mappingsByCategory[category.id].orEmpty()
            if (activeLease || current) {
                false
            } else {
                if (shouldAdoptExistingCategoryResults(
                        context.fullRefresh,
                        state?.sourceRevision,
                        source,
                        mappings,
                        embeddingIds,
                        revision
                    )
                ) {
                    database.withWriteTransaction {
                        check(categoryDao.updateAutomaticResultRevision(category.id, revision) == mappings.size)
                        scanDao.upsertFeatureState(
                            state?.copy(
                                status = MediaFeatureStatus.SUCCEEDED,
                                sourceRevision = source,
                                resultRevision = revision,
                                updatedAt = now,
                                nextRetryAt = null,
                                leaseOwner = null,
                                leaseExpiresAt = null,
                                runId = null,
                                lastErrorCode = null
                            ) ?: MediaFeatureStateEntity(
                                mediaId = category.id,
                                feature = MediaFeature.CATEGORY_CLASSIFICATION,
                                status = MediaFeatureStatus.SUCCEEDED,
                                sourceRevision = source,
                                resultRevision = revision,
                                updatedAt = now
                            )
                        )
                    }
                    false
                } else {
                    val decision = prepareFeatureWork(
                        state,
                        category.id,
                        MediaFeature.CATEGORY_CLASSIFICATION,
                        source,
                        revision,
                        context.fullRefresh,
                        now
                    )
                    decision.stateToPersist?.let(statesToPersist::add)
                    decision.shouldProcess
                }
            }
        }
        if (statesToPersist.isNotEmpty()) scanDao.upsertFeatureStates(statesToPersist)
        if (categories.isEmpty()) return SmartScanPhaseResult.Completed(SmartScanProgress.EMPTY)
        // Rows written by the other search engine have a different dimension — skip
        // them; scoring against a mismatched vector would crash the dot product.
        val embeddings = repository.getImageEmbeddings().firstOrNull().orEmpty()
            .filter { it.embedding.size == dimension }
        if (embeddings.isEmpty()) return SmartScanPhaseResult.Blocked("embeddings_unavailable")
        val embeddingById = embeddings.associateBy { it.id }
        val helper = SearchVisionHelper(modelManager)
        var succeeded = 0
        var skipped = 0
        var failed = 0
        progress(context, categories.size, 0, 0, 0, 0)
        val library = embeddings.map { it.id to it.embedding }
        helper.setupTextSession().use { session ->
            val scoring = CategoryScoringSession(
                model = searchModel,
                revision = revision,
                dimension = dimension,
                embed = { helper.getTextEmbedding(session, it) },
                anchorStore = anchorStore,
            )
            categories.forEachIndexed { index, category ->
                currentCoroutineContext().ensureActive()
                val owner = "${context.owner}:category:${category.id}"
                val attemptAt = System.currentTimeMillis()
                if (scanDao.claimFeatureLease(
                        category.id,
                        MediaFeature.CATEGORY_CLASSIFICATION,
                        context.runId,
                        owner,
                        attemptAt,
                        attemptAt + ITEM_LEASE_MILLIS
                    ) != 1
                ) {
                    skipped++
                    progress(context, categories.size, index + 1, succeeded, skipped, failed)
                    return@forEachIndexed
                }
                val result = runCatching {
                    val cachedVector = category.embedding?.takeIf {
                        states[category.id]?.resultRevision == revision &&
                            isValidEmbeddingVector(it, dimension)
                    }
                    val rule = scoring.ruleFor(category.searchTerms, cachedVector)
                    val categoryVector = rule.vector
                    if (categoryVector != null && !categoryVector.contentEquals(category.embedding)) {
                        categoryDao.updateCategoryEmbedding(category.id, categoryVector)
                    }
                    val referenceEmbeddings = category.referenceImageIds.mapNotNull(embeddingById::get)
                    if (categoryVector == null && referenceEmbeddings.isEmpty()) {
                        scanDao.finishFeature(
                            category.id,
                            MediaFeature.CATEGORY_CLASSIFICATION,
                            owner,
                            MediaFeatureStatus.SKIPPED,
                            revision,
                            System.currentTimeMillis(),
                            lastErrorCode = "category_has_no_terms"
                        )
                        skipped++
                        return@runCatching
                    }
                    val feedback = rule.classifyWithFeedback(
                        category.threshold,
                        library,
                        category.referenceImageIds.toSet(),
                        categoryDao.categoryLabels(category),
                    )
                    logCategoryClassification(category, rule, feedback)
                    val matches = feedback.matches.map {
                        MediaCategory(it.mediaId, category.id, it.similarityScore, resultRevision = revision)
                    }
                    categoryDao.reclassifyMediaForCategory(category.id, matches)
                    scanDao.finishFeature(
                        category.id,
                        MediaFeature.CATEGORY_CLASSIFICATION,
                        owner,
                        MediaFeatureStatus.SUCCEEDED,
                        revision,
                        System.currentTimeMillis()
                    )
                    succeeded++
                }
                if (result.isFailure) {
                    val error = result.exceptionOrNull()
                    if (error is CancellationException && error !is TimeoutCancellationException) throw error
                    scanDao.finishFeature(
                        category.id,
                        MediaFeature.CATEGORY_CLASSIFICATION,
                        owner,
                        MediaFeatureStatus.FAILED,
                        revision,
                        System.currentTimeMillis(),
                        nextRetryAt = System.currentTimeMillis() + RETRY_DELAY_MILLIS,
                        lastErrorCode = "classification_failed"
                    )
                    failed++
                }
                progress(context, categories.size, index + 1, succeeded, skipped, failed)
            }
        }
        val summary = SmartScanProgress(categories.size, categories.size, succeeded, skipped, failed)
        return when {
            failed == categories.size && categories.isNotEmpty() ->
                SmartScanPhaseResult.Failed("category_classification_failed", retryable = true, summary)
            failed > 0 -> SmartScanPhaseResult.Partial("category_classification_partially_failed", summary)
            else -> SmartScanPhaseResult.Completed(summary)
        }
    }
}

/**
 * Revision of the face index phase: the tier's model checksums plus its tag, so switching tiers
 * or models re-detects every photo.
 */
internal fun faceIndexRevision(model: FaceModel, detectorRevision: String, embedderRevision: String): String =
    "face-v3:$detectorRevision:$embedderRevision${model.revisionSuffix}"

/** Revision of the face cluster phase, tier-scoped like [faceIndexRevision]. */
internal fun faceClusterRevision(model: FaceModel, detectorRevision: String, embedderRevision: String): String =
    "cluster-v2:$detectorRevision:$embedderRevision${model.revisionSuffix}"

internal fun canAdoptExistingFaceResults(
    faces: List<DetectedFaceEntity>,
    timestamp: Long,
    revision: String,
    embeddingDimension: Int = FaceModel.DEFAULT.embeddingDimension,
): Boolean = faces.isNotEmpty() && faces.all { face ->
    if (face.timestamp != timestamp ||
        face.resultRevision.isNotBlank() && face.resultRevision != revision
    ) return@all false
    val values = floatArrayOf(face.left, face.top, face.right, face.bottom, face.confidence)
    if (values.any { !it.isFinite() }) return@all false
    val validEmbedding = face.embedding?.takeIf { it.size == embeddingDimension * Float.SIZE_BYTES }
        ?.let { bytes ->
            isValidEmbeddingVector(FloatVectorCodec.decode(bytes), embeddingDimension)
        } ?: false
    face.right > face.left && face.bottom > face.top && validEmbedding
}

internal fun isCurrentFaceDetection(
    state: MediaFeatureStateEntity?,
    sourceRevision: String,
    resultRevision: String,
    timestamp: Long,
    headers: List<DetectedFaceHeader>
): Boolean = state?.status == MediaFeatureStatus.SUCCEEDED &&
    state.sourceRevision == sourceRevision && state.resultRevision == resultRevision &&
    (headers.isEmpty() || headers.all { it.timestamp == timestamp && it.resultRevision == resultRevision })

internal fun faceBoxIoU(
    l1: Float, t1: Float, r1: Float, b1: Float,
    l2: Float, t2: Float, r2: Float, b2: Float
): Float {
    val ix = maxOf(l1, l2)
    val iy = maxOf(t1, t2)
    val ax = minOf(r1, r2)
    val ay = minOf(b1, b2)
    val inter = (ax - ix).coerceAtLeast(0f) * (ay - iy).coerceAtLeast(0f)
    if (inter <= 0f) return 0f
    val union = (r1 - l1) * (b1 - t1) + (r2 - l2) * (b2 - t2) - inter
    return if (union <= 0f) 0f else inter / union
}

/**
 * Detects and embeds faces per media, storing rows in `detected_faces` with
 * `personId = null`. Grouping is NOT done here — [FaceClusterPhaseProcessor]
 * rebuilds all person assignments as a deterministic batch afterwards, so this
 * phase stays incremental and order-independent.
 */
class FaceIndexPhaseProcessor @Inject constructor(
    repository: MediaRepository,
    database: InternalDatabase,
    private val modelManager: ModelManager,
    private val faceDao: DetectedFaceDao,
    private val thumbnailLoader: SmartThumbnailLoader,
    private val appContext: Context
) : MediaPhaseProcessor(repository, database) {
    override val phase = SmartScanPhase.FACE_INDEX
    override val revision: String
        get() = revisionFor(modelManager.activeFaceModel)

    private fun revisionFor(model: FaceModel) = faceIndexRevision(
        model,
        modelManager.processorRevision(model.detectorGroup),
        modelManager.processorRevision(model.embedderGroup),
    )

    override suspend fun process(context: SmartScanPhaseContext): SmartScanPhaseResult {
        if (!BuildConfig.ENABLE_INDEXING) return SmartScanPhaseResult.Blocked("indexing_disabled")
        val model = modelManager.activeFaceModel
        if (!modelManager.isReady(model)) {
            return SmartScanPhaseResult.Blocked("face_model_unavailable")
        }
        val revision = revisionFor(model)
        val embeddingDimension = model.embeddingDimension
        val scanDao = database.getSmartScanDao()
        faceDao.deleteOrphans()
        faceDao.deleteOrphanExclusions()
        faceDao.deleteOrphanLinks()
        val now = System.currentTimeMillis()
        val states = scanDao.getFeatureStates(MediaFeature.FACE_DETECTION).associateBy { it.mediaId }
        val headers = faceDao.getHeaders().groupBy { it.mediaId }
        val statesToPersist = mutableListOf<MediaFeatureStateEntity>()
        val indexableProviders =
            Settings.SmartFeatures.indexOnDeviceProviders(appContext).first()
        val candidates = media().filter { it.mimeType.startsWith("image/") }
            .filter { cloudIndexingAllowed(it.uri.toString(), indexableProviders) }
            .filter { item ->
            val source = sourceRevision(item)
            val state = states[item.id]
            val existingHeaders = headers[item.id].orEmpty()
            val activeLease = state?.status == MediaFeatureStatus.PROCESSING &&
                state.leaseExpiresAt?.let { it > now } == true
            val current = !context.fullRefresh && isCurrentFaceDetection(
                state = state,
                sourceRevision = source,
                resultRevision = revision,
                timestamp = item.timestamp,
                headers = existingHeaders
            )
            if (activeLease || current) {
                false
            } else {
                val existing = if (!context.fullRefresh && existingHeaders.isNotEmpty()) {
                    faceDao.getByMedia(item.id)
                } else {
                    emptyList()
                }
                if (!context.fullRefresh && canAdoptExistingFaceResults(existing, item.timestamp, revision, embeddingDimension)) {
                    database.withWriteTransaction {
                        check(faceDao.updateResultRevision(item.id, revision) == existing.size)
                        scanDao.upsertFeatureState(
                            state?.copy(
                                status = MediaFeatureStatus.SUCCEEDED,
                                sourceRevision = source,
                                resultRevision = revision,
                                updatedAt = now,
                                nextRetryAt = null,
                                leaseOwner = null,
                                leaseExpiresAt = null,
                                runId = null,
                                lastErrorCode = null
                            ) ?: MediaFeatureStateEntity(
                                mediaId = item.id,
                                feature = MediaFeature.FACE_DETECTION,
                                status = MediaFeatureStatus.SUCCEEDED,
                                sourceRevision = source,
                                resultRevision = revision,
                                updatedAt = now
                            )
                        )
                    }
                    false
                } else {
                    val decision = prepareFeatureWork(
                        state,
                        item.id,
                        MediaFeature.FACE_DETECTION,
                        source,
                        revision,
                        context.fullRefresh,
                        now,
                        terminalOutputPresent = existingHeaders.isNotEmpty()
                    )
                    decision.stateToPersist?.let(statesToPersist::add)
                    decision.shouldProcess
                }
            }
        }
        if (statesToPersist.isNotEmpty()) scanDao.upsertFeatureStates(statesToPersist)
        if (candidates.isEmpty()) return SmartScanPhaseResult.Completed(SmartScanProgress.EMPTY)
        var succeeded = 0
        var skipped = 0
        var failed = 0
        progress(context, candidates.size, 0, 0, 0, 0)
        val helper = FaceHelper(modelManager, model)
        try {
            candidates.forEachIndexed { index, item ->
                currentCoroutineContext().ensureActive()
                val owner = "${context.owner}:face:${item.id}"
                val attemptAt = System.currentTimeMillis()
                if (scanDao.claimFeatureLease(
                        item.id,
                        MediaFeature.FACE_DETECTION,
                        context.runId,
                        owner,
                        attemptAt,
                        attemptAt + ITEM_LEASE_MILLIS
                    ) != 1
                ) {
                    skipped++
                    progress(context, candidates.size, index + 1, succeeded, skipped, failed)
                    return@forEachIndexed
                }
                val result = runCatching {
                    val bitmap = thumbnailLoader.load(item, model.detectionSize) ?: error("decode_failed")
                    try {
                        val faces = helper.detect(bitmap)
                        val detected = if (faces.isEmpty()) {
                            listOf(DetectedFaceEntity(mediaId = item.id, timestamp = item.timestamp, resultRevision = revision))
                        } else {
                            faces.zip(helper.embed(bitmap, faces)) { face, faceEmbedding ->
                                val embedding = requireNotNull(faceEmbedding)
                                check(isValidEmbeddingVector(embedding, embeddingDimension))
                                DetectedFaceEntity(
                                    mediaId = item.id,
                                    personId = null,
                                    embedding = FloatVectorCodec.encode(embedding),
                                    left = face.left,
                                    top = face.top,
                                    right = face.right,
                                    bottom = face.bottom,
                                    confidence = face.confidence,
                                    timestamp = item.timestamp,
                                    resultRevision = revision
                                )
                            }
                        }
                        val completedAt = System.currentTimeMillis()
                        database.withWriteTransaction {
                            // Re-detection regenerates face rows, so carry each previous
                            // face's personId onto its best box match — without it the batch
                            // clusterer loses every named person on any re-scan.
                            val previous = faceDao.getByMedia(item.id)
                            val reparented = if (previous.any { it.personId != null }) {
                                detected.map { entity ->
                                    val ownerId = previous
                                        .asSequence()
                                        .filter { it.personId != null }
                                        .map { prev ->
                                            prev to faceBoxIoU(
                                                entity.left, entity.top, entity.right, entity.bottom,
                                                prev.left, prev.top, prev.right, prev.bottom
                                            )
                                        }
                                        .filter { it.second >= FACE_OWNER_MATCH_IOU }
                                        .maxByOrNull { it.second }
                                        ?.first?.personId
                                    if (ownerId == null) entity else entity.copy(personId = ownerId)
                                }
                            } else detected
                            faceDao.deleteByMedia(item.id)
                            faceDao.insertAll(reparented)
                            check(
                                scanDao.finishFeature(
                                    item.id,
                                    MediaFeature.FACE_DETECTION,
                                    owner,
                                    MediaFeatureStatus.SUCCEEDED,
                                    revision,
                                    completedAt
                                ) == 1
                            )
                        }
                    } finally {
                        bitmap.recycle()
                    }
                }
                if (result.isSuccess) succeeded++ else {
                    val error = result.exceptionOrNull()
                    if (error is CancellationException && error !is TimeoutCancellationException) throw error
                    scanDao.finishFeature(
                        item.id,
                        MediaFeature.FACE_DETECTION,
                        owner,
                        MediaFeatureStatus.FAILED,
                        revision,
                        System.currentTimeMillis(),
                        nextRetryAt = System.currentTimeMillis() + RETRY_DELAY_MILLIS,
                        lastErrorCode = "decode_or_inference_failed"
                    )
                    failed++
                }
                progress(context, candidates.size, index + 1, succeeded, skipped, failed)
                yield()
            }
        } finally {
            helper.close()
        }
        val summary = SmartScanProgress(candidates.size, candidates.size, succeeded, skipped, failed)
        return when {
            failed == candidates.size && candidates.isNotEmpty() ->
                SmartScanPhaseResult.Failed("face_index_failed", retryable = true, summary)
            failed > 0 -> SmartScanPhaseResult.Partial("face_index_partially_failed", summary)
            else -> SmartScanPhaseResult.Completed(summary)
        }
    }
}
