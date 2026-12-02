/*
 * SPDX-FileCopyrightText: 2023-2026 IacobIacob01
 * SPDX-License-Identifier: Apache-2.0
 */

package com.dot.gallery.feature.viewer.insight

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.traversalIndex
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import com.dot.gallery.core.insight.ImageQuad
import com.dot.gallery.core.insight.TextInsight
import com.dot.gallery.feature.viewer.generated.resources.Res
import com.dot.gallery.feature.viewer.generated.resources.text_select_line
import com.github.panpf.zoomimage.compose.zoom.ZoomableState
import org.jetbrains.compose.resources.stringResource
import kotlin.math.roundToInt

/**
 * Draws recognized lines over the zoomed photo, in screen space like [CodeOverlay].
 *
 * Without a [selection] the lines get a subtle primary tint. In selection mode the photo dims, the
 * selected words brighten and two handles extend the selection by word in reading order. Each line is
 * exposed to TalkBack as its own node with a Select action that selects the whole line, so the text
 * reads as a list.
 */
@Composable
fun TextOverlay(
    insight: TextInsight,
    zoomable: ZoomableState,
    selection: TextSelection?,
    animationsEnabled: Boolean,
    translationY: () -> Float,
    onSelectionChange: (TextSelection) -> Unit,
    modifier: Modifier = Modifier,
) {
    val primary = MaterialTheme.colorScheme.primary
    val reveal = remember(insight) { Animatable(if (animationsEnabled) 0f else 1f) }
    LaunchedEffect(insight, animationsEnabled) {
        if (animationsEnabled) reveal.animateTo(1f, tween(durationMillis = 180))
    }
    val path = remember { Path() }
    val currentOnChange by rememberUpdatedState(onSelectionChange)
    val selectLabel = stringResource(Res.string.text_select_line)
    // Opened from a search result: the lines with the query's words stand out.
    val highlightTokens = remember(TextSearchHighlight.query) { TextSearchHighlight.tokens(TextSearchHighlight.query) }
    val matched = remember(insight, highlightTokens) {
        insight.lines.indices.filter { TextSearchHighlight.matches(insight.lines[it].text, highlightTokens) }.toSet()
    }
    val unitsByLine = remember(insight) { insight.units.indices.groupBy { insight.units[it].line } }

    // Draw-only: the handles are dragged through the page's own gesture pipeline
    // (ZoomablePagerImage), so pinch, pan and taps keep reaching the zoomable underneath.
    Box(
        modifier = modifier
            .fillMaxSize()
            .graphicsLayer { this.translationY = translationY() }
            .semantics { isTraversalGroup = true }
    ) {
        Canvas(modifier = Modifier.fillMaxSize().clearAndSetSemantics {}) {
            val rect = zoomable.contentDisplayRectF
            if (rect.width <= 0f || zoomable.transform.rotation % 360f != 0f) return@Canvas
            val progress = reveal.value
            // The whole viewport dims, letterbox included, so only the lines stand out.
            if (selection != null) drawRect(Color.Black.copy(alpha = 0.45f))
            insight.lines.forEachIndexed { index, line ->
                val lineUnits = unitsByLine[index].orEmpty()
                val selectedUnits = if (selection == null) emptyList() else lineUnits.filter { it in selection.range }
                val fullySelected = selection != null && selectedUnits.size == lineUnits.size
                path.reset()
                for (i in 0..3) {
                    val p = point(line.quad, i, rect)
                    if (i == 0) path.moveTo(p.x, p.y) else path.lineTo(p.x, p.y)
                }
                path.close()
                val color = when {
                    selection == null && index in matched -> primary.copy(alpha = 0.55f * progress)
                    selection == null -> primary.copy(alpha = 0.26f * progress)
                    fullySelected -> primary.copy(alpha = 0.45f)
                    else -> Color.White.copy(alpha = 0.22f)
                }
                drawPath(path, color)
                if (selectedUnits.isNotEmpty() && !fullySelected) {
                    val corners = selectedUnits.flatMap { unit -> (0..3).map { point(insight.units[unit].quad, it, rect) } }
                    path.reset()
                    convexHull(corners).forEachIndexed { i, p -> if (i == 0) path.moveTo(p.x, p.y) else path.lineTo(p.x, p.y) }
                    path.close()
                    drawPath(path, primary.copy(alpha = 0.45f))
                }
            }
            if (selection != null && insight.units.isNotEmpty()) {
                val first = insight.units[selection.range.first.coerceIn(insight.units.indices)].quad
                val last = insight.units[selection.range.last.coerceIn(insight.units.indices)].quad
                listOf(true to first, false to last).forEach { (isStart, quad) ->
                    val top = if (isStart) point(quad, 0, rect) else point(quad, 1, rect)
                    val bottom = if (isStart) point(quad, 3, rect) else point(quad, 2, rect)
                    drawLine(primary, top, bottom, strokeWidth = 2.dp.toPx())
                    val knob = 9.dp.toPx()
                    drawCircle(primary, knob, Offset(bottom.x + if (isStart) -knob * 0.6f else knob * 0.6f, bottom.y + knob))
                }
            }
        }
        // One semantics node per line, in reading order and at the line's on-screen bounds, so
        // TalkBack reads the text as a list and its focus ring sits on the line.
        insight.lines.forEachIndexed { index, line ->
            Box(
                Modifier
                    .layout { measurable, _ ->
                        val bounds = quadBounds(line.quad, zoomable.contentDisplayRectF)
                        val width = bounds.width.roundToInt().coerceAtLeast(1)
                        val height = bounds.height.roundToInt().coerceAtLeast(1)
                        val placeable = measurable.measure(Constraints.fixed(width, height))
                        layout(width, height) {
                            placeable.place(bounds.left.roundToInt(), bounds.top.roundToInt())
                        }
                    }
                    .semantics {
                        traversalIndex = index.toFloat()
                        contentDescription = line.text
                        customActions = listOf(
                            CustomAccessibilityAction(selectLabel) {
                                TextSelection.line(insight, index)?.let { currentOnChange(it) }
                                true
                            },
                        )
                    }
            )
        }
    }
}

