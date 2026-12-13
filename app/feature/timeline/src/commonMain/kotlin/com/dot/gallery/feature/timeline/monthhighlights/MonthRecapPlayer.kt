/*
 * SPDX-FileCopyrightText: 2023-2026 IacobIacob01
 * SPDX-License-Identifier: Apache-2.0
 */

package com.dot.gallery.feature.timeline.monthhighlights

import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.LocationOn
import androidx.compose.material.icons.outlined.OpenInFull
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.platform.LocalLayoutDirection
import com.dot.gallery.core.presentation.components.LocalMediaImageRenderer
import com.dot.gallery.core.presentation.components.OverPhotoChip
import com.dot.gallery.core.presentation.components.RecapSegmentHeight
import com.dot.gallery.core.presentation.components.RecapSegmentTop
import com.dot.gallery.core.presentation.components.TimelinePlace
import com.dot.gallery.core.presentation.components.MediaScrim
import com.dot.gallery.core.presentation.components.OverPhotoButton
import com.dot.gallery.core.presentation.components.RecapPlayback
import com.dot.gallery.core.presentation.components.monthSummaryText
import com.dot.gallery.core.presentation.components.thumbnailSignature
import com.dot.gallery.domain.util.getUri
import com.dot.gallery.domain.util.isVideo
import com.dot.gallery.feature.timeline.generated.resources.Res
import com.dot.gallery.feature.timeline.generated.resources.month_highlights_eyebrow
import com.dot.gallery.feature.timeline.generated.resources.month_open_photo
import com.dot.gallery.feature.timeline.generated.resources.month_photo_position
import com.dot.gallery.feature.timeline.generated.resources.month_place_more
import com.dot.gallery.feature.timeline.generated.resources.month_show_places
import com.dot.gallery.feature.timeline.generated.resources.month_open_place
import kotlinx.coroutines.withTimeoutOrNull
import org.jetbrains.compose.resources.stringResource

/** Holding the recap for this long pauses it, so a quick tap never flashes the pause. */
const val RECAP_HOLD_DELAY_MS = 200L

/** Zoom and pan are subtle: the photo grows to this scale over one slide. */
private const val RECAP_ZOOM_TO = 1.08f
private val RECAP_PAN = 16.dp

/**
 * The recap over the top of the page: the slides crossfade, each one zooms and pans gently while it
 * plays (none of that with animations off), segments fill as the photos play, and the caption and
 * place chips sit at the bottom. Taps move between photos, a hold pauses (see [onHoldChange]).
 */
@Composable
fun MonthRecapPlayer(
    model: MonthHighlightsModel,
    playback: RecapPlayback,
    animationsEnabled: Boolean,
    showPlaces: Boolean,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
    onHoldChange: (Boolean) -> Unit,
    title: String,
    onOpenPlace: (TimelinePlace) -> Unit,
    onShowPlaces: () -> Unit,
    onOpenPhoto: () -> Unit,
    /** Insets above the progress segments: the status bar on the phone, nothing in a two-pane pane. */
    topInsets: WindowInsets = WindowInsets.statusBars,
    modifier: Modifier = Modifier,
    firstSlideModifier: Modifier = Modifier,
    controlsAlpha: Float = 1f,
) {
    val renderer = LocalMediaImageRenderer.current
    val slides = model.slides
    val currentPrevious by rememberUpdatedState(onPrevious)
    val currentNext by rememberUpdatedState(onNext)
    val currentHold by rememberUpdatedState(onHoldChange)
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl

    Box(
        modifier = modifier
            .fillMaxSize()
            .pointerInput(playback, rtl) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    // A release before the hold delay is a tap; a longer press only holds and never navigates.
                    val released = withTimeoutOrNull(RECAP_HOLD_DELAY_MS) { waitForUpOrCancellation() }
                    if (released != null) {
                        // "Previous" is the leading third: the left third in LTR, the right third in RTL.
                        val previousZone = if (rtl) down.position.x > size.width * 2f / 3f else down.position.x < size.width / 3f
                        if (previousZone) currentPrevious() else currentNext()
                    } else {
                        currentHold(true)
                        waitForUpOrCancellation()
                        currentHold(false)
                    }
                }
            },
    ) {
        if (slides.isNotEmpty()) {
            Crossfade(
                targetState = playback.index,
                animationSpec = tween(durationMillis = 400),
                modifier = Modifier.fillMaxSize(),
                label = "monthRecapSlide",
            ) { slide ->
                val media = slides[slide]
                val direction = if (media.id % 2L == 0L) 1f else -1f
                Box(Modifier.fillMaxSize()) {
                    renderer.RenderImage(
                        modifier = (if (slide == 0) firstSlideModifier else Modifier)
                            .fillMaxSize()
                            .graphicsLayer {
                                val fraction = if (animationsEnabled) playback.fill(slide) else 0f
                                scaleX = 1f + (RECAP_ZOOM_TO - 1f) * fraction
                                scaleY = 1f + (RECAP_ZOOM_TO - 1f) * fraction
                                translationX = direction * RECAP_PAN.toPx() * fraction
                            },
                        model = media.getUri(),
                        contentScale = ContentScale.Crop,
                        contentDescription = media.label,
                        signature = media.thumbnailSignature(),
                    )
                    if (media.isVideo) {
                        Box(
                            Modifier
                                .align(Alignment.Center)
                                .size(56.dp)
                                .clip(CircleShape)
                                .background(Color.Black.copy(alpha = 0.45f)),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(Icons.Filled.PlayArrow, null, tint = Color.White)
                        }
                    }
                }
            }
        }

        // Scrims for the segments and for the caption, drawn over whatever photo is showing.
        Box(
            Modifier
                .fillMaxWidth()
                .height(168.dp)
                .background(Brush.verticalGradient(listOf(MediaScrim, Color.Transparent)))
        )
        Box(
            Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .fillMaxHeight(0.55f)
                .background(Brush.verticalGradient(listOf(Color.Transparent, MediaScrim)))
        )

        if (slides.isNotEmpty()) {
            SegmentedProgress(
                count = slides.size,
                playback = playback,
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .windowInsetsPadding(topInsets)
                    .padding(start = 16.dp, end = 16.dp, top = RecapSegmentTop)
                    .fillMaxWidth(),
            )
        }

        OverPhotoButton(
            icon = Icons.Outlined.OpenInFull,
            contentDescription = stringResource(Res.string.month_open_photo),
            onClick = onOpenPhoto,
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(end = 24.dp, bottom = 32.dp)
                .graphicsLayer { alpha = controlsAlpha },
        )
        RecapCaption(
            model = model,
            title = title,
            showPlaces = showPlaces,
            onOpenPlace = onOpenPlace,
            onShowPlaces = onShowPlaces,
            modifier = Modifier
                .align(Alignment.BottomStart)
                // Clears the Open button on the end side: its 48 dp, its 24 dp inset and a 12 dp gap.
                .padding(start = 24.dp, end = 84.dp, bottom = 32.dp),
        )
    }
}

