package com.dot.gallery.editor.ui

import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import com.dot.gallery.editor.core.model.PhotoEdits
import com.dot.gallery.editor.core.model.PhotoVignette
import com.dot.gallery.editor.core.model.toEdits
import com.dot.gallery.editor.render.photo.PhotoEditorState
import com.dot.gallery.editor.ui.generated.resources.Res
import com.dot.gallery.editor.ui.generated.resources.editor_amount
import com.dot.gallery.editor.ui.generated.resources.editor_feather
import com.dot.gallery.editor.ui.generated.resources.editor_highlights
import com.dot.gallery.editor.ui.generated.resources.editor_midpoint
import com.dot.gallery.editor.ui.generated.resources.editor_roundness
import org.jetbrains.compose.resources.stringResource

internal const val TAG_CATEGORY_VIGNETTE = "editor.category.vignette"

private val VignetteParameters = listOf(
    FinishingParam(
        key = "vignetteAmount",
        labelRes = Res.string.editor_amount,
        displayRange = -100f..100f,
        step = 1f,
        neutral = 0f,
        trackGradient = listOf(
            Color(0xFF2E2E30), Color(0xFFEDEDEF), Color(0xFF2E2E30)
        ),
        read = { it.finishing.vignette.amount * 100f },
        write = { e, v -> e.vignette { it.copy(amount = v / 100f) } }
    ),
    FinishingParam(
        key = "vignetteMidpoint",
        labelRes = Res.string.editor_midpoint,
        displayRange = 0f..100f,
        step = 1f,
        neutral = 50f,
        signed = false,
        read = { it.finishing.vignette.midpoint * 100f },
        write = { e, v -> e.vignette { it.copy(midpoint = v / 100f) } }
    ),
    FinishingParam(
        key = "vignetteFeather",
        labelRes = Res.string.editor_feather,
        displayRange = 1f..100f,
        step = 1f,
        neutral = 50f,
        signed = false,
        read = { it.finishing.vignette.feather * 100f },
        write = { e, v -> e.vignette { it.copy(feather = v / 100f) } }
    ),
    FinishingParam(
        key = "vignetteRoundness",
        labelRes = Res.string.editor_roundness,
        displayRange = -100f..100f,
        step = 1f,
        neutral = 0f,
        read = { it.finishing.vignette.roundness * 100f },
        write = { e, v -> e.vignette { it.copy(roundness = v / 100f) } }
    ),
    FinishingParam(
        key = "vignetteHighlights",
        labelRes = Res.string.editor_highlights,
        displayRange = 0f..100f,
        step = 1f,
        neutral = 0f,
        signed = false,
        read = { it.finishing.vignette.highlights * 100f },
        write = { e, v -> e.vignette { it.copy(highlights = v / 100f) } }
    )
)

private inline fun PhotoEdits.vignette(
    update: (PhotoVignette) -> PhotoVignette
): PhotoEdits = copy(
    finishing = finishing.copy(vignette = update(finishing.vignette))
)

/**
 * The Vignette tool per the approved `p-vignette-inline` frame: the five
 * parameter tabs (Amount selected by default), the shared precision
 * ruler for the active tab and the settings rows that reflect every
 * field — tapping a row selects its tab.
 */
@Composable
internal fun VignetteToolContent(
    state: PhotoEditorState,
    actions: PhotoEditorActions,
    modifier: Modifier = Modifier
) {
    val labels = VignetteParameters.map { stringResource(it.labelRes) }
    val sourceRef = state.info?.reference
    var activeIndex by rememberSaveable(sourceRef) { mutableIntStateOf(0) }
    val index = activeIndex.coerceIn(VignetteParameters.indices)
    val edits = state.document?.toEdits() ?: PhotoEdits()
    val enabled = state.document != null && !state.opening
    val latestActions by rememberUpdatedState(actions)

    PhotoParameterControls(modifier = modifier, tabs = {
        FinishingParamChips(
            params = VignetteParameters,
            labels = labels,
            activeIndex = index,
            edits = edits,
            enabled = enabled,
            tagPrefix = "editor.vignette.tab",
            onSelect = { i ->
                if (i != activeIndex) {
                    latestActions.cancelEdit()
                    activeIndex = i
                }
            }
        )
    }, controls = {
        val active = VignetteParameters[index]
        // Like Light: no name row — the chip names the parameter and the
        // range rides the ruler's ends.
        FinishingParamControls(
            state = state,
            actions = actions,
            param = active,
            label = labels[index],
            enabled = enabled,
            identity = sourceRef to active.key,
            showMetaRow = false,
            limitLabels = true,
            modifier = Modifier.padding(FinishingRulerPadding)
        )
    }, details = {
        VignetteParameters.forEachIndexed { i, param ->
            FinishingSettingsRow(
                label = labels[i],
                value = param.displayOf(edits),
                selected = i == index,
                enabled = enabled,
                tag = "editor.vignette.row.${param.key}",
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
