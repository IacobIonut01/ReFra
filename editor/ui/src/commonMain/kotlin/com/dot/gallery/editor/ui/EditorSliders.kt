package com.dot.gallery.editor.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.PressGestureScope
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.dot.gallery.editor.ui.icons.EditorSymbols
import com.dot.gallery.editor.ui.icons.KeyboardArrowLeft
import com.dot.gallery.editor.ui.icons.KeyboardArrowRight
import com.dot.gallery.editor.ui.icons.RestartAlt
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.roundToInt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/*
 * The editor's three slider shapes share one look: a value pill that sits
 * flush on the part you drag — light with dark text at the neutral value,
 * the accent once the value is changed (or being changed) — with a reset
 * circle in it while the value is changed.
 *  - Tap zones (Light, Colour, the finishing tools): [EditorRulerSlab].
 *  - Rail (Markup, Looks): [EditorRailSlider], a filled capsule with − and +
 *    in its ends.
 *  - Band (Crop): [EditorBandRuler], a fixed centre needle over a moving
 *    scale.
 */

/**
 * The value pill's fill: the accent while the value is changed ([accent]),
 * otherwise light on the dark editor (dark on the light one).
 */
@Composable
internal fun sliderPillColor(accent: Boolean = false): Color =
    if (accent) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface

/** Text and icons on [sliderPillColor]. */
@Composable
internal fun sliderPillContent(accent: Boolean = false): Color =
    if (accent) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.surface

/** How long a press waits before it starts repeating, and the repeat rate. */
internal const val STEP_HOLD_MS = 420L
internal const val STEP_REPEAT_MS = 70L

/**
 * One press on a stepping control. A quick tap applies one step ([apply],
 * one history entry); holding past [STEP_HOLD_MS] keeps stepping every
 * [STEP_REPEAT_MS] as a single interaction ([begin] … [update] … [commit])
 * until the finger lifts. A rejected [begin] (another interaction owns the
 * draft) steps nothing.
 */
internal suspend fun PressGestureScope.stepWhileHeld(
    scope: CoroutineScope,
    canAct: () -> Boolean,
    current: () -> Float,
    delta: Float,
    range: ClosedFloatingPointRange<Float>,
    apply: (Float) -> Unit,
    begin: () -> Unit,
    update: (Float) -> Unit,
    commit: () -> Unit,
    haptic: () -> Unit
) {
    if (!canAct()) return
    val unit = abs(delta).coerceAtLeast(1e-6f)
    fun next(from: Float) =
        (((from + delta) / unit).roundToInt() * unit).coerceIn(range.start, range.endInclusive)
    var began = false
    val job = scope.launch {
        delay(STEP_HOLD_MS)
        try {
            begin()
        } catch (rejected: IllegalStateException) {
            return@launch
        }
        began = true
        var value = current()
        while (isActive) {
            val stepped = next(value)
            if (stepped == value) break
            value = stepped
            update(value)
            haptic()
            delay(STEP_REPEAT_MS)
        }
    }
    val released = tryAwaitRelease()
    job.cancel()
    if (began) {
        commit()
    } else if (released) {
        apply(next(current()))
        haptic()
    }
}

