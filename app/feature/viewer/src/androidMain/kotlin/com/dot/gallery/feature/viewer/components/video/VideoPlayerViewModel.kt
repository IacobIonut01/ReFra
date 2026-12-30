@file:androidx.annotation.OptIn(markerClass = [androidx.media3.common.util.UnstableApi::class])

package com.dot.gallery.feature.viewer.components.video

import android.content.Context
import android.media.MediaMetadataRetriever
import android.net.Uri
import androidx.core.net.toFile
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.TrackSelectionParameters
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlaybackException
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.SeekParameters
import androidx.media3.datasource.DataSource
import androidx.media3.exoplayer.analytics.AnalyticsListener
import com.dot.gallery.core.decryption.VaultDecryptCache
import com.dot.gallery.core.decryption.VaultDecryptStore
import com.dot.gallery.core.util.HdrCapabilities
import com.dot.gallery.domain.model.SubtitleTrack
import java.util.Locale
import com.dot.gallery.domain.model.Media
import com.dot.gallery.domain.settings.SettingsKeys
import com.dot.gallery.domain.util.getUri
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.time.Duration.Companion.seconds
import com.dot.gallery.core.util.or
import com.dot.gallery.core.presentation.util.add
import com.dot.gallery.data.data_source.KeychainHolder
import com.dot.gallery.domain.util.isCloud
import com.dot.gallery.domain.util.isEncrypted
import com.dot.gallery.domain.uri.path
import com.dot.gallery.core.logging.printInfo
import com.dot.gallery.core.logging.printWarning
import com.dot.gallery.core.logging.printDebug
import com.dot.gallery.core.logging.printWarn
import com.dot.gallery.core.logging.printError


/**
 * A ViewModel that owns an ExoPlayer instance keyed by a media.id.
 * This survives configuration changes, reducing churn and preserving playback state.
 *
 * You still pass the current Media object from the Composable; if it changes (same id, new instance),
 * the ViewModel reuses the existing player unless the underlying uri actually changed.
 *
 * Persisted (process death) fields via SavedStateHandle:
 * - positionMs
 * - wasPlaying
 */
