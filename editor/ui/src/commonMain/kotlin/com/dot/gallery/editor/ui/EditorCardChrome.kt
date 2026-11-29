package com.dot.gallery.editor.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import com.dot.gallery.editor.ui.generated.resources.Res
import com.dot.gallery.editor.ui.generated.resources.editor_card_show_less
import com.dot.gallery.editor.ui.generated.resources.editor_card_show_more
import com.dot.gallery.editor.ui.icons.EditorSymbols
import com.dot.gallery.editor.ui.icons.RestartAlt
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource

internal const val TAG_CARD_EXPAND_HINT = "editor.card.expandHint"

/**
 * The strip at the foot of an expandable card that holds its
 * [PhotoCardExpandHint]: the 26 dp arrow and a dp either side, so the arrow
 * ends just above the card's edge, close to the dock under it.
 */
internal val PhotoToolExpandHintHeight = 28.dp

/**
 * "There is more": a small arrow at the foot of a card that opens further,
 * pointing up, its shaft breaking into ever shorter dashes downwards (a
 * stepped fade, not a gradient). Open, it turns over to point down. A tap
 * opens or closes the card, like dragging its handle.
 */
@Composable
internal fun PhotoCardExpandHint(
    expanded: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val rotation by animateFloatAsState(
        targetValue = if (expanded) 180f else 0f,
        animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
        label = "expandHint"
    )
    val ink = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.75f)
    Box(
        modifier = modifier
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                role = Role.Button,
                onClickLabel = stringResource(
                    if (expanded) Res.string.editor_card_show_less
                    else Res.string.editor_card_show_more
                ),
                onClick = onClick
            )
            .testTag(TAG_CARD_EXPAND_HINT),
        contentAlignment = Alignment.Center
    ) {
        Canvas(
            Modifier
                .size(width = 18.dp, height = 26.dp)
                .graphicsLayer { rotationZ = rotation }
        ) {
            val cx = size.width / 2f
            val stroke = 2.2.dp.toPx()
            val tip = 1.5.dp.toPx()
            val arm = 6.dp.toPx()
            drawLine(ink, Offset(cx - arm, tip + arm), Offset(cx, tip), stroke, StrokeCap.Round)
            drawLine(ink, Offset(cx, tip), Offset(cx + arm, tip + arm), stroke, StrokeCap.Round)
            // The shaft fades out in steps, each dash shorter than the last
            // and each gap longer (flat ends, so the gaps stay crisp even on
            // a low-resolution screen).
            val dashes = listOf(2.5f to 9f, 12.5f to 16f, 19f to 21f, 24f to 25f)
            for ((from, to) in dashes) {
                drawLine(
                    ink,
                    Offset(cx, from.dp.toPx()),
                    Offset(cx, to.dp.toPx()),
                    stroke,
                    StrokeCap.Butt
                )
            }
        }
    }
}

/**
 * A bottom sheet in the editor's glass, drawn in the editor's own window (a
 * modal sheet's separate window cannot blur the photo). It slides up over
 * a light scrim and rests with its top edge at [restingTop]; pulling its
 * fixed parts up opens it to the full height. Dragging its handle down, or
 * pulling the content down once it is scrolled to the top, takes it away
 * with the finger.
 */
