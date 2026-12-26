/*
 * SPDX-FileCopyrightText: 2023-2026 IacobIacob01
 * SPDX-License-Identifier: Apache-2.0
 */

package com.dot.gallery.feature.viewer.insight

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import com.dot.gallery.feature.viewer.LocalMediaViewerVisualPolicy
import com.dot.gallery.feature.viewer.generated.resources.Res
import com.dot.gallery.feature.viewer.generated.resources.insight_dismiss
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource
import kotlin.math.abs
import kotlin.math.sign

/** Fling speed, in px/s, that dismisses a chip even when it has not crossed the distance threshold. */
private const val DismissFlingVelocity = 1000f

/**
 * Lets an insight chip be swiped away in either direction. It follows the finger and fades with
 * distance. Past 40 % of its width, or on a fling, it flies off and calls [onDismiss]; below that
 * it springs back. Taps still reach the chip. Screen readers get a "Dismiss" custom action.
 * A null [onDismiss] leaves the chip alone.
 */
@Composable
internal fun Modifier.swipeToDismissChip(onDismiss: (() -> Unit)?): Modifier {
    if (onDismiss == null) return this
    val animationsEnabled = LocalMediaViewerVisualPolicy.current.animationsEnabled
    val dismissLabel = stringResource(Res.string.insight_dismiss)
    val offset = remember { Animatable(0f) }
    var width by remember { mutableFloatStateOf(0f) }
    val currentOnDismiss by rememberUpdatedState(onDismiss)
    val scope = rememberCoroutineScope()
    val dragState = rememberDraggableState { delta ->
        scope.launch { offset.snapTo(offset.value + delta) }
    }
    return this
        .onSizeChanged { width = it.width.toFloat() }
        .graphicsLayer {
            translationX = offset.value
            alpha = (1f - abs(offset.value) / (width * 0.5f).coerceAtLeast(1f)).coerceIn(0f, 1f)
        }
        .semantics {
            customActions = listOf(CustomAccessibilityAction(dismissLabel) { currentOnDismiss(); true })
        }
        .draggable(
            state = dragState,
            orientation = Orientation.Horizontal,
            onDragStopped = { velocity ->
                val flown = abs(offset.value) > width * 0.4f || abs(velocity) > DismissFlingVelocity
                if (flown && width > 0f) {
                    val direction = if (offset.value != 0f) sign(offset.value) else sign(velocity)
                    val target = direction * width * 1.2f
                    if (animationsEnabled) offset.animateTo(target, tween(durationMillis = 160))
                    else offset.snapTo(target)
                    currentOnDismiss()
                } else if (animationsEnabled) {
                    offset.animateTo(0f, spring(dampingRatio = 0.6f))
                } else {
                    offset.snapTo(0f)
                }
            },
        )
}
