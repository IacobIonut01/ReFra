/*
 * SPDX-FileCopyrightText: 2023-2026 IacobIacob01
 * SPDX-License-Identifier: Apache-2.0
 */

package com.dot.gallery.core.smart

import com.dot.gallery.cloud.core.ProviderType
import com.dot.gallery.core.ml.FaceModel
import com.dot.gallery.data.entity.CloudMediaEntity
import com.dot.gallery.data.entity.DetectedFaceEntity
import com.dot.gallery.data.entity.MediaFeature
import com.dot.gallery.data.entity.MediaFeatureStateEntity
import com.dot.gallery.data.entity.MediaFeatureStatus
import com.dot.gallery.data.entity.SmartScanFeature
import com.dot.gallery.data.entity.SmartScanPhase
import com.dot.gallery.data.entity.SmartScanPhaseEntity
import com.dot.gallery.data.entity.SmartScanRunEntity
import com.dot.gallery.data.entity.SmartScanStatus
import com.dot.gallery.data.entity.SmartScanTrigger
import com.dot.gallery.domain.model.ImageEmbedding
import com.dot.gallery.domain.model.MediaCategory
import com.dot.gallery.data.FloatVectorCodec
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import kotlin.math.sqrt
import com.dot.gallery.core.util.or
import com.dot.gallery.domain.uri.path
import dev.brewkits.kmpworkmanager.background.domain.SystemConstraint


class SmartScanPlanTest {
    @Test
    fun categoriesExpandToEmbeddings() {
        val expanded = SmartScanPlan.expandedFeatures(SmartScanFeature.CATEGORIES.bit)

        assertTrue(expanded and SmartScanFeature.CATEGORIES.bit != 0)
        assertTrue(expanded and SmartScanFeature.EMBEDDINGS.bit != 0)
    }

    @Test
    fun independentBranchesRunTogetherAfterSourceSync() {
        assertEquals(
            listOf(
                listOf(SmartScanPhase.METADATA),
                listOf(SmartScanPhase.SEARCH_INDEX, SmartScanPhase.CATEGORY_CLASSIFICATION, SmartScanPhase.OCR_INDEX),
                listOf(SmartScanPhase.FACE_INDEX, SmartScanPhase.FACE_CLUSTER)
            ),
            SmartScanPlan.executionBranches(SmartScanFeature.ALL_MASK)
        )
        assertEquals(
            listOf(listOf(SmartScanPhase.OCR_INDEX)),
            SmartScanPlan.executionBranches(SmartScanFeature.TEXT.bit)
        )
        assertEquals(
            listOf(listOf(SmartScanPhase.FACE_INDEX, SmartScanPhase.FACE_CLUSTER)),
            SmartScanPlan.executionBranches(SmartScanFeature.PERSONS.bit)
        )
    }

    @Test
    fun categoryClassificationSharesOnlyTheSearchDependencyBranch() {
        assertEquals(
            listOf(listOf(SmartScanPhase.SEARCH_INDEX, SmartScanPhase.CATEGORY_CLASSIFICATION)),
            SmartScanPlan.executionBranches(SmartScanFeature.CATEGORIES.bit)
        )
    }

    @Test
    fun automaticHeavyRunsRequireChargingButManualRunsDoNot() {
        assertEquals(
            false,
            smartScanConstraintsFor(listOf(SmartScanPhase.SOURCE_SYNC, SmartScanPhase.METADATA), userVisible = false)
                .requiresCharging
        )
        assertEquals(
            true,
            smartScanConstraintsFor(SmartScanPlan.phasesFor(SmartScanFeature.ALL_MASK), userVisible = false)
                .requiresCharging
        )
        assertTrue(
            SystemConstraint.REQUIRE_BATTERY_NOT_LOW in
                smartScanConstraintsFor(SmartScanPlan.phasesFor(SmartScanFeature.PERSONS.bit), userVisible = false)
                    .systemConstraints
        )
        assertEquals(
            false,
            smartScanConstraintsFor(SmartScanPlan.phasesFor(SmartScanFeature.ALL_MASK), userVisible = true)
                .requiresCharging
        )
    }

