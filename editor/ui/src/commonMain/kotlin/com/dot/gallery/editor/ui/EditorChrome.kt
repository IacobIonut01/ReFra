package com.dot.gallery.editor.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.chrisbanes.haze.HazeInput
import dev.chrisbanes.haze.blur.HazeBlurStyle
import dev.chrisbanes.haze.blur.HazeColorEffect
import dev.chrisbanes.haze.blur.hazeBlur

/**
 * V4 floating chrome: tinted 12 dp backdrop blur without an outline. In
 * the photo editor it is the editor's one glass ([editorSheetBlur]) that
 * every floating surface there shares. When the host's
 * [EditorUiPreferences.blurEnabled] is off the same geometry renders as an
 * opaque surface — only the material changes, never the layout.
 */
@Composable
internal fun EditorFloatingPanel(
    shape: Shape,
    modifier: Modifier = Modifier,
    /** The panel tint under the blur — [editorGlassColors]' panelGlass
     * for the near-opaque card material, the floating capsule tint otherwise
     * (panelGlass by default in the photo editor). */
    baseColor: Color? = null,
    content: @Composable BoxScope.() -> Unit
) {
    Box(
        modifier = modifier
            .clip(shape)
            .chromeBlur(
                shape,
                baseColor ?: if (LocalPhotoEditorChrome.current) {
                    editorGlassColors().panelGlass
                } else {
                    floatingCapsuleColor()
                }
            ),
        content = content
    )
}

/** Floating capsules are near-black in dark mode and the chrome surface in light. */
@Composable
private fun floatingCapsuleColor(): Color =
    if (MaterialTheme.colorScheme.surface.luminance() < .5f) {
        Color(0xFF161616)
    } else {
        MaterialTheme.colorScheme.surfaceContainerHigh
    }

/**
 * The haze tint's alpha for [baseColor]. A translucent panel colour —
 * [editorGlassColors]' panelGlass — keeps its own coverage, so a large
 * surface floating over the canvas reads as the near-opaque card the
 * design calls for and the blur survives only as a faint wash. An opaque
 * chrome colour takes the material's glass factor instead.
 */
internal fun hazeTintAlpha(baseColor: Color, opaqueAlpha: Float): Float =
    if (baseColor.alpha < 1f) baseColor.alpha else opaqueAlpha

/**
 * True inside the photo editor, which wears the redesigned chrome: the
 * tool card's frame ([EditorFrame]), the one glass and see-through
 * controls on it, the accent selection. The building blocks it shares
 * with the video editor (dock, chips, header buttons, the tool list, the
 * chrome blur) keep their classic look by default, so the video editor is
 * unchanged.
 */
internal val LocalPhotoEditorChrome = staticCompositionLocalOf { false }

/** The one blur radius every glass surface shares. */
internal val EditorGlassBlur = 24.dp

/**
 * The editor's one glass: every floating surface — the header's buttons,
 * the tool card, the dock, the histogram, the Before label, the menus and
 * the All tools sheet — wears this blur under the same tint, so they read
 * as one material wherever they float. The photo workspace supplies Haze's
 * downsampled Performance policy. With blur disabled the surface is the
 * opaque tint at identical geometry.
 */
@Composable
internal fun Modifier.editorSheetBlur(
    shape: Shape,
    baseColor: Color = editorGlassColors().panelGlass,
    blurRadius: Dp = EditorGlassBlur
): Modifier {
    val prefs = LocalEditorUiPreferences.current
    val haze = LocalEditorHazeState.current
    val style = remember(baseColor, blurRadius) {
        HazeBlurStyle {
            blurRadius(blurRadius)
            noiseFactor(0f)
            colorEffects(
                listOf(
                    HazeColorEffect.tint(
                        baseColor.copy(alpha = hazeTintAlpha(baseColor, 0.82f))
                    )
                )
            )
            fallbackColorEffect(
                HazeColorEffect.tint(baseColor)
            )
        }
    }
    return this
        .clip(shape)
        .background(
            if (prefs.blurEnabled) baseColor else baseColor.copy(alpha = 1f),
            shape
        )
        .then(
            if (prefs.blurEnabled) {
                Modifier.hazeBlur(
                    input = HazeInput.Backdrop(haze),
                    style = style
                )
            } else {
                Modifier
            }
        )
}

/**
 * Fills for controls that sit on the glass. Resting controls are
 * see-through — a light veil of the content colour — so they take the
 * glass's hue instead of sitting on it as opaque grey stickers. The one
 * picked item (a chip, a mode, a dock slot, a catalogue row) wears the
 * tonal container, so a selection never looks like Save's accent.
 */
