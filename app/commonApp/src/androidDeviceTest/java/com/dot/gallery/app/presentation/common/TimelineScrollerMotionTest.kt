/*
 * SPDX-FileCopyrightText: 2023-2026 IacobIacob01
 * SPDX-License-Identifier: Apache-2.0
 */

package com.dot.gallery.app.presentation.common

import android.net.Uri
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionLayout
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.MediumTest
import com.dot.gallery.app.presentation.util.MockedMediaDistributor
import com.dot.gallery.app.presentation.util.MockedMediaHandler
import com.dot.gallery.app.presentation.util.MockedMediaSelector
import com.dot.gallery.core.LocalMediaDistributor
import com.dot.gallery.core.LocalMediaHandler
import com.dot.gallery.core.LocalMediaSelector
import com.dot.gallery.core.image.thumbnail.DEFAULT_IDLE_DEBOUNCE_MS
import com.dot.gallery.core.image.thumbnail.LocalThumbnailMotion
import com.dot.gallery.core.image.thumbnail.rememberThumbnailMotionState
import com.dot.gallery.core.presentation.components.LocalMediaImageRenderer
import com.dot.gallery.core.presentation.components.LocalTimelineScrub
import com.dot.gallery.core.presentation.components.MediaImageRenderer
import com.dot.gallery.core.presentation.components.MonthSegments
import com.dot.gallery.core.presentation.components.MosaicMediaGrid
import com.dot.gallery.core.presentation.components.TimelineScroller
import com.dot.gallery.core.presentation.components.TimelineScrubState
import com.dot.gallery.core.presentation.components.rememberGridInMotion
import com.dot.gallery.core.presentation.components.rememberMosaicMonthSegments
import com.dot.gallery.core.presentation.components.timelineScrollbarSettings
import com.dot.gallery.core.ui.settings.LocalSettingsStore
import com.dot.gallery.data.model.MediaMetadataState
import com.dot.gallery.domain.model.MediaItem
import com.dot.gallery.domain.model.MediaState
import com.dot.gallery.domain.model.UriMedia
import com.dot.gallery.domain.settings.MapSettingsStore
import com.dot.gallery.ui.theme.GalleryTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Regression: dragging the [TimelineScroller] handle jumps the grid once per frame, so the
 * jump finishes inside the same frame and `LazyGridState.isScrollInProgress` stays false
 * while the handle is held. Cells composed during a scrub then registered shared elements,
 * animated item fade-outs and started (then cancelled) full image requests for the single
 * frame they lived. [LocalTimelineScrub] + [rememberGridInMotion] report the held handle as
 * motion, and [rememberScrubImageGate] makes cells created mid-scrub draw only cached images.
 */
@MediumTest
@OptIn(ExperimentalSharedTransitionApi::class)
@RunWith(AndroidJUnit4::class)
class TimelineScrollerMotionTest {

    @get:Rule
    val rule = createComposeRule()

    private var inMotion: State<Boolean>? = null
    private var thumbnailMotion: State<Boolean>? = null
    private var scrub: TimelineScrubState? = null

    private fun media(id: Long) = UriMedia(
        id = id,
        label = "photo-$id.jpg",
        uri = Uri.parse("content://media/external/images/media/$id"),
        path = "/storage/emulated/0/DCIM/photo-$id.jpg",
        relativePath = "DCIM/",
        albumID = 10L,
        albumLabel = "Camera",
        timestamp = 1_700_000_000L + id,
        fullDate = "2023-11-14",
        mimeType = "image/jpeg",
        favorite = 0,
        trashed = 0,
        size = 1_024L
    )

    private fun headers(count: Int): List<MediaItem.Header<UriMedia>> =
        (0 until count).map { MediaItem.Header(key = "header_$it", text = "Month $it", data = emptySet()) }

    /**
     * `alwaysShowScrollbar` keeps the thumb draggable for the whole test; production uses
     * `WhenVisible`, but that mode only gates the grab, not the scrub signal under test.
     */
    private fun testSettings() = timelineScrollbarSettings(enabled = true)
        .copy(alwaysShowScrollbar = true)

    /**
     * The x centre of the thumb's draggable strip: right-most [thumbThickness] (24 dp).
     * Must be called inside the injection scope where `width` is bound.
     */
    private val androidx.compose.ui.test.TouchInjectionScope.stripX: Float
        get() = (width - with(rule.density) { 12.dp.roundToPx() }).toFloat()

    /**
     * Grab the thumb at ~5% of the track and drag it [fraction] further down in [steps] moves.
     * The pointer is left down, so the handle stays held for assertions and later gestures.
     * The caller controls how much virtual time passes afterwards: [DEFAULT_IDLE_DEBOUNCE_MS]
     * must not fully elapse while `moving` is asserted, so no `waitForIdle` here.
     */
    private fun dragThumb(fraction: Float, steps: Int = 10) {
        rule.onRoot().performTouchInput {
            down(Offset(stripX, height * 0.05f))
            var y = height * 0.05f
            repeat(steps) {
                y += height * fraction / steps
                moveTo(Offset(stripX, y))
                advanceEventTime(40)
            }
        }
    }