    @Test
    fun turningOffChargingOnlyLetsBackgroundHeavyRunsRunOnBattery() {
        val heavy = SmartScanPlan.phasesFor(SmartScanFeature.PERSONS.bit)
        val relaxed = smartScanConstraintsFor(heavy, userVisible = false, chargingOnly = false)
        assertEquals(false, relaxed.requiresCharging)
        assertTrue(SystemConstraint.REQUIRE_BATTERY_NOT_LOW in relaxed.systemConstraints)
        assertEquals(true, smartScanConstraintsFor(heavy, userVisible = false, chargingOnly = true).requiresCharging)
    }

    @Test
    fun everyFaceTierScopesItsRevisions() {
        assertEquals("face-v3:d:e:balanced-v1", faceIndexRevision(FaceModel.BALANCED, "d", "e"))
        assertEquals("cluster-v2:d:e:balanced-v1", faceClusterRevision(FaceModel.BALANCED, "d", "e"))
        assertEquals("face-v3:d:e:accurate-v1", faceIndexRevision(FaceModel.ACCURATE, "d", "e"))
        assertEquals("cluster-v2:d:e:accurate-v1", faceClusterRevision(FaceModel.ACCURATE, "d", "e"))
    }

    @Test
    fun retiredAndUnknownFaceTiersResolveToBalanced() {
        assertEquals(FaceModel.BALANCED, FaceModel.resolve(null))
        assertEquals(FaceModel.BALANCED, FaceModel.resolve("STANDARD"))
        assertEquals(FaceModel.BALANCED, FaceModel.resolve("FAST"))
        assertEquals(FaceModel.BALANCED, FaceModel.resolve("unknown"))
        assertEquals(FaceModel.ACCURATE, FaceModel.resolve("ACCURATE"))
    }

    @Test
    fun nullRunRequestsNoFeature() {
        assertEquals(false, SmartScanPlan.runRequestsFeature(null, SmartScanFeature.CATEGORIES))
        assertEquals(false, SmartScanPlan.runRequestsFeature(null, SmartScanFeature.METADATA))
    }

    @Test
    fun runRequestsFeatureMatchesOnlyRequestedBits() {
        val run = SmartScanRunEntity(
            runId = "run",
            trigger = SmartScanTrigger.AUTOMATIC,
            requestedFeatures = SmartScanFeature.CATEGORIES.bit or SmartScanFeature.EMBEDDINGS.bit,
            requestedAt = 1L
        )

        assertEquals(true, SmartScanPlan.runRequestsFeature(run, SmartScanFeature.CATEGORIES))
        assertEquals(true, SmartScanPlan.runRequestsFeature(run, SmartScanFeature.EMBEDDINGS))
        assertEquals(false, SmartScanPlan.runRequestsFeature(run, SmartScanFeature.PERSONS))
        assertEquals(
            false,
            SmartScanPlan.runRequestsFeature(run.copy(requestedFeatures = 0), SmartScanFeature.CATEGORIES)
        )
    }

    @Test
    fun automaticPreparationStaysHiddenUntilActualWorkIsFound() {
        assertEquals(false, SmartScanPlan.shouldShowRun(userVisible = false, totalMedia = 0))
        assertEquals(true, SmartScanPlan.shouldShowRun(userVisible = false, totalMedia = 1))
        assertEquals(true, SmartScanPlan.shouldShowRun(userVisible = true, totalMedia = 0))
    }

    @Test
    fun currentMediaVersionReusesCachedSourceUnlessFullRefreshWasRequested() {
        assertEquals(false, shouldRefreshSmartLocalSource(fullRefresh = false, mediaVersionCurrent = true))
        assertEquals(true, shouldRefreshSmartLocalSource(fullRefresh = false, mediaVersionCurrent = false))
        assertEquals(true, shouldRefreshSmartLocalSource(fullRefresh = true, mediaVersionCurrent = true))
    }

    @Test
    fun terminalSourceFromAnOlderProcessorRevisionIsRequeued() {
        assertEquals(
            true,
            SmartScanPlan.shouldRequeueForRevision(SmartScanStatus.SUCCEEDED, "source-v1", "source-v2")
        )
        assertEquals(
            false,
            SmartScanPlan.shouldRequeueForRevision(SmartScanStatus.SUCCEEDED, "source-v2", "source-v2")
        )
        assertEquals(
            false,
            SmartScanPlan.shouldRequeueForRevision(SmartScanStatus.RUNNING, "source-v1", "source-v2")
        )
    }

