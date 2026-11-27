package com.dot.gallery.editor.ui

import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import com.dot.gallery.editor.core.model.LensBlurMode
import com.dot.gallery.editor.core.model.PhotoEdits
import com.dot.gallery.editor.core.model.PhotoLensBlur
import com.dot.gallery.editor.core.model.toEdits
import com.dot.gallery.editor.render.photo.PhotoEditorState
import com.dot.gallery.editor.ui.generated.resources.Res
import com.dot.gallery.editor.ui.generated.resources.editor_angle
import com.dot.gallery.editor.ui.generated.resources.editor_blur_linear
import com.dot.gallery.editor.ui.generated.resources.editor_blur_radial
import com.dot.gallery.editor.ui.generated.resources.editor_highlight_bokeh
import com.dot.gallery.editor.ui.generated.resources.editor_strength
import com.dot.gallery.editor.ui.generated.resources.editor_transition
import org.jetbrains.compose.resources.stringResource

internal const val TAG_CATEGORY_LENS_BLUR = "editor.category.lensBlur"

private val LensBlurParameters = listOf(
    FinishingParam(
        key = "lensBlurStrength",
        labelRes = Res.string.editor_strength,
        displayRange = 0f..100f,
        step = 1f,
        neutral = 0f,
        signed = false,
        read = { it.spatial.lensBlur.strength * 100f },
        write = { e, v -> e.lensBlur { it.copy(strength = v / 100f) } }
    ),
    FinishingParam(
        key = "lensBlurTransition",
        labelRes = Res.string.editor_transition,
        displayRange = 5f..100f,
        step = 1f,
        neutral = 60f,
        signed = false,
        read = { it.spatial.lensBlur.transition * 100f },
        write = { e, v -> e.lensBlur { it.copy(transition = v / 100f) } }
    ),
    FinishingParam(
        key = "lensBlurHighlightBokeh",
        labelRes = Res.string.editor_highlight_bokeh,
        displayRange = 0f..100f,
        step = 1f,
        neutral = 12f,
        signed = false,
        read = { it.spatial.lensBlur.highlightBokeh * 100f },
        write = { e, v -> e.lensBlur { it.copy(highlightBokeh = v / 100f) } }
    ),
    FinishingParam(
        key = "lensBlurAngle",
        labelRes = Res.string.editor_angle,
        displayRange = -180f..180f,
        step = 1f,
        neutral = 0f,
        read = { it.spatial.lensBlur.angleDegrees },
        write = { e, v -> e.lensBlur { it.copy(angleDegrees = v) } }
    )
)

/** Strength, Transition and Highlight bokeh apply in both modes — the
 * Angle row joins them only while the band is Linear (the model
 * ignores it under Radial). */
private fun lensBlurParamsFor(mode: LensBlurMode): List<FinishingParam> =
    if (mode == LensBlurMode.Linear) LensBlurParameters
    else LensBlurParameters.dropLast(1)

private inline fun PhotoEdits.lensBlur(
    update: (PhotoLensBlur) -> PhotoLensBlur
): PhotoEdits = copy(
    spatial = spatial.copy(lensBlur = update(spatial.lensBlur))
)

/**
 * The Lens blur tool, read like Colour: the Radial/Linear mode group, the
 * parameter chips with their live values (Strength selected by default;
 * Angle appears only under Linear) and the shared ruler for the active
 * one. The inspector adds the settings rows. The focus centre lives on
 * the canvas overlay, not in a settings row.
 */
@Composable
internal fun LensBlurToolContent(
    state: PhotoEditorState,
    actions: PhotoEditorActions,
    modifier: Modifier = Modifier
) {
    val sourceRef = state.info?.reference
    val edits = state.document?.toEdits() ?: PhotoEdits()
    val lensBlur = edits.spatial.lensBlur
    val mode = lensBlur.mode
    val params = lensBlurParamsFor(mode)
    val paramLabels = LensBlurParameters.map { stringResource(it.labelRes) }
    var activeIndex by rememberSaveable(sourceRef) { mutableIntStateOf(0) }
    val index = activeIndex.coerceIn(params.indices)
    val enabled = state.document != null && !state.opening
    val latestState by rememberUpdatedState(state)
    val latestActions by rememberUpdatedState(actions)
    val modes = listOf(
        Triple(LensBlurMode.Radial,
            stringResource(Res.string.editor_blur_radial), "radial"),
        Triple(LensBlurMode.Linear,
            stringResource(Res.string.editor_blur_linear), "linear")
    )

    PhotoParameterControls(modifier = modifier, tabs = {
        ConnectedButtonGroup(
            itemCount = modes.size,
            selectedIndex = modes.indexOfFirst { it.first == mode },
            enabled = enabled && !state.interactionActive,
            scrolling = false,
            label = { modes[it].second },
            tag = { "editor.lensBlur.mode.${modes[it].third}" },
            onSelect = { i ->
                val (m, label, _) = modes[i]
                if (mode != m) {
                    latestState.document?.toEdits()?.let { current ->
                        latestActions.applyEdits(label, current.lensBlur { it.copy(mode = m) })
                    }
                }
            },
            modifier = Modifier.padding(
                start = EditorFrame.Inset,
                end = EditorFrame.Inset,
                top = EditorFrame.Inset
            )
        )
        FinishingParamChips(
            params = params,
            labels = params.map { paramLabels[LensBlurParameters.indexOf(it)] },
            activeIndex = index,
            edits = edits,
            enabled = enabled,
            tagPrefix = "editor.lensBlur.tab",
            onSelect = { i ->
                if (i != activeIndex) {
                    latestActions.cancelEdit()
                    activeIndex = i
                }
            },
            first = false
        )
    }, controls = {
        val active = params[index]
        val activeLabel = paramLabels[LensBlurParameters.indexOf(active)]
        FinishingParamControls(
            state = state,
            actions = actions,
            param = active,
            label = activeLabel,
            enabled = enabled,
            identity = sourceRef to active.key,
            showMetaRow = false,
            limitLabels = true,
            modifier = Modifier.padding(FinishingRulerPadding)
        )
    }, details = {
        params.forEachIndexed { i, param ->
            FinishingSettingsRow(
                label = paramLabels[LensBlurParameters.indexOf(param)],
                value = param.displayOf(edits),
                selected = i == index,
                enabled = enabled,
                tag = "editor.lensBlur.row.${param.key}",
                onClick = {
                    if (i != activeIndex) {
                        latestActions.cancelEdit()
                        activeIndex = i
                    }
                }
            )
        }
    })
}