/**
 * The value pill: [text] (tap: [onClick], double tap: [onDoubleClick]), a
 * reset circle while [showReset], and optional [leading] / [trailing]
 * controls (the band's step arrows) that own their own presses. It wears
 * the accent while [accent]. [valueTag] and [valueActions] (the reset as an
 * accessibility action) sit on the tappable value itself, so the node a
 * screen reader focuses carries the tap and the reset together.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun SliderValuePill(
    text: String,
    enabled: Boolean,
    showReset: Boolean,
    clickLabel: String,
    modifier: Modifier = Modifier,
    height: Dp = 28.dp,
    onClick: (() -> Unit)? = null,
    onDoubleClick: (() -> Unit)? = null,
    onReset: (() -> Unit)? = null,
    resetLabel: String? = null,
    resetTag: String? = null,
    leading: (@Composable () -> Unit)? = null,
    trailing: (@Composable () -> Unit)? = null,
    accent: Boolean = false,
    valueTag: String? = null,
    valueActions: List<CustomAccessibilityAction> = emptyList()
) {
    val fill by animateColorAsState(
        sliderPillColor(accent).copy(alpha = if (enabled) 1f else 0.5f),
        label = "valuePill"
    )
    val content by animateColorAsState(sliderPillContent(accent), label = "valuePillContent")
    Row(
        modifier = modifier
            .height(height)
            .clip(RoundedCornerShape(height / 2))
            .background(fill)
            .padding(horizontal = if (leading != null) 2.dp else 0.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        leading?.invoke()
        Box(
            modifier = Modifier
                .fillMaxHeight()
                .then(
                    if (onClick != null || onDoubleClick != null) {
                        Modifier.combinedClickable(
                            enabled = enabled,
                            role = Role.Button,
                            onClickLabel = clickLabel,
                            onDoubleClick = onDoubleClick,
                            onClick = { onClick?.invoke() }
                        )
                    } else {
                        Modifier
                    }
                )
                .then(
                    if (valueActions.isNotEmpty()) {
                        Modifier.semantics { customActions = valueActions }
                    } else {
                        Modifier
                    }
                )
                .then(if (valueTag != null) Modifier.testTag(valueTag) else Modifier)
                .padding(
                    start = if (leading != null) 4.dp else 11.dp,
                    end = if (trailing != null || showReset) 4.dp else 11.dp
                ),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = text,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold,
                color = content,
                maxLines = 1,
                softWrap = false
            )
        }
        AnimatedVisibility(
            visible = showReset && onReset != null,
            enter = fadeIn() + expandHorizontally(),
            exit = fadeOut() + shrinkHorizontally()
        ) {
            Box(
                modifier = Modifier
                    .padding(end = if (trailing != null) 0.dp else 4.dp)
                    .size(20.dp)
                    .clip(CircleShape)
                    .background(content.copy(alpha = 0.12f))
                    .clickable(enabled = enabled, role = Role.Button, onClickLabel = resetLabel) {
                        onReset?.invoke()
                    }
                    .then(if (resetTag != null) Modifier.testTag(resetTag) else Modifier),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = EditorSymbols.RestartAlt,
                    contentDescription = resetLabel,
                    tint = content,
                    modifier = Modifier.size(13.dp)
                )
            }
        }
        trailing?.invoke()
    }
}

/** A round press target that steps per tap and repeats while held. */
@Composable
private fun StepTarget(
    label: String,
    enabled: Boolean,
    tag: String,
    size: Dp,
    stepper: suspend PressGestureScope.() -> Unit,
    onAccessibilityStep: () -> Unit,
    content: @Composable () -> Unit
) {
    val latestStepper by rememberUpdatedState(stepper)
    Box(
        modifier = Modifier
            .size(size)
            .clip(CircleShape)
            .then(
                if (enabled) {
                    Modifier.pointerInput(Unit) {
                        detectTapGestures(onPress = { latestStepper(this) })
                    }
                } else {
                    Modifier
                }
            )
            .semantics {
                role = Role.Button
                contentDescription = label
                if (!enabled) disabled()
                onClick { onAccessibilityStep(); true }
            }
            .testTag(tag),
        contentAlignment = Alignment.Center
    ) { content() }
}

/** [raw] snapped to [step] on [range], with a small detent at [origin]. */
internal fun quantize(
    raw: Float,
    range: ClosedFloatingPointRange<Float>,
    step: Float,
    origin: Float
): Float {
    val snapped = ((raw / step).roundToInt() * step).coerceIn(range.start, range.endInclusive)
    val window = max(step, (range.endInclusive - range.start) * 0.01f)
    return if (abs(snapped - origin) <= window) origin else snapped
}

/**
 * D — the rail: a filled capsule from the origin (0, or the start of a
 * one-sided range) to the value, the value printed at the edge you drag
 * (inside the fill when it fits, beside it otherwise), − and + in the
 * capsule's ends (hold to repeat). Drag or tap anywhere on the track to set
 * the value; a tap on the printed value opens exact entry ([onOpenEntry]).
 * When [onResetValue] is given, a reset circle rides beside the value
 * while [showReset].
 */