    @Test
    fun automaticScanIsSkippedOnlyWhenMediaAndProcessorRevisionsAreCurrent() {
        val expected = mapOf(
            SmartScanPhase.METADATA to "metadata-v1",
            SmartScanPhase.SEARCH_INDEX to "eg2-v1"
        )

        assertEquals(true, SmartScanPlan.isAutomaticScanCurrent(true, expected, expected))
        assertEquals(false, SmartScanPlan.isAutomaticScanCurrent(false, expected, expected))
        assertEquals(
            false,
            SmartScanPlan.isAutomaticScanCurrent(
                true,
                expected,
                expected + (SmartScanPhase.SEARCH_INDEX to "clip-v2")
            )
        )
        assertEquals(
            false,
            SmartScanPlan.isAutomaticScanCurrent(
                true,
                expected,
                mapOf(SmartScanPhase.METADATA to "metadata-v1")
            )
        )
    }

    @Test
    fun phaseCheckpointMustBelongToTheCurrentSourceSnapshot() {
        assertEquals(
            true,
            SmartScanPlan.isPhaseCheckpointCurrent("v2", "v2", "source-2", "source-2")
        )
        assertEquals(
            false,
            SmartScanPlan.isPhaseCheckpointCurrent("v2", "v2", "source-2", "source-1")
        )
        assertEquals(
            false,
            SmartScanPlan.isPhaseCheckpointCurrent("v2", "v1", "source-2", "source-2")
        )
        assertEquals(
            false,
            SmartScanPlan.isPhaseCheckpointCurrent("v2", "v2", null, "source-2")
        )
    }

    @Test
    fun incrementalSkipsCurrentItemsButFullRefreshProcessesThem() {
        assertEquals(false, SmartScanPlan.shouldProcess(fullRefresh = false, isCurrent = true))
        assertEquals(true, SmartScanPlan.shouldProcess(fullRefresh = false, isCurrent = false))
        assertEquals(true, SmartScanPlan.shouldProcess(fullRefresh = true, isCurrent = true))
    }

    @Test
    fun featureBackoffIsPreservedForUnchangedInput() {
        val state = MediaFeatureStateEntity(
            mediaId = 7L,
            feature = MediaFeature.SEARCH_EMBEDDING,
            status = MediaFeatureStatus.FAILED,
            sourceRevision = "source",
            resultRevision = "model",
            attemptCount = 3,
            updatedAt = 10L,
            nextRetryAt = 1_000L,
            lastErrorCode = "failed"
        )

        val deferred = prepareFeatureWork(
            state,
            7L,
            MediaFeature.SEARCH_EMBEDDING,
            "source",
            "model",
            fullRefresh = false,
            now = 999L
        )
        val eligible = prepareFeatureWork(
            state,
            7L,
            MediaFeature.SEARCH_EMBEDDING,
            "source",
            "model",
            fullRefresh = false,
            now = 1_000L
        )

        assertEquals(false, deferred.shouldProcess)
        assertEquals(null, deferred.stateToPersist)
        assertEquals(true, eligible.shouldProcess)
        assertEquals(null, eligible.stateToPersist)
    }

    @Test
    fun successfulFaceScanWithNoRowsIsCurrent() {
        val state = MediaFeatureStateEntity(
            mediaId = 7L,
            feature = MediaFeature.FACE_DETECTION,
            status = MediaFeatureStatus.SUCCEEDED,
            sourceRevision = "source",
            resultRevision = "face-v2",
            updatedAt = 10L
        )

        assertEquals(
            true,
            isCurrentFaceDetection(state, "source", "face-v2", timestamp = 100L, headers = emptyList())
        )
        assertEquals(
            false,
            isCurrentFaceDetection(state, "changed", "face-v2", timestamp = 100L, headers = emptyList())
        )
        assertEquals(
            false,
            isCurrentFaceDetection(state, "source", "face-v3", timestamp = 100L, headers = emptyList())
        )
        assertEquals(
            false,
            isCurrentFaceDetection(
                state.copy(status = MediaFeatureStatus.PENDING),
                "source",
                "face-v2",
                timestamp = 100L,
                headers = emptyList()
            )
        )
    }

