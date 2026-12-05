package com.dot.gallery.app.presentation.edit.components.editor

import android.graphics.Bitmap
import android.net.Uri
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.toRoute
import com.dot.gallery.feature.editor.model.Adjustment
import com.dot.gallery.domain.model.editor.DrawMode
import com.dot.gallery.domain.model.editor.DrawType
import com.dot.gallery.feature.editor.model.EditorDestination
import com.dot.gallery.feature.editor.model.EditorItems
import com.dot.gallery.feature.editor.model.ImageFilter
import com.dot.gallery.feature.editor.model.MarkupItems
import com.dot.gallery.domain.model.editor.PathProperties
import com.dot.gallery.core.decoder.RawDevelopParams
import com.dot.gallery.feature.editor.adjustments.varfilter.VariableFilterTypes
import com.dot.gallery.feature.editor.components.adjustment.AdjustScrubber
import com.dot.gallery.app.presentation.edit.components.develop.DevelopCategorySection
import com.dot.gallery.app.presentation.edit.components.colour.ColourSection
import com.dot.gallery.app.presentation.edit.components.colour.toVariableFilterType
import com.dot.gallery.app.presentation.edit.components.effects.EffectsSection
import com.dot.gallery.app.presentation.edit.components.effects.toVariableFilterType
import com.dot.gallery.feature.editor.components.filters.FiltersSelector
import com.dot.gallery.app.presentation.edit.components.lighting.LightingSection
import com.dot.gallery.app.presentation.edit.components.lighting.toVariableFilterType
import com.dot.gallery.feature.editor.components.markup.MarkupSelector
import com.dot.gallery.feature.editor.components.markup.MarkupToolSelector
import com.dot.gallery.app.presentation.edit.components.cutout.CutoutEditControls
import com.dot.gallery.app.presentation.edit.components.cutout.SmartSelector
import com.dot.gallery.feature.viewer.components.media.CutoutState
import com.dot.gallery.feature.viewer.components.media.ZoomablePagerImagePointTool
import com.dot.gallery.domain.model.editor.TextAnnotation
import kotlin.math.roundToInt
import com.dot.gallery.feature.editor.adjustments.Markup
import com.dot.gallery.feature.editor.adjustments.varfilter.Hue
import com.dot.gallery.feature.editor.adjustments.varfilter.Rotate
import com.dot.gallery.core.navigate
import com.dot.gallery.core.Constants.Animation.navigateInAnimation
import com.dot.gallery.core.Constants.Animation.navigateUpAnimation
import com.dot.gallery.ui.core.icons.Stylus
import com.dot.gallery.feature.editor.model.toEditorDestination
import com.dot.gallery.feature.editor.components.editor.EditorSelector



