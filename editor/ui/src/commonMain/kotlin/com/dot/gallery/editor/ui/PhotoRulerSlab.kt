package com.dot.gallery.editor.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.dot.gallery.editor.ui.generated.resources.Res
import com.dot.gallery.editor.ui.generated.resources.editor_ruler_hint
import com.dot.gallery.editor.ui.generated.resources.editor_step_decrease
import com.dot.gallery.editor.ui.generated.resources.editor_step_increase
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource

/** The value pill that hangs the needle. */
private val RulerPillHeight = 28.dp

/** Room at both ends for the pill at the extremes and the tap-zone arrows. */
private val RulerTrackInset = 40.dp

/** The tick ladder starts this close under the pill. */
private val RulerTickTop = 6.dp

/**
 * The photo editor's ruler slider — one look in two shapes; the video
 * editor keeps the stepped [EditorRulerSlab]. By default (tap zones) the
 * light value pill hangs the needle, so pill and needle are one piece,
 * over a full-width tick ladder in a see-through well: drag anywhere on
 * the slider (the pill included) and the value follows the finger
 * relatively, so it never jumps; tap left or right of the needle for one
 * step, hold to keep stepping. There is no snap to zero: the ruler is
 * precise enough on its own and the pill carries the reset. With [rail] it
 * is the filled capsule ([EditorRailSlider]) Markup and Looks use.
 *
 * The pill shows [display]; a tap runs [onOpenEntry] (exact numeric entry).
 * While the value is changed ([accent]) the pill and its needle wear the
 * accent. When [onResetValue] is given, a reset circle rides in the pill
 * while the value is changed, a double tap on the pill resets too, and an
 * accessibility action named [resetLabel] does the same. Decrease and
 * increase are accessibility actions on the ruler, which also takes arrow
 * keys and SetProgress.
 *
 * [track] paints the parameter's rendered band under the tick ladder;
 * [trackGradient] is the colour-ramp shorthand for it.
 */
