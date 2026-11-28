package com.dot.gallery.editor.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.absoluteOffset
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.toSize
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.PopupProperties
import kotlin.math.roundToInt

/*
 * Menus that grow out of the pill that opens them, as one shape: while the
 * menu opens, the pill's corners facing it tighten to [EditorFrame.Joint]
 * and the menu unrolls beside it in the same glass, split from it by a
 * [EditorFrame.Cut] — like the media viewer's joined action segments.
 * Closing, the joint rounds off again. In the editor's own window
 * ([EditorOverlayLayer]) the menu is glass over the blurred photo; without
 * one it falls back to an opaque popup.
 */

/** How long a menu takes to open and close, and when its rows fade in. */
private fun Animatable<Float, *>.menuContentAlpha(): Float =
    ((value - 0.2f) / 0.6f).coerceIn(0f, 1f)

@Composable
private fun rememberMenuProgress(expanded: Boolean): Animatable<Float, *> {
    val progress = remember { Animatable(0f) }
    LaunchedEffect(expanded) {
        progress.animateTo(
            targetValue = if (expanded) 1f else 0f,
            animationSpec = if (expanded) {
                spring(dampingRatio = 0.85f, stiffness = 520f)
            } else {
                spring(dampingRatio = 1f, stiffness = 900f)
            }
        )
    }
    return progress
}

/**
 * A pill whose menu rises out of it (the tool card sits low, so up is where
 * the room usually is), end edges aligned: at least as wide as the pill,
 * wider when its rows need it. A pill high in its window, like the crop
 * pills in a large window's side panel, has no room above: when the menu
 * does not fit there and below is roomier, it drops out of the pill's foot
 * instead, the way the Save menu does. [pill] draws the pill with the
 * shape it is handed; [items] fill the menu, built from [PillMenuItem].
 */
@Composable
internal fun PillMenuHost(
    expanded: Boolean,
    onDismiss: () -> Unit,
    corner: Dp,
    pill: @Composable (Shape) -> Unit,
    items: @Composable ColumnScope.() -> Unit,
    modifier: Modifier = Modifier
) {
    val progress = rememberMenuProgress(expanded)
    val currentExpanded by rememberUpdatedState(expanded)
    val showMenu by remember { derivedStateOf { currentExpanded || progress.value > 0f } }
    var pillWidth by remember { mutableIntStateOf(0) }
    val density = LocalDensity.current
    var anchor by remember { mutableStateOf(Rect.Zero) }
    // Measured on the menu's first frame, while it is still closed, so the
    // side is picked before anything shows.
    var menuHeight by remember { mutableIntStateOf(0) }
    val drop = menuDrops(anchor, menuHeight)
    val latestDrop by rememberUpdatedState(drop)
    // Read in composition on purpose: a shape's outline is only rebuilt
    // when the shape changes.
    val joint = corner + (EditorFrame.Joint - corner) * progress.value.coerceIn(0f, 1f)
    val pillShape = if (drop) {
        RoundedCornerShape(
            topStart = corner, topEnd = corner, bottomEnd = joint, bottomStart = joint
        )
    } else {
        RoundedCornerShape(
            topStart = joint, topEnd = joint, bottomEnd = corner, bottomStart = corner
        )
    }
    val outerPx = with(density) { corner.toPx() }
    val jointPx = with(density) { EditorFrame.Joint.toPx() }
    fun menuShape(open: Float, pillPx: Float, dropping: Boolean): Shape =
        if (dropping) {
            DroppingShape(open, outerPx, jointPx, pillPx)
        } else {
            RisingShape(open, outerPx, jointPx, pillPx)
        }

    val overlay = LocalEditorOverlay.current?.takeIf { it.attached }
    if (overlay != null) {
        val latestItems by rememberUpdatedState(items)
        val latestDismiss by rememberUpdatedState(onDismiss)
        DisposableEffect(showMenu, overlay) {
            val token = Any()
            if (showMenu) {
                overlay.show(token, { latestDismiss() }) {
                    OverlayMenuPanel(
                        origin = overlay.origin,
                        anchor = anchor,
                        above = !latestDrop,
                        menuShape = menuShape(
                            progress.value.coerceIn(0f, 1f), anchor.width, latestDrop
                        ),
                        glassShape = menuShape(1f, anchor.width, latestDrop),
                        contentAlpha = { progress.menuContentAlpha() },
                        onDismiss = { latestDismiss() },
                        onMeasured = { menuHeight = it },
                        items = latestItems
                    )
                }
            }
            onDispose { overlay.hide(token) }
        }
    }
    Box(
        modifier
            .onSizeChanged { pillWidth = it.width }
            .onGloballyPositioned { anchor = Rect(it.positionInRoot(), it.size.toSize()) }
    ) {
        pill(pillShape)
        if (overlay == null && showMenu && pillWidth > 0) {
            Popup(
                popupPositionProvider = remember(density, drop) {
                    val gap = with(density) { EditorFrame.Cut.roundToPx() }
                    if (drop) BelowPillEndPosition(gap) else AbovePillEndPosition(gap)
                },
                onDismissRequest = onDismiss,
                properties = PopupProperties(focusable = true)
            ) {
                val pillPx = pillWidth.toFloat()
                Column(
                    modifier = Modifier
                        // At least the pill's width, so the two read as one group.
                        .widthIn(min = with(density) { pillWidth.toDp() }, max = MenuMaxWidth)
                        .width(IntrinsicSize.Max)
                        .onSizeChanged { menuHeight = it.height }
                        .graphicsLayer {
                            shape = menuShape(progress.value.coerceIn(0f, 1f), pillPx, drop)
                            clip = true
                        }
                        .background(opaqueMenuGlass())
                        .padding(4.dp)
                ) {
                    Box(Modifier.graphicsLayer { alpha = progress.menuContentAlpha() }) {
                        Column { items() }
                    }
                }
            }
        }
    }
}

