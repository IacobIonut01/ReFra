package com.dot.gallery.editor.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pinch
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import com.dot.gallery.editor.core.model.PixelSize
import com.dot.gallery.editor.render.SrgbPixels
import com.dot.gallery.editor.render.photo.PhotoEditorSession
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * The Simple photo composition: the labelled dock (Auto, pins, More)
 * drives both the compact sheet layout and the large window's rail +
 * tool card, and the header's mode switch flips back to the Studio
 * layouts without losing the document or the open tool.
 */
@OptIn(ExperimentalTestApi::class)
class PhotoSimpleModeUiTest {

    private var session: PhotoEditorSession? = null

    private fun ComposeUiTest.simpleSession(
        widthDp: Float,
        heightDp: Float,
        pixels: SrgbPixels = samplePixels(),
        fontScale: () -> Float = { 1f }
    ): PhotoEditorSession {
        val s = openedSession(pixels)
        session = s
        setContent {
            TestEditorRoot {
                CompositionLocalProvider(
                    LocalDensity provides
                        Density(LocalDensity.current.density, fontScale())
                ) {
                    Box(Modifier.size(widthDp.dp, heightDp.dp).fillMaxSize()) {
                        PhotoEditorScreen(
                            session = s,
                            onClose = {},
                            onRetryOpen = { s.open("fixture://editor_sample.jpg") }
                        )
                    }
                }
            }
        }
        awaitImage(s)
        return s
    }

    private fun ComposeUiTest.awaitState(condition: (PhotoEditorSession) -> Boolean) {
        val s = session ?: error("no session")
        waitUntil(timeoutMillis = 15_000) { condition(s) }
    }

    private fun darkPixels(): SrgbPixels {
        val size = PixelSize(64, 64)
        val argb = (0xFF shl 24) or (0x14 shl 16) or (0x14 shl 8) or 0x14
        return SrgbPixels(size, IntArray(size.width * size.height) { argb })
    }

    @Test
    fun largeWindowShowsRailHeaderAndCanvasOnly() =
        runDesktopComposeUiTest(width = 1280, height = 800) {
        simpleSession(1280f, 800f)

        onNodeWithTag(TAG_SIMPLE_HEADER).assertIsDisplayed()
        onNodeWithTag(TAG_SIMPLE_RAIL).assertIsDisplayed()
        onNodeWithTag(TAG_PHOTO_CANVAS).assertIsDisplayed()
        onNodeWithTag(TAG_SIMPLE_CARD).assertDoesNotExist()
    }

    @Test
    fun dockPinOpensToolCardAndDoneApplies() =
        runDesktopComposeUiTest(width = 1280, height = 800) {
        simpleSession(1280f, 800f)

        onNodeWithTag("editor.pin.photo.light").performClick()
        waitUntil(timeoutMillis = 15_000) {
            onAllNodesWithTag(TAG_SIMPLE_CARD)
                .fetchSemanticsNodes().isNotEmpty()
        }
        onNodeWithTag(TAG_SLIDER_EXPOSURE).assertIsDisplayed()

        onNodeWithTag(TAG_SLIDER_EXPOSURE).performSemanticsAction(
            SemanticsActions.SetProgress
        ) { setProgress -> setProgress(2.0f) }
        onNodeWithTag(TAG_TOOL_APPLY).performClick()

        waitUntil(timeoutMillis = 15_000) {
            onAllNodesWithTag(TAG_SIMPLE_CARD)
                .fetchSemanticsNodes().isEmpty()
        }
        val s = session ?: error("no session")
        assertTrue(
            kotlin.math.abs(
                s.state.value.document!!.adjustments.exposureStops - 2.0f
            ) < 0.01f
        )
        awaitState { !it.state.value.toolEditing }
    }

    @Test
    fun autoDockAppliesOneStepAndSecondTapUndoes() =
        runDesktopComposeUiTest(width = 1280, height = 800) {
        simpleSession(1280f, 800f, pixels = darkPixels())

        onNodeWithTag(TAG_DOCK_AUTO).performClick()
        awaitState {
            it.state.value.canUndo &&
                it.state.value.document!!.adjustments.exposureStops > 0.5f
        }
        onNodeWithTag(TAG_DOCK_AUTO).assertIsSelected()

        onNodeWithTag(TAG_DOCK_AUTO).performClick()
        awaitState {
            !it.state.value.canUndo &&
                it.state.value.document!!.adjustments.exposureStops == 0f
        }
        onNodeWithTag(TAG_DOCK_AUTO).assertIsNotSelected()
    }