    @Test
    fun changedInputResetsFailedFeatureWithoutOverwritingActiveLease() {
        val failed = MediaFeatureStateEntity(
            mediaId = 7L,
            feature = MediaFeature.METADATA,
            status = MediaFeatureStatus.FAILED,
            sourceRevision = "old",
            resultRevision = "metadata-v1",
            attemptCount = 3,
            updatedAt = 10L,
            nextRetryAt = 10_000L,
            lastErrorCode = "failed"
        )
        val active = failed.copy(
            status = MediaFeatureStatus.PROCESSING,
            leaseOwner = "owner",
            leaseExpiresAt = 2_000L
        )

        val changed = prepareFeatureWork(
            failed,
            7L,
            MediaFeature.METADATA,
            "new",
            "metadata-v1",
            fullRefresh = false,
            now = 1_000L
        )
        val leased = prepareFeatureWork(
            active,
            7L,
            MediaFeature.METADATA,
            "new",
            "metadata-v1",
            fullRefresh = false,
            now = 1_000L
        )

        assertEquals(true, changed.shouldProcess)
        assertEquals(MediaFeatureStatus.PENDING, changed.stateToPersist?.status)
        assertEquals("new", changed.stateToPersist?.sourceRevision)
        assertEquals(0, changed.stateToPersist?.attemptCount)
        assertEquals(null, changed.stateToPersist?.nextRetryAt)
        assertEquals(false, leased.shouldProcess)
        assertEquals(null, leased.stateToPersist)
    }

    @Test
    fun progressAggregatesAcrossPhases() {
        val result = SmartScanPlan.aggregate(
            listOf(
                SmartScanProgress(10, 10, 8, 1, 1),
                SmartScanProgress(20, 5, 4, 0, 1)
            )
        )

        assertEquals(SmartScanProgress(30, 15, 12, 1, 2), result)
        assertEquals(50, result.percent)
    }

    @Test
    fun overallProgressWeightsEachStageEqually() {
        val phases = listOf(
            SmartScanPhaseEntity(
                runId = "run",
                phase = SmartScanPhase.SOURCE_SYNC,
                status = SmartScanStatus.SUCCEEDED,
                updatedAt = 1L,
                totalMedia = 10_000,
                processedMedia = 10_000,
                succeededMedia = 10_000
            ),
            SmartScanPhaseEntity(
                runId = "run",
                phase = SmartScanPhase.METADATA,
                status = SmartScanStatus.RUNNING,
                updatedAt = 2L,
                totalMedia = 100,
                processedMedia = 25,
                succeededMedia = 25
            ),
            SmartScanPhaseEntity(
                runId = "run",
                phase = SmartScanPhase.SEARCH_INDEX,
                status = SmartScanStatus.QUEUED,
                updatedAt = 3L
            )
        )

        assertEquals(0.4167f, SmartScanPlan.overallProgress(phases), 0.0001f)
    }

    @Test
    fun terminalStageCountsAsCompleteEvenWhenBlocked() {
        val phases = listOf(
            SmartScanPhaseEntity(
                runId = "run",
                phase = SmartScanPhase.SOURCE_SYNC,
                status = SmartScanStatus.SUCCEEDED,
                updatedAt = 1L
            ),
            SmartScanPhaseEntity(
                runId = "run",
                phase = SmartScanPhase.SEARCH_INDEX,
                status = SmartScanStatus.BLOCKED,
                updatedAt = 2L
            )
        )

        assertEquals(1f, SmartScanPlan.overallProgress(phases), 0f)
    }

    @Test
    fun etaUsesCurrentStageThroughput() {
        assertEquals(
            30_000L,
            SmartScanPlan.estimatedRemainingMillis(
                total = 100,
                processed = 25,
                startedAt = 10_000L,
                now = 20_000L
            )
        )
        assertEquals(null, SmartScanPlan.estimatedRemainingMillis(100, 0, 10_000L, 20_000L))
    }