@Composable
internal fun PhotoRulerSlab(
    label: String,
    value: Float,
    display: String,
    accent: Boolean,
    range: ClosedFloatingPointRange<Float>,
    step: Float,
    summary: String,
    description: String,
    enabled: Boolean,
    interactionActive: Boolean,
    identity: Any,
    sliderTag: String,
    valueTag: String,
    stepKey: String,
    onOpenEntry: () -> Unit,
    onBeginInteraction: () -> Unit,
    onUpdateInteraction: (Float) -> Unit,
    onCommitInteraction: () -> Unit,
    onCancelInteraction: () -> Unit,
    onApplyStep: (Float) -> Unit,
    modifier: Modifier = Modifier,
    scale: RulerScale? = null,
    hapticAt: ((Float) -> Boolean)? = { it == 0f },
    onResetValue: (() -> Unit)? = null,
    resetLabel: String? = null,
    limitStartLabel: String? = null,
    limitEndLabel: String? = null,
    /** Kept for callers: the tap-zone ruler has one size. */
    @Suppress("UNUSED_PARAMETER") compact: Boolean = false,
    /** Painted under the tick ladder. */
    trackGradient: List<Color>? = null,
    /** A rendered track band — wins over [trackGradient]. */
    track: EditorSliderTrack? = null,
    /** The filled rail (Markup, Looks) instead of the tap-zone ruler. */
    rail: Boolean = false
) {
    val decreaseLabel = stringResource(Res.string.editor_step_decrease, label)
    val increaseLabel = stringResource(Res.string.editor_step_increase, label)
    if (rail) {
        EditorRailSlider(
            value = value,
            display = display,
            range = range,
            step = step,
            description = description,
            enabled = enabled,
            interactionActive = interactionActive,
            identity = identity,
            sliderTag = sliderTag,
            valueTag = valueTag,
            stepKey = stepKey,
            decreaseLabel = decreaseLabel,
            increaseLabel = increaseLabel,
            onBeginInteraction = onBeginInteraction,
            onUpdateInteraction = onUpdateInteraction,
            onCommitInteraction = onCommitInteraction,
            onCancelInteraction = onCancelInteraction,
            onApplyStep = onApplyStep,
            modifier = modifier,
            onOpenEntry = onOpenEntry,
            onResetValue = onResetValue,
            resetLabel = resetLabel,
            showReset = accent,
            accent = accent
        )
        return
    }
    val latestOpen by rememberUpdatedState(onOpenEntry)
    val latestReset by rememberUpdatedState(onResetValue)
    val latestCanAct by rememberUpdatedState(enabled && !interactionActive)
    val latestValue by rememberUpdatedState(value)
    val latestBegin by rememberUpdatedState(onBeginInteraction)
    val latestUpdate by rememberUpdatedState(onUpdateInteraction)
    val latestCommit by rememberUpdatedState(onCommitInteraction)
    val latestCancel by rememberUpdatedState(onCancelInteraction)
    val latestApply by rememberUpdatedState(onApplyStep)
    val latestHapticAt by rememberUpdatedState(hapticAt)
    val hintStore = LocalEditorSettingsStore.current
    val showRulerHint = hintStore != null && !hintStore.settings.rulerHintSeen
    val haptics = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val rulerFocus = remember { FocusRequester() }
    var gestureOpen by remember { mutableStateOf(false) }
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
    fun tick(at: Float) {
        val gate = latestHapticAt
        if (gate == null || gate(at)) {
            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        }
    }
    fun commit() {
        gestureOpen = false
        latestCommit()
        hintStore?.update { it.copy(rulerHintSeen = true) }
    }
    Column(modifier = modifier.fillMaxWidth()) {
        var pillWidthPx by remember { mutableIntStateOf(0) }
        val targetFraction =
            ((value - range.start) / (range.endInclusive - range.start))
                .coerceIn(0f, 1f)
        // A parameter switch moves the pill and the needle to the new
        // value instead of snapping them; a live drag tracks the finger.
        val needleAnim = remember { Animatable(targetFraction) }
        LaunchedEffect(identity, targetFraction, interactionActive) {
            if (interactionActive) {
                needleAnim.snapTo(targetFraction)
            } else {
                needleAnim.animateTo(targetFraction, tween(260))
            }
        }
        val fraction = needleAnim.value
        // A committed change gives the pill a quick bouncy pop; a live drag
        // keeps it still.
        val pillPulse = remember { Animatable(1f) }
        LaunchedEffect(value, interactionActive) {
            if (interactionActive) {
                pillPulse.snapTo(1f)
            } else {
                pillPulse.snapTo(1.08f)
                pillPulse.animateTo(
                    1f,
                    spring(
                        dampingRatio = Spring.DampingRatioMediumBouncy,
                        stiffness = Spring.StiffnessMedium
                    )
                )
            }
        }
        val latestPillWidth by rememberUpdatedState(pillWidthPx)
        val band = track ?: trackGradient?.let { EditorSliderTrack.Gradient(it) }
        val labelLine = with(LocalDensity.current) {
            MaterialTheme.typography.labelSmall.lineHeight.toDp()
        }
        // The ticks, then the band 2 dp under their foot, then the limits.
        val bandTop = RulerTickTop + 18.dp
        val rulerHeight = RulerTickTop + 16.dp +
            (if (band != null) 6.dp else 0.dp) +
            if (limitStartLabel != null && limitEndLabel != null) labelLine else 2.dp
        BoxWithConstraints(
            Modifier
                .fillMaxWidth()
                // One gesture for the whole slider, the pill included: a
                // sideways drag moves the value with the finger (relative,
                // so it never jumps), a tap beside the needle is one step,
                // a hold keeps stepping. Taps on the pill stay the pill's.
                .pointerInput(identity) {
                    val slop = viewConfiguration.touchSlop
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        if (!latestCanAct) return@awaitEachGesture
                        rulerFocus.requestFocus()
                        val insetPx = RulerTrackInset.toPx()
                        val trackPx = (size.width - 2f * insetPx).coerceAtLeast(1f)
                        val span = range.endInclusive - range.start
                        val origin = if (range.start < 0f && range.endInclusive > 0f) {
                            0f
                        } else {
                            Float.NaN
                        }
                        fun snap(raw: Float): Float =
                            ((raw / step).roundToInt() * step)
                                .coerceIn(range.start, range.endInclusive)
                        val needlePx = insetPx + trackPx *
                            ((latestValue - range.start) / span).coerceIn(0f, 1f)
                        val pillW = latestPillWidth.toFloat()
                        val pillLeft = (needlePx - pillW / 2f)
                            .coerceIn(0f, (size.width - pillW).coerceAtLeast(0f))
                        val onPill = down.position.y < RulerPillHeight.toPx() &&
                            down.position.x in pillLeft..(pillLeft + pillW)
                        val dir = if (down.position.x < needlePx) -1f else 1f
                        var began = false
                        var dragging = false
                        var emitted = latestValue
                        var startValue = latestValue
                        var startX = 0f
                        var holdJob: Job? = null
                        if (!onPill) {
                            holdJob = scope.launch {
                                delay(STEP_HOLD_MS)
                                try {
                                    latestBegin()
                                } catch (rejected: IllegalStateException) {
                                    return@launch
                                }
                                began = true
                                gestureOpen = true
                                while (isActive) {
                                    val next = snap(emitted + dir * step)
                                    if (next == emitted) break
                                    emitted = next
                                    latestUpdate(next)
                                    tick(next)
                                    delay(STEP_REPEAT_MS)
                                }
                            }
                        }
                        try {
                            while (true) {
                                val event = awaitPointerEvent()
                                val change = event.changes.firstOrNull { it.id == down.id } ?: break
                                if (!change.pressed) {
                                    holdJob?.cancel()
                                    // A cancel arrives as a consumed up (the
                                    // system took the gesture, or the slider
                                    // left composition): the finally drops it.
                                    if (change.isConsumed) break
                                    if (began) {
                                        began = false
                                        commit()
                                    } else if (!dragging && !onPill) {
                                        val next = snap(latestValue + dir * step)
                                        latestApply(next)
                                        tick(next)
                                    }
                                    break
                                }
                                val dx = change.position.x - down.position.x
                                val dy = change.position.y - down.position.y
                                if (!dragging) {
                                    // A mostly vertical move belongs to the card.
                                    if (abs(dy) > slop && abs(dy) > abs(dx)) {
                                        holdJob?.cancel()
                                        break
                                    }
                                    if (abs(dx) > slop) {
                                        holdJob?.cancel()
                                        if (!began) {
                                            try {
                                                latestBegin()
                                            } catch (rejected: IllegalStateException) {
                                                break
                                            }
                                            began = true
                                            gestureOpen = true
                                        }
                                        dragging = true
                                        startValue = emitted
                                        // Measured from where the slop was
                                        // crossed: the travel past it lands
                                        // at once, without a jump.
                                        startX = down.position.x + if (dx > 0f) slop else -slop
                                    }
                                }
                                if (dragging) {
                                    change.consume()
                                    val next = snap(
                                        startValue + (change.position.x - startX) / trackPx * span
                                    )
                                    if (next != emitted) {
                                        val previous = emitted
                                        emitted = next
                                        if (!origin.isNaN() &&
                                            (previous - origin) * (next - origin) <= 0f
                                        ) {
                                            tick(origin)
                                        } else {
                                            tick(next)
                                        }
                                        latestUpdate(next)
                                    }
                                }
                            }
                        } finally {
                            holdJob?.cancel()
                            if (began) {
                                // The gesture ended without a release (the
                                // card took it, or the slider left
                                // composition): nothing lands.
                                gestureOpen = false
                                latestCancel()
                            }
                        }
                    }
                }
        ) {
            val pillHalf = with(LocalDensity.current) { pillWidthPx.toDp() / 2f }
            val needleX = RulerTrackInset + (maxWidth - RulerTrackInset * 2f) * fraction
            val pillX = (needleX - pillHalf)
                .coerceIn(0.dp, (maxWidth - pillHalf * 2f).coerceAtLeast(0.dp))
            // The slider's well: its top edge runs through the middle of the
            // value pill, it wraps the ticks and the range closely, and its
            // corners are the card's control radius.
            Box(
                Modifier
                    .matchParentSize()
                    .padding(top = RulerPillHeight / 2)
                    .clip(RoundedCornerShape(EditorFrame.Inner))
                    .background(OnGlass.rest)
            )
            EditorPrecisionRuler(
                value = value,
                range = range,
                step = step,
                summary = summary,
                description = description,
                enabled = enabled,
                interactionActive = interactionActive,
                identity = identity,
                sliderTag = sliderTag,
                onBeginInteraction = onBeginInteraction,
                onUpdateInteraction = onUpdateInteraction,
                onCommitInteraction = onCommitInteraction,
                onCancelInteraction = onCancelInteraction,
                onApplyStep = onApplyStep,
                modifier = Modifier
                    .padding(top = RulerPillHeight, bottom = 2.dp)
                    .semantics {
                        customActions = listOf(
                            CustomAccessibilityAction(decreaseLabel) {
                                if (latestCanAct) {
                                    latestApply(snapStep(latestValue - step, step, range))
                                }
                                latestCanAct
                            },
                            CustomAccessibilityAction(increaseLabel) {
                                if (latestCanAct) {
                                    latestApply(snapStep(latestValue + step, step, range))
                                }
                                latestCanAct
                            }
                        )
                    }
                    .drawBehind {
                        val paint = band ?: return@drawBehind
                        val inset = RulerTrackInset.toPx()
                        val top = bandTop.toPx()
                        val height = 4.dp.toPx()
                        val width = (size.width - inset * 2f).coerceAtLeast(0f)
                        val corner = CornerRadius(height / 2f)
                        when (paint) {
                            is EditorSliderTrack.Gradient -> drawRoundRect(
                                brush = Brush.horizontalGradient(
                                    paint.colors,
                                    startX = inset,
                                    endX = inset + width
                                ),
                                topLeft = Offset(inset, top),
                                size = Size(width, height),
                                cornerRadius = corner
                            )
                            is EditorSliderTrack.Tonal -> {
                                val clip = Path().apply {
                                    addRoundRect(
                                        RoundRect(inset, top, inset + width, top + height, corner)
                                    )
                                }
                                clipPath(clip) {
                                    drawTonalTrack(paint, inset, top, width, height)
                                }
                            }
                        }
                    },
                showSummary = false,
                showLabels = false,
                containerColor = Color.Transparent,
                scale = scale,
                hapticAt = hapticAt,
                needleGlow = false,
                needleFraction = fraction,
                limitStartLabel = limitStartLabel,
                limitEndLabel = limitEndLabel,
                trackInset = RulerTrackInset,
                tapSteps = true,
                pinNeedleColor = sliderPillColor(accent),
                heightOverride = rulerHeight,
                tickTopOverride = RulerTickTop,
                focusRequester = rulerFocus
            )
            SliderValuePill(
                text = display,
                enabled = enabled,
                showReset = onResetValue != null && accent && !interactionActive,
                clickLabel = label,
                height = RulerPillHeight,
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
                resetTag = "$valueTag.reset",
                accent = accent,
                modifier = Modifier
                    .offset(x = pillX)
                    .graphicsLayer {
                        scaleX = pillPulse.value
                        scaleY = pillPulse.value
                        transformOrigin = TransformOrigin(0.5f, 1f)
                    }
                    .onSizeChanged { pillWidthPx = it.width },
                valueTag = valueTag,
                valueActions = resetActions(resetLabel, onResetValue != null) {
                    if (latestCanAct) latestReset?.invoke()
                    latestCanAct
                }
            )
        }
        if (showRulerHint) {
            Text(
                text = stringResource(Res.string.editor_ruler_hint),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                softWrap = false,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 4.dp)
            )
        }
    }
}

/** One step from a value, on the step grid and inside [range]. */
private fun snapStep(raw: Float, step: Float, range: ClosedFloatingPointRange<Float>): Float =
    ((raw / step).roundToInt() * step).coerceIn(range.start, range.endInclusive)
