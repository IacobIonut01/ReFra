package com.dot.gallery.editor.ui

import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier

@Composable
internal expect fun SlotSlider(
    value: Float,
    onValueChange: (Float) -> Unit,
    onValueChangeFinished: () -> Unit,
    valueRange: ClosedFloatingPointRange<Float>,
    enabled: Boolean,
    interactionSource: MutableInteractionSource,
    thumb: @Composable () -> Unit,
    track: @Composable (value: Float) -> Unit,
    modifier: Modifier = Modifier
)

@Composable
internal expect fun SlotRangeSlider(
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
    modifier: Modifier = Modifier
)