    @Test
    fun etaIgnoresStagesWithoutALiveLease() {
        val base = SmartScanPhaseEntity(
            runId = "run",
            phase = SmartScanPhase.SEARCH_INDEX,
            status = SmartScanStatus.RUNNING,
            startedAt = 10_000L,
            updatedAt = 20_000L,
            leaseExpiresAt = 25_000L,
            totalMedia = 100,
            processedMedia = 25
        )

        assertEquals(null, SmartScanPlan.estimatedRemainingMillis(base.copy(status = SmartScanStatus.QUEUED), now = 20_000L))
        assertEquals(null, SmartScanPlan.estimatedRemainingMillis(base.copy(leaseExpiresAt = 20_000L), now = 20_000L))
        assertEquals(null, SmartScanPlan.estimatedRemainingMillis(base.copy(leaseExpiresAt = 19_999L), now = 20_000L))
        assertEquals(null, SmartScanPlan.estimatedRemainingMillis(base.copy(leaseExpiresAt = null), now = 20_000L))
        assertEquals(
            SmartScanPlan.estimatedRemainingMillis(100, 25, 10_000L, 20_000L),
            SmartScanPlan.estimatedRemainingMillis(base, now = 20_000L)
        )
    }

    @Test
    fun largeLibrariesRequireForegroundProcessing() {
        assertEquals(false, SmartScanPlan.requiresForeground(1_000))
        assertEquals(true, SmartScanPlan.requiresForeground(1_001))
    }

    @Test
    fun sourceFingerprintIsStableAndDetectsAnyCloudRevisionChange() {
        val revisions = listOf("id-1:100:image/jpeg:path-a", "id-2:200:image/png:path-b")

        assertEquals(smartSourceFingerprint(revisions), smartSourceFingerprint(revisions.reversed()))
        assertEquals(
            false,
            smartSourceFingerprint(revisions) == smartSourceFingerprint(revisions.dropLast(1) + "id-2:201:image/png:path-b")
        )
    }

    @Test
    fun sourceSnapshotIncludesCloudIdentity() {
        val first = CloudMediaEntity(
            remoteId = "asset-a",
            providerType = ProviderType.IMMICH,
            serverConfigId = 1L,
            path = "same.jpg",
            mimeType = "image/jpeg",
            timestamp = 1_000L,
            size = 100L
        )
        val second = CloudMediaEntity(
            remoteId = "asset-b",
            providerType = ProviderType.IMMICH,
            serverConfigId = 1L,
            path = "same.jpg",
            mimeType = "image/jpeg",
            timestamp = 1_000L,
            size = 100L
        )

        assertEquals(false, smartSourceSnapshot("1/v", emptyList(), listOf(first)) ==
            smartSourceSnapshot("1/v", emptyList(), listOf(second)))
    }

    @Test
    fun binaryFloatVectorsRoundTripExactly() {
        val values = floatArrayOf(-1f, 0f, 0.25f, Float.MAX_VALUE)

        assertEquals(true, FloatVectorCodec.decode(FloatVectorCodec.encode(values)).contentEquals(values))
    }

    @Test
    fun validExistingSearchEmbeddingCanBeAdopted() {
        val embedding = ImageEmbedding(
            id = 7L,
            date = 100L,
            embedding = FloatArray(768) { 1f / sqrt(768f) }
        )

        assertEquals(true, canAdoptExistingSearchEmbedding(embedding, 100L, "eg2-v1", 768))
        assertEquals(false, canAdoptExistingSearchEmbedding(embedding, 101L, "eg2-v1", 768))
        assertEquals(true, canAdoptExistingSearchEmbedding(embedding.copy(resultRevision = "eg2-v1"), 100L, "eg2-v1", 768))
        assertEquals(false, canAdoptExistingSearchEmbedding(embedding.copy(resultRevision = "clip-v2"), 100L, "eg2-v1", 768))
    }