@Composable
fun EditorNavigator(
    modifier: Modifier = Modifier,
    navController: NavHostController,
    appliedAdjustments: List<Adjustment>,
    targetImage: Bitmap?,
    targetUri: Uri?,
    onAdjustItemLongClick: (VariableFilterTypes) -> Unit = {},
    onAdjustmentChange: (Adjustment) -> Unit = {},
    onAdjustmentPreview: (Adjustment) -> Unit = {},
    onToggleFilter: (ImageFilter) -> Unit = {},
    drawMode: DrawMode,
    setDrawMode: (DrawMode) -> Unit,
    drawType: DrawType,
    setDrawType: (DrawType) -> Unit,
    currentPathProperty: PathProperties,
    setCurrentPathProperty: (PathProperties) -> Unit,
    filterIntensity: Float = 1f,
    onFilterIntensityChange: (Float) -> Unit = {},
    activeFilterName: String? = null,
    isSupportingPanel: Boolean = false,
    onRequestTextInput: () -> Unit = {},
    textAnnotations: List<TextAnnotation> = emptyList(),
    onTextAnnotationsChange: (List<TextAnnotation>) -> Unit = {},
    selectedTextIndex: Int = -1,
    onDetectFaces: () -> Unit = {},
    faceDetectAvailable: Boolean = false,
    isDetectingFaces: Boolean = false,
    startDestination: EditorDestination = EditorDestination.Lighting,
    rawDevelopParams: RawDevelopParams? = null,
    onRawDevelopChange: (RawDevelopParams) -> Unit = {},
    rawThumbnailProvider: (suspend (RawDevelopParams) -> Bitmap?)? = null,
    cutoutState: CutoutState? = null,
    onCutoutToolChange: (ZoomablePagerImagePointTool) -> Unit = {},
    onCutoutReset: () -> Unit = {},
) {

    NavHost(
        modifier = modifier,
        navController = navController,
        startDestination = startDestination,
        enterTransition = { navigateInAnimation },
        exitTransition = { navigateUpAnimation },
        popEnterTransition = { navigateInAnimation },
        popExitTransition = { navigateUpAnimation },
        predictivePopEnterTransition = { navigateInAnimation },
        predictivePopExitTransition = { navigateUpAnimation }
    ) {
        composable<EditorDestination.Editor> {
            if (isSupportingPanel) {
                EditorSelector(
                    isSupportingPanel = true,
                    items = EditorItems.visibleItems(isRaw = rawDevelopParams != null),
                    onItemClick = { editorItem ->
                        navController.navigate(editorItem.toEditorDestination())
                    }
                )
            }
            // Phone layout: tab bar is outside NavHost, so Editor destination is empty
        }

        // Develop tabs (RAW only) — one per category, self-contained controls with live thumbnails.
        composable<EditorDestination.Develop> { entry ->
            val category = entry.toRoute<EditorDestination.Develop>().category
            rawDevelopParams?.let { params ->
                DevelopCategorySection(
                    category = category,
                    params = params,
                    onChange = onRawDevelopChange,
                    thumbnailProvider = rawThumbnailProvider,
                )
            }
        }

        // Lighting tab
        composable<EditorDestination.Lighting> {
            LightingSection(
                appliedAdjustments = appliedAdjustments,
                isSupportingPanel = isSupportingPanel,
                onItemClick = { tool ->
                    navController.navigate(
                        EditorDestination.AdjustDetail(tool.toVariableFilterType())
                    )
                },
                onLongItemClick = { tool ->
                    onAdjustItemLongClick(tool.toVariableFilterType())
                }
            )
        }

        // Colour tab
        composable<EditorDestination.Colour> {
            ColourSection(
                appliedAdjustments = appliedAdjustments,
                isSupportingPanel = isSupportingPanel,
                onItemClick = { tool ->
                    navController.navigate(
                        EditorDestination.AdjustDetail(tool.toVariableFilterType())
                    )
                },
                onLongItemClick = { tool ->
                    onAdjustItemLongClick(tool.toVariableFilterType())
                }
            )
        }

        // Effects tab
        composable<EditorDestination.Effects> {
            EffectsSection(
                appliedAdjustments = appliedAdjustments,
                isSupportingPanel = isSupportingPanel,
                onItemClick = { tool ->
                    navController.navigate(
                        EditorDestination.AdjustDetail(tool.toVariableFilterType())
                    )
                },
                onLongItemClick = { tool ->
                    onAdjustItemLongClick(tool.toVariableFilterType())
                }
            )
        }

        // Smart category — entry buttons for the two subject tools.
        composable<EditorDestination.Smart> {
            SmartSelector(
                isSupportingPanel = isSupportingPanel,
                onToolClick = { backgroundRemoval ->
                    navController.navigate(EditorDestination.CutoutEdit(backgroundRemoval)) {
                        popUpTo(EditorDestination.Smart) { inclusive = false }
                        launchSingleTop = true
                    }
                }
            )
        }

        // Interactive cut-out mode — Include/Exclude controls (Copy/Share are in the header, and
        // Undo/Redo use the editor's top bar; the mask bakes into the pipeline on exit).
        composable<EditorDestination.CutoutEdit> {
            cutoutState?.let { state ->
                CutoutEditControls(
                    cutoutState = state,
                    isSupportingPanel = isSupportingPanel,
                    onToolChange = onCutoutToolChange,
                    onReset = onCutoutReset,
                )
            }
        }

        // More tab → directly show external editors
        composable<EditorDestination.More> {
            ExternalEditor(
                currentUri = targetUri,
                isSupportingPanel = isSupportingPanel
            )
        }

        // Shared detail scrubber for all variable filters
        composable<EditorDestination.AdjustDetail> {
            val params = it.toRoute<EditorDestination.AdjustDetail>()
            val isRotate = params.adjustment == VariableFilterTypes.Rotate
            val isHue = params.adjustment == VariableFilterTypes.Hue

            AdjustScrubber(
                modifier = Modifier.padding(bottom = 16.dp),
                adjustment = params.adjustment,
                displayValue = { value ->
                    when {
                        isRotate -> "${value.roundToInt()}°"
                        isHue -> "${(value * 180f).roundToInt()}°"
                        else -> (value * 100f).roundToInt().toString()
                    }
                },
                onAdjustmentChange = onAdjustmentChange,
                onAdjustmentPreview = onAdjustmentPreview,
                appliedAdjustments = appliedAdjustments,
                isSupportingPanel = isSupportingPanel
            )
        }

        composable<EditorDestination.Filters> {
            FiltersSelector(
                bitmap = targetImage!!,
                onClick = onToggleFilter,
                appliedAdjustments = appliedAdjustments,
                activeFilterName = activeFilterName,
                isSupportingPanel = isSupportingPanel,
                filterIntensity = filterIntensity,
                onFilterIntensityChange = onFilterIntensityChange
            )
        }

        composable<EditorDestination.Markup> {
            MarkupToolSelector(
                isSupportingPanel = isSupportingPanel,
                onToolClick = { item ->
                    when (item) {
                        MarkupItems.Stylus -> {
                            setDrawMode(DrawMode.Draw)
                            setDrawType(DrawType.Stylus)
                        }
                        MarkupItems.Highlighter -> {
                            setDrawMode(DrawMode.Draw)
                            setDrawType(DrawType.Highlighter)
                        }
                        MarkupItems.Marker -> {
                            setDrawMode(DrawMode.Draw)
                            setDrawType(DrawType.Marker)
                        }
                        MarkupItems.Blur -> {
                            setDrawMode(DrawMode.Draw)
                            setDrawType(DrawType.Blur)
                        }
                        MarkupItems.Mosaic -> {
                            setDrawMode(DrawMode.Draw)
                            setDrawType(DrawType.Mosaic)
                        }
                        MarkupItems.Text -> {
                            setDrawMode(DrawMode.Text)
                            onRequestTextInput()
                        }
                        MarkupItems.Eraser -> {
                            setDrawMode(DrawMode.Erase)
                        }
                        MarkupItems.Pan -> {
                            setDrawMode(DrawMode.Touch)
                        }
                    }
                    navController.navigate(EditorDestination.MarkupDraw) {
                        popUpTo(EditorDestination.Markup) { inclusive = false }
                        launchSingleTop = true
                    }
                }
            )
        }

        composable<EditorDestination.MarkupDraw> {
            MarkupSelector(
                drawMode = drawMode,
                setDrawMode = setDrawMode,
                drawType = drawType,
                setDrawType = setDrawType,
                isSupportingPanel = isSupportingPanel,
                currentPathProperty = currentPathProperty,
                setCurrentPathProperty = setCurrentPathProperty,
                onRequestTextInput = onRequestTextInput,
                textAnnotations = textAnnotations,
                onTextAnnotationsChange = onTextAnnotationsChange,
                selectedTextIndex = selectedTextIndex,
                onDetectFaces = onDetectFaces,
                faceDetectAvailable = faceDetectAvailable,
                isDetectingFaces = isDetectingFaces
            )
        }

    }
}