private fun point(quad: ImageQuad, index: Int, rect: Rect): Offset =
    Offset(rect.left + quad.x(index) * rect.width, rect.top + quad.y(index) * rect.height)

private fun quadBounds(quad: ImageQuad, rect: Rect): Rect {
    if (rect.width <= 0f) return Rect.Zero
    val points = (0..3).map { point(quad, it, rect) }
    return Rect(points.minOf { it.x }, points.minOf { it.y }, points.maxOf { it.x }, points.maxOf { it.y })
}

/**
 * Which selection handle a press at [position] lands on: true for the start handle, false for the
 * end one, null for neither. [slop] is the touch radius in pixels.
 */
fun TextInsight.selectionHandleAt(zoomable: ZoomableState, selection: TextSelection, position: Offset, slop: Float): Boolean? {
    val rect = zoomable.contentDisplayRectF
    if (rect.width <= 0f || units.isEmpty()) return null
    val start = point(units[selection.range.first.coerceIn(units.indices)].quad, 3, rect)
    val end = point(units[selection.range.last.coerceIn(units.indices)].quad, 2, rect)
    val toStart = (position - start).getDistance()
    val toEnd = (position - end).getDistance()
    return when {
        toStart > slop && toEnd > slop -> null
        else -> toStart <= toEnd
    }
}

/** The line nearest to [position] in screen space, favouring lines on the same row. */
fun TextInsight.nearestLineAtScreen(zoomable: ZoomableState, position: Offset): Int {
    val rect = zoomable.contentDisplayRectF
    if (rect.width <= 0f) return 0
    return lines.indices.minByOrNull { i ->
        val bounds = quadBounds(lines[i].quad, rect)
        val dx = distanceToRange(position.x, bounds.left, bounds.right)
        val dy = distanceToRange(position.y, bounds.top, bounds.bottom)
        dx * dx + dy * dy * 4f
    } ?: 0
}

/** The unit of [line] nearest to [position] in screen space, as an index into [units]. */
fun TextInsight.nearestUnitAtScreen(zoomable: ZoomableState, position: Offset, line: Int): Int {
    val rect = zoomable.contentDisplayRectF
    return units.indices.filter { units[it].line == line }.minByOrNull { i ->
        val bounds = quadBounds(units[i].quad, rect)
        val dx = distanceToRange(position.x, bounds.left, bounds.right)
        val dy = distanceToRange(position.y, bounds.top, bounds.bottom)
        dx * dx + dy * dy
    } ?: 0
}

private fun distanceToRange(value: Float, min: Float, max: Float): Float =
    maxOf(0f, min - value, value - max)

/**
 * Convex hull of [points] (monotone chain). Used to outline a line's selected
 * words as one shape: word quads are contiguous parts of their line's convex quad, so the hull of the
 * selected words is the selected span whatever the line's orientation.
 */
fun convexHull(points: List<Offset>): List<Offset> {
    val sorted = points.distinct().sortedWith(compareBy({ it.x }, { it.y }))
    if (sorted.size < 3) return sorted
    fun cross(o: Offset, a: Offset, b: Offset) = (a.x - o.x) * (b.y - o.y) - (a.y - o.y) * (b.x - o.x)
    val lower = ArrayList<Offset>()
    for (p in sorted) {
        while (lower.size >= 2 && cross(lower[lower.size - 2], lower.last(), p) <= 0f) lower.removeAt(lower.lastIndex)
        lower.add(p)
    }
    val upper = ArrayList<Offset>()
    for (p in sorted.asReversed()) {
        while (upper.size >= 2 && cross(upper[upper.size - 2], upper.last(), p) <= 0f) upper.removeAt(upper.lastIndex)
        upper.add(p)
    }
    return lower.dropLast(1) + upper.dropLast(1)
}

/** Line index at a tap in screen space, or -1. */
fun TextInsight.lineAtScreen(zoomable: ZoomableState, position: Offset): Int {
    val rect = zoomable.contentDisplayRectF
    if (rect.width <= 0f) return -1
    return lineAt((position.x - rect.left) / rect.width, (position.y - rect.top) / rect.height)
}