@Composable
private fun SegmentedProgress(
    count: Int,
    playback: RecapPlayback,
    modifier: Modifier = Modifier,
) {
    Row(modifier = modifier, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        for (slide in 0 until count) {
            val label = stringResource(Res.string.month_photo_position, slide + 1, count)
            Box(
                Modifier
                    .weight(1f)
                    .height(RecapSegmentHeight)
                    .clip(RoundedCornerShape(2.dp))
                    .background(Color.White.copy(alpha = 0.35f))
                    .semantics { contentDescription = label },
            ) {
                Box(
                    Modifier
                        .fillMaxSize()
                        .graphicsLayer {
                            transformOrigin = androidx.compose.ui.graphics.TransformOrigin(0f, 0.5f)
                            scaleX = playback.fill(slide)
                        }
                        .background(Color.White),
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun RecapCaption(
    model: MonthHighlightsModel,
    title: String,
    showPlaces: Boolean,
    onOpenPlace: (TimelinePlace) -> Unit,
    onShowPlaces: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Outlined.AutoAwesome, null, tint = Color.White, modifier = Modifier.size(18.dp))
            Spacer(Modifier.size(6.dp))
            Text(
                text = stringResource(Res.string.month_highlights_eyebrow),
                style = MaterialTheme.typography.labelLarge,
                color = Color.White.copy(alpha = 0.9f),
            )
        }
        Text(
            text = title,
            style = MaterialTheme.typography.displaySmall,
            fontWeight = FontWeight.Medium,
            color = Color.White,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            text = monthSummaryText(model.month),
            style = MaterialTheme.typography.bodyLarge,
            color = Color.White.copy(alpha = 0.85f),
        )
        val places = if (showPlaces) model.month.places else emptyList()
        if (places.isNotEmpty()) {
            // Wraps onto a second line rather than running under the Open button's reserved end space.
            FlowRow(
                modifier = Modifier.padding(top = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                val showLabel = stringResource(Res.string.month_show_places)
                places.take(3).forEach { place ->
                    OverPhotoChip(
                        label = place.city,
                        contentDescription = stringResource(Res.string.month_open_place, place.city),
                        onClick = { onOpenPlace(place) },
                        icon = Icons.Outlined.LocationOn,
                    )
                }
                val more = places.size - 3
                if (more > 0) {
                    OverPhotoChip(
                        label = stringResource(Res.string.month_place_more, more),
                        contentDescription = showLabel,
                        onClick = onShowPlaces,
                    )
                }
            }
        }
    }
}