@Composable
internal fun EditorRailSlider(
    value: Float,
    display: String,
    range: ClosedFloatingPointRange<Float>,
    step: Float,
    description: String,
    enabled: Boolean,
    interactionActive: Boolean,
    identity: Any,
    sliderTag: String,
    valueTag: String,
    stepKey: String,
    decreaseLabel: String,
    increaseLabel: String,
    onBeginInteraction: () -> Unit,
    onUpdateInteraction: (Float) -> Unit,
    onCommitInteraction: () -> Unit,
    onCancelInteraction: () -> Unit,
    onApplyStep: (Float) -> Unit,
    modifier: Modifier = Modifier,
    origin: Float = if (range.start < 0f) 0f else range.start,
    onOpenEntry: (() -> Unit)? = null,
    onResetValue: (() -> Unit)? = null,
    resetLabel: String? = null,
    showReset: Boolean = false,
    /** The value is changed (or being changed): the fill wears the accent. */
    accent: Boolean = false
) {
    val scope = rememberCoroutineScope()
    val haptics = LocalHapticFeedback.current
    val density = LocalDensity.current
    var gestureOpen by remember { mutableStateOf(false) }
    val canAct = enabled && (!interactionActive || gestureOpen)
    val latestValue by rememberUpdatedState(value)
    val latestCanAct by rememberUpdatedState(enabled && !interactionActive)
    val latestBegin by rememberUpdatedState(onBeginInteraction)
    val latestUpdate by rememberUpdatedState(onUpdateInteraction)
    val latestCommit by rememberUpdatedState(onCommitInteraction)
    val latestCancel by rememberUpdatedState(onCancelInteraction)
    val latestApply by rememberUpdatedState(onApplyStep)
    val latestOpen by rememberUpdatedState(onOpenEntry)
    val latestReset by rememberUpdatedState(onResetValue)
    fun tick() = haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)

    // An interaction that ended elsewhere (a parameter or tool switch)
    // drops the flag; leaving composition mid-gesture cancels it.
    LaunchedEffect(interactionActive) { if (!interactionActive) gestureOpen = false }
    DisposableEffect(identity) {
        onDispose {
            if (gestureOpen) {
                gestureOpen = false
                latestCancel()
            }
        }
    }

    val pill by animateColorAsState(sliderPillColor(accent), label = "railFill")
    val onPill by animateColorAsState(sliderPillContent(accent), label = "railFillContent")
    val ink = MaterialTheme.colorScheme.onSurface
    val alpha = if (enabled) 1f else 0.38f

    @Composable
    fun stepButton(dir: Int) {
        StepTarget(
            label = if (dir < 0) decreaseLabel else increaseLabel,
            enabled = enabled,
            tag = "editor.rail.${if (dir < 0) "minus" else "plus"}.$stepKey",
            size = 44.dp,
            stepper = {
                stepWhileHeld(
                    scope = scope,
                    canAct = { latestCanAct },
                    current = { latestValue },
                    delta = dir * step,
                    range = range,
                    apply = { latestApply(it) },
                    begin = { latestBegin(); gestureOpen = true },
                    update = { latestUpdate(it) },
                    commit = { gestureOpen = false; latestCommit() },
                    haptic = { tick() }
                )
            },
            onAccessibilityStep = {
                if (latestCanAct) {
                    latestApply((latestValue + dir * step).coerceIn(range.start, range.endInclusive))
                }
            }
        ) {
            Text(
                text = if (dir < 0) "−" else "+",
                style = MaterialTheme.typography.titleMedium,
                color = ink.copy(alpha = alpha)
            )
        }
    }

    Row(
        modifier = modifier
            .fillMaxWidth()
            .height(44.dp)
            .clip(RoundedCornerShape(EditorFrame.Inner))
            .background(OnGlass.rest),
        verticalAlignment = Alignment.CenterVertically
    ) {
        stepButton(-1)
        BoxWithConstraints(
            modifier = Modifier
                .weight(1f)
                .fillMaxHeight()
                .padding(vertical = 4.dp)
                .semantics {
                    contentDescription = description
                    if (!enabled) disabled()
                    progressBarRangeInfo = ProgressBarRangeInfo(
                        current = value.coerceIn(range.start, range.endInclusive),
                        range = range,
                        steps = 0
                    )
                    setProgress { target ->
                        if (!latestCanAct || !target.isFinite()) return@setProgress false
                        latestApply(target.coerceIn(range.start, range.endInclusive))
                        true
                    }
                }
                .pointerInput(identity) {
                    detectTapGestures(onTap = { offset ->
                        if (!latestCanAct) return@detectTapGestures
                        val raw = range.start + offset.x / size.width.coerceAtLeast(1) *
                            (range.endInclusive - range.start)
                        latestApply(quantize(raw, range, step, origin))
                        tick()
                    })
                }
                .pointerInput(identity) {
                    var emitted = Float.NaN
                    var began = false
                    fun at(x: Float) = quantize(
                        range.start + x / size.width.coerceAtLeast(1) *
                            (range.endInclusive - range.start),
                        range,
                        step,
                        origin
                    )
                    detectHorizontalDragGestures(
                        onDragStart = { offset ->
                            if (!latestCanAct) return@detectHorizontalDragGestures
                            try {
                                latestBegin()
                            } catch (rejected: IllegalStateException) {
                                return@detectHorizontalDragGestures
                            }
                            began = true
                            gestureOpen = true
                            emitted = at(offset.x)
                            latestUpdate(emitted)
                        },
                        onDragEnd = {
                            if (began) {
                                began = false
                                gestureOpen = false
                                latestCommit()
                            }
                        },
                        onDragCancel = {
                            if (began) {
                                began = false
                                gestureOpen = false
                                latestCancel()
                            }
                        },
                        onHorizontalDrag = { change, _ ->
                            if (!began) return@detectHorizontalDragGestures
                            change.consume()
                            val next = at(change.position.x)
                            if (next != emitted) {
                                val crossed = (emitted - origin) * (next - origin) <= 0f ||
                                    next == range.start || next == range.endInclusive
                                emitted = next
                                if (crossed) tick()
                                latestUpdate(next)
                            }
                        }
                    )
                }
                .testTag(sliderTag)
        ) {
            val w = maxWidth
            val span = (range.endInclusive - range.start).takeIf { it > 0f } ?: 1f
            fun frac(v: Float) = ((v - range.start) / span).coerceIn(0f, 1f)
            val a = frac(origin)
            val b = frac(value)
            val up = value >= origin
            val fillStart = w * minOf(a, b)
            val fillWidth = w * abs(b - a)
            val edge = w * b
            // The origin mark of a two-sided range.
            if (range.start < 0f) {
                Box(
                    Modifier
                        .align(Alignment.CenterStart)
                        .offset(x = w * a - 1.dp)
                        .width(2.dp)
                        .height(18.dp)
                        .background(ink.copy(alpha = 0.45f * alpha), RoundedCornerShape(1.dp))
                )
            }
            Box(
                Modifier
                    .offset(x = fillStart)
                    .width(fillWidth)
                    .fillMaxHeight()
                    // 4 dp inside the rail: concentric with it.
                    .clip(RoundedCornerShape(EditorFrame.Fill))
                    .background(pill.copy(alpha = alpha))
            )
            // A grip line just inside the moving edge says "drag me".
            if (fillWidth > 16.dp) {
                Box(
                    Modifier
                        .align(Alignment.CenterStart)
                        .offset(x = if (up) edge - 9.dp else edge + 6.dp)
                        .width(3.dp)
                        .height(16.dp)
                        .background(onPill.copy(alpha = 0.3f), RoundedCornerShape(2.dp))
                )
            }
            var labelWidthPx by remember { mutableIntStateOf(0) }
            val valuePress = remember { MutableInteractionSource() }
            val labelWidth = with(density) { labelWidthPx.toDp() }
            val inside = fillWidth >= labelWidth + 26.dp
            val rawX = if (up == inside) edge - 14.dp - labelWidth else edge + 14.dp
            val labelX = rawX.coerceIn(4.dp, (w - labelWidth - 4.dp).coerceAtLeast(4.dp))
            val labelInk = if (inside) onPill else ink
            Row(
                modifier = Modifier
                    .align(Alignment.CenterStart)
                    .offset(x = labelX)
                    .onSizeChanged { labelWidthPx = it.width }
                    // The value itself opens exact entry and never moves
                    // the value by being tapped; a screen reader reads it
                    // as one button with its text.
                    .then(
                        if (onOpenEntry != null) {
                            Modifier.clickable(
                                interactionSource = valuePress,
                                indication = null,
                                role = Role.Button
                            ) { if (latestCanAct) latestOpen?.invoke() }
                        } else {
                            Modifier.semantics(mergeDescendants = true) {}
                        }
                    )
                    .testTag(valueTag),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = display,
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = labelInk.copy(alpha = alpha),
                    maxLines = 1,
                    softWrap = false
                )
                AnimatedVisibility(
                    visible = showReset && onResetValue != null && !interactionActive,
                    enter = fadeIn() + expandHorizontally(),
                    exit = fadeOut() + shrinkHorizontally()
                ) {
                    Box(
                        modifier = Modifier
                            .padding(start = 6.dp)
                            .size(20.dp)
                            .clip(CircleShape)
                            .background(labelInk.copy(alpha = 0.14f))
                            .clickable(enabled = canAct, role = Role.Button, onClickLabel = resetLabel) {
                                if (latestCanAct) latestReset?.invoke()
                            }
                            .then(
                                if (resetLabel != null) {
                                    Modifier.semantics {
                                        customActions = listOf(
                                            CustomAccessibilityAction(resetLabel) {
                                                if (latestCanAct) latestReset?.invoke()
                                                latestCanAct
                                            }
                                        )
                                    }
                                } else {
                                    Modifier
                                }
                            ),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = EditorSymbols.RestartAlt,
                            contentDescription = resetLabel,
                            tint = labelInk,
                            modifier = Modifier.size(13.dp)
                        )
                    }
                }
            }
        }
        stepButton(1)
    }
}

