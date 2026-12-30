/*
 * SPDX-FileCopyrightText: 2023-2026 IacobIacob01
 * SPDX-License-Identifier: Apache-2.0
 */

package com.dot.gallery.app.presentation.common

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.TouchInjectionScope
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.MediumTest
import com.dot.gallery.core.presentation.components.LocalTimelineScrub
import com.dot.gallery.core.presentation.components.MonthSegments
import com.dot.gallery.core.presentation.components.TimelineScroller
import com.dot.gallery.core.presentation.components.TimelineScrubState
import com.dot.gallery.core.presentation.components.timelineScrollbarSettings
import com.dot.gallery.core.ui.settings.LocalSettingsStore
import com.dot.gallery.domain.model.MediaItem
import com.dot.gallery.domain.model.UriMedia
import com.dot.gallery.domain.settings.MapSettingsStore
import com.dot.gallery.ui.theme.GalleryTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Regression for #1616 and #1365: dragging the [TimelineScroller] handle to the ends of its track
 * stopped short of the grid's first and last rows where those rows were sparser than the ones on
 * screen, only the right-most 24 dp of the 40 dp handle could be grabbed, and the full-height
 * grab strip swallowed touches meant for the grid.
 *
 * The grid has tall full-width items at the top (5 x 400 dp), dense 4-column cells in the middle
 * and 200 dp full-width items at the end, like a library whose oldest months hold few photos.
 */
@MediumTest
@RunWith(AndroidJUnit4::class)
class TimelineScrollerReachTest {

    @get:Rule
    val rule = createComposeRule()

    private var scrub: TimelineScrubState? = null

    private fun setContent(gridState: LazyGridState) {
        rule.setContent {
            GalleryTheme(ignoreUserPreference = true) {
                CompositionLocalProvider(LocalSettingsStore provides MapSettingsStore()) {
                    TimelineScroller<UriMedia>(
                        state = gridState,
                        segments = MonthSegments(
                            starts = IntArray(10) { it * 200 },
                            labels = Array(10) { "Month $it" },
                            keys = IntArray(10) { 202401 + it },
                        ),
                        headers = (0 until 4).map { MediaItem.Header(key = "header_$it", text = "Month $it", data = emptySet()) },
                        settings = timelineScrollbarSettings(enabled = true).copy(alwaysShowScrollbar = true),
                    ) {
                        scrub = LocalTimelineScrub.current
                        LazyVerticalGrid(
                            columns = GridCells.Fixed(4),
                            state = gridState,
                            modifier = Modifier.fillMaxSize(),
                        ) {
                            items(
                                count = ITEMS,
                                span = { GridItemSpan(if (it < 5 || it >= 1800) maxLineSpan else 1) },
                            ) {
                                val cell = Modifier.fillMaxWidth().background(Color.DarkGray)
                                Box(
                                    when {
                                        it < 5 -> cell.height(400.dp)
                                        it >= 1800 -> cell.height(200.dp)
                                        else -> cell.aspectRatio(1f)
                                    }
                                )
                            }
                        }
                    }
                }
            }
        }
        rule.waitForIdle()
    }

    /** Over the left part of the 40 dp handle, outside the old 24 dp strip. */
    private val TouchInjectionScope.handleX: Float
        get() = width - with(rule.density) { 36.dp.toPx() }

    private val TouchInjectionScope.thumbLengthPx: Float
        get() = with(rule.density) { 56.dp.toPx() }

    @Test
    fun handleDraggedToTheTrackEndsReachesTheGridEnds() {
        val gridState = LazyGridState()
        setContent(gridState)

        // Grab the handle at rest on the top of the track and drag it into the dense middle.
        var lastY = 0f
        rule.onRoot().performTouchInput {
            lastY = thumbLengthPx / 2f
            down(Offset(handleX, lastY))
            lastY += height * 0.1f
            moveTo(Offset(handleX, lastY))
        }
        rule.waitForIdle()
        assertTrue(scrub!!.held)
        assertTrue("the drag should land among the dense cells", gridState.firstVisibleItemIndex in 5 until 1800)

        // The bottom of the track is the last row, though the rows there hold far fewer items.
        rule.onRoot().performTouchInput {
            lastY = height - 1f
            moveTo(Offset(handleX, lastY))
        }
        rule.waitForIdle()
        assertFalse("the grid should be at its end", gridState.canScrollForward)

        // Back to about 2% of the travel, a few screens below the tall items at the top...
        rule.onRoot().performTouchInput {
            val travelPx = height - thumbLengthPx
            lastY += 0.02f * travelPx - travelPx
            moveTo(Offset(handleX, lastY))
        }
        rule.waitForIdle()
        assertTrue("the drag should land among the dense cells", gridState.firstVisibleItemIndex in 5 until 1800)

        // ...and the top of the track is the first row.
        rule.onRoot().performTouchInput { moveTo(Offset(handleX, 0f)) }
        rule.waitForIdle()
        assertEquals(0, gridState.firstVisibleItemIndex)
        assertEquals(0, gridState.firstVisibleItemScrollOffset)

        rule.onRoot().performTouchInput { up() }
        rule.waitForIdle()
        assertFalse(scrub!!.held)
    }

    @Test
    fun touchesOnTheTrackAwayFromTheHandleScrollTheGrid() {
        val gridState = LazyGridState()
        setContent(gridState)

        // The right-most 12 dp, half-way down: the old strip's column, far from the handle at the top.
        rule.onRoot().performTouchInput {
            val x = width - with(rule.density) { 12.dp.toPx() }
            down(Offset(x, height * 0.8f))
            moveTo(Offset(x, height * 0.6f))
            moveTo(Offset(x, height * 0.4f))
            up()
        }
        rule.waitForIdle()

        assertFalse(scrub!!.held)
        assertTrue(
            "the grid should scroll",
            gridState.firstVisibleItemIndex > 0 || gridState.firstVisibleItemScrollOffset > 0,
        )
    }

    private companion object {
        const val ITEMS = 2000
    }
}