    @Test
    fun adoptionIsScopedToTheActiveEnginesDimension() {
        // Both engines' rows are dimension-valid in the table — adoption only succeeds
        // for rows matching the dimension of the engine driving the scan.
        val clipEmbedding = ImageEmbedding(
            id = 7L,
            date = 100L,
            embedding = FloatArray(512) { 1f / sqrt(512f) },
            resultRevision = "clip-v2"
        )
        val eg2Embedding = ImageEmbedding(
            id = 8L,
            date = 100L,
            embedding = FloatArray(768) { 1f / sqrt(768f) },
            resultRevision = "eg2-v1"
        )

        // CLIP rows are adoptable while CLIP is active, never under the 768-d EG2 check.
        assertEquals(true, canAdoptExistingSearchEmbedding(clipEmbedding, 100L, "clip-v2", 512))
        assertEquals(false, canAdoptExistingSearchEmbedding(clipEmbedding, 100L, "clip-v2", 768))
        assertEquals(true, canAdoptExistingSearchEmbedding(eg2Embedding, 100L, "eg2-v1", 768))
        assertEquals(false, canAdoptExistingSearchEmbedding(eg2Embedding, 100L, "eg2-v1", 512))
    }

    @Test
    fun invalidExistingSearchEmbeddingMustBeRebuilt() {
        assertEquals(
            false,
            canAdoptExistingSearchEmbedding(ImageEmbedding(1L, 1L, floatArrayOf()), 1L, "clip-v2", 512)
        )
        assertEquals(
            false,
            canAdoptExistingSearchEmbedding(ImageEmbedding(1L, 1L, floatArrayOf(Float.NaN)), 1L, "clip-v2", 512)
        )
        assertEquals(
            false,
            canAdoptExistingSearchEmbedding(ImageEmbedding(1L, 1L, floatArrayOf(0f, 0f)), 1L, "clip-v2", 512)
        )
        assertEquals(
            false,
            canAdoptExistingSearchEmbedding(ImageEmbedding(1L, 1L, floatArrayOf(0.6f, 0.8f)), 1L, "clip-v2", 512)
        )
    }

    @Test
    fun validExistingCategoryResultsCanBeAdopted() {
        val mappings = listOf(MediaCategory(mediaId = 7L, categoryId = 2L, similarityScore = 0.8f))

        assertEquals(true, canAdoptExistingCategoryResults(mappings, setOf(7L), "categories-v2"))
        assertEquals(false, canAdoptExistingCategoryResults(mappings, emptySet(), "categories-v2"))
        assertEquals(false, canAdoptExistingCategoryResults(emptyList(), setOf(7L), "categories-v2"))
        assertEquals(
            false,
            canAdoptExistingCategoryResults(
                mappings.map { it.copy(resultRevision = "categories-v1") },
                setOf(7L),
                "categories-v2"
            )
        )
    }

    @Test
    fun categoryResultsForADifferentSourceAreNotAdopted() {
        val mappings = listOf(
            MediaCategory(
                mediaId = 7L,
                categoryId = 2L,
                similarityScore = 0.8f,
                resultRevision = "categories-v2"
            )
        )

        assertEquals(
            false,
            shouldAdoptExistingCategoryResults(
                fullRefresh = false,
                storedSourceRevision = "embeddings:1:old-terms:0.2:",
                source = "embeddings:1:beaches:0.2:",
                mappings = mappings,
                validMediaIds = setOf(7L, 8L),
                revision = "categories-v2"
            )
        )
        assertEquals(
            false,
            shouldAdoptExistingCategoryResults(
                fullRefresh = false,
                storedSourceRevision = null,
                source = "embeddings:1:beaches:0.2:",
                mappings = mappings,
                validMediaIds = setOf(7L),
                revision = "categories-v2"
            )
        )
        assertEquals(
            false,
            shouldAdoptExistingCategoryResults(
                fullRefresh = true,
                storedSourceRevision = "embeddings:1:beaches:0.2:",
                source = "embeddings:1:beaches:0.2:",
                mappings = mappings,
                validMediaIds = setOf(7L),
                revision = "categories-v2"
            )
        )
        assertEquals(
            true,
            shouldAdoptExistingCategoryResults(
                fullRefresh = false,
                storedSourceRevision = "embeddings:1:beaches:0.2:",
                source = "embeddings:1:beaches:0.2:",
                mappings = mappings,
                validMediaIds = setOf(7L),
                revision = "categories-v2"
            )
        )
    }

