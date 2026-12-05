/*
 * SPDX-FileCopyrightText: 2023-2026 IacobIacob01
 * SPDX-License-Identifier: Apache-2.0
 */

package com.dot.gallery.feature.settings.ui

import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.HdrOn
import androidx.compose.material.icons.outlined.PlayCircle
import androidx.compose.material.icons.outlined.Repeat
import androidx.compose.material.icons.outlined.Videocam
import androidx.compose.material.icons.outlined.VideoSettings
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.backhandler.BackHandler
import com.dot.gallery.core.Position
import com.dot.gallery.core.SettingsEntity
import com.dot.gallery.core.ui.components.BaseSettingsScreen
import com.dot.gallery.core.ui.components.SwitchPreferenceDetailScreen
import com.dot.gallery.core.ui.components.rememberSwitchPreference
import com.dot.gallery.core.ui.settings.rememberPreference
import com.dot.gallery.domain.settings.SettingsKeys
import com.dot.gallery.feature.settings.generated.resources.Res
import com.dot.gallery.feature.settings.generated.resources.auto_hide_on_video_play
import com.dot.gallery.feature.settings.generated.resources.auto_hide_on_video_play_description
import com.dot.gallery.feature.settings.generated.resources.auto_hide_on_video_play_summary
import com.dot.gallery.feature.settings.generated.resources.auto_play_video
import com.dot.gallery.feature.settings.generated.resources.auto_play_video_description
import com.dot.gallery.feature.settings.generated.resources.auto_play_video_summary
import com.dot.gallery.feature.settings.generated.resources.hdr_video_playback
import com.dot.gallery.feature.settings.generated.resources.hdr_video_playback_description
import com.dot.gallery.feature.settings.generated.resources.hdr_video_playback_summary
import com.dot.gallery.feature.settings.generated.resources.loop_videos
import com.dot.gallery.feature.settings.generated.resources.loop_videos_description
import com.dot.gallery.feature.settings.generated.resources.loop_videos_summary
import com.dot.gallery.feature.settings.generated.resources.video_playback
import com.dot.gallery.feature.settings.generated.resources.video_playback_options_summary
import com.dot.gallery.feature.settings.generated.resources.video_playback_options_title
import com.dot.gallery.feature.settings.generated.resources.video_surface_rebind
import com.dot.gallery.feature.settings.generated.resources.video_surface_rebind_description
import com.dot.gallery.feature.settings.generated.resources.video_surface_rebind_summary
import org.jetbrains.compose.resources.stringResource

internal const val DETAIL_VIDEO_PLAYBACK = "video_playback"

private const val DETAIL_AUTO_HIDE_VIDEO = "auto_hide_video"
private const val DETAIL_AUTO_PLAY = "auto_play"
private const val DETAIL_LOOP_VIDEOS = "loop_videos"
private const val DETAIL_SURFACE_REBIND = "surface_rebind"
private const val DETAIL_HDR_VIDEO = "hdr_video"

internal val VIDEO_PLAYBACK_DETAIL_KEYS = setOf(
    DETAIL_VIDEO_PLAYBACK,
    DETAIL_AUTO_HIDE_VIDEO,
    DETAIL_AUTO_PLAY,
    DETAIL_LOOP_VIDEOS,
    DETAIL_SURFACE_REBIND,
    DETAIL_HDR_VIDEO,
)

/**
 * The "Video Playback" section of Settings > Media viewer: one row opening the combined
 * video playback options page.
 */
@Composable
internal fun rememberVideoPlaybackSettings(onDetailClick: (String) -> Unit): List<SettingsEntity> {
    val header = stringResource(Res.string.video_playback)
    val title = stringResource(Res.string.video_playback_options_title)
    val summary = stringResource(Res.string.video_playback_options_summary)

    return remember(header, title, summary) {
        listOf(
            SettingsEntity.Header(title = header),
            SettingsEntity.Preference(
                title = title,
                icon = Icons.Outlined.VideoSettings,
                summary = summary,
                onClick = { onDetailClick(DETAIL_VIDEO_PLAYBACK) },
                screenPosition = Position.Alone,
            )
        )
    }
}

