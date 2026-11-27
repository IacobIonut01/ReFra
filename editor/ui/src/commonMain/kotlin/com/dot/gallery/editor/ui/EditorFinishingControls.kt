package com.dot.gallery.editor.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.dot.gallery.editor.core.model.PhotoEdits
import com.dot.gallery.editor.core.model.toEdits
import com.dot.gallery.editor.render.photo.PhotoEditorState
import com.dot.gallery.editor.ui.generated.resources.Res
import com.dot.gallery.editor.ui.generated.resources.editor_param_summary
import com.dot.gallery.editor.ui.generated.resources.editor_precision_ruler
import com.dot.gallery.editor.ui.generated.resources.editor_reset_parameter
import com.dot.gallery.editor.ui.icons.EditorSymbols
import com.dot.gallery.editor.ui.icons.RestartAlt
import org.jetbrains.compose.resources.StringResource
import kotlin.math.roundToInt
import org.jetbrains.compose.resources.stringResource

/**
 * One finishing parameter in display units — the model stores
 * normalized fractions/kelvin, the UI speaks the -100..100 / kelvin
 * domains. [read]/[write] map display values onto the recipe copy so
 * the ruler, numeric entry and tick labels share one coordinate space.
 */
internal class FinishingParam(
    val key: String,
    val labelRes: StringResource,
    val displayRange: ClosedFloatingPointRange<Float>,
    val step: Float,
    /** The display-domain neutral — rows reset to it, not to 0. */
    val neutral: Float,
    val signed: Boolean = true,
    val unitSuffix: String = "",
    /** A hint of what the ruler does, painted along its slab. */
    val trackGradient: List<Color>? = null,
    /** A tonal brush painted across the track; wins over [trackGradient]. */
    val tonalTrack: EditorSliderTrack.Tonal? = null,
    val read: (PhotoEdits) -> Float,
    val write: (PhotoEdits, Float) -> PhotoEdits
) {
    fun displayOf(edits: PhotoEdits): String = format(read(edits))

    fun format(value: Float): String =
        (if (signed) formatSignedCompact(value)
        else formatDecimal(value).trimEnd('0').trimEnd('.')) + unitSuffix
}

/**
 * The shared finishing-tool control stack — the parameter's name and
 * range over the shared ruler slab (a readout pill that opens exact entry,
 * the −/+ steps and the precision ruler), with the per-parameter reset
 * published to the context header's More menu, plus the numeric-entry
 * dialog. Used by the
 * tabbed finishing tools (White balance, Vignette, Grain): the active
 * parameter owns the ruler, every edit is one session interaction.
 */