    /** Continue an already-grabbed drag by [fraction] more. Pointer stays down. */
    private fun continueDragThumb(fromFraction: Float, fraction: Float, steps: Int = 10) {
        rule.onRoot().performTouchInput {
            var y = height * fromFraction
            repeat(steps) {
                y += height * fraction / steps
                moveTo(Offset(stripX, y))
                advanceEventTime(40)
            }
        }
    }

    private fun releaseThumb() {
        rule.onRoot().performTouchInput { up() }
        rule.waitForIdle()
    }

    @Test
    fun heldScrollerKeepsGridInMotionBetweenJumps() {
        val gridState = LazyGridState()
        rule.setContent {
            GalleryTheme(ignoreUserPreference = true) {
                CompositionLocalProvider(
                    LocalSettingsStore provides MapSettingsStore(),
                ) {
                TimelineScroller<UriMedia>(
                    state = gridState,
                    segments = MonthSegments(
                        starts = IntArray(10) { it * 200 },
                        labels = Array(10) { "Month $it" },
                        keys = intArrayOf(202406, 202407, 202408, 202409, 202410, 202411, 202412, 202501, 202502, 202503),
                    ),
                    headers = headers(4),
                    settings = testSettings(),
                ) {
                    scrub = LocalTimelineScrub.current
                    inMotion = rememberGridInMotion(gridState)
                    thumbnailMotion = rememberThumbnailMotionState({ inMotion!!.value })
                    LazyVerticalGrid(
                        columns = GridCells.Fixed(4),
                        state = gridState,
                        modifier = Modifier.fillMaxSize(),
                    ) {
                        items(2000) {
                            Box(Modifier.fillMaxWidth().aspectRatio(1f).background(Color.DarkGray))
                        }
                    }
                }
                }
            }
        }
        rule.waitForIdle()
        assertEquals(0, gridState.firstVisibleItemIndex)

        dragThumb(fraction = 0.4f)
        // Let the last scroll commits land without reaching the 200 ms `moving` debounce.
        rule.mainClock.advanceTimeBy(50)

        // The scrub's jumps settle inside the frame they ran in: the grid is not "scrolling"
        // by its own state, yet inMotion and the scrub state must still report the handle.
        assertNotNull(scrub)
        assertTrue("scrub should move the grid", gridState.firstVisibleItemIndex > 0)
        assertFalse(gridState.isScrollInProgress)
        assertTrue(scrub!!.held)
        assertTrue(scrub!!.moving)
        assertTrue(inMotion!!.value)
        assertTrue(thumbnailMotion!!.value)

        // Handle rests (still held): `moving` expires, `held`/`inMotion` do not.
        rule.mainClock.advanceTimeBy(DEFAULT_IDLE_DEBOUNCE_MS + 100)
        rule.waitForIdle()
        assertTrue(scrub!!.held)
        assertFalse(scrub!!.moving)
        assertTrue(inMotion!!.value)
        assertTrue(thumbnailMotion!!.value)

        releaseThumb()
        assertFalse(scrub!!.held)
        assertFalse(scrub!!.moving)
        assertFalse(inMotion!!.value)

        rule.mainClock.advanceTimeBy(DEFAULT_IDLE_DEBOUNCE_MS + 100)
        rule.waitForIdle()
        assertFalse(thumbnailMotion!!.value)
    }

    /** Records every RenderImage and RenderCachedImage call's model and MOTION flag, plus per-model disposal. */
    private class RecordingRenderer : MediaImageRenderer {
        val calls = mutableListOf<Pair<Any?, Boolean?>>()
        val cachedCalls = mutableListOf<Any?>()
        val disposed = mutableListOf<Any?>()

        @Composable
        override fun RenderImage(
            modifier: Modifier,
            model: Any?,
            contentScale: ContentScale,
            contentDescription: String?,
            signature: Any?,
        ) {
            calls += model to LocalThumbnailMotion.current?.value
            DisposableEffect(model) { onDispose { disposed += model } }
            Box(modifier.background(Color.Gray))
        }

        @Composable
        override fun RenderCachedImage(modifier: Modifier, model: Any?, signature: Any?) {
            cachedCalls += model
            Box(modifier.background(Color.LightGray))
        }
    }

    /** Six month groups of 40 items: >3 headers so the scroller is enabled. */
    private fun mosaicMappedData(): Pair<List<MediaItem<UriMedia>>, List<UriMedia>> {
        val groups = (0 until 6).map { g ->
            MediaItem.Header<UriMedia>(
                key = "header_$g",
                text = "Month $g",
                data = emptySet(),
            ) to (0 until 40).map { i ->
                val id = (g * 40 + i).toLong()
                media(id).copy(timestamp = 1_700_000_000L + g * 2_678_400L + i)
            }
        }
        val mappedData = groups.flatMap { (header, items) ->
            listOf<MediaItem<UriMedia>>(header) +
                items.map { MediaItem.MediaViewItem<UriMedia>(key = "media_${it.id}", media = it) }
        }
        return mappedData to groups.flatMap { it.second }
    }

