/*
 * SPDX-FileCopyrightText: 2023-2026 IacobIacob01
 * SPDX-License-Identifier: Apache-2.0
 */

package com.dot.gallery.feature.viewer

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Pause
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.SkipNext
import androidx.compose.material.icons.outlined.SkipPrevious
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.dot.gallery.core.presentation.components.GallerySegmentedActionGroup
import com.dot.gallery.core.presentation.components.overPhotoSurface
import org.jetbrains.compose.resources.stringResource
import com.dot.gallery.feature.viewer.generated.resources.Res
import com.dot.gallery.feature.viewer.generated.resources.slideshow_exit
import com.dot.gallery.feature.viewer.generated.resources.slideshow_next
import com.dot.gallery.feature.viewer.generated.resources.slideshow_pause
import com.dot.gallery.feature.viewer.generated.resources.slideshow_play
import com.dot.gallery.feature.viewer.generated.resources.slideshow_previous


@Composable
fun SlideshowControls(
    isPaused: Boolean,
    onPlayPause: () -> Unit,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
    onExit: () -> Unit,
) {
    GallerySegmentedActionGroup(
        surfaceModifier = Modifier.overPhotoSurface(RoundedCornerShape(100)),
        segmentSize = 48.dp,
    ) {
        IconButton(onClick = onPrevious) {
            Icon(
                imageVector = Icons.Outlined.SkipPrevious,
                contentDescription = stringResource(Res.string.slideshow_previous),
                tint = Color.White
            )
        }
        IconButton(onClick = onPlayPause) {
            Icon(
                imageVector = if (isPaused) Icons.Outlined.PlayArrow else Icons.Outlined.Pause,
                contentDescription = stringResource(
                    if (isPaused) Res.string.slideshow_play else Res.string.slideshow_pause
                ),
                tint = Color.White
            )
        }
        IconButton(onClick = onNext) {
            Icon(
                imageVector = Icons.Outlined.SkipNext,
                contentDescription = stringResource(Res.string.slideshow_next),
                tint = Color.White
            )
        }
        IconButton(onClick = onExit) {
            Icon(
                imageVector = Icons.Outlined.Close,
                contentDescription = stringResource(Res.string.slideshow_exit),
                tint = Color.White
            )
        }
    }
}