    @Test
    fun compactHeaderKeepsCommandsAndSave() =
        runDesktopComposeUiTest(width = 360, height = 640) {
        var scale by mutableStateOf(1f)
        simpleSession(360f, 640f, fontScale = { scale })

        fun assertHeaderCommands() {
            onNodeWithTag(TAG_BACK).assertIsDisplayed()
            onNodeWithTag(TAG_UNDO).assertIsDisplayed()
            onNodeWithTag(TAG_REDO).assertIsDisplayed()
            onNodeWithTag(TAG_BEFORE_CHIP).assertIsDisplayed()
            onNodeWithTag(TAG_SAVE).assertIsDisplayed()
            onNodeWithTag(TAG_SAVE_CHEVRON).assertIsDisplayed()

            // Every control stays inside the window and none overlaps.
            val root = onRoot().fetchSemanticsNode().boundsInRoot
            val rects = listOf(
                TAG_BACK, TAG_UNDO, TAG_REDO,
                TAG_BEFORE_CHIP, TAG_SAVE, TAG_SAVE_CHEVRON
            ).associateWith {
                onNodeWithTag(it).fetchSemanticsNode().boundsInRoot
            }.values.toList()
            rects.forEach { r ->
                assertTrue(
                    r.left >= root.left && r.right <= root.right &&
                        r.top >= root.top && r.bottom <= root.bottom,
                    "header control outside the window: $r"
                )
            }
            for (i in rects.indices) {
                for (j in i + 1 until rects.size) {
                    assertFalse(
                        rects[i].overlaps(rects[j]),
                        "header controls overlap: ${rects[i]} vs ${rects[j]}"
                    )
                }
            }
        }

        assertHeaderCommands()
        scale = 2f
        waitForIdle()
        assertHeaderCommands()
    }

    @Test
    fun compactKeepsTheDockWithTheOpenToolSelected() =
        runDesktopComposeUiTest(width = 412, height = 832) {
        simpleSession(412f, 832f)

        onNodeWithTag(TAG_EDITOR_PINS).assertIsDisplayed()
        onNodeWithTag(TAG_DOCK_AUTO).assertIsDisplayed()

        openPhotoTool(TAG_CATEGORY_LIGHT)
        onNodeWithTag(TAG_EDITOR_PINS).assertIsDisplayed()
        onNodeWithTag("editor.pin.photo.light").assertIsSelected()

        // More opens the catalogue over the tool surface.
        onNodeWithTag(TAG_CATALOGUE).performClick()
        waitUntil(timeoutMillis = 15_000) {
            onAllNodesWithTag(TAG_CATALOGUE_GRID)
                .fetchSemanticsNodes().isNotEmpty()
        }
    }

    private fun ComposeUiTest.visualRect(tag: String): Rect {
        val coords = onNodeWithTag(tag).fetchSemanticsNode().layoutInfo.coordinates
        return Rect(
            coords.localToRoot(Offset.Zero),
            coords.localToRoot(Offset(coords.size.width.toFloat(), coords.size.height.toFloat()))
        )
    }

    private fun ComposeUiTest.addSkyLayer(s: PhotoEditorSession): String {
        runOnUiThread { s.addImageLayer("fixture://one.png", name = "Sky") }
        waitUntil(timeoutMillis = 15_000) {
            s.state.value.document?.layers?.size == 1 && !s.state.value.importingLayer
        }
        return s.state.value.document!!.layers.single().id
    }

    @Test
    fun transformOverlayLeavesTheCanvasWithDone() =
        runDesktopComposeUiTest(width = 1280, height = 800) {
        val s = simpleSession(1280f, 800f)
        addSkyLayer(s)

        openPhotoTool(TAG_CATEGORY_TRANSFORM)
        awaitState { it.state.value.toolEditing }
        onNodeWithTag(TAG_LAYER_MOVE).assertExists()

        onNodeWithTag(TAG_TOOL_APPLY).performClick()
        awaitState { !it.state.value.toolEditing }
        waitUntil(timeoutMillis = 15_000) {
            onAllNodesWithTag(TAG_SIMPLE_CARD).fetchSemanticsNodes().isEmpty()
        }
        onNodeWithTag(TAG_LAYER_MOVE).assertDoesNotExist()
        onNodeWithTag(TAG_LAYER_SELECTION).assertDoesNotExist()
    }