internal object OnGlass {
    val rest: Color
        @Composable @ReadOnlyComposable
        get() = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f)

    /** A pressed or opened control, one step above [rest]. */
    val raised: Color
        @Composable @ReadOnlyComposable
        get() = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.14f)

    val picked: Color
        @Composable @ReadOnlyComposable
        get() = MaterialTheme.colorScheme.secondaryContainer

    val onPicked: Color
        @Composable @ReadOnlyComposable
        get() = MaterialTheme.colorScheme.onSecondaryContainer
}

/**
 * Inherit the sheet's blur instead of resampling the undimmed canvas per
 * cell. In the photo editor the cell is see-through on its glass
 * ([OnGlass.rest]); with blur off it keeps the opaque [baseColor].
 */
@Composable
internal fun Modifier.editorSheetItemSurface(
    shape: Shape,
    baseColor: Color = MaterialTheme.colorScheme.surfaceContainerHigh
): Modifier {
    val blur = LocalEditorUiPreferences.current.blurEnabled
    return clip(shape).background(
        when {
            !blur -> baseColor
            LocalPhotoEditorChrome.current -> OnGlass.rest
            else -> baseColor.copy(alpha = 0.6f)
        }
    )
}

/** Where the tool card sits in the root, for strips that fade along its outline. */
internal class EditorCardBounds {
    var rect by mutableStateOf<Rect?>(null)
}

/** Provided by the floating tool card; null everywhere else. */
internal val LocalEditorCardBounds = compositionLocalOf<EditorCardBounds?> { null }

/**
 * Softens a horizontal scroller's ends: the content itself fades to
 * transparent at the edges — an alpha mask, nothing painted on top — so
 * whatever is behind the strip (glass, photo, any colour) shows through
 * the fade unchanged.
 *
 * Inside the tool card ([LocalEditorCardBounds]) the fade follows the
 * card's own outline: it runs from the card's edge to the concentric line
 * [width] inside it, so near a corner a strip fades along the corner's
 * curve instead of a straight cut. [followCard] off keeps the plain
 * sideways ramp (a strip that does not reach the card's edges).
 *
 * Declare it *before* `horizontalScroll` so the fade is part of the
 * scroller's viewport and stays pinned to the edges. Pass the strip's own
 * content inset as [width]: at a resting end the fade then lands on that
 * padding and never dims a fully visible item — the ramp ends 1 dp short
 * of it, so the first fully kept pixel is outside the first item.
 */
@Composable
internal fun Modifier.softHorizontalEdges(
    width: Dp = 20.dp,
    followCard: Boolean = true
): Modifier {
    val card = if (followCard) LocalEditorCardBounds.current else null
    val origin = remember { OriginHolder() }
    return this
        .then(
            if (card != null) {
                Modifier.onGloballyPositioned { origin.offset = it.positionInRoot() }
            } else {
                Modifier
            }
        )
        .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
        .drawWithContent {
            drawContent()
            val w = width.toPx().coerceAtMost(size.width / 2f)
            if (w <= 0f || size.width <= 0f) return@drawWithContent
            val bounds = card?.rect
            if (bounds != null) {
                val local = bounds.translate(-origin.offset)
                val radius = EditorFrame.Card.toPx()
                val ramp = (w - 1.dp.toPx()).coerceAtLeast(1f)
                val steps = (ramp / 1.5f).toInt().coerceIn(4, 24)
                drawContext.canvas.saveLayer(
                    Rect(Offset.Zero, size),
                    Paint().apply { blendMode = BlendMode.DstIn }
                )
                // Nested rounded rects, each one more opaque and 1/steps of
                // the ramp further in: a stepped fade that keeps the
                // corner's curve. Outside the card's outline nothing is kept.
                for (k in 1..steps) {
                    val inset = ramp * k / steps
                    val rect = local.deflate(inset)
                    if (rect.width <= 0f || rect.height <= 0f) break
                    drawRoundRect(
                        color = Color.Black.copy(alpha = k / steps.toFloat()),
                        topLeft = rect.topLeft,
                        size = rect.size,
                        cornerRadius = CornerRadius((radius - inset).coerceAtLeast(0f)),
                        blendMode = BlendMode.Src
                    )
                }
                drawContext.canvas.restore()
            } else {
                val f = w / size.width
                drawRect(
                    brush = Brush.horizontalGradient(
                        0f to Color.Transparent,
                        f to Color.Black,
                        (1f - f) to Color.Black,
                        1f to Color.Transparent
                    ),
                    blendMode = BlendMode.DstIn
                )
            }
        }
}

/** A strip's root position; drawing reads it, so a move redraws the fade. */
private class OriginHolder {
    var offset by mutableStateOf(Offset.Zero)
}