/**
 * B — the band: the needle stays in the middle and the scale slides
 * underneath, so a drag can be as fine as the finger likes. The value pill
 * sits flush on the needle and carries the step arrows (tap: one step,
 * hold: repeat); a tap on the value opens exact entry ([onOpenEntry]), a
 * double tap or the pill's reset circle resets. The band's ends fade out.
 */
@Composable
internal fun EditorBandRuler(
    label: String,
    value: Float,
    display: String,
    range: ClosedFloatingPointRange<Float>,
    step: Float,
    scale: RulerScale,
    description: String,
    enabled: Boolean,
    interactionActive: Boolean,
    identity: Any,
    sliderTag: String,
    valueTag: String,
    decreaseLabel: String,
    increaseLabel: String,
    onOpenEntry: () -> Unit,
    onBeginInteraction: () -> Unit,
    onUpdateInteraction: (Float) -> Unit,
    onCommitInteraction: () -> Unit,
    onCancelInteraction: () -> Unit,
    onApplyStep: (Float) -> Unit,
    modifier: Modifier = Modifier,
    onResetValue: (() -> Unit)? = null,
    resetLabel: String? = null
) {
    val scope = rememberCoroutineScope()
    val haptics = LocalHapticFeedback.current
    val textMeasurer = rememberTextMeasurer()
    var gestureOpen by remember { mutableStateOf(false) }
    val latestValue by rememberUpdatedState(value)
    val latestCanAct by rememberUpdatedState(enabled && !interactionActive)
    val latestBegin by rememberUpdatedState(onBeginInteraction)
    val latestUpdate by rememberUpdatedState(onUpdateInteraction)
    val latestCommit by rememberUpdatedState(onCommitInteraction)
    val latestCancel by rememberUpdatedState(onCancelInteraction)
    val latestApply by rememberUpdatedState(onApplyStep)
    val latestOpen by rememberUpdatedState(onOpenEntry)
    val latestReset by rememberUpdatedState(onResetValue)
    fun tick() = haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)

    LaunchedEffect(interactionActive) { if (!interactionActive) gestureOpen = false }
    DisposableEffect(identity) {
        onDispose {
            if (gestureOpen) {
                gestureOpen = false
                latestCancel()
            }
        }
    }

    // Off zero (or while dragging) the pill and its needle wear the accent.
    val changed = abs(value) > 1e-4f || interactionActive
    val pill by animateColorAsState(sliderPillColor(changed), label = "bandPill")
    val onPill = sliderPillContent(changed)
    val ink = MaterialTheme.colorScheme.onSurface
    val alpha = if (enabled) 1f else 0.38f
    val labelStyle = MaterialTheme.typography.labelSmall.copy(
        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = alpha)
    )
    // A compact pill, lifted a little off the ticks.
    val pillHeight = 26.dp
    val labelLine = with(LocalDensity.current) { labelStyle.lineHeight.toDp() }
    // Ticks hang 6 dp under the pill; the checkpoint labels ride below them.
    val bandHeight = 23.dp + labelLine
    // One minor step of the scale is this wide; ±45° is a ~360 dp band.
    val minorWidth = 10.dp

    @Composable
    fun arrow(dir: Int) {
        StepTarget(
            label = if (dir < 0) decreaseLabel else increaseLabel,
            enabled = enabled,
            tag = "editor.band.${if (dir < 0) "minus" else "plus"}",
            size = 22.dp,
            stepper = {
                stepWhileHeld(
                    scope = scope,
                    canAct = { latestCanAct },
                    current = { latestValue },
                    delta = dir * step,
                    range = range,
                    apply = { latestApply(it) },
                    begin = { latestBegin(); gestureOpen = true },
                    update = { latestUpdate(it) },
                    commit = { gestureOpen = false; latestCommit() },
                    haptic = { tick() }
                )
            },
            onAccessibilityStep = {
                if (latestCanAct) {
                    latestApply((latestValue + dir * step).coerceIn(range.start, range.endInclusive))
                }
            }
        ) {
            Icon(
                imageVector = if (dir < 0) {
                    EditorSymbols.KeyboardArrowLeft
                } else {
                    EditorSymbols.KeyboardArrowRight
                },
                contentDescription = null,
                tint = onPill,
                modifier = Modifier.size(16.dp)
            )
        }
    }

    Box(modifier.fillMaxWidth().height(pillHeight + bandHeight)) {
        Column(Modifier.fillMaxWidth()) {
            Box(Modifier.fillMaxWidth().height(pillHeight), contentAlignment = Alignment.Center) {
                SliderValuePill(
                    text = display,
                    enabled = enabled,
                    showReset = abs(value) > 1e-4f && !interactionActive,
                    clickLabel = label,
                    height = pillHeight,
                    onClick = { if (latestCanAct) latestOpen() },
                    onDoubleClick = if (onResetValue != null) {
                        { if (latestCanAct) latestReset?.invoke() }
                    } else {
                        null
                    },
                    onReset = if (onResetValue != null) {
                        { if (latestCanAct) latestReset?.invoke() }
                    } else {
                        null
                    },
                    resetLabel = resetLabel,
                    leading = { arrow(-1) },
                    trailing = { arrow(1) },
                    accent = changed,
                    valueTag = valueTag,
                    valueActions = resetActions(resetLabel, onResetValue != null) {
                        if (latestCanAct) latestReset?.invoke()
                        latestCanAct
                    }
                )
            }
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(bandHeight)
                    .semantics {
                        contentDescription = description
                        if (!enabled) disabled()
                        progressBarRangeInfo = ProgressBarRangeInfo(
                            current = value.coerceIn(range.start, range.endInclusive),
                            range = range,
                            steps = 0
                        )
                        setProgress { target ->
                            if (!latestCanAct || !target.isFinite()) return@setProgress false
                            latestApply(target.coerceIn(range.start, range.endInclusive))
                            true
                        }
                    }
                    .pointerInput(identity) {
                        val unitsPerPx = scale.minor / minorWidth.toPx()
                        var start = 0f
                        var travelled = 0f
                        var emitted = Float.NaN
                        var began = false
                        detectHorizontalDragGestures(
                            onDragStart = {
                                if (!latestCanAct) return@detectHorizontalDragGestures
                                try {
                                    latestBegin()
                                } catch (rejected: IllegalStateException) {
                                    return@detectHorizontalDragGestures
                                }
                                began = true
                                gestureOpen = true
                                start = latestValue
                                travelled = 0f
                                emitted = start
                            },
                            onDragEnd = {
                                if (began) {
                                    began = false
                                    gestureOpen = false
                                    latestCommit()
                                }
                            },
                            onDragCancel = {
                                if (began) {
                                    began = false
                                    gestureOpen = false
                                    latestCancel()
                                }
                            },
                            onHorizontalDrag = { change, dx ->
                                if (!began) return@detectHorizontalDragGestures
                                change.consume()
                                travelled += dx
                                // The scale follows the finger: dragging it
                                // left brings higher values under the needle.
                                val next = quantize(start - travelled * unitsPerPx, range, step, 0f)
                                if (next != emitted) {
                                    scale.crossedHapticValue(emitted, next, scale::isDetent)
                                        ?.let { tick() }
                                    emitted = next
                                    latestUpdate(next)
                                }
                            }
                        )
                    }
                    .softHorizontalEdges(width = 56.dp, followCard = false)
                    .drawBehind {
                        val center = size.width / 2f
                        val pxPerUnit = minorWidth.toPx() / scale.minor
                        val tickTop = 6.dp.toPx()
                        val labelTop = 23.dp.toPx()
                        val first = ceil(range.start / scale.minor).toInt()
                        val last = floor(range.endInclusive / scale.minor).toInt()
                        for (i in first..last) {
                            val v = i * scale.minor
                            val x = center + (v - value) * pxPerUnit
                            if (x < -24f || x > size.width + 24f) continue
                            val checkpoint = scale.isMultiple(v, scale.labelEvery)
                            val major = scale.isMultiple(v, scale.major) ||
                                scale.isMultiple(v, scale.mid)
                            val h = when {
                                checkpoint -> 14.dp
                                major -> 9.dp
                                else -> 5.dp
                            }.toPx()
                            val tickAlpha = when {
                                checkpoint -> 0.85f
                                major -> 0.5f
                                else -> 0.3f
                            } * alpha
                            val wPx = (if (checkpoint) 2.dp else 1.5.dp).toPx()
                            drawRoundRect(
                                color = ink.copy(alpha = tickAlpha),
                                topLeft = Offset(x - wPx / 2f, tickTop),
                                size = Size(wPx, h),
                                cornerRadius = CornerRadius(wPx / 2f)
                            )
                            if (checkpoint) {
                                val layout = textMeasurer.measure(
                                    formatSignedCompact(v) + scale.labelSuffix,
                                    style = labelStyle
                                )
                                drawText(
                                    layout,
                                    topLeft = Offset(x - layout.size.width / 2f, labelTop)
                                )
                            }
                        }
                    }
                    .testTag(sliderTag)
            )
        }
        // The needle hangs from the pill: one piece, always in the middle.
        Box(
            Modifier
                .align(Alignment.TopCenter)
                .offset(y = pillHeight)
                .width(2.dp)
                .height(6.dp + 16.dp)
                .background(
                    pill.copy(alpha = alpha),
                    RoundedCornerShape(bottomStart = 1.dp, bottomEnd = 1.dp)
                )
        )
    }
}

/** The value's reset as an accessibility action, when it has one. */
internal fun resetActions(
    resetLabel: String?,
    available: Boolean,
    reset: () -> Boolean
): List<CustomAccessibilityAction> =
    if (available && resetLabel != null) listOf(CustomAccessibilityAction(resetLabel, reset)) else emptyList()