@UnstableApi
class VideoPlayerViewModel @me.tatarka.inject.annotations.Inject constructor(
    private val appContext: Context,
    @me.tatarka.inject.annotations.Assisted private val savedStateHandle: SavedStateHandle = SavedStateHandle(),
    @me.tatarka.inject.annotations.Assisted private val media: Media,
    @me.tatarka.inject.annotations.Assisted private val dataSourceFactory: DataSource.Factory,
) : ViewModel() {


    data class PlaybackState(
        val isDecrypting: Boolean = false,
        val decryptFailed: Boolean = false,
        val playbackFailure: VideoPlaybackFailure? = null,
        val ready: Boolean = false,
        val durationMs: Long = 0L,
        val positionMs: Long = 0L,
        val bufferedPercent: Int = 0,
        val frameRate: Float = 60f,
        val isPlaying: Boolean = false,
        val subtitleTracks: List<SubtitleTrack> = emptyList(),
        val videoHdr: VideoHdrInfo = VideoHdrInfo.NONE
    ) {
        val playbackFailed: Boolean get() = playbackFailure != null
    }

    private val keychainHolder = KeychainHolder(appContext)

    /** Borrowed canonical decrypted file — released in onCleared, never deleted directly. */
    private var decryptedHandle: VaultDecryptCache.Handle? = null
    private val decryptedFile: File? get() = decryptedHandle?.file
    private var initialSeekApplied = false
    private var progressJob: Job? = null
    private var loadTimeoutJob: Job? = null
    private val _manualSubtitleConfigs = mutableListOf<MediaItem.SubtitleConfiguration>()

    // Starts from the key default until the composable passes the stored value to setLoopVideos().
    private var configuredRepeatMode = videoRepeatMode(SettingsKeys.loopVideos.default)
    private var slideshowActive = false

    // Public immutable flow
    private val _state =
        MutableStateFlow(PlaybackState(isDecrypting = media.isEncrypted))
    val state: StateFlow<PlaybackState> = _state

    // Owned player — exposed as StateFlow so Compose recomposes on player recreation
    private val _playerFlow = MutableStateFlow(createExoPlayer())
    val playerFlow: StateFlow<ExoPlayer> = _playerFlow
    var player: ExoPlayer
        get() = _playerFlow.value
        set(value) { _playerFlow.value = value }

    init {
        restoreFromSavedState()
        prepareMedia()
        startProgressLoop()
    }

    @UnstableApi
    private fun createExoPlayer(): ExoPlayer {
        return ExoPlayer.Builder(appContext, ViewerRenderersFactory(appContext))
            .setMediaSourceFactory(DefaultMediaSourceFactory(dataSourceFactory))
            .build().apply {
            setSeekParameters(SeekParameters.EXACT)
            repeatMode = effectiveRepeatMode()
            // Ensure text tracks are not disabled so embedded subtitles are available
            trackSelectionParameters = trackSelectionParameters
                .buildUpon()
                .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
                .build()
            addListener(object : Player.Listener {
                override fun onPlaybackStateChanged(playbackState: Int) {
                    if (playbackState == Player.STATE_READY) {
                        markReady()
                    }
                    updateDuration(duration)
                }

                override fun onPlayerError(error: PlaybackException) {
                    val rendererError = (error as? ExoPlaybackException)
                        ?.takeIf { it.type == ExoPlaybackException.TYPE_RENDERER }
                    val formatSupport = rendererError?.rendererFormatSupport ?: C.FORMAT_HANDLED
                    val failure = classifyVideoPlaybackFailure(error.errorCode, formatSupport)
                    val message = "Video playback failed for ${media.id}: ${error.message}"
                    val ctx = mapOf(
                        "failure" to failure.name,
                        "errorCode" to error.errorCodeName,
                        "mimeType" to media.mimeType,
                        "trackMime" to rendererError?.rendererFormat?.sampleMimeType.toString(),
                        "codecs" to rendererError?.rendererFormat?.codecs.toString(),
                        "formatSupport" to formatSupport.toString(),
                    )
                    // A codec the device lacks is not an app fault, so it must not invite a bug report.
                    if (failure == VideoPlaybackFailure.UNSUPPORTED_FORMAT) {
                        printWarn("video.playback", message, ctx)
                    } else {
                        printError("video.playback", message, error, ctx)
                    }
                    failPlayback(failure)
                }

                override fun onEvents(player: Player, events: Player.Events) {
                    // Duration might update after dynamic metadata
                    updateDuration(player.duration)
                }

                override fun onIsPlayingChanged(isPlaying: Boolean) {
                    _state.update { it.copy(isPlaying = isPlaying) }
                }

                override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
                    // Keep isPlaying consistent (ExoPlayer may report false until ready)
                    if (!playWhenReady) {
                        _state.update { it.copy(isPlaying = false) }
                    }
                }

                override fun onTracksChanged(tracks: Tracks) {
                    updateSubtitleTracks(tracks)
                    updateVideoHdrInfo(tracks)
                    failIfVideoUndecodable(tracks)
                }
            })
            // Reports which decoder was actually selected for the video track — the field that
            // proves on a reporter's device whether a Dolby Vision decoder (c2.dolby.*/OMX.dolby.*)
            // or a base-layer fallback was picked.
            addAnalyticsListener(object : AnalyticsListener {
                override fun onVideoDecoderInitialized(
                    eventTime: AnalyticsListener.EventTime,
                    decoderName: String,
                    initializedTimestampMs: Long,
                    initializationDurationMs: Long
                ) {
                    if (_state.value.videoHdr.decoderName == decoderName) return
                    _state.update {
                        it.copy(videoHdr = it.videoHdr.copy(decoderName = decoderName))
                    }
                    val info = _state.value.videoHdr
                    printInfo(
                        "video.hdr",
                        "decoder=$decoderName type=${info.type} codecs=${info.codecs} " +
                            "dvPlayback=${dolbyVisionPlayback(
                                info,
                                HdrCapabilities.hasDolbyVisionDecoder(),
                                HdrCapabilities.hasDolbyVisionDisplay(appContext)
                            )}"
                    )
                }
            })
        }
    }

    /**
     * Applies the global Loop videos setting, which covers local and cloud videos alike. The
     * composable feeds it from the preference, so toggling it updates players that are already open.
     */
    fun setLoopVideos(loopVideos: Boolean) {
        val repeatMode = videoRepeatMode(loopVideos)
        if (repeatMode == configuredRepeatMode) return
        configuredRepeatMode = repeatMode
        applyRepeatMode()
    }

    private fun effectiveRepeatMode(): Int =
        effectiveVideoRepeatMode(configuredRepeatMode, slideshowActive)

    private fun applyRepeatMode() {
        if (!player.isReleased) player.repeatMode = effectiveRepeatMode()
    }

    fun setSlideshowActive(active: Boolean) {
        slideshowActive = active
        applyRepeatMode()
    }

    private fun restoreFromSavedState() {
        val positionRestore = savedStateHandle.get<Long>(KEY_POSITION) ?: 0L
        val wasPlayingRestore = savedStateHandle.get<Boolean>(KEY_PLAYING) ?: false
        if (positionRestore > 0) {
            // Seek will be applied after player becomes ready
            _state.update { it.copy(positionMs = positionRestore, isPlaying = wasPlayingRestore) }
        }
    }

    private fun prepareMedia() {
        if (media.isEncrypted) {
            decryptAndPrepare()
        } else {
            setAndPrepare(media.getUri(), media.mimeType)
            retrieveFrameRate(encrypted = false)
        }
    }

    private fun decryptAndPrepare(ignoreCooldown: Boolean = false) {
        viewModelScope.launch {
            _state.update { it.copy(isDecrypting = true, decryptFailed = false) }
            val handle = withContext(Dispatchers.IO) {
                try {
                    VaultDecryptStore.acquire(
                        keychainHolder,
                        media.getUri().toFile(),
                        ignoreCooldown = ignoreCooldown
                    )
                } catch (t: Throwable) {
                    printWarning("Decrypt failed: ${t.message}")
                    null
                }
            }
            if (handle == null) {
                _state.update { it.copy(isDecrypting = false, decryptFailed = true) }
                return@launch
            }
            // Release the previous handle before swapping — the old copy stays in the store
            // for other consumers but is no longer pinned by the player.
            decryptedHandle?.release()
            decryptedHandle = handle
            _state.update { it.copy(isDecrypting = false, decryptFailed = false) }
            setAndPrepare(Uri.fromFile(handle.file), media.mimeType)
            retrieveFrameRate(encrypted = true)
        }
    }

    private fun setAndPrepare(uri: Uri, mime: String?) {
        val existingUri = player.currentMediaItem?.localConfiguration?.uri
        if (existingUri == uri && !_state.value.playbackFailed) return

        initialSeekApplied = false
        _state.update {
            it.copy(
                ready = false,
                playbackFailure = null,
                videoHdr = VideoHdrInfo.NONE
            )
        }
        val item = MediaItem.Builder()
            .setUri(uri)
            .setMimeType(mime)
            .build()
        player.setMediaItem(item)
        player.prepare()
        loadTimeoutJob?.cancel()
        loadTimeoutJob = viewModelScope.launch {
            delay(LOAD_TIMEOUT_MS)
            if (!_state.value.ready) {
                player.pause()
                val failure = classifyVideoPlaybackFailure(
                    PlaybackException.ERROR_CODE_TIMEOUT,
                    selectedVideoTrackSupport()
                )
                printWarn(
                    "video.playback",
                    "Video ${media.id} not ready after ${LOAD_TIMEOUT_MS}ms",
                    ctx = mapOf("failure" to failure.name, "mimeType" to media.mimeType)
                )
                failPlayback(failure)
            }
        }
    }

    private fun failPlayback(failure: VideoPlaybackFailure) {
        loadTimeoutJob?.cancel()
        _state.update { it.copy(ready = false, isPlaying = false, playbackFailure = failure) }
    }

    /**
     * Support of the selected video track, so a decoder that stalls without an error still reads
     * as a format problem when the track was beyond the advertised decoder capabilities.
     */
    private fun selectedVideoTrackSupport(): Int {
        val group = player.currentTracks.groups
            .firstOrNull { it.type == C.TRACK_TYPE_VIDEO && it.isSelected }
            ?: return C.FORMAT_HANDLED
        return (0 until group.length).firstOrNull(group::isTrackSelected)
            ?.let(group::getTrackSupport)
            ?: C.FORMAT_HANDLED
    }

    private fun failIfVideoUndecodable(tracks: Tracks) {
        if (_state.value.playbackFailed) return
        val videoGroups = tracks.groups.filter { it.type == C.TRACK_TYPE_VIDEO }
        val support = videoGroups.flatMap { group -> (0 until group.length).map(group::getTrackSupport) }
        if (!hasUndecodableVideo(support)) return
        printWarn(
            "video.playback",
            "No decoder for the video track of ${media.id}",
            ctx = mapOf(
                "mimeType" to media.mimeType,
                "trackMimes" to videoGroups.joinToString { it.getTrackFormat(0).sampleMimeType.toString() },
                "formatSupport" to support.joinToString(),
            )
        )
        player.stop()
        failPlayback(VideoPlaybackFailure.UNSUPPORTED_FORMAT)
    }

    private fun markReady() {
        loadTimeoutJob?.cancel()
        if (!_state.value.ready) {
            _state.update { it.copy(ready = true, playbackFailure = null) }
            // Apply initial seek only once
            if (!initialSeekApplied && _state.value.positionMs > 0) {
                player.seekTo(_state.value.positionMs)
                if (_state.value.isPlaying) {
                    player.play()
                }
                initialSeekApplied = true
            }
        }
    }

    private fun updateDuration(duration: Long) {
        if (duration > 0 && duration != _state.value.durationMs) {
            _state.update { it.copy(durationMs = duration) }
        }
    }

    @UnstableApi
    private fun startProgressLoop() {
        progressJob?.cancel()
        progressJob = viewModelScope.launch {
            while (isActive) {
                val p = player
                if (!p.isReleased) {
                    val pos = p.currentPosition
                    val buffered = p.bufferedPercentage
                    _state.update {
                        it.copy(
                            positionMs = pos,
                            bufferedPercent = buffered
                        )
                    }
                }
                delay(1.seconds / 30) // ~30fps updates
            }
        }
    }

    private fun retrieveFrameRate(encrypted: Boolean) {
        if (media.isCloud) {
            _state.update { it.copy(frameRate = 30f) }
            return
        }
        viewModelScope.launch(Dispatchers.IO) {
            val fps = try {
                MediaMetadataRetriever().use { r ->
                    if (encrypted) {
                        decryptedFile?.inputStream()?.use { r.setDataSource(it.fd) }
                    } else {
                        r.setDataSource(appContext, media.getUri())
                    }
                    r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_CAPTURE_FRAMERATE)
                        ?.toFloat()
                        ?: 60f
                }
            } catch (_: Exception) {
                60f
            }
            _state.update { it.copy(frameRate = fps) }
        }
    }

    fun togglePlay() {
        if (player.isPlaying) player.pause() else player.playOrReplay()
    }

    fun pause() {
        if (player.isReleased) return
        player.playWhenReady = false
        player.pause()
        _state.update { it.copy(isPlaying = false) }
    }

    fun seekTo(positionMs: Long) {
        player.seekTo(positionMs)
        _state.update { it.copy(positionMs = positionMs) }
    }

    fun setUserPlayWhenReady(play: Boolean, canAutoPlay: Boolean) {
        // Apply user intended state respecting autoplay rules externally
        val targetPlay = if (!play && canAutoPlay) false else play
        if (targetPlay) {
            player.playOrReplay()
        } else {
            player.playWhenReady = false
            player.pause()
        }
        _state.update { it.copy(isPlaying = targetPlay) }
    }

    fun retryDecryption() {
        if (!_state.value.decryptFailed) return
        decryptAndPrepare(ignoreCooldown = true)
    }

    fun retryPlayback() {
        if (!_state.value.playbackFailed) return
        decryptedFile?.let {
            setAndPrepare(Uri.fromFile(it), media.mimeType)
        } ?: setAndPrepare(media.getUri(), media.mimeType)
    }

    @UnstableApi
    fun reattachFromComposition() {
        if (player.isReleased) {
            printDebug("Reattached to composition ${media.id}'s video")
            runCatching {
                _state.update { it.copy(ready = false) }
                initialSeekApplied = false
                player = createExoPlayer()
                restoreFromSavedState()
                prepareMedia()
                startProgressLoop()
                val isPlaying = savedStateHandle.get<Boolean>(KEY_PLAYING)
                player.playWhenReady = isPlaying ?: _state.value.isPlaying

                printDebug("Video after reattach: playWhenReady: ${player.playWhenReady}")
            }
        } else {
            printDebug("Skipped re-attaching to composition ${media.id}'s video. We are already there")
        }
    }

    @UnstableApi
    fun detachFromComposition() {
        printDebug("Cleared from composition ${media.id}'s video")
        progressJob?.cancel()
        progressJob = null
        loadTimeoutJob?.cancel()
        loadTimeoutJob = null
        runCatching {
            if (!player.isReleased) {
                savedStateHandle[KEY_POSITION] =
                    videoResumePosition(player.playbackState, player.currentPosition)
                savedStateHandle[KEY_PLAYING] = player.isPlaying
                player.release()
            }
        }
    }

    @UnstableApi
    override fun onCleared() {
        progressJob?.cancel()
        progressJob = null
        loadTimeoutJob?.cancel()
        loadTimeoutJob = null
        try {
            if (!player.isReleased) {
                // Persist position & play state
                savedStateHandle[KEY_POSITION] =
                    videoResumePosition(player.playbackState, player.currentPosition)
                savedStateHandle[KEY_PLAYING] = player.isPlaying
                player.release()
            }
        } catch (_: Throwable) {
        }
        decryptedHandle?.release()
        decryptedHandle = null
        super.onCleared()
    }

    private fun updateSubtitleTracks(tracks: Tracks) {
        val subs = mutableListOf<SubtitleTrack>()
        for ((groupIndex, group) in tracks.groups.withIndex()) {
            if (group.type != C.TRACK_TYPE_TEXT) continue
            for (i in 0 until group.length) {
                val format = group.getTrackFormat(i)
                val lang = format.language
                val displayName = format.label
                    ?: lang?.let { Locale.forLanguageTag(it).displayLanguage }
                    ?: "Track ${subs.size + 1}"
                printDebug("Subtitle track found: groupIndex=$groupIndex, trackIndex=$i, label=$displayName, lang=$lang, selected=${group.isTrackSelected(i)}, supported=${group.isTrackSupported(i)}")
                subs.add(
                    SubtitleTrack(
                        groupIndex = groupIndex,
                        trackIndex = i,
                        label = displayName,
                        language = lang,
                        isSelected = group.isTrackSelected(i)
                    )
                )
            }
        }
        // Mark manually-added tracks (they appear after embedded ones)
        val manualCount = _manualSubtitleConfigs.size
        val embeddedCount = (subs.size - manualCount).coerceAtLeast(0)
        for (i in embeddedCount until subs.size) {
            val manualIdx = i - embeddedCount
            val uri = _manualSubtitleConfigs.getOrNull(manualIdx)?.uri
            val filename = uri?.lastPathSegment?.substringAfterLast('/') ?: subs[i].label
            subs[i] = subs[i].copy(
                label = filename,
                isManuallyAdded = true,
                manualIndex = manualIdx
            )
        }
        printDebug("Subtitle tracks total: ${subs.size} (embedded=$embeddedCount, manual=$manualCount)")
        _state.update { it.copy(subtitleTracks = subs) }
    }

    /**
     * Classify the selected video track's HDR format (Dolby Vision / HDR10 / HLG / SDR) from its
     * [androidx.media3.common.Format] into [PlaybackState.videoHdr]. The media viewer drives the
     * window's COLOR_MODE_HDR from this — without it the window stays in SDR and HDR output is
     * tone-mapped by the compositor even on capable devices.
     */
    @UnstableApi
    private fun updateVideoHdrInfo(tracks: Tracks) {
        val videoGroup = tracks.groups.firstOrNull { group ->
            group.type == C.TRACK_TYPE_VIDEO && group.isSelected
        } ?: tracks.groups.firstOrNull { it.type == C.TRACK_TYPE_VIDEO }
        val format = videoGroup?.let { group ->
            (0 until group.length)
                .firstOrNull { group.isTrackSelected(it) }
                ?.let(group::getTrackFormat)
                ?: group.getTrackFormat(0)
        }
        val info = format?.let {
            classifyVideoHdr(it.sampleMimeType, it.codecs, it.colorInfo?.colorTransfer)
        } ?: VideoHdrInfo.NONE
        if (info.type == _state.value.videoHdr.type && info.codecs == _state.value.videoHdr.codecs) return
        // Preserve the decoder name reported by the analytics listener across track updates.
        _state.update { it.copy(videoHdr = info.copy(decoderName = it.videoHdr.decoderName)) }
        if (info.type != VideoHdrType.NONE) {
            val playback = dolbyVisionPlayback(
                info,
                HdrCapabilities.hasDolbyVisionDecoder(),
                HdrCapabilities.hasDolbyVisionDisplay(appContext)
            )
            val message = "HDR video track: type=${info.type} mime=${format?.sampleMimeType} " +
                "codecs=${info.codecs} colorTransfer=${format?.colorInfo?.colorTransfer} " +
                "dvProfile=${info.dolbyVisionProfile} dvPlayback=$playback"
            if (playback == DolbyVisionPlayback.UNSUPPORTED) {
                printWarn("video.hdr", "$message — no Dolby Vision decoder on this device")
            } else {
                printInfo("video.hdr", message)
            }
        }
    }

    fun selectSubtitleTrack(track: SubtitleTrack) {
        val tracks = player.currentTracks
        val groups = tracks.groups
        if (track.groupIndex !in groups.indices) return
        val trackGroup = groups[track.groupIndex].mediaTrackGroup

        player.trackSelectionParameters = player.trackSelectionParameters
            .buildUpon()
            .setOverrideForType(
                TrackSelectionOverride(trackGroup, listOf(track.trackIndex))
            )
            .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
            .build()
        // Force refresh so the UI reflects the new selection immediately
        updateSubtitleTracks(player.currentTracks)
    }

    fun disableSubtitles() {
        player.trackSelectionParameters = player.trackSelectionParameters
            .buildUpon()
            .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
            .build()
        updateSubtitleTracks(player.currentTracks)
    }

    @UnstableApi
    fun addExternalSubtitle(uri: Uri) {
        val subtitleConfig = buildSubtitleConfig(uri)
        _manualSubtitleConfigs.add(subtitleConfig)
        rebuildMediaItemWithSubtitles()
    }

    @UnstableApi
    fun removeExternalSubtitle(track: SubtitleTrack) {
        if (!track.isManuallyAdded || track.manualIndex !in _manualSubtitleConfigs.indices) return
        _manualSubtitleConfigs.removeAt(track.manualIndex)
        rebuildMediaItemWithSubtitles()
    }

    private fun buildSubtitleConfig(uri: Uri): MediaItem.SubtitleConfiguration {
        val path = uri.path?.lowercase() ?: ""
        val subtitleMime = when {
            path.endsWith(".srt") -> MimeTypes.APPLICATION_SUBRIP
            path.endsWith(".ass") || path.endsWith(".ssa") -> MimeTypes.TEXT_SSA
            path.endsWith(".vtt") || path.endsWith(".webvtt") -> MimeTypes.TEXT_VTT
            path.endsWith(".ttml") || path.endsWith(".xml") || path.endsWith(".dfxp") -> MimeTypes.APPLICATION_TTML
            else -> MimeTypes.APPLICATION_SUBRIP // fallback
        }
        return MediaItem.SubtitleConfiguration.Builder(uri)
            .setMimeType(subtitleMime)
            .setSelectionFlags(C.SELECTION_FLAG_DEFAULT)
            .build()
    }

    @UnstableApi
    private fun rebuildMediaItemWithSubtitles() {
        val currentItem = player.currentMediaItem ?: return
        val currentPosition = player.currentPosition
        val wasPlaying = player.isPlaying

        val newItem = currentItem.buildUpon()
            .setSubtitleConfigurations(_manualSubtitleConfigs.toList())
            .build()

        player.setMediaItem(newItem, currentPosition)
        player.prepare()
        // Re-enable text tracks in case they were disabled
        player.trackSelectionParameters = player.trackSelectionParameters
            .buildUpon()
            .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
            .build()
        if (wasPlaying) player.play()
    }

    companion object {
        private const val LOAD_TIMEOUT_MS = 20_000L
        private const val KEY_POSITION = "positionMs"
        private const val KEY_PLAYING = "wasPlaying"
    }
}