/**
 * Whether a rising menu [menuHeight] px tall drops below [anchor] instead:
 * only when it does not fit between the safe top and its pill, and the
 * room below is larger. Unmeasured, it rises as it always did.
 */
@Composable
private fun menuDrops(anchor: Rect, menuHeight: Int): Boolean {
    val density = LocalDensity.current
    val window = LocalWindowInfo.current.containerSize
    val insets = WindowInsets.safeDrawing
    if (menuHeight <= 0 || anchor == Rect.Zero) return false
    val gap = with(density) { EditorFrame.Cut.toPx() }
    val above = anchor.top - insets.getTop(density) - gap
    val below = window.height - insets.getBottom(density) - anchor.bottom - gap
    return above < menuHeight && below > above
}

/**
 * A pill whose menu drops below it (the header sits at the top), end edges
 * aligned. The menu may be wider than the pill; its free corners take
 * [menuCorner]. [pill] draws the pill with its bottom corners at the
 * radius it is handed: [pillCorner] at rest, tightening to the joint
 * while the menu is open (a split pill rounds its own halves with it).
 */
@Composable
internal fun PillDropMenuHost(
    expanded: Boolean,
    onDismiss: () -> Unit,
    pillCorner: Dp,
    menuCorner: Dp,
    pill: @Composable (bottomCorner: Dp) -> Unit,
    items: @Composable ColumnScope.() -> Unit,
    modifier: Modifier = Modifier
) {
    val progress = rememberMenuProgress(expanded)
    val currentExpanded by rememberUpdatedState(expanded)
    val showMenu by remember { derivedStateOf { currentExpanded || progress.value > 0f } }
    var pillWidth by remember { mutableIntStateOf(0) }
    val density = LocalDensity.current
    // Read in composition on purpose: a shape's outline is only rebuilt
    // when the shape changes.
    val bottom = pillCorner + (EditorFrame.Joint - pillCorner) * progress.value.coerceIn(0f, 1f)
    val outerPx = with(density) { menuCorner.toPx() }
    val jointPx = with(density) { EditorFrame.Joint.toPx() }

    val overlay = LocalEditorOverlay.current?.takeIf { it.attached }
    var anchor by remember { mutableStateOf(Rect.Zero) }
    if (overlay != null) {
        val latestItems by rememberUpdatedState(items)
        val latestDismiss by rememberUpdatedState(onDismiss)
        DisposableEffect(showMenu, overlay) {
            val token = Any()
            if (showMenu) {
                overlay.show(token, { latestDismiss() }) {
                    OverlayMenuPanel(
                        origin = overlay.origin,
                        anchor = anchor,
                        above = false,
                        menuShape = DroppingShape(
                            progress.value.coerceIn(0f, 1f), outerPx, jointPx, anchor.width
                        ),
                        glassShape = DroppingShape(1f, outerPx, jointPx, anchor.width),
                        contentAlpha = { progress.menuContentAlpha() },
                        onDismiss = { latestDismiss() },
                        onMeasured = {},
                        items = latestItems
                    )
                }
            }
            onDispose { overlay.hide(token) }
        }
    }
    Box(
        modifier
            .onSizeChanged { pillWidth = it.width }
            .onGloballyPositioned { anchor = Rect(it.positionInRoot(), it.size.toSize()) }
    ) {
        pill(bottom)
        if (overlay == null && showMenu && pillWidth > 0) {
            Popup(
                popupPositionProvider = remember(density) {
                    BelowPillEndPosition(with(density) { EditorFrame.Cut.roundToPx() })
                },
                onDismissRequest = onDismiss,
                properties = PopupProperties(focusable = true)
            ) {
                val pillPx = pillWidth.toFloat()
                Column(
                    modifier = Modifier
                        .widthIn(min = with(density) { pillWidth.toDp() }, max = MenuMaxWidth)
                        .width(IntrinsicSize.Max)
                        .graphicsLayer {
                            shape = DroppingShape(
                                progress.value.coerceIn(0f, 1f), outerPx, jointPx, pillPx
                            )
                            clip = true
                        }
                        .background(opaqueMenuGlass())
                        .padding(4.dp)
                ) {
                    Box(Modifier.graphicsLayer { alpha = progress.menuContentAlpha() }) {
                        Column { items() }
                    }
                }
            }
        }
    }
}

