/*
 * SPDX-FileCopyrightText: 2023-2026 IacobIacob01
 * SPDX-License-Identifier: Apache-2.0
 */

package com.dot.gallery.core.smart

import android.content.Context
import com.dot.gallery.core.work.isFinished
import com.dot.gallery.core.work.workDataJson
import dev.brewkits.kmpworkmanager.background.domain.BackgroundTaskScheduler
import dev.brewkits.kmpworkmanager.background.domain.Constraints
import dev.brewkits.kmpworkmanager.background.domain.ExistingPolicy
import dev.brewkits.kmpworkmanager.background.domain.SystemConstraint
import dev.brewkits.kmpworkmanager.background.domain.TaskState
import dev.brewkits.kmpworkmanager.background.domain.TaskTrigger
import com.dot.gallery.data.InternalDatabase
import com.dot.gallery.data.dao.SmartScanDao
import com.dot.gallery.data.entity.SmartScanFeature
import com.dot.gallery.data.entity.SmartScanPhase
import com.dot.gallery.data.entity.SmartScanPhaseEntity
import com.dot.gallery.data.entity.SmartScanRunEntity
import com.dot.gallery.data.dao.SmartScanScheduleResult
import com.dot.gallery.data.entity.SmartScanStatus
import com.dot.gallery.data.entity.SmartScanTrigger
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.UUID
import me.tatarka.inject.annotations.Inject
import com.dot.gallery.core.injection.Singleton
import com.dot.gallery.core.workers.SmartScanWorker
import com.dot.gallery.core.presentation.util.mediaStoreVersion
import com.dot.gallery.core.Settings
import com.dot.gallery.core.logging.printInfo
import com.dot.gallery.core.logging.printWarn


/**
 * [chargingOnly] is the "Scan only while charging" setting: with it off, background heavy phases
 * still wait for a battery that is not low, but no longer for the charger.
 */
internal fun smartScanConstraintsFor(
    phases: Collection<SmartScanPhase>,
    userVisible: Boolean,
    chargingOnly: Boolean = true,
): Constraints =
    Constraints(
        // Low storage disallowed by default — ALLOW_LOW_STORAGE is the opt-out.
        systemConstraints = if (userVisible) emptySet()
            else setOf(SystemConstraint.REQUIRE_BATTERY_NOT_LOW),
        requiresCharging = chargingOnly && !userVisible && phases.any(SMART_SCAN_HEAVY_PHASES::contains),
        // User-visible runs execute in the foreground service so a manual scan
        // isn't suspended when the app backgrounds.
        isHeavyTask = userVisible,
    )

private val SMART_SCAN_HEAVY_PHASES = setOf(
    SmartScanPhase.SEARCH_INDEX,
    SmartScanPhase.CATEGORY_CLASSIFICATION,
    SmartScanPhase.FACE_INDEX,
    SmartScanPhase.OCR_INDEX
)

/**
 * A manual request must start the scan now: an existing task still `Enqueued` —
 * sitting in WorkManager retry-backoff or waiting on constraints — is alive for
 * the scheduler but invisible to the user, so it is replaced instead of letting
 * the request be swallowed by the unchanged schedule.
 */
internal fun shouldKickDeferredTask(trigger: SmartScanTrigger, state: TaskState): Boolean =
    trigger == SmartScanTrigger.MANUAL && state is TaskState.Enqueued

internal enum class SmartScanResume { KEEP, RECOVER, DEMOTE }

/**
 * A user-visible run only stays foreground in the process that requested it: after a restart the
 * inherited task would otherwise come back as a heavy, unconstrained foreground job.
 */
internal fun smartScanResumeAction(
    userVisible: Boolean,
    requestedThisProcess: Boolean,
    state: TaskState?,
): SmartScanResume = when {
    userVisible && !requestedThisProcess -> SmartScanResume.DEMOTE
    state != null && !state.isFinished -> SmartScanResume.KEEP
    else -> SmartScanResume.RECOVER
}

internal fun runsInForeground(userVisible: Boolean, requestedThisProcess: Boolean): Boolean =
    userVisible && requestedThisProcess

