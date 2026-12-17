/*
 * SPDX-FileCopyrightText: 2023-2026 IacobIacob01
 * SPDX-License-Identifier: Apache-2.0
 */

package com.dot.gallery.cloud.sync

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import com.dot.gallery.cloud.core.UploadTargetResolver
import com.dot.gallery.cloud.core.capabilities.SyncCapableProvider
import com.dot.gallery.data.dao.CloudServerConfigDao
import com.dot.gallery.data.dao.CloudUploadPrefDao
import com.dot.gallery.core.Resource
import com.dot.gallery.domain.model.Media
import com.dot.gallery.data.repository.MediaRepository
import com.dot.gallery.domain.util.getUri
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.security.MessageDigest
import javax.inject.Inject
import com.dot.gallery.core.injection.Singleton
import com.dot.gallery.domain.model.UriMedia
import com.dot.gallery.core.ui.components.settings
import com.dot.gallery.core.util.or
import com.dot.gallery.core.presentation.util.remove
import com.dot.gallery.core.presentation.util.update
import com.dot.gallery.cloud.core.ProviderRegistry
import com.dot.gallery.domain.util.isFavorite
import com.dot.gallery.domain.uri.scheme
import com.dot.gallery.core.logging.printError
import com.dot.gallery.core.logging.printWarn
import com.dot.gallery.domain.model.definedTimestamp


internal const val FREE_UP_SPACE_DELETE_BATCH_SIZE = 2_000

/** Sentinel cutoff meaning "never remove based on age". */
internal const val FREE_UP_SPACE_NEVER_CUTOFF = -1

/** Age cutoff imposing no minimum — every local item passes the age filter. */
internal const val FREE_UP_SPACE_ANY_AGE_CUTOFF = 0

/** Default age cutoff for a provider that never picked one — 90 days. */
internal const val FREE_UP_SPACE_DEFAULT_CUTOFF_DAYS = 90

internal const val FREE_UP_SPACE_DEFAULT_INTERVAL_DAYS = 1

// Free Up Space is configured per cloud account — the screen lives inside each
// provider's settings page — so every pref key carries the server config id.
internal fun keepFavoritesKey(configId: Long) =
    booleanPreferencesKey("cloud_free_space_keep_favorites_$configId")

internal fun cutoffDaysKey(configId: Long) =
    intPreferencesKey("cloud_free_space_cutoff_days_$configId")

internal fun autoEnabledKey(configId: Long) =
    booleanPreferencesKey("cloud_free_space_auto_enabled_$configId")

internal fun autoIntervalDaysKey(configId: Long) =
    intPreferencesKey("cloud_free_space_auto_interval_days_$configId")

/** Config ids that currently hold a scheduled periodic worker — used to cancel
 * work left behind by accounts that were removed or reconfigured. */
internal val SCHEDULED_CONFIG_IDS_KEY =
    stringSetPreferencesKey("cloud_free_space_scheduled_config_ids")

internal fun <T> freeUpSpaceDeletionBatch(items: List<T>): List<T> =
    items.take(FREE_UP_SPACE_DELETE_BATCH_SIZE)

/**
 * Candidate remote folders to probe for a local media item, ordered most- to
 * least-specific: today's resolved upload target, the bare album folder (the
 * scheme used before uploadBasePath existed), and the provider default.
 * Verification still requires the remote SHA-1 to match, so extra candidates
 * cannot produce false positives — they only rescue items uploaded under
 * legacy path schemes that the resolver can no longer reconstruct.
 */
internal fun targetPathCandidates(
    config: com.dot.gallery.data.entity.CloudServerConfigEntity?,
    preference: com.dot.gallery.data.entity.CloudUploadPrefEntity,
    media: Media
): List<String?> = targetPathCandidates(
    config, preference, isVideo = media.mimeType.startsWith("video/")
)

