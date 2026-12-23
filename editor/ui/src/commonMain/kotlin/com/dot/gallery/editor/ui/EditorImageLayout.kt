package com.dot.gallery.editor.ui

import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.runtime.Immutable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.AwaitPointerEventScope
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * The drawn image's rectangle in canvas-region dp coordinates — the
 * fit-centred box the image draws into inside the media insets at
 * zoom 1, relative to the region's top-left (the `imageOverlay`
 * scope's origin). [EditorCanvas] hands this to its `imageOverlay` so
 * overlays (crop frame, perspective guides) can sit exactly on the
 * image without re-deriving the fit maths.
 *
 * The `field*` rectangle is the media card the image is fitted into (and
 * clipped to), in the same coordinates — tools that frame a sub-region
 * (the crop tool's fixed, centred frame) fit against it. It defaults to
 * the image box for callers that have no separate card.
 */
@Immutable
internal data class EditorImageLayout(
    val left: Dp,
    val top: Dp,
    val width: Dp,
    val height: Dp,
    val fieldLeft: Dp = left,
    val fieldTop: Dp = top,
    val fieldWidth: Dp = width,
    val fieldHeight: Dp = height,
    /**
     * The image box as it sits on screen under the current zoom and pan.
     * Tools that stay interactive while zoomed draw and hit-test against it.
     */
    val zoomedLeft: Dp = left,
    val zoomedTop: Dp = top,
    val zoomedWidth: Dp = width,
    val zoomedHeight: Dp = height,
    /**
     * The zoom transform's scale origin in the same viewing coordinates:
     * scaling by `s` moves [zoomedLeft] by `pivot * (1 - s)` plus the pan.
     */
    val zoomPivotLeft: Dp = 0.dp,
    val zoomPivotTop: Dp = 0.dp
)

/**
 * Places the content at ([left], [top]) in its parent at exactly
 * [width] x [height], even when that is larger than the parent. A plain
 * `size`/`requiredSize` is clamped or centred to the parent's bounds, which
 * shifts a zoomed image off its on-screen rect.
 */
internal fun Modifier.placedAt(left: Dp, top: Dp, width: Dp, height: Dp): Modifier =
    layout { measurable, constraints ->
        val placeable = measurable.measure(
            Constraints.fixed(width.roundToPx(), height.roundToPx())
        )
        layout(constraints.maxWidth, constraints.maxHeight) {
            placeable.place(left.roundToPx(), top.roundToPx())
        }
    }

/** The zoomed image box in region pixels, its scale pivot and the fit size. */
internal class ZoomedImageGeometry(
    val left: Float,
    val top: Float,
    val width: Float,
    val height: Float,
    val pivotX: Float,
    val pivotY: Float,
    val fitWidth: Float,
    val fitHeight: Float
)

internal fun EditorImageLayout.zoomedGeometry(density: Density): ZoomedImageGeometry = with(density) {
    ZoomedImageGeometry(
        left = zoomedLeft.toPx(),
        top = zoomedTop.toPx(),
        width = zoomedWidth.toPx(),
        height = zoomedHeight.toPx(),
        pivotX = zoomPivotLeft.toPx(),
        pivotY = zoomPivotTop.toPx(),
        fitWidth = width.toPx(),
        fitHeight = height.toPx()
    )
}

/**
 * Pinch and pan while a brush gesture is down. The photo point under the
 * fingers stays there: the zoomed box is re-anchored so the centroid keeps
 * its fraction of the box, then the shift is written as the viewport's pan
 * (the canvas maps pan through the same pivot, so the pivot term cancels
 * the scale's own move). The canvas clamps the zoom to its real range and
 * mirrors the clamped value back.
 */
internal suspend fun AwaitPointerEventScope.zoomAndPanWithPinch(
    viewport: EditorViewportState,
    geometry: () -> ZoomedImageGeometry
) {
    do {
        val event = awaitPointerEvent()
        val centroid = event.calculateCentroid(useCurrent = true)
        val g = geometry()
        if (centroid != Offset.Unspecified && g.fitWidth > 0f && g.width > 0f) {
            val scale = viewport.zoom
            val next = (scale * event.calculateZoom()).coerceAtLeast(1f)
            val k = next / scale
            val pan = event.calculatePan()
            val fraction = Offset(centroid.x / g.width, centroid.y / g.height)
            val newWidth = g.width * k
            val newHeight = g.height * k
            val target = Offset(
                g.left + centroid.x + pan.x - fraction.x * newWidth,
                g.top + centroid.y + pan.y - fraction.y * newHeight
            )
            val totalScaleDelta = g.width / g.fitWidth * (k - 1f)
            val totalScaleDeltaY = g.height / g.fitHeight * (k - 1f)
            viewport.panX += (target.x - g.left) + g.pivotX * totalScaleDelta
            viewport.panY += (target.y - g.top) + g.pivotY * totalScaleDeltaY
            viewport.zoom = next
        }
        event.changes.forEach { it.consume() }
    } while (event.changes.any { it.pressed })
}