/** The widest a menu that may outgrow its pill gets. */
private val MenuMaxWidth = 280.dp

/** A popup window cannot blur the editor: the glass's tint, opaque. */
@Composable
private fun opaqueMenuGlass(): Color = editorGlassColors().panelGlass.copy(alpha = 1f)

/**
 * One row of a pill menu: an optional [leading] glyph and the label; the
 * picked row wears the selection fill. Its corners sit 4 dp inside the
 * menu's ([corner]).
 */
@Composable
internal fun PillMenuItem(
    text: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    corner: Dp = EditorFrame.Fill,
    leading: (@Composable () -> Unit)? = null
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = EditorFrame.Control)
            .clip(RoundedCornerShape(corner))
            .background(if (selected) OnGlass.picked else Color.Transparent)
            .semantics { this.selected = selected }
            .clickable(enabled = enabled, role = Role.Button, onClickLabel = text, onClick = onClick)
            .padding(horizontal = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (leading != null) {
            Box(Modifier.padding(end = 10.dp)) { leading() }
        }
        Text(
            text = text,
            style = MaterialTheme.typography.labelLarge,
            color = when {
                !enabled -> MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f)
                selected -> OnGlass.onPicked
                else -> MaterialTheme.colorScheme.onSurface
            },
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )
    }
}

/** A hairline between groups of [PillMenuItem]s. */
@Composable
internal fun PillMenuDivider() {
    Box(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 10.dp, vertical = 4.dp)
            .height(1.dp)
            .background(MaterialTheme.colorScheme.onSurface.copy(alpha = 0.12f))
    )
}

/**
 * The rising menu's visible part: it grows from its bottom edge (just above
 * the pill), the outer [corner] on top. The corner over the pill's end is
 * the small joint; the start corner beyond a narrower pill takes [corner].
 * [t] is the open fraction.
 */
private class RisingShape(
    private val t: Float,
    private val corner: Float,
    private val jointRadius: Float,
    private val pillWidth: Float
) : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline {
        val height = size.height * t
        val radius = corner.coerceAtMost(height / 2f)
        val joint = jointRadius.coerceAtMost(height / 2f)
        val start = if (size.width > pillWidth + 1f) radius else joint
        val ltr = layoutDirection == LayoutDirection.Ltr
        return Outline.Rounded(
            RoundRect(
                left = 0f,
                top = size.height - height,
                right = size.width,
                bottom = size.height,
                topLeftCornerRadius = CornerRadius(radius),
                topRightCornerRadius = CornerRadius(radius),
                bottomRightCornerRadius = CornerRadius(if (ltr) joint else start),
                bottomLeftCornerRadius = CornerRadius(if (ltr) start else joint)
            )
        )
    }
}

/**
 * The drop menu's visible part: it unrolls from its top edge (just below
 * the pill). The corner under the pill is the small joint; the start
 * corner beyond a narrower pill and the bottom corners take [corner].
 */
private class DroppingShape(
    private val t: Float,
    private val corner: Float,
    private val jointRadius: Float,
    private val pillWidth: Float
) : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline {
        val height = size.height * t
        val radius = corner.coerceAtMost(height / 2f)
        val joint = jointRadius.coerceAtMost(height / 2f)
        val start = if (size.width > pillWidth + 1f) radius else joint
        val ltr = layoutDirection == LayoutDirection.Ltr
        return Outline.Rounded(
            RoundRect(
                left = 0f,
                top = 0f,
                right = size.width,
                bottom = height,
                topLeftCornerRadius = CornerRadius(if (ltr) start else joint),
                topRightCornerRadius = CornerRadius(if (ltr) joint else start),
                bottomRightCornerRadius = CornerRadius(radius),
                bottomLeftCornerRadius = CornerRadius(radius)
            )
        )
    }
}