fun effectiveVideoRepeatMode(configuredRepeatMode: Int, slideshowActive: Boolean): Int =
    if (slideshowActive) Player.REPEAT_MODE_OFF else configuredRepeatMode

/**
 * Repeat mode for the global Loop videos setting. It takes no media on purpose: local, vault and
 * cloud videos all follow the same setting.
 */
fun videoRepeatMode(loopVideos: Boolean): Int =
    if (loopVideos) Player.REPEAT_MODE_ONE else Player.REPEAT_MODE_OFF

/**
 * A video that played to its end with looping off sits in [Player.STATE_ENDED], where `play()`
 * does nothing, so starting it again must first seek back to the beginning.
 */
fun shouldRestartVideoBeforePlay(playbackState: Int): Boolean =
    playbackState == Player.STATE_ENDED

/**
 * Position to restore when the page comes back. An ended video restores to the start, otherwise
 * reopening it would seek to the end and finish at once instead of playing.
 */
fun videoResumePosition(playbackState: Int, currentPositionMs: Long): Long =
    if (shouldRestartVideoBeforePlay(playbackState)) 0L else currentPositionMs

/** Plays the video, replaying it from the start when it already reached the end. */
fun Player.playOrReplay() {
    if (shouldRestartVideoBeforePlay(playbackState)) seekTo(0L)
    playWhenReady = true
    play()
}