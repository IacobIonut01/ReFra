/*
 * SPDX-FileCopyrightText: 2026 IacobIacob01
 * SPDX-License-Identifier: Apache-2.0
 */

package com.dot.gallery.core.presentation.components

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Alignment
import androidx.compose.ui.layout.HorizontalAlignmentLine
import androidx.compose.ui.layout.Measured
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.changedToDown
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import com.dot.gallery.ui.theme.GalleryChrome

/** Segment size inside [GallerySegmentedActionGroup]; children size themselves to it. */
val LocalActionSegmentSize = staticCompositionLocalOf<Dp?> { null }

const val GallerySegmentedActionGroupTag = "Gallery.SegmentedActionGroup"

/** How much a pressed segment grows, as a fraction of its rest width (connected group, M3 Expressive). */
const val ActionSegmentExpandRatio = 0.15f


/**
 * Segments of a connected group laid out left to right, [gap] apart, each [height] tall. [widths]
 * are the rest widths of the visible segments; zero-width children are dropped by the caller.
 *
 * A press on [pressedIndex] at [pressFraction] (0 at rest, 1 fully pressed) grows that segment by
 * [expandRatio] of its rest width. The growth is taken from its neighbours, half each, or all of it
 * from the single neighbour at an end, so the total width never changes and segments never overlap.
 * The pressed segment's inner corners round up to the full height as it grows.
 */
fun actionSegmentShapes(
    widths: List<Float>,
    height: Float,
    gap: Float,
    innerRadius: Float,
    pressedIndex: Int = -1,
    pressFraction: Float = 0f,
    expandRatio: Float = ActionSegmentExpandRatio,
): List<ActionSegmentShape> {
    val count = widths.size
    if (count == 0) return emptyList()
    val sizes = widths.toFloatArray()
    val fraction = pressFraction.coerceIn(0f, 1f)
    val pressed = pressedIndex.takeIf { count > 1 && fraction > 0f && it in 0 until count }
    if (pressed != null) {
        val leftCap = if (pressed > 0) widths[pressed - 1] else 0f
        val rightCap = if (pressed < count - 1) widths[pressed + 1] else 0f
        val growth = minOf(widths[pressed] * expandRatio * fraction, leftCap + rightCap)
        var left = 0f
        var right = 0f
        when {
            leftCap > 0f && rightCap > 0f -> {
                left = minOf(growth / 2f, leftCap)
                right = minOf(growth - left, rightCap)
                left = minOf(growth - right, leftCap)
            }
            leftCap > 0f -> left = minOf(growth, leftCap)
            rightCap > 0f -> right = minOf(growth, rightCap)
        }
        sizes[pressed] += left + right
        if (pressed > 0) sizes[pressed - 1] -= left
        if (pressed < count - 1) sizes[pressed + 1] -= right
    }
    val outer = height / 2f
    val shapes = ArrayList<ActionSegmentShape>(count)
    var x = 0f
    for (index in 0 until count) {
        val rect = Rect(x, 0f, x + sizes[index], height)
        x += sizes[index] + gap
        val inner = if (index == pressed) innerRadius + (outer - innerRadius) * fraction else innerRadius
        val first = index == 0
        val last = index == count - 1
        shapes += ActionSegmentShape(
            rect = rect,
            topLeft = if (first) outer else inner,
            topRight = if (last) outer else inner,
            bottomRight = if (last) outer else inner,
            bottomLeft = if (first) outer else inner,
        )
    }
    return shapes
}

/**
 * One rect per non-zero width in [segmentWidths], laid out left to right with [gap] between
 * them, each [height] tall. Zero widths (popup anchors, hidden slots) take no segment.
 */
fun actionSegmentRects(segmentWidths: List<Int>, height: Int, gap: Int): List<Rect> =
    actionSegmentShapes(
        widths = segmentWidths.filter { it > 0 }.map { it.toFloat() },
        height = height.toFloat(),
        gap = gap.toFloat(),
        innerRadius = 0f,
    ).map { it.rect }

/**
 * Connected button group: every action sits in its own segment, separated by a hairline gap,
 * with fully rounded outer ends and small inner corners. [surfaceModifier] paints the group
 * (solid colour or blur); the gaps and inner corners are cut out of it afterwards, so a blurred
 * surface keeps its look and the photo shows through between segments.
 *
 * Pressing a segment grows it and shrinks its neighbours, and rounds its inner corners (see
 * [actionSegmentShapes]). The press is observed without consuming, so children keep their own
 * clicks, ripples and long-press. Children that measure to zero width take no segment.
 */
@Composable
fun GallerySegmentedActionGroup(
    modifier: Modifier = Modifier,
    surfaceModifier: Modifier = Modifier,
    segmentSize: Dp = GalleryChrome.ActionSegmentSize,
    content: @Composable () -> Unit,
) {
    var segments by remember { mutableStateOf(emptyList<ActionSegmentShape>()) }
    var pressing by remember { mutableStateOf(false) }
    var pressedIndex by remember { mutableIntStateOf(-1) }
    val pressFraction by animateFloatAsState(
        targetValue = if (pressing) 1f else 0f,
        animationSpec = MaterialTheme.motionScheme.fastSpatialSpec(),
        label = "actionSegmentPress",
    )
    Layout(
        content = {
            CompositionLocalProvider(LocalActionSegmentSize provides segmentSize, content = content)
        },
        modifier = modifier
            .testTag(GallerySegmentedActionGroupTag)
            .clip(RoundedCornerShape(GalleryChrome.ActionGroupCornerRadius))
            .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
            .drawWithCache {
                val cutout = Path()
                onDrawWithContent {
                    drawContent()
                    val current = segments
                    if (current.size > 1) {
                        // Bounds plus every segment, filled even-odd: segments never overlap, so
                        // this is the bounds minus the segments without Path.op, which can spin
                        // on the UI thread when the segment widths animate.
                        cutout.reset()
                        cutout.fillType = PathFillType.EvenOdd
                        cutout.addRect(Rect(0f, 0f, size.width, size.height))
                        current.forEach { segment ->
                            cutout.addRoundRect(
                                RoundRect(
                                    rect = segment.rect,
                                    topLeft = CornerRadius(segment.topLeft),
                                    topRight = CornerRadius(segment.topRight),
                                    bottomRight = CornerRadius(segment.bottomRight),
                                    bottomLeft = CornerRadius(segment.bottomLeft),
                                ),
                            )
                        }
                        drawPath(cutout, Color.Black, blendMode = BlendMode.Clear)
                    }
                }
            }
            .pointerInput(Unit) {
                val bounds = size
                awaitPointerEventScope {
                    while (true) {
                        val event = awaitPointerEvent(PointerEventPass.Initial)
                        val change = event.changes.firstOrNull() ?: continue
                        val x = change.position.x
                        val y = change.position.y
                        val inside = x in 0f..bounds.width.toFloat() && y in 0f..bounds.height.toFloat()
                        if (change.changedToDown() && inside) {
                            val index = segments.indexOfFirst { x >= it.rect.left && x < it.rect.right }
                            if (index >= 0) {
                                pressedIndex = index
                                pressing = true
                            }
                        } else if (!change.pressed || !inside) {
                            pressing = false
                        }
                    }
                }
            }
            .then(surfaceModifier),
    ) { measurables, constraints ->
        val segmentPx = segmentSize.roundToPx()
        val gap = GalleryChrome.ActionSegmentGap.roundToPx()
        val innerPx = GalleryChrome.ActionSegmentInnerRadius.toPx()
        val placeables = measurables.map {
            it.measure(Constraints(maxWidth = constraints.maxWidth, maxHeight = constraints.maxHeight))
        }
        // Segments follow the measured width, so a child that is animating in or out (an
        // AnimatedVisibility expanding from zero) grows or shrinks its own segment.
        val visible = placeables.indices.filter { placeables[it].width > 0 }
        val widths = visible.map { placeables[it].width.toFloat() }
        val height = maxOf(segmentPx, placeables.maxOfOrNull { it.height } ?: 0)
        val width = widths.sum().toInt() + gap * (visible.size - 1).coerceAtLeast(0)
        layout(width, height) {
            // Computed afresh in every placement pass: placement can re-run without a new
            // measure, and a list allocated outside this block then collected every segment
            // twice. Under the even-odd fill above, a duplicated segment cancels itself out, so
            // the cut-out became the whole bounds and erased the group.
            val shapes = actionSegmentShapes(
                widths = widths,
                height = height.toFloat(),
                gap = gap.toFloat(),
                innerRadius = innerPx,
                pressedIndex = pressedIndex,
                pressFraction = pressFraction,
            )
            visible.forEachIndexed { segment, index ->
                val placeable = placeables[index]
                val rect = shapes[segment].rect
                placeable.placeRelative(
                    rect.left.toInt() + (rect.width.toInt() - placeable.width) / 2,
                    (height - placeable.height) / 2,
                )
            }
            placeables.indices.filter { placeables[it].width == 0 }.forEach {
                placeables[it].placeRelative(0, 0)
            }
            if (shapes != segments) segments = shapes
        }
    }
}
