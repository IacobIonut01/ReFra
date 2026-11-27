package com.dot.gallery.editor.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlin.math.abs
import kotlin.math.roundToInt

internal const val TAG_PHOTO_SCRUB_HUD = "editor.photoScrub.hud"
internal const val TAG_PHOTO_TIP = "editor.photo.tip"

/**
 * The active Light parameter as the photo sees it: what a swipe across the
 * photo reads and changes. The Light tool publishes one while its Basics
 * are on screen.
 */
internal class LightScrubTarget(
    val owner: Any,
    val labels: List<String>,
    val activeIndex: () -> Int,
    val select: (Int) -> Unit,
    val range: ClosedFloatingPointRange<Float>,
    val step: Float,
    val current: () -> Float,
    val valueText: () -> String,
    val begin: () -> Unit,
    val update: (Float) -> Unit,
    val commit: () -> Unit,
    val cancel: () -> Unit
)

/** What the photo is doing while it is swiped. */
internal enum class PhotoScrubMode { Idle, Value, Parameter }

/**
 * The photo scrubber's shared state: the Light tool publishes its
 * [target], the canvas swipes it and the HUD shows [mode]. One per editor.
 */
@Stable
internal class PhotoScrubState {
    var target by mutableStateOf<LightScrubTarget?>(null)
    var mode by mutableStateOf(PhotoScrubMode.Idle)
        internal set

    /** Counts finished swipes, so a one-time tip can retire itself. */
    var swipes by mutableIntStateOf(0)
        internal set

    /** Clears [target] only if [owner] still owns it. */
    fun release(owner: Any) {
        if (target?.owner === owner) target = null
    }
}

internal val LocalPhotoScrub = staticCompositionLocalOf<PhotoScrubState?> { null }

/**
 * Turns the photo into the Light scrubber: a sideways swipe changes the
 * active parameter (a little more than one photo width covers its whole
 * range), an up/down swipe walks through the parameters. It listens before
 * the zoomable image does but only claims a one-finger drag once it moved
 * past the touch slop, so taps, double taps, hold-to-compare and pinch zoom
 * keep working; zoomed in, the drag pans as before.
 */
internal fun Modifier.photoScrub(
    state: PhotoScrubState,
    enabled: Boolean,
    zoom: () -> Float
): Modifier = if (!enabled) this else pointerInput(state) {
    val slop = viewConfiguration.touchSlop
    val stepPx = 44.dp.toPx()
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
        val start = state.target ?: return@awaitEachGesture
        if (zoom() > 1.01f) return@awaitEachGesture
        var mode = PhotoScrubMode.Idle
        var total = Offset.Zero
        var startValue = 0f
        var startIndex = 0
        var open = false
        val unitsPerPx = (start.range.endInclusive - start.range.start) / (size.width * 1.2f)
        try {
            while (true) {
                val event = awaitPointerEvent(PointerEventPass.Initial)
                // A second finger is a pinch: the image takes it.
                if (event.changes.count { it.pressed } > 1) break
                val change = event.changes.firstOrNull { it.id == down.id } ?: break
                if (!change.pressed) {
                    // A cancel arrives as a consumed up: the finally drops it.
                    if (change.isConsumed) break
                    if (open) {
                        start.commit()
                        open = false
                    }
                    if (mode != PhotoScrubMode.Idle) state.swipes++
                    break
                }
                total += change.positionChange()
                if (mode == PhotoScrubMode.Idle && total.getDistance() > slop) {
                    if (abs(total.x) > abs(total.y)) {
                        startValue = start.current()
                        // Another interaction owns the draft: nothing to scrub.
                        try {
                            start.begin()
                        } catch (rejected: IllegalStateException) {
                            break
                        }
                        open = true
                        mode = PhotoScrubMode.Value
                    } else {
                        startIndex = start.activeIndex()
                        mode = PhotoScrubMode.Parameter
                    }
                    state.mode = mode
                }
                when (mode) {
                    PhotoScrubMode.Value -> {
                        val raw = startValue + total.x * unitsPerPx
                        val snapped = (raw / start.step).roundToInt() * start.step
                        start.update(snapped.coerceIn(start.range.start, start.range.endInclusive))
                        change.consume()
                    }
                    PhotoScrubMode.Parameter -> {
                        val live = state.target ?: start
                        val index = (startIndex + (total.y / stepPx).roundToInt())
                            .coerceIn(0, live.labels.lastIndex)
                        if (index != live.activeIndex()) live.select(index)
                        change.consume()
                    }
                    PhotoScrubMode.Idle -> Unit
                }
            }
        } finally {
            if (open) start.cancel()
            state.mode = PhotoScrubMode.Idle
        }
    }
}

/**
 * What the swipe is doing, big on the photo: the parameter and its value
 * while sliding, the list of parameters (the active one lit) while walking
 * through them.
 */
@Composable
internal fun PhotoScrubHud(state: PhotoScrubState, modifier: Modifier = Modifier) {
    val target = state.target
    AnimatedVisibility(
        visible = state.mode != PhotoScrubMode.Idle && target != null,
        modifier = modifier.testTag(TAG_PHOTO_SCRUB_HUD),
        enter = fadeIn() + scaleIn(initialScale = 0.9f),
        exit = fadeOut() + scaleOut(targetScale = 0.95f)
    ) {
        val t = target ?: return@AnimatedVisibility
        Box(
            modifier = Modifier
                .clip(RoundedCornerShape(24.dp))
                .background(Color.Black.copy(alpha = 0.55f))
                .padding(horizontal = 22.dp, vertical = 14.dp),
            contentAlignment = Alignment.Center
        ) {
            if (state.mode == PhotoScrubMode.Parameter) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    t.labels.forEachIndexed { index, label ->
                        val active = index == t.activeIndex()
                        val color by animateColorAsState(
                            if (active) Color.White else Color.White.copy(alpha = 0.45f),
                            label = "scrubParam"
                        )
                        Text(
                            text = label,
                            style = if (active) {
                                MaterialTheme.typography.titleMedium
                            } else {
                                MaterialTheme.typography.bodyMedium
                            },
                            fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                            color = color
                        )
                    }
                }
            } else {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        text = t.labels.getOrNull(t.activeIndex()).orEmpty(),
                        style = MaterialTheme.typography.labelLarge,
                        color = Color.White.copy(alpha = 0.8f)
                    )
                    Text(
                        text = t.valueText(),
                        style = MaterialTheme.typography.headlineMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = Color.White
                    )
                }
            }
        }
    }
}

/** A short, quiet tip floating over the photo. */
@Composable
internal fun PhotoTip(visible: Boolean, text: String, modifier: Modifier = Modifier) {
    AnimatedVisibility(
        visible = visible,
        modifier = modifier,
        enter = fadeIn() + scaleIn(initialScale = 0.92f),
        exit = fadeOut()
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelLarge,
            color = Color.White,
            modifier = Modifier
                .clip(CircleShape)
                .background(Color.Black.copy(alpha = 0.6f))
                .padding(horizontal = 16.dp, vertical = 8.dp)
                .testTag(TAG_PHOTO_TIP)
        )
    }
}