    @Test
    fun validExistingFaceResultsCanBeAdopted() {
        fun embeddingBytes(dimension: Int) = ByteBuffer.allocate(dimension * Float.SIZE_BYTES).apply {
            repeat(dimension) { putFloat(1f / sqrt(dimension.toFloat())) }
        }.array()
        val faceBytes = embeddingBytes(FaceModel.DEFAULT.embeddingDimension)
        val face = DetectedFaceEntity(
            mediaId = 7L,
            embedding = faceBytes,
            left = 0.1f,
            top = 0.1f,
            right = 0.8f,
            bottom = 0.8f,
            confidence = 0.9f,
            timestamp = 100L
        )
        val ambiguousNoFaceMarker = DetectedFaceEntity(mediaId = 7L, timestamp = 100L)

        assertEquals(true, canAdoptExistingFaceResults(listOf(face), 100L, "face-v2"))
        assertEquals(false, canAdoptExistingFaceResults(listOf(ambiguousNoFaceMarker), 100L, "face-v2"))
        assertEquals(false, canAdoptExistingFaceResults(listOf(face), 101L, "face-v2"))
        assertEquals(false, canAdoptExistingFaceResults(emptyList(), 100L, "face-v2"))
        assertEquals(
            false,
            canAdoptExistingFaceResults(listOf(face.copy(embedding = embeddingBytes(512))), 100L, "face-v2")
        )
        assertEquals(
            false,
            canAdoptExistingFaceResults(
                listOf(face.copy(resultRevision = "face-v1")),
                100L,
                "face-v2"
            )
        )
    }

    @Test
    fun invalidExistingFaceResultsMustBeRebuilt() {
        assertEquals(
            false,
            canAdoptExistingFaceResults(
                listOf(
                    DetectedFaceEntity(
                        mediaId = 7L,
                        left = Float.NaN,
                        timestamp = 100L
                    )
                ),
                100L,
                "face-v2"
            )
        )
    }

    @Test
    fun ignoredTimelineAlbumsAreExcludedFromSmartFeaturesUnlessEnabled() {
        val media = listOf(1L, 2L)

        assertEquals(
            listOf(1L),
            smartFeatureMediaPool(
                media,
                includeIgnoredAlbums = false,
                isIgnored = { it == 2L },
                isLocked = { false }
            )
        )
        assertEquals(
            media,
            smartFeatureMediaPool(
                media,
                includeIgnoredAlbums = true,
                isIgnored = { it == 2L },
                isLocked = { false }
            )
        )
    }

    @Test
    fun lockedAlbumsAreAlwaysExcludedFromSmartFeatures() {
        assertEquals(
            listOf(1L),
            smartFeatureMediaPool(
                listOf(1L, 2L),
                includeIgnoredAlbums = true,
                isIgnored = { false },
                isLocked = { it == 2L }
            )
        )
    }

    @Test
    fun featureForMapsEachPhaseToItsFeature() {
        assertEquals(SmartScanFeature.METADATA, SmartScanPlan.featureFor(SmartScanPhase.METADATA))
        assertEquals(SmartScanFeature.EMBEDDINGS, SmartScanPlan.featureFor(SmartScanPhase.SEARCH_INDEX))
        assertEquals(
            SmartScanFeature.CATEGORIES,
            SmartScanPlan.featureFor(SmartScanPhase.CATEGORY_CLASSIFICATION)
        )
        assertEquals(SmartScanFeature.PERSONS, SmartScanPlan.featureFor(SmartScanPhase.FACE_INDEX))
        assertEquals(SmartScanFeature.PERSONS, SmartScanPlan.featureFor(SmartScanPhase.FACE_CLUSTER))
        assertEquals(SmartScanFeature.TEXT, SmartScanPlan.featureFor(SmartScanPhase.OCR_INDEX))
        assertEquals(null, SmartScanPlan.featureFor(SmartScanPhase.SOURCE_SYNC))
    }

    @Test
    fun wholeLibraryRefreshForcesEveryPhase() {
        SmartScanPhase.entries.forEach { phase ->
            assertTrue(
                "expected full refresh for ${phase.name}",
                SmartScanPlan.isPhaseFullRefresh(fullRefresh = true, fullRefreshFeatures = 0, phase = phase)
            )
        }
    }