/** Detail screens for the video playback rows: the options hub and each switch's page. */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
internal fun VideoPlaybackSettingsDetail(
    detailKey: String?,
    onDetailKeyChange: (String?) -> Unit,
    hdrDisplayCapable: Boolean,
    surfaceRebindDefault: Boolean,
) {
    var autoHideOnVideoPlay by rememberPreference(SettingsKeys.autoHideOnVideoPlay)
    var autoPlayVideo by rememberPreference(SettingsKeys.videoAutoplay)
    var loopVideos by rememberPreference(SettingsKeys.loopVideos)
    var videoSurfaceRebind by rememberPreference(
        SettingsKeys.videoSurfaceRebind.withDefault(surfaceRebindDefault)
    )
    var hdrVideoPlayback by rememberPreference(SettingsKeys.videoHdrPlayback)

    BackHandler {
        onDetailKeyChange(if (detailKey == DETAIL_VIDEO_PLAYBACK) null else DETAIL_VIDEO_PLAYBACK)
    }

    when (detailKey) {
        DETAIL_VIDEO_PLAYBACK -> {
            val autoHideOnVideoPlayPref = rememberSwitchPreference(
                autoHideOnVideoPlay,
                title = stringResource(Res.string.auto_hide_on_video_play),
                icon = Icons.Outlined.VisibilityOff,
                summary = stringResource(Res.string.auto_hide_on_video_play_summary),
                isChecked = autoHideOnVideoPlay,
                onCheck = { autoHideOnVideoPlay = it },
                onClick = { onDetailKeyChange(DETAIL_AUTO_HIDE_VIDEO) },
                screenPosition = Position.Top
            )

            val autoPlayVideoPref = rememberSwitchPreference(
                autoPlayVideo,
                title = stringResource(Res.string.auto_play_video),
                icon = Icons.Outlined.PlayCircle,
                summary = stringResource(Res.string.auto_play_video_summary),
                isChecked = autoPlayVideo,
                onCheck = { autoPlayVideo = it },
                onClick = { onDetailKeyChange(DETAIL_AUTO_PLAY) },
                screenPosition = Position.Middle
            )

            val loopVideosPref = rememberSwitchPreference(
                loopVideos,
                title = stringResource(Res.string.loop_videos),
                icon = Icons.Outlined.Repeat,
                summary = stringResource(Res.string.loop_videos_summary),
                isChecked = loopVideos,
                onCheck = { loopVideos = it },
                onClick = { onDetailKeyChange(DETAIL_LOOP_VIDEOS) },
                screenPosition = Position.Middle
            )

            val hdrVideoPlaybackPref = rememberSwitchPreference(
                hdrVideoPlayback, hdrDisplayCapable,
                title = stringResource(Res.string.hdr_video_playback),
                icon = Icons.Outlined.HdrOn,
                summary = stringResource(Res.string.hdr_video_playback_summary),
                isChecked = hdrVideoPlayback,
                onCheck = { hdrVideoPlayback = it },
                onClick = { onDetailKeyChange(DETAIL_HDR_VIDEO) },
                enabled = hdrDisplayCapable,
                screenPosition = Position.Middle
            )

            val videoSurfaceRebindPref = rememberSwitchPreference(
                videoSurfaceRebind,
                title = stringResource(Res.string.video_surface_rebind),
                icon = Icons.Outlined.Videocam,
                summary = stringResource(Res.string.video_surface_rebind_summary),
                isChecked = videoSurfaceRebind,
                onCheck = { videoSurfaceRebind = it },
                onClick = { onDetailKeyChange(DETAIL_SURFACE_REBIND) },
                screenPosition = Position.Bottom
            )

            val settingsList = remember(
                autoHideOnVideoPlayPref, autoPlayVideoPref, loopVideosPref,
                hdrVideoPlaybackPref, videoSurfaceRebindPref
            ) {
                mutableStateListOf<SettingsEntity>().apply {
                    add(autoHideOnVideoPlayPref)
                    add(autoPlayVideoPref)
                    add(loopVideosPref)
                    add(hdrVideoPlaybackPref)
                    add(videoSurfaceRebindPref)
                }
            }

            BaseSettingsScreen(
                title = stringResource(Res.string.video_playback_options_title),
                settingsList = settingsList,
                listState = rememberLazyListState(),
            )
        }
        DETAIL_AUTO_HIDE_VIDEO -> {
            SwitchPreferenceDetailScreen(
                title = stringResource(Res.string.auto_hide_on_video_play),
                isChecked = autoHideOnVideoPlay,
                onCheckedChange = { autoHideOnVideoPlay = it },
                description = stringResource(Res.string.auto_hide_on_video_play_description),
            )
        }
        DETAIL_AUTO_PLAY -> {
            SwitchPreferenceDetailScreen(
                title = stringResource(Res.string.auto_play_video),
                isChecked = autoPlayVideo,
                onCheckedChange = { autoPlayVideo = it },
                description = stringResource(Res.string.auto_play_video_description),
            )
        }
        DETAIL_LOOP_VIDEOS -> {
            SwitchPreferenceDetailScreen(
                title = stringResource(Res.string.loop_videos),
                isChecked = loopVideos,
                onCheckedChange = { loopVideos = it },
                description = stringResource(Res.string.loop_videos_description),
            )
        }
        DETAIL_SURFACE_REBIND -> {
            SwitchPreferenceDetailScreen(
                title = stringResource(Res.string.video_surface_rebind),
                isChecked = videoSurfaceRebind,
                onCheckedChange = { videoSurfaceRebind = it },
                description = stringResource(Res.string.video_surface_rebind_description),
            )
        }
        DETAIL_HDR_VIDEO -> {
            SwitchPreferenceDetailScreen(
                title = stringResource(Res.string.hdr_video_playback),
                isChecked = hdrVideoPlayback,
                onCheckedChange = { hdrVideoPlayback = it },
                description = stringResource(Res.string.hdr_video_playback_description),
                enabled = hdrDisplayCapable,
            )
        }
    }
}