internal fun targetPathCandidates(
    config: com.dot.gallery.data.entity.CloudServerConfigEntity?,
    preference: com.dot.gallery.data.entity.CloudUploadPrefEntity,
    isVideo: Boolean
): List<String?> = listOf(
    UploadTargetResolver.resolve(config, preference, isVideo),
    UploadTargetResolver.sanitizePath(preference.albumLabel).ifEmpty { null },
    null
).distinct()

internal fun verifiedLocalRevisionMatches(
    mediaId: Long,
    currentHash: String?,
    verifiedHashes: Map<Long, String>
): Boolean = currentHash != null && verifiedHashes[mediaId] == currentHash

/**
 * Age gate for Free Up Space candidates. [FREE_UP_SPACE_ANY_AGE_CUTOFF] accepts
 * everything; any other cutoff requires the item's defined timestamp (seconds)
 * to be older than [cutoffDays] days before [nowMs].
 */
internal fun passesFreeUpSpaceAge(
    definedTimestampSeconds: Long,
    cutoffDays: Int,
    nowMs: Long
): Boolean = cutoffDays == FREE_UP_SPACE_ANY_AGE_CUTOFF ||
        definedTimestampSeconds * 1000L < nowMs - cutoffDays.toLong() * 86_400_000L

/**
 * Local items that only the age cutoff keeps: in a backed-up album, not a kept favorite,
 * but newer than [cutoffDays]. Choosing Any age would offer them for verification.
 */
internal fun <T> countKeptByAge(
    items: List<T>,
    cutoffDays: Int,
    keepFavorites: Boolean,
    nowMs: Long,
    definedTimestampSeconds: (T) -> Long,
    isFavorite: (T) -> Boolean,
    isBackedUp: (T) -> Boolean,
): Int = if (cutoffDays == FREE_UP_SPACE_ANY_AGE_CUTOFF) 0 else items.count { item ->
    !passesFreeUpSpaceAge(definedTimestampSeconds(item), cutoffDays, nowMs) &&
        !(keepFavorites && isFavorite(item)) &&
        isBackedUp(item)
}

/** Outcome of one verification pass over the local library. */
data class FreeUpSpaceScanResult(
    /** Local, non-cloud items that passed the age/favorite filters. */
    val totalLocal: Int,
    /** Candidates with at least one enabled upload destination for their album. */
    val backedUpLocal: Int,
    /** Items whose SHA-1 was verified present on every configured destination. */
    val verified: List<UriMedia>,
    /** mediaId -> the SHA-1 that was verified remotely. */
    val verifiedHashes: Map<Long, String>,
    /** Backed-up local items skipped only because they are newer than the age cutoff. */
    val keptByAge: Int = 0
)

/** Which scan outcome the result message should describe. */
internal enum class FreeUpSpaceScanOutcome {
    NOTHING_MATCHES, NOTHING_BACKED_UP, NONE_VERIFIED, VERIFIED
}

internal fun freeUpSpaceScanOutcome(
    verifiedCount: Int,
    totalLocal: Int,
    backedUpLocal: Int
): FreeUpSpaceScanOutcome = when {
    verifiedCount > 0 -> FreeUpSpaceScanOutcome.VERIFIED
    totalLocal == 0 -> FreeUpSpaceScanOutcome.NOTHING_MATCHES
    backedUpLocal == 0 -> FreeUpSpaceScanOutcome.NOTHING_BACKED_UP
    else -> FreeUpSpaceScanOutcome.NONE_VERIFIED
}

/**
 * The scan -> verify -> recheck pipeline behind Free Up Space, shared by the
 * interactive screen ([com.dot.gallery.cloud.ui.space.FreeUpSpaceViewModel]) and
 * the scheduled [FreeUpSpaceWorker]. A local copy is only removed after its
 * SHA-1 was verified present on *every* upload destination configured for its
 * album, so a partial or failed backup can never cause data loss.
 */
@Singleton
class FreeUpSpaceEngine @Inject constructor(
    private val context: Context,
    private val repository: MediaRepository,
    private val registry: ProviderRegistry,
    private val uploadPrefDao: CloudUploadPrefDao,
    private val configDao: CloudServerConfigDao
) {
    private companion object {
        private const val MEDIA_QUERY_TIMEOUT_MS = 10_000L
    }

    /**
     * Loads the complete local media list, computes each candidate's SHA-1 and
     * verifies it against every enabled destination. Returns null when the media
     * store could not be queried.
     */
    suspend fun scan(
        cutoffDays: Int,
        keepFavorites: Boolean,
        onScanned: (scannedCount: Int) -> Unit = {}
    ): FreeUpSpaceScanResult? = withContext(Dispatchers.IO) {
        val allMedia = loadCompleteMedia() ?: return@withContext null
        val nowMs = System.currentTimeMillis()
        val candidates = allMedia
            .filter {
                it.uri.scheme != "cloud" &&
                    passesFreeUpSpaceAge(it.definedTimestamp, cutoffDays, nowMs)
            }
            .let { items ->
                if (keepFavorites) items.filterNot { it.isFavorite }
                else items
            }
        val preferencesByAlbum = uploadPrefDao.getEnabledList().groupBy { it.albumId }
        val backedUpLocal = candidates.count { media ->
            preferencesByAlbum[media.albumID].orEmpty().isNotEmpty()
        }
        val keptByAge = countKeptByAge(
            items = allMedia.filter { it.uri.scheme != "cloud" },
            cutoffDays = cutoffDays,
            keepFavorites = keepFavorites,
            nowMs = nowMs,
            definedTimestampSeconds = { it.definedTimestamp },
            isFavorite = { it.isFavorite },
            isBackedUp = { preferencesByAlbum[it.albumID].orEmpty().isNotEmpty() }
        )
        val configsById = configDao.getAll().first().associateBy { it.id }
        val hashCache = mutableMapOf<Long, String?>()
        val verifiedHashes = mutableMapOf<Long, String>()
        val verified = candidates.filterIndexed { index, media ->
            val destinations = preferencesByAlbum[media.albumID].orEmpty()
            val checksum = if (destinations.isEmpty()) null
            else hashCache.getOrPut(media.id) { computeSha1(media) }
            val presentEverywhere = checksum != null && destinations.isNotEmpty() &&
                    destinations.all { preference ->
                        val provider = registry.getByConfigId(preference.serverConfigId)
                                as? SyncCapableProvider ?: return@all false
                        verifyRemoteContentAnyPath(
                            provider,
                            media,
                            targetPathCandidates(
                                configsById[preference.serverConfigId],
                                preference,
                                media
                            ),
                            checksum
                        )
                    }
            if (presentEverywhere) verifiedHashes[media.id] = checksum
            onScanned(index + 1)
            presentEverywhere
        }
        FreeUpSpaceScanResult(
            totalLocal = candidates.size,
            backedUpLocal = backedUpLocal,
            verified = verified,
            verifiedHashes = verifiedHashes,
            keptByAge = keptByAge
        )
    }

    /**
     * Full re-verification of one deletion batch: reloads the media store and
     * re-checks age, favorite, local-hash and remote presence for each item.
     * Used by the interactive flow where arbitrary time may pass between the
     * scan and the user's confirm tap. Returns null when the media store could
     * not be queried.
     */
    suspend fun reverifyForDeletion(
        candidates: List<UriMedia>,
        cutoffDays: Int,
        keepFavorites: Boolean,
        verifiedHashes: Map<Long, String>
    ): List<UriMedia>? = withContext(Dispatchers.IO) {
        val currentById = loadCompleteMedia()?.associateBy { media -> media.id }
            ?: return@withContext null
        val preferencesByAlbum = uploadPrefDao.getEnabledList().groupBy { it.albumId }
        val configsById = configDao.getAll().first().associateBy { it.id }
        val nowMs = System.currentTimeMillis()
        candidates.mapNotNull { candidate ->
            val media = currentById[candidate.id] ?: return@mapNotNull null
            if (media.uri.scheme == "cloud" ||
                !passesFreeUpSpaceAge(media.definedTimestamp, cutoffDays, nowMs)
            ) {
                return@mapNotNull null
            }
            if (keepFavorites && media.isFavorite) return@mapNotNull null
            val checksum = verifiedHashes[media.id] ?: return@mapNotNull null
            if (!verifiedLocalRevisionMatches(media.id, computeSha1(media), verifiedHashes)) {
                return@mapNotNull null
            }
            val destinations = preferencesByAlbum[media.albumID].orEmpty()
            media.takeIf {
                destinations.isNotEmpty() && destinations.all { preference ->
                    val provider = registry.getByConfigId(preference.serverConfigId)
                            as? SyncCapableProvider ?: return@all false
                    verifyRemoteContentAnyPath(
                        provider,
                        media,
                        targetPathCandidates(
                            configsById[preference.serverConfigId],
                            preference,
                            media
                        ),
                        checksum
                    )
                }
            }
        }
    }

    /**
     * Local-only recheck used by the scheduled worker: confirms each item still
     * exists, still passes the age/favorite filters and still hashes to the
     * verified SHA-1 — without repeating the remote round-trips the scan just
     * performed. Returns null when the media store could not be queried.
     */
    suspend fun currentlyDeletable(
        candidates: List<UriMedia>,
        cutoffDays: Int,
        keepFavorites: Boolean,
        verifiedHashes: Map<Long, String>
    ): List<UriMedia>? = withContext(Dispatchers.IO) {
        val currentById = loadCompleteMedia()?.associateBy { media -> media.id }
            ?: return@withContext null
        val nowMs = System.currentTimeMillis()
        candidates.mapNotNull { candidate ->
            val media = currentById[candidate.id] ?: return@mapNotNull null
            if (media.uri.scheme == "cloud" ||
                !passesFreeUpSpaceAge(media.definedTimestamp, cutoffDays, nowMs)
            ) {
                return@mapNotNull null
            }
            if (keepFavorites && media.isFavorite) return@mapNotNull null
            if (!verifiedLocalRevisionMatches(media.id, computeSha1(media), verifiedHashes)) {
                return@mapNotNull null
            }
            media
        }
    }

    suspend fun loadCompleteMedia(): List<UriMedia>? = try {
        withTimeoutOrNull(MEDIA_QUERY_TIMEOUT_MS) {
            (repository.getCompleteMedia().first() as? Resource.Success)?.data
        }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        printError("cloud.free-space", "media fetch failed; aborting scan", e)
        null
    }

    private suspend fun verifyRemoteContentAnyPath(
        provider: SyncCapableProvider,
        media: Media,
        targetPaths: List<String?>,
        checksum: String
    ): Boolean = targetPaths.any { verifyRemoteContent(provider, media, it, checksum) }

    private suspend fun verifyRemoteContent(
        provider: SyncCapableProvider,
        media: Media,
        targetPath: String?,
        checksum: String
    ): Boolean = try {
        provider.verifyRemoteContent(media, targetPath, checksum)
            .onFailure { printWarn("cloud.free-space", "remote content verification failed: $it") }
            .getOrDefault(false)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        printWarn("cloud.free-space", "remote content verification failed: $e")
        false
    }

    fun computeSha1(media: Media): String? {
        return try {
            context.contentResolver.openInputStream(media.getUri())?.use { input ->
                val digest = MessageDigest.getInstance("SHA-1")
                val buffer = ByteArray(8192)
                while (true) {
                    val read = input.read(buffer)
                    if (read == -1) break
                    digest.update(buffer, 0, read)
                }
                digest.digest().joinToString("") { "%02x".format(it) }
            }
        } catch (_: Exception) { null }
    }
}