/** Sits the menu [gap] above its pill, end edges aligned. */
private class AbovePillEndPosition(private val gap: Int) : PopupPositionProvider {
    override fun calculatePosition(
        anchorBounds: IntRect,
        windowSize: IntSize,
        layoutDirection: LayoutDirection,
        popupContentSize: IntSize
    ): IntOffset {
        val x = if (layoutDirection == LayoutDirection.Ltr) {
            anchorBounds.right - popupContentSize.width
        } else {
            anchorBounds.left
        }
        return IntOffset(
            x.coerceIn(0, (windowSize.width - popupContentSize.width).coerceAtLeast(0)),
            anchorBounds.top - popupContentSize.height - gap
        )
    }
}

/** Sits the menu [gap] below its pill, end edges aligned. */
private class BelowPillEndPosition(private val gap: Int) : PopupPositionProvider {
    override fun calculatePosition(
        anchorBounds: IntRect,
        windowSize: IntSize,
        layoutDirection: LayoutDirection,
        popupContentSize: IntSize
    ): IntOffset {
        val x = if (layoutDirection == LayoutDirection.Ltr) {
            anchorBounds.right - popupContentSize.width
        } else {
            anchorBounds.left
        }
        return IntOffset(
            x.coerceIn(0, (windowSize.width - popupContentSize.width).coerceAtLeast(0)),
            anchorBounds.bottom + gap
        )
    }
}

/**
 * Menus drawn in the editor's own window, over everything, so their glass
 * blurs the photo like every other surface (a popup is a window of its own
 * and cannot sample it). One menu at a time; Back closes it first.
 */
internal class EditorOverlayState {
    internal var content by mutableStateOf<(@Composable () -> Unit)?>(null)
        private set
    private var owner: Any? = null
    private var dismissAction: (() -> Unit)? = null
    var attached by mutableStateOf(false)
        internal set
    var origin by mutableStateOf(Offset.Zero)
        internal set
    val isOpen: Boolean get() = content != null

    fun show(token: Any, onDismiss: () -> Unit, menu: @Composable () -> Unit) {
        owner = token
        dismissAction = onDismiss
        content = menu
    }

    fun hide(token: Any) {
        if (owner === token) {
            owner = null
            dismissAction = null
            content = null
        }
    }

    fun dismiss() {
        dismissAction?.invoke()
    }
}

internal val LocalEditorOverlay = staticCompositionLocalOf<EditorOverlayState?> { null }

/** Where [EditorOverlayState] menus appear; place it over everything, full size. */
@Composable
internal fun EditorOverlayLayer(state: EditorOverlayState, modifier: Modifier = Modifier) {
    DisposableEffect(state) {
        state.attached = true
        onDispose { state.attached = false }
    }
    Box(modifier.fillMaxSize().onGloballyPositioned { state.origin = it.positionInRoot() }) {
        state.content?.invoke()
    }
}

/** A tap-away layer plus the glass menu panel beside its [anchor] (root coordinates). */
@Composable
private fun OverlayMenuPanel(
    origin: Offset,
    anchor: Rect,
    above: Boolean,
    menuShape: Shape,
    /** The open menu's own outline (small joint corner at the pill): the glass is cut to it. */
    glassShape: Shape,
    contentAlpha: () -> Float,
    onDismiss: () -> Unit,
    /** The menu's measured height, so its host can pick a side. */
    onMeasured: (Int) -> Unit,
    items: @Composable ColumnScope.() -> Unit
) {
    val density = LocalDensity.current
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    var menuSize by remember { mutableStateOf(IntSize.Zero) }
    Box(Modifier.fillMaxSize().pointerInput(Unit) { detectTapGestures { onDismiss() } })
    val anchorWidth = with(density) { anchor.width.toDp() }
    Column(
        Modifier
            // Root coordinates: never mirrored for a right-to-left layout.
            .absoluteOffset {
                val gap = EditorFrame.Cut.roundToPx()
                // End edges aligned; a menu wider than its pill grows toward
                // the start, never past the window's edge.
                val x = if (rtl) anchor.left else (anchor.right - menuSize.width).coerceAtLeast(origin.x)
                val y = if (above) anchor.top - gap - menuSize.height else anchor.bottom + gap
                IntOffset((x - origin.x).roundToInt(), (y - origin.y).roundToInt())
            }
            .widthIn(min = anchorWidth, max = MenuMaxWidth)
            .width(IntrinsicSize.Max)
            .onSizeChanged {
                menuSize = it
                onMeasured(it.height)
            }
            .graphicsLayer {
                shape = menuShape
                clip = true
            }
            .editorSheetBlur(glassShape)
            // Taps on the menu itself never reach the tap-away layer.
            .pointerInput(Unit) { detectTapGestures { } }
            .padding(4.dp)
    ) {
        Box(Modifier.graphicsLayer { alpha = contentAlpha() }) { Column { items() } }
    }
}