    @Test
    fun scopedRefreshForcesOnlyTheNamedFeaturesPhases() {
        val categories = SmartScanFeature.CATEGORIES.bit

        assertTrue(SmartScanPlan.isPhaseFullRefresh(false, categories, SmartScanPhase.CATEGORY_CLASSIFICATION))
        assertTrue(SmartScanPlan.isPhaseFullRefresh(false, categories, SmartScanPhase.SOURCE_SYNC))
        // The mask is not dependency-expanded: Categories alone leaves Search embeddings incremental.
        assertFalse(SmartScanPlan.isPhaseFullRefresh(false, categories, SmartScanPhase.SEARCH_INDEX))
        assertFalse(SmartScanPlan.isPhaseFullRefresh(false, categories, SmartScanPhase.METADATA))
        assertFalse(SmartScanPlan.isPhaseFullRefresh(false, categories, SmartScanPhase.FACE_INDEX))
        assertFalse(SmartScanPlan.isPhaseFullRefresh(false, categories, SmartScanPhase.OCR_INDEX))
    }

    @Test
    fun personsRefreshForcesBothFacePhases() {
        val persons = SmartScanFeature.PERSONS.bit

        assertTrue(SmartScanPlan.isPhaseFullRefresh(false, persons, SmartScanPhase.FACE_INDEX))
        assertTrue(SmartScanPlan.isPhaseFullRefresh(false, persons, SmartScanPhase.FACE_CLUSTER))
        assertTrue(SmartScanPlan.isPhaseFullRefresh(false, persons, SmartScanPhase.SOURCE_SYNC))
        assertFalse(SmartScanPlan.isPhaseFullRefresh(false, persons, SmartScanPhase.METADATA))
        assertFalse(SmartScanPlan.isPhaseFullRefresh(false, persons, SmartScanPhase.SEARCH_INDEX))
        assertFalse(SmartScanPlan.isPhaseFullRefresh(false, persons, SmartScanPhase.CATEGORY_CLASSIFICATION))
        assertFalse(SmartScanPlan.isPhaseFullRefresh(false, persons, SmartScanPhase.OCR_INDEX))
    }

    @Test
    fun emptyMaskAndNoFullRefreshForcesNothing() {
        SmartScanPhase.entries.forEach { phase ->
            assertFalse(
                "expected incremental for ${phase.name}",
                SmartScanPlan.isPhaseFullRefresh(fullRefresh = false, fullRefreshFeatures = 0, phase = phase)
            )
        }
    }

    @Test
    fun runScopedFullRefreshReadsEntityFlags() {
        val run = SmartScanRunEntity(
            runId = "run",
            trigger = SmartScanTrigger.MANUAL,
            requestedFeatures = SmartScanFeature.CATEGORIES.bit or SmartScanFeature.EMBEDDINGS.bit,
            fullRefreshFeatures = SmartScanFeature.CATEGORIES.bit,
            requestedAt = 1L
        )

        assertTrue(SmartScanPlan.isPhaseFullRefresh(run, SmartScanPhase.CATEGORY_CLASSIFICATION))
        assertTrue(SmartScanPlan.isPhaseFullRefresh(run, SmartScanPhase.SOURCE_SYNC))
        assertFalse(SmartScanPlan.isPhaseFullRefresh(run, SmartScanPhase.SEARCH_INDEX))
        assertFalse(SmartScanPlan.isPhaseFullRefresh(run, SmartScanPhase.METADATA))
    }

    @Test
    fun terminalStatusPreservesPartialBlockedAndFailedMeaning() {
        assertEquals(
            SmartScanStatus.SUCCEEDED,
            SmartScanPlan.terminalStatus(listOf(SmartScanStatus.SUCCEEDED, SmartScanStatus.SUCCEEDED))
        )
        assertEquals(
            SmartScanStatus.BLOCKED,
            SmartScanPlan.terminalStatus(listOf(SmartScanStatus.BLOCKED))
        )
        assertEquals(
            SmartScanStatus.FAILED,
            SmartScanPlan.terminalStatus(listOf(SmartScanStatus.FAILED))
        )
        assertEquals(
            SmartScanStatus.PARTIAL,
            SmartScanPlan.terminalStatus(listOf(SmartScanStatus.SUCCEEDED, SmartScanStatus.BLOCKED))
        )
        assertEquals(
            SmartScanStatus.PARTIAL,
            SmartScanPlan.terminalStatus(listOf(SmartScanStatus.SUCCEEDED, SmartScanStatus.FAILED))
        )
    }
}
