package com.dot.gallery.editor.ui

import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.RangeSlider
import androidx.compose.material3.Slider
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal actual fun SlotSlider(
    value: Float,
    onValueChange: (Float) -> Unit,
    onValueChangeFinished: () -> Unit,
    valueRange: ClosedFloatingPointRange<Float>,
    enabled: Boolean,
    interactionSource: MutableInteractionSource,
    thumb: @Composable () -> Unit,
    track: @Composable (value: Float) -> Unit,
    modifier: Modifier
) {
    Slider(
        value = value,
        onValueChange = onValueChange,
        onValueChangeFinished = onValueChangeFinished,
        valueRange = valueRange,
        interactionSource = interactionSource,
        enabled = enabled,
        modifier = modifier,
        thumb = { thumb() },
        track = { track(it.value) }
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal actual fun SlotRangeSlider(
    value: ClosedFloatingPointRange<Float>,
    onValueChange: (ClosedFloatingPointRange<Float>) -> Unit,
    onValueChangeFinished: () -> Unit,
    valueRange: ClosedFloatingPointRange<Float>,
    enabled: Boolean,
    startInteractionSource: MutableInteractionSource,
    endInteractionSource: MutableInteractionSource,
    startThumb: @Composable () -> Unit,
    endThumb: @Composable () -> Unit,
    track: @Composable (start: Float, end: Float) -> Unit,
    modifier: Modifier
) {
    RangeSlider(
        value = value,
        onValueChange = onValueChange,
        onValueChangeFinished = onValueChangeFinished,
        valueRange = valueRange,
        startInteractionSource = startInteractionSource,
        endInteractionSource = endInteractionSource,
        enabled = enabled,
        modifier = modifier,
        startThumb = { startThumb() },
        endThumb = { endThumb() },
        track = { track(it.activeRangeStart, it.activeRangeEnd) }
    )
}