@Composable
internal fun EditorGlassSheetOverlay(
    visible: Boolean,
    onDismiss: () -> Unit,
    /** Where the resting sheet's top edge sits, from the overlay's top. */
    restingTop: Dp,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit
) {
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    val latestDismiss by rememberUpdatedState(onDismiss)
    var drag by remember { mutableFloatStateOf(0f) }
    // Pulled up, the sheet opens to the full height under the status bar.
    var full by remember { mutableStateOf(false) }
    LaunchedEffect(visible) {
        if (visible) {
            drag = 0f
            full = false
        }
    }
    fun settle(cancelled: Boolean = false) {
        val start = drag
        if (start <= 0f) return
        scope.launch {
            if (!cancelled && start > with(density) { 96.dp.toPx() }) {
                latestDismiss()
            } else {
                animate(start, 0f, animationSpec = spring(stiffness = Spring.StiffnessMediumLow)) { v, _ ->
                    drag = v
                }
            }
        }
    }
    val pullDown = remember {
        object : NestedScrollConnection {
            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                if (drag > 0f && available.y < 0f) {
                    val used = maxOf(available.y, -drag)
                    drag += used
                    return Offset(0f, used)
                }
                return Offset.Zero
            }

            override fun onPostScroll(
                consumed: Offset,
                available: Offset,
                source: NestedScrollSource
            ): Offset {
                if (available.y > 0f && source != NestedScrollSource.SideEffect) {
                    drag += available.y
                    return Offset(0f, available.y)
                }
                return Offset.Zero
            }

            override suspend fun onPreFling(available: Velocity): Velocity {
                if (drag > 0f) {
                    settle()
                    return available
                }
                return Velocity.Zero
            }
        }
    }
    BoxWithConstraints(modifier.fillMaxSize()) {
        val topInset = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
        // A window too short for the resting top keeps half its height for
        // the list.
        val restingHeight = (maxHeight - restingTop).coerceAtLeast(maxHeight / 2)
        val sheetHeight by animateDpAsState(
            if (full) (maxHeight - topInset).coerceAtLeast(restingHeight)
            else restingHeight,
            animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
            label = "glassSheetHeight"
        )
        AnimatedVisibility(visible = visible, enter = fadeIn(), exit = fadeOut()) {
            Box(
                Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.32f))
                    .pointerInput(Unit) { detectTapGestures { latestDismiss() } }
            )
        }
        AnimatedVisibility(
            visible = visible,
            modifier = Modifier.align(Alignment.BottomCenter),
            enter = slideInVertically(spring(stiffness = Spring.StiffnessMediumLow)) { it },
            exit = slideOutVertically(tween(200)) { it }
        ) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .height(sheetHeight)
                    .offset { IntOffset(0, drag.roundToInt()) }
                    .editorSheetBlur(
                        RoundedCornerShape(
                            topStart = EditorV2Layout.PanelTopCorner,
                            topEnd = EditorV2Layout.PanelTopCorner
                        )
                    )
                    .nestedScroll(pullDown)
                    // Taps on the sheet itself never reach the scrim.
                    .pointerInput(Unit) { detectTapGestures { } }
                    // A downward drag on anything that does not scroll (the
                    // handle, title, search, chips) takes the sheet with the
                    // finger.
                    .pointerInput(Unit) {
                        val slop = viewConfiguration.touchSlop
                        awaitEachGesture {
                            val down = awaitFirstDown(requireUnconsumed = false)
                            var tracking = false
                            var cancelled = false
                            var total = Offset.Zero
                            while (true) {
                                val event = awaitPointerEvent()
                                val change = event.changes.firstOrNull { it.id == down.id } ?: break
                                if (!change.pressed) {
                                    // A cancel arrives as a consumed up.
                                    cancelled = change.isConsumed
                                    break
                                }
                                if (!tracking && change.isConsumed) break
                                val delta = change.positionChange()
                                if (!tracking) {
                                    total += delta
                                    if (abs(total.y) > slop) {
                                        if (abs(total.y) > abs(total.x) && total.y > 0f) {
                                            tracking = true
                                        } else {
                                            // Up opens the sheet the whole way.
                                            if (abs(total.y) > abs(total.x)) {
                                                change.consume()
                                                full = true
                                            }
                                            break
                                        }
                                    } else if (abs(total.x) > slop) {
                                        break
                                    }
                                }
                                if (tracking) {
                                    change.consume()
                                    drag = (drag + delta.y).coerceAtLeast(0f)
                                }
                            }
                            // A cancelled pull springs back.
                            if (tracking) settle(cancelled)
                        }
                    }
                    // The editor ignores the keyboard, so the sheet makes
                    // room for it itself: the list ends above the keys while
                    // the search field has focus.
                    .imePadding()
            ) {
                // The same 32 dp handle area as the home's sheet.
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(32.dp)
                        .testTag(TAG_MODAL_DRAG_HANDLE),
                    contentAlignment = Alignment.Center
                ) {
                    Box(
                        Modifier
                            .size(width = 32.dp, height = 4.dp)
                            .clip(RoundedCornerShape(2.dp))
                            .background(MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f))
                    )
                }
                content()
            }
        }
    }
}

/**
 * A large window's in-panel reset: the restart glyph and the reset's own
 * label as a text button at the panel's foot, where Colour has it. The
 * phone card's tools reset from the bar under the header instead.
 */
@Composable
internal fun PanelResetButton(
    label: String,
    enabled: Boolean,
    onClick: () -> Unit,
    tag: String,
    modifier: Modifier = Modifier
) {
    TextButton(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier
            .heightIn(min = 48.dp)
            .testTag(tag)
    ) {
        Icon(
            imageVector = EditorSymbols.RestartAlt,
            contentDescription = null,
            modifier = Modifier.padding(end = 8.dp).size(18.dp)
        )
        Text(label, maxLines = 1, softWrap = false)
    }
}