    private fun composeMosaicGrid(gridState: LazyGridState, renderer: RecordingRenderer) {
        val (mappedData, allMedia) = mosaicMappedData()
        rule.setContent {
            GalleryTheme(ignoreUserPreference = true) {
                CompositionLocalProvider(
                    LocalMediaSelector provides MockedMediaSelector(),
                    LocalMediaDistributor provides MockedMediaDistributor(),
                    LocalMediaHandler provides MockedMediaHandler(),
                    LocalSettingsStore provides MapSettingsStore(),
                    LocalMediaImageRenderer provides renderer,
                ) {
                    SharedTransitionLayout {
                        AnimatedContent(targetState = Unit, label = "st") { _ ->
                            val segments = rememberMosaicMonthSegments<UriMedia>(
                                mappedData = mappedData,
                                columns = 4,
                                allowHeaders = true,
                            )
                            TimelineScroller<UriMedia>(
                                state = gridState,
                                segments = segments,
                                headers = mappedData.filterIsInstance<MediaItem.Header<UriMedia>>(),
                                settings = testSettings(),
                            ) {
                                scrub = LocalTimelineScrub.current
                                MosaicMediaGrid(
                                    gridState = gridState,
                                    columns = 4,
                                    mediaState = remember {
                                        mutableStateOf(MediaState(media = allMedia, isLoading = false))
                                    },
                                    metadataState = remember { mutableStateOf(MediaMetadataState()) },
                                    mappedData = mappedData,
                                    paddingValues = PaddingValues(),
                                    allowSelection = false,
                                    canScroll = true,
                                    allowHeaders = true,
                                    aboveGridContent = null,
                                    isScrolling = remember { mutableStateOf(false) },
                                    emptyContent = {},
                                    sharedTransitionScope = this@SharedTransitionLayout,
                                    animatedContentScope = this@AnimatedContent,
                                    onMediaClick = {},
                                )
                            }
                        }
                    }
                }
            }
        }
        rule.waitForIdle()
    }

    @Test
    fun mosaicCellsComposedDuringScrubUseMotionTier() {
        val gridState = LazyGridState()
        val renderer = RecordingRenderer()
        composeMosaicGrid(gridState, renderer)

        // First move engages `moving`; calls made between the grab and that point are
        // cleared so only the moving phase is asserted.
        dragThumb(fraction = 0.15f)
        rule.mainClock.advanceTimeBy(50)
        assertNotNull(scrub)
        assertTrue(scrub!!.held)
        assertTrue(scrub!!.moving)
        renderer.calls.clear()
        renderer.cachedCalls.clear()

        continueDragThumb(fromFraction = 0.2f, fraction = 0.35f)
        rule.mainClock.advanceTimeBy(50)

        assertTrue("scrub should move the grid", gridState.firstVisibleItemIndex > 0)
        assertFalse(gridState.isScrollInProgress)
        assertTrue(scrub!!.moving)
        assertTrue(
            "cells composed mid-scrub must not start an image request, got ${renderer.calls}",
            renderer.calls.isEmpty()
        )
        assertTrue("cells composed mid-scrub must draw the cached image path, got none", renderer.cachedCalls.isNotEmpty())

        // Handle rests (still held): deferred cells compose their images now, and because
        // the handle is still held they all go through the MOTION tier.
        rule.mainClock.advanceTimeBy(DEFAULT_IDLE_DEBOUNCE_MS + 100)
        rule.waitForIdle()
        assertTrue(scrub!!.held)
        assertFalse(scrub!!.moving)
        assertTrue("resting cells should compose their images", renderer.calls.isNotEmpty())
        assertTrue(
            "images composed while held must use the MOTION tier, got ${renderer.calls}",
            renderer.calls.all { it.second == true }
        )

        releaseThumb()
        assertFalse(scrub!!.held)
    }

    @Test
    fun loadedCellsKeepImagesWhenScrubMoves() {
        val gridState = LazyGridState()
        val renderer = RecordingRenderer()
        composeMosaicGrid(gridState, renderer)

        val initialModels = renderer.calls.map { it.first }.toSet()
        assertTrue("grid should have rendered images", initialModels.isNotEmpty())
        val indexBefore = gridState.firstVisibleItemIndex

        // A drag smaller than one row: `moving` engages but no cell leaves the screen,
        // so nothing may be disposed. A regression that drops shown images mid-scrub
        // would dispose the still-visible cells.
        rule.onRoot().performTouchInput {
            down(Offset(stripX, height * 0.05f))
            moveTo(Offset(stripX, height * 0.058f))
            advanceEventTime(40)
            moveTo(Offset(stripX, height * 0.066f))
            advanceEventTime(40)
        }
        rule.mainClock.advanceTimeBy(50)

        assertTrue(scrub!!.held)
        assertTrue(scrub!!.moving)
        assertTrue("tiny drag should still move the grid", gridState.firstVisibleItemIndex > indexBefore)

        rule.waitForIdle()
        val disposedInitial = renderer.disposed.count { it in initialModels }
        assertEquals(
            "still-visible cells must keep their images while the handle moves",
            0, disposedInitial
        )

        releaseThumb()
    }
}