@Singleton
class SmartScanSchedulerImpl @Inject constructor(
    private val scheduler: BackgroundTaskScheduler,
    private val dao: SmartScanDao,
    private val database: InternalDatabase,
    private val processors: () -> SmartScanProcessorRegistry,
    private val appContext: Context
) : SmartScanScheduler {
    private val schedulingMutex = Mutex()
    private val userVisibleThisProcess = mutableSetOf<String>()

    override suspend fun automatic(features: Int): SmartScanScheduleResult =
        schedule(features, SmartScanTrigger.AUTOMATIC, userVisible = false, fullRefresh = false)

    override suspend fun automaticIfNeeded(features: Int): SmartScanScheduleResult? = schedulingMutex.withLock {
        val expanded = SmartScanPlan.expandedFeatures(features)
        val phases = SmartScanPlan.phasesFor(expanded)
        val featurePhases = phases.filterNot { it == SmartScanPhase.SOURCE_SYNC }
        val registry = processors()
        val expectedRevisions = featurePhases.associateWith { registry.processorFor(it).revision }
        val latestSourcePhase = dao.getLatestSuccessfulPhase(SmartScanPhase.SOURCE_SYNC)
        val currentSourceSnapshot = latestSourcePhase?.let { dao.getRun(it.runId)?.sourceSnapshot }
        val latestRevisions = buildMap {
            featurePhases.forEach { phase ->
                val latest = dao.getLatestCurrentPhase(phase)
                val latestRevision = latest?.processorRevision
                val phaseSourceSnapshot = latest?.let { dao.getRun(it.runId)?.sourceSnapshot }
                if (SmartScanPlan.isPhaseCheckpointCurrent(
                        expectedRevisions.getValue(phase),
                        latestRevision,
                        currentSourceSnapshot,
                        phaseSourceSnapshot
                    )
                ) {
                    put(phase, requireNotNull(latestRevision))
                }
            }
        }
        val mediaVersion = appContext.mediaStoreVersion
        val latestSourceSnapshot = coroutineScope {
            val media = async { database.getMediaDao().getMedia() }
            val cloud = async { database.getCloudMediaDao().getAllCachedAsync() }
            smartSourceSnapshot(mediaVersion, media.await(), cloud.await())
        }
        val mediaCurrent = database.getMediaDao().isMediaVersionUpToDate(mediaVersion) &&
            latestSourcePhase?.processorRevision == registry.processorFor(SmartScanPhase.SOURCE_SYNC).revision &&
            currentSourceSnapshot == latestSourceSnapshot
        if (SmartScanPlan.isAutomaticScanCurrent(mediaCurrent, expectedRevisions, latestRevisions)) null
        else scheduleLocked(expanded, SmartScanTrigger.AUTOMATIC, userVisible = false, fullRefresh = false)
    }

    override suspend fun manual(features: Int): SmartScanScheduleResult =
        schedule(features, SmartScanTrigger.MANUAL, userVisible = true, fullRefresh = false)

    override suspend fun all(userVisible: Boolean): SmartScanScheduleResult = schedule(
        features = SmartScanFeature.ALL_MASK,
        trigger = if (userVisible) SmartScanTrigger.MANUAL else SmartScanTrigger.AUTOMATIC,
        userVisible = userVisible,
        fullRefresh = false
    )

    override suspend fun fullRefresh(features: Int): SmartScanScheduleResult {
        require(features and SmartScanFeature.ALL_MASK != 0) { "At least one Smart Scan feature is required" }
        require(features and SmartScanFeature.ALL_MASK.inv() == 0) { "Unknown Smart Scan feature bits" }
        return schedule(
            features = features,
            trigger = SmartScanTrigger.MANUAL,
            userVisible = true,
            fullRefresh = features == SmartScanFeature.ALL_MASK,
            fullRefreshFeatures = features
        )
    }

    /**
     * Run only the grouping phase over already-indexed faces — no media re-scan.
     * The run still reports the PERSONS feature so the dispatcher's branch plan
     * accepts FACE_CLUSTER; every other planned phase is simply absent from the
     * run's phase rows and is skipped.
     */
    override suspend fun regroupFaces(): SmartScanScheduleResult = schedulingMutex.withLock {
        scheduleLocked(
            features = SmartScanFeature.PERSONS.bit,
            trigger = SmartScanTrigger.MANUAL,
            userVisible = true,
            fullRefresh = false,
            onlyPhases = setOf(SmartScanPhase.FACE_CLUSTER)
        )
    }

    override suspend fun resumeActiveRun(): Boolean = schedulingMutex.withLock {
        val run = dao.getActiveRun() ?: return@withLock false
        val state = run.workId?.let { scheduler.observeTaskState(it).first() }
        val now = System.currentTimeMillis()
        when (smartScanResumeAction(run.userVisible, run.runId in userVisibleThisProcess, state)) {
            SmartScanResume.KEEP -> return@withLock true
            SmartScanResume.RECOVER -> {
                if (!dao.prepareRunRecovery(run.runId, UUID.randomUUID().toString(), now)) return@withLock false
            }
            SmartScanResume.DEMOTE -> {
                // A live worker releases its own leases when it is cancelled below.
                if (state !is TaskState.Running &&
                    !dao.prepareRunRecovery(run.runId, UUID.randomUUID().toString(), now)
                ) {
                    return@withLock false
                }
                dao.demoteRunToBackground(run.runId, now)
                run.workId?.takeIf { state != null && !state.isFinished }?.let { value ->
                    runCatching { scheduler.cancel(value) }
                        .onFailure { printWarn("smart.scan", "cancelling inherited task ${value.take(8)} failed: $it") }
                }
                printInfo("smart.scan", "run ${run.runId.take(8)} continues in the background after a restart")
            }
        }
        return@withLock enqueueRunLocked(run.runId, replace = true)
    }

    override suspend fun retryFailed(runId: String?): SmartScanScheduleResult? {
        val failed = if (runId != null) dao.getRun(runId) else dao.getLatestRetryableRun()
        failed ?: return null
        if (failed.status !in RETRYABLE_STATUSES) return null
        return schedule(
            features = failed.requestedFeatures,
            trigger = SmartScanTrigger.RECOVERY,
            userVisible = failed.userVisible,
            fullRefresh = failed.fullRefresh,
            fullRefreshFeatures = failed.fullRefreshFeatures
        )
    }

    override suspend fun cancel(runId: String): Boolean = schedulingMutex.withLock {
        dao.cancelRun(runId, System.currentTimeMillis()) ?: return@withLock false
        scheduler.cancelByTag(SmartScanWorker.runTag(runId))
        true
    }

    private suspend fun schedule(
        features: Int,
        trigger: SmartScanTrigger,
        userVisible: Boolean,
        fullRefresh: Boolean,
        fullRefreshFeatures: Int = 0
    ): SmartScanScheduleResult = schedulingMutex.withLock {
        scheduleLocked(features, trigger, userVisible, fullRefresh, fullRefreshFeatures = fullRefreshFeatures)
    }

    private suspend fun scheduleLocked(
        features: Int,
        trigger: SmartScanTrigger,
        userVisible: Boolean,
        fullRefresh: Boolean,
        fullRefreshFeatures: Int = 0,
        onlyPhases: Set<SmartScanPhase>? = null
    ): SmartScanScheduleResult {
        require(features and SmartScanFeature.ALL_MASK != 0) { "At least one Smart Scan feature is required" }
        require(features and SmartScanFeature.ALL_MASK.inv() == 0) { "Unknown Smart Scan feature bits" }

        val expanded = SmartScanPlan.expandedFeatures(features)
        val plannedPhases = SmartScanPlan.phasesFor(expanded)
            .filter { onlyPhases == null || it in onlyPhases }
        val previousActiveWorkId = dao.getActiveRun()?.workId
        val now = System.currentTimeMillis()
        val runId = UUID.randomUUID().toString()
        val work = workRequest(runId, plannedPhases, userVisible)
        val run = SmartScanRunEntity(
            runId = runId,
            trigger = trigger,
            requestedFeatures = expanded,
            userVisible = userVisible,
            fullRefresh = fullRefresh,
            fullRefreshFeatures = fullRefreshFeatures,
            workId = work.id,
            requestedAt = now,
            updatedAt = now
        )
        val phases = plannedPhases.map { phase ->
            SmartScanPhaseEntity(runId = runId, phase = phase, updatedAt = now)
        }
        val scheduled = dao.coalesceOrCreate(run, phases)
        if (userVisible) userVisibleThisProcess += scheduled.runId
        val scheduledWorkId = requireNotNull(scheduled.workId)
        val existingState = scheduler.observeTaskState(scheduledWorkId).first()
        val kickDeferred = shouldKickDeferredTask(trigger, existingState)
        if (existingState != TaskState.Unknown && !existingState.isFinished && !kickDeferred) return scheduled
        if (kickDeferred) {
            printInfo(
                "smart.scan",
                "manual request replaces deferred task ${scheduledWorkId.take(8)} for run ${scheduled.runId.take(8)}"
            )
        }
        val scheduledRun = requireNotNull(dao.getRun(scheduled.runId))
        val actualWorkId = if (existingState.isFinished && existingState != TaskState.Unknown)
            UUID.randomUUID().toString() else scheduledWorkId
        if (actualWorkId != scheduledWorkId) {
            dao.attachWork(scheduled.runId, actualWorkId, System.currentTimeMillis())
        }
        val actualWork = if (scheduled.runId == runId && actualWorkId == work.id) {
            work
        } else {
            val requestedThisProcess = scheduled.runId in userVisibleThisProcess
            if (scheduledRun.userVisible && !requestedThisProcess) {
                dao.demoteRunToBackground(scheduled.runId, System.currentTimeMillis())
            }
            workRequest(
                scheduled.runId,
                SmartScanPlan.phasesFor(scheduledRun.requestedFeatures),
                runsInForeground(scheduledRun.userVisible, requestedThisProcess),
                actualWorkId
            )
        }
        val promoted = scheduled.runId != runId && actualWorkId == work.id
        if (promoted) {
            previousActiveWorkId?.let { value ->
                runCatching { scheduler.cancel(value) }
            }
        }
        scheduler.enqueue(
            id = actualWork.id,
            trigger = actualWork.trigger,
            workerClassName = SmartScanWorker.WORKER_NAME,
            constraints = actualWork.constraints,
            inputJson = actualWork.inputJson,
            policy = if (promoted || kickDeferred) ExistingPolicy.REPLACE else ExistingPolicy.KEEP,
            tags = actualWork.tags,
        )
        return scheduled
    }

    private suspend fun enqueueRunLocked(runId: String, replace: Boolean): Boolean {
        val run = dao.getRun(runId) ?: return false
        val work = workRequest(
            runId,
            SmartScanPlan.phasesFor(run.requestedFeatures),
            runsInForeground(run.userVisible, runId in userVisibleThisProcess)
        )
        if (dao.attachWork(runId, work.id, System.currentTimeMillis()) != 1) return false
        scheduler.enqueue(
            id = work.id,
            trigger = work.trigger,
            workerClassName = SmartScanWorker.WORKER_NAME,
            constraints = work.constraints,
            inputJson = work.inputJson,
            policy = if (replace) ExistingPolicy.REPLACE else ExistingPolicy.KEEP,
            tags = work.tags,
        )
        return true
    }

    /**
     * A pending Smart Scan task description. The task id is a random UUID string — kept
     * random (rather than `runWorkName`) so a superseded run's enqueued task can't be
     * re-observed as a live one when `attachWork` moves the run to a fresh task id.
     */
    private class ScanWork(
        val id: String,
        val inputJson: String,
        val constraints: Constraints,
        val tags: Set<String>,
    ) {
        val trigger = TaskTrigger.OneTime()
    }

    private suspend fun workRequest(
        runId: String,
        phases: Collection<SmartScanPhase>,
        userVisible: Boolean,
        id: String = UUID.randomUUID().toString()
    ): ScanWork = ScanWork(
        id = id,
        inputJson = workDataJson(SmartScanWorker.KEY_RUN_ID to runId),
        constraints = smartScanConstraintsFor(phases, userVisible, scanOnlyWhileCharging()),
        tags = setOf(SmartScanWorker.WORK_NAME, SmartScanWorker.runTag(runId)),
    )

    private suspend fun scanOnlyWhileCharging(): Boolean =
        runCatching { Settings.SmartFeatures.scanOnlyWhileCharging(appContext).first() }
            .onFailure {
                printWarn("smart.scan", "reading the charging preference failed; keeping charging-only: ${it.message}")
            }
            .getOrDefault(true)

    companion object {
        const val WORK_NAME = "smart_scan_dispatcher"
        private val RETRYABLE_STATUSES = setOf(
            SmartScanStatus.FAILED,
            SmartScanStatus.PARTIAL,
            SmartScanStatus.BLOCKED,
            SmartScanStatus.INTERRUPTED
        )
    }
}