    @Test
    fun transformOverlayPinchesTheCanvasAndFollowsItsZoom() =
        runDesktopComposeUiTest(width = 1280, height = 800) {
        val s = simpleSession(1280f, 800f)
        val layerId = addSkyLayer(s)

        openPhotoTool(TAG_CATEGORY_TRANSFORM)
        awaitState { it.state.value.toolEditing }
        mainClock.advanceTimeBy(1_000)
        waitForIdle()

        val visual0 = visualRect(TAG_IMAGE)
        val transform0 = s.state.value.document!!.layers.single().transform
        onNodeWithTag(TAG_LAYER_MOVE).performTouchInput {
            pinch(
                start0 = center + Offset(-50f, 0f),
                end0 = center + Offset(-140f, 0f),
                start1 = center + Offset(50f, 0f),
                end1 = center + Offset(140f, 0f)
            )
        }
        mainClock.advanceTimeBy(1_000)
        waitForIdle()

        val visual = visualRect(TAG_IMAGE)
        assertTrue(
            visual.width >= visual0.width * 1.5f,
            "pinch did not zoom: ${visual0.width} -> ${visual.width}"
        )
        assertEquals(transform0, s.state.value.document!!.layers.single().transform)
        assertFalse(s.state.value.interactionActive)

        val placement = layerPlacement(s.state.value, layerId)!!
        val tolerancePx = with(density) { 1.5.dp.toPx() }
        listOf(TAG_LAYER_HANDLE_TL, TAG_LAYER_HANDLE_TR, TAG_LAYER_HANDLE_BR, TAG_LAYER_HANDLE_BL)
            .forEachIndexed { index, tag ->
                val corner = placement.corners[index]
                val handle = onNodeWithTag(tag).getUnclippedBoundsInRoot()
                val centreX = with(density) { ((handle.left + handle.right) / 2).toPx() }
                val centreY = with(density) { ((handle.top + handle.bottom) / 2).toPx() }
                val expectedX = visual.left +
                    visual.width * (corner.x / placement.outputSize.width).toFloat()
                val expectedY = visual.top +
                    visual.height * (corner.y / placement.outputSize.height).toFloat()
                assertTrue(
                    abs(centreX - expectedX) <= tolerancePx,
                    "$tag x misaligned with the rendered layer: $centreX vs $expectedX"
                )
                assertTrue(
                    abs(centreY - expectedY) <= tolerancePx,
                    "$tag y misaligned with the rendered layer: $centreY vs $expectedY"
                )
            }

        val before = s.state.value.document!!.layers.single().transform.translationX
        onNodeWithTag(TAG_LAYER_MOVE).performTouchInput {
            down(center)
            moveTo(center + Offset(40f, 0f))
            up()
        }
        waitForIdle()
        val moved = s.state.value.document!!.layers.single().transform.translationX - before
        val imageWidthPx = visual.width
        val expected = 40f / imageWidthPx * placement.outputSize.width
        assertTrue(
            abs(moved - expected) <= abs(expected) * 0.05f,
            "drag moved $moved, expected $expected"
        )
    }

    @Test
    fun maskBrushPinchZoomsInsteadOfPainting() =
        runDesktopComposeUiTest(width = 1280, height = 800) {
        val s = simpleSession(1280f, 800f)
        val layerId = addSkyLayer(s)

        openLayersWorkspace()
        onNodeWithTag(TAG_LAYER_MORE_PREFIX + layerId).performClick()
        onNodeWithTag(TAG_LAYER_ROUTE_MASK).performClick()
        awaitState { it.state.value.toolEditing }
        mainClock.advanceTimeBy(1_000)
        waitForIdle()

        val width0 = visualRect(TAG_IMAGE).width
        onNodeWithTag(TAG_MASK_CANVAS).performTouchInput {
            pinch(
                start0 = center + Offset(-50f, 0f),
                end0 = center + Offset(-140f, 0f),
                start1 = center + Offset(50f, 0f),
                end1 = center + Offset(140f, 0f)
            )
        }
        mainClock.advanceTimeBy(1_000)
        waitForIdle()

        val width = visualRect(TAG_IMAGE).width
        assertTrue(width >= width0 * 1.5f, "pinch did not zoom: $width0 -> $width")
        assertTrue(s.state.value.document!!.layers.single().mask.strokes.isEmpty())
        assertFalse(s.state.value.interactionActive)
    }

    @Test
    fun blendOpensFromTheLayerMenu() =
        runDesktopComposeUiTest(width = 1280, height = 800) {
        val s = simpleSession(1280f, 800f)
        val layerId = addSkyLayer(s)

        openLayersWorkspace()
        onNodeWithTag(TAG_LAYER_MORE_PREFIX + layerId).performClick()
        onNodeWithTag(TAG_LAYER_ROUTE_BLEND).performClick()
        onNodeWithTag(TAG_LAYER_OPACITY).assertIsDisplayed()
        onNodeWithTag(TAG_LAYER_OPACITY).performSemanticsAction(
            SemanticsActions.SetProgress
        ) { setProgress -> setProgress(65f) }
        awaitState { it.state.value.document?.layers?.single()?.opacity == 0.65f }
    }
}