@Composable
internal fun FinishingParamControls(
    state: PhotoEditorState,
    actions: PhotoEditorActions,
    param: FinishingParam,
    label: String,
    enabled: Boolean,
    identity: Any,
    modifier: Modifier = Modifier,
    /** Multi-control surfaces (White balance) keep visible reset icons —
     * the menu can carry only one parameter's reset. */
    publishResetToMenu: Boolean = true,
    /** Off for a bare scrubber: no name/range row, the window's endpoints
     * ride the track instead. */
    showMetaRow: Boolean = true,
    limitLabels: Boolean = false,
    compact: Boolean = false,
    /** Off when the host card already insets its content. */
    insetContent: Boolean = true,
    /** The filled rail (Looks' strength) instead of the tap-zone ruler. */
    rail: Boolean = false,
    /** Off where the value is trivially dragged back (Looks' strength). */
    valueReset: Boolean = true
) {
    // A missing document reads neutral — the controls are disabled then.
    val edits = state.document?.toEdits() ?: PhotoEdits()
    val owner = remember { NumericEntryOwner() }
    var dialogOpen by remember { mutableStateOf(false) }
    val latestState by rememberUpdatedState(state)
    val latestActions by rememberUpdatedState(actions)

    NumericEntryOwnerEffects(owner, state, actions)

    fun editsFor(displayValue: Float): PhotoEdits? {
        val current = latestState.document?.toEdits() ?: return null
        return if (displayValue == param.read(current)) {
            // An identical entry commits as a no-op, never an empty undo.
            null
        } else {
            param.write(current, displayValue)
        }
    }

    // The compact tool surface publishes the per-parameter reset into the
    // context header's More menu; layouts without the menu — or surfaces
    // showing several parameters at once — keep the visible icon.
    val toolMenu = LocalPhotoToolMenu.current
    val resetViaMenu = toolMenu != null && publishResetToMenu
    if (resetViaMenu) toolMenu?.apply {
        resetParameterLabel = stringResource(
            Res.string.editor_reset_parameter, label
        )
        resetParameterTag = "editor.reset.${param.key}"
        resetParameterFooterTag = "editor.reset.${param.key}.foot"
        resetParameterEnabled = enabled && !state.interactionActive &&
            param.read(edits) != param.neutral
        onResetParameter = {
            latestState.document?.toEdits()?.let { current ->
                latestActions.applyEdits(
                    "Reset $label", param.write(current, param.neutral)
                )
            }
        }
    }
    // A control that never published must not clear what its host published.
    DisposableEffect(toolMenu, resetViaMenu) {
        onDispose {
            if (resetViaMenu) {
                toolMenu?.resetParameterLabel = null
                toolMenu?.onResetParameter = null
            }
        }
    }

    fun resetToNeutral() {
        latestState.document?.toEdits()?.let { current ->
            latestActions.applyEdits("Reset $label", param.write(current, param.neutral))
        }
    }
    val resetLabel = stringResource(Res.string.editor_reset_parameter, label)
    val canReset = enabled && !state.interactionActive && param.read(edits) != param.neutral
    Column(
        modifier = modifier.fillMaxWidth()
            .padding(horizontal = if (insetContent) EditorFrame.Inset else 0.dp)
    ) {
        // The meta row: the parameter's name and its live value (dropped
        // rather than clipped at large text) — the window's endpoints
        // ride the slab's limit labels — plus, where the header menu
        // cannot carry it, the visible reset.
        if (showMetaRow) Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                softWrap = false,
                modifier = Modifier.padding(end = 8.dp)
            )
            FitOrDrop(Modifier.weight(1f)) {
                Text(
                    text = param.displayOf(edits),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    softWrap = false
                )
            }
            if (!resetViaMenu) {
                WorkbenchIconButton(
                    icon = EditorSymbols.RestartAlt,
                    label = resetLabel,
                    onClick = { resetToNeutral() },
                    enabled = canReset,
                    modifier = Modifier.testTag("editor.reset.${param.key}")
                )
            }
        }
        PhotoRulerSlab(
            label = label,
            value = param.read(edits),
            display = param.displayOf(edits),
            accent = param.read(edits) != param.neutral || state.interactionActive,
            range = param.displayRange,
            step = param.step,
            summary = stringResource(
                Res.string.editor_param_summary,
                label,
                param.displayOf(edits)
            ),
            description = stringResource(
                Res.string.editor_precision_ruler,
                label,
                param.displayOf(edits)
            ),
            enabled = enabled,
            interactionActive = state.interactionActive,
            identity = identity,
            sliderTag = "editor.slider.${param.key}",
            valueTag = "editor.value.${param.key}",
            stepKey = param.key,
            limitStartLabel = if (limitLabels || showMetaRow) {
                boundaryLabel(param, param.displayRange.start)
            } else null,
            limitEndLabel = if (limitLabels || showMetaRow) {
                boundaryLabel(param, param.displayRange.endInclusive)
            } else null,
            compact = compact,
            trackGradient = param.trackGradient,
            track = param.tonalTrack,
            rail = rail,
            onOpenEntry = {
                if (latestState.document != null) {
                    try {
                        latestActions.beginEdit("Adjust $label")
                        dialogOpen = true
                        owner.open(latestState.info?.reference)
                    } catch (rejected: IllegalStateException) {
                        // Another interaction owns the draft; nothing opens.
                    }
                }
            },
            onBeginInteraction = {
                latestActions.beginEdit("Adjust $label")
            },
            onUpdateInteraction = { display ->
                editsFor(display)?.let { latestActions.updateEdits(it) }
            },
            onCommitInteraction = latestActions.commitEdit,
            onCancelInteraction = latestActions.cancelEdit,
            onApplyStep = { display ->
                editsFor(display.coerceIn(param.displayRange.start, param.displayRange.endInclusive))
                    ?.let { latestActions.applyEdits("Adjust $label", it) }
            },
            hapticAt = { it == param.neutral },
            onResetValue = if (valueReset) {
                { if (canReset) resetToNeutral() }
            } else {
                null
            },
            resetLabel = resetLabel
        )
    }

    if (owner.showDialog && dialogOpen) {
        NumericEntryDialog(
            label = label,
            initialValue = param.read(edits),
            range = param.displayRange,
            onConfirm = { entered ->
                val current = latestState
                if (current.document != null && owner.ownsDraft &&
                    owner.sourceRef == current.info?.reference
                ) {
                    editsFor(entered)?.let { latestActions.updateEdits(it) }
                    latestActions.commitEdit()
                }
                dialogOpen = false
                owner.hide()
            },
            onDismiss = {
                dialogOpen = false
                owner.dismiss(
                    latestState.info?.reference,
                    latestActions.cancelEdit
                )
            }
        )
    }
}

