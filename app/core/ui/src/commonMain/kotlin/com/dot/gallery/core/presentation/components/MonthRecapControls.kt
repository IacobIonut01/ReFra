/*
 * SPDX-FileCopyrightText: 2023-2026 IacobIacob01
 * SPDX-License-Identifier: Apache-2.0
 */

package com.dot.gallery.core.presentation.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.outlined.OpenInFull
import androidx.compose.material.icons.outlined.Slideshow
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.runtime.Composable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.dot.gallery.core.presentation.util.LocalHazeState
import com.dot.gallery.core.presentation.util.hazeEffectScaled
import dev.chrisbanes.haze.blur.materials.HazeMaterials

/** The over-photo container: a 30 % black tint with the frosted glass over it. */
private val OverPhotoContainer = Color.Black.copy(alpha = 0.3f)

/** Top of the recap's progress segments, from the top edge (status bar or pane). */
val RecapSegmentTop = 8.dp

/** Height of one progress segment. */
val RecapSegmentHeight = 3.dp

/** Space between the segments' bottom edge and the chrome row. */
val RecapChromeGap = 16.dp

/** Top of the recap's chrome row: below the segments and their gap. */
val RecapChromeTop = RecapSegmentTop + RecapSegmentHeight + RecapChromeGap

/** Frosted glass for chrome over a photo, with the viewer's top bar recipe. */
@Composable
fun Modifier.overPhotoSurface(shape: androidx.compose.ui.graphics.Shape): Modifier = this
    .clip(shape)
    .background(OverPhotoContainer)
    .hazeEffectScaled(
        state = LocalHazeState.current,
        style = HazeMaterials.ultraThin(containerColor = OverPhotoContainer),
        glassContainerColor = OverPhotoContainer,
    )

/** A 48 dp round frosted button over a photo. */
@Composable
fun OverPhotoButton(
    icon: ImageVector,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Icon(
        imageVector = icon,
        contentDescription = null,
        tint = Color.White,
        modifier = modifier
            .size(48.dp)
            .overPhotoSurface(CircleShape)
            .clickable(onClickLabel = contentDescription, onClick = onClick)
            .padding(12.dp)
            .semantics { this.contentDescription = contentDescription },
    )
}

/**
 * A text chip over a photo, drawn 36 dp tall. Its touch target is the 48 dp minimum, which
 * [minimumInteractiveComponentSize] adds around the compact frosted shape.
 */
@Composable
fun OverPhotoChip(
    label: String,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
) {
    Box(
        modifier = modifier
            .minimumInteractiveComponentSize()
            .clickable(role = Role.Button, onClickLabel = contentDescription, onClick = onClick)
            .semantics { this.contentDescription = contentDescription },
        contentAlignment = Alignment.Center,
    ) {
        Row(
            modifier = Modifier
                .height(36.dp)
                .overPhotoSurface(CircleShape)
                .padding(horizontal = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (icon != null) {
                Icon(icon, contentDescription = null, tint = Color.White, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
            }
            Text(
                text = label,
                style = MaterialTheme.typography.labelLarge,
                color = Color.White,
                maxLines = 1,
            )
        }
    }
}

/**
 * The recap's chrome over the photo: Back on the left and the [Pause | Slideshow] group on the
 * right, both frosted, with no bar behind them.
 */
@Composable
fun OverPhotoRecapChrome(
    backLabel: String,
    onBack: () -> Unit,
    playPauseIcon: ImageVector,
    playPauseLabel: String,
    onTogglePlay: () -> Unit,
    slideshowLabel: String,
    onSlideshow: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier.fillMaxWidth().padding(horizontal = 12.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        OverPhotoButton(Icons.AutoMirrored.Filled.ArrowBack, backLabel, onBack)
        GallerySegmentedActionGroup(
            surfaceModifier = Modifier.overPhotoSurface(RoundedCornerShape(24.dp)),
            segmentSize = 48.dp,
        ) {
            IconButton(onClick = onTogglePlay) {
                Icon(playPauseIcon, contentDescription = playPauseLabel, tint = Color.White)
            }
            IconButton(onClick = onSlideshow) {
                Icon(Icons.Outlined.Slideshow, contentDescription = slideshowLabel, tint = Color.White)
            }
        }
    }
}