/**
 * One finishing parameter chip — the editor's selector pill used for the
 * tab rows of the finishing tools. With a [value] it reads like Light's
 * chips: the live value beside the name, tinted (and dotted) once changed.
 */
@Composable
internal fun FinishingChip(
    label: String,
    selected: Boolean,
    enabled: Boolean,
    tag: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    value: String? = null,
    valueModified: Boolean = false
) {
    EditorChip(
        label = label,
        selected = selected,
        onClick = onClick,
        modifier = modifier,
        enabled = enabled,
        value = value,
        valueModified = valueModified,
        tag = tag
    )
}

/**
 * A finishing tool's parameter chips on the phone card: the strip runs to
 * the card's edges and fades over its inset, with the card's frame above
 * it when it leads the card ([first]) or a gap under the control above.
 * Each chip shows its parameter's live value, so the card needs no
 * settings rows to show the rest.
 */
@Composable
internal fun FinishingParamChips(
    params: List<FinishingParam>,
    labels: List<String>,
    activeIndex: Int,
    edits: PhotoEdits,
    enabled: Boolean,
    tagPrefix: String,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
    first: Boolean = true
) {
    EditorChipRow(
        modifier = modifier.padding(
            top = (if (first) EditorFrame.Inset else EditorFrame.Gap) - ChipTouchSlack
        ),
        contentPadding = PaddingValues(horizontal = EditorFrame.Inset)
    ) {
        params.forEachIndexed { i, param ->
            FinishingChip(
                label = labels[i],
                selected = i == activeIndex,
                enabled = enabled,
                tag = "$tagPrefix.${param.key}",
                value = param.displayOf(edits),
                valueModified = param.read(edits) != param.neutral,
                onClick = { onSelect(i) }
            )
        }
    }
}

/** The ruler under a finishing tool's chips: a gap above, the card's frame below. */
internal val FinishingRulerPadding =
    PaddingValues(top = EditorFrame.Gap - ChipTouchSlack, bottom = EditorFrame.Inset)

/**
 * One settings row — the finishing tools list every field of their
 * recipe under the active control; tapping a row selects its tab.
 */
@Composable
internal fun FinishingSettingsRow(
    label: String,
    value: String,
    selected: Boolean,
    enabled: Boolean,
    tag: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val compact = LocalPhotoToolSheetExpanded.current != null
    Row(
        modifier = modifier
            .fillMaxWidth()
            .then(
                if (compact) Modifier.padding(horizontal = 16.dp, vertical = 4.dp)
                    .clip(RoundedCornerShape(16.dp))
                    .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                else Modifier
            )
            .heightIn(min = 48.dp)
            .clip(RoundedCornerShape(8.dp))
            .clickable(
                enabled = enabled,
                role = Role.Tab,
                onClickLabel = label
            ) { onClick() }
            .semantics { this.selected = selected }
            .testTag(tag)
            .padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            color = if (selected) {
                MaterialTheme.colorScheme.primary
            } else {
                MaterialTheme.colorScheme.onSurface
            },
            modifier = Modifier.weight(1f)
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.Medium,
            color = if (selected) {
                MaterialTheme.colorScheme.primary
            } else {
                MaterialTheme.colorScheme.onSurfaceVariant
            }
        )
    }
}

/** A painted-window endpoint, e.g. "0%" / "100%" / "+100". */
private fun boundaryLabel(param: FinishingParam, value: Float): String =
    (if (param.signed) formatSignedCompact(value)
    else "${value.roundToInt()}") + param.unitSuffix
