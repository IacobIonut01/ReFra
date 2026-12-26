/*
 * SPDX-FileCopyrightText: 2023-2026 IacobIacob01
 * SPDX-License-Identifier: Apache-2.0
 */

package com.dot.gallery.app.presentation.monthhighlights

import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.LayoutDirection
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.MediumTest
import com.dot.gallery.core.presentation.components.LocalMediaImageRenderer
import com.dot.gallery.core.presentation.components.MediaImageRenderer
import com.dot.gallery.core.presentation.components.RecapPlayback
import com.dot.gallery.core.presentation.components.TimelineMonth
import com.dot.gallery.core.presentation.components.TimelinePlace
import com.dot.gallery.core.ui.settings.LocalSettingsStore
import com.dot.gallery.domain.model.Media
import com.dot.gallery.domain.model.UriMedia
import com.dot.gallery.domain.settings.MapSettingsStore
import com.dot.gallery.feature.timeline.monthhighlights.MonthHighlightsModel
import com.dot.gallery.feature.timeline.monthhighlights.MonthRecapPlayer
import com.dot.gallery.feature.timeline.monthhighlights.RECAP_HOLD_DELAY_MS
import com.dot.gallery.ui.theme.GalleryTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The recap's taps, holds, chips and title, driven through the composable with recorded callbacks.
 * Photos are flat colour boxes: the image renderer is not under test.
 */
@MediumTest
@RunWith(AndroidJUnit4::class)
class MonthRecapPlayerTest {

    @get:Rule
    val rule = createComposeRule()

    private val lisbon = TimelinePlace("Lisbon", "PT")
    private val sintra = TimelinePlace("Sintra", "PT")
    private val cascais = TimelinePlace("Cascais", "PT")
    private val porto = TimelinePlace("Porto", "PT")

    private var previousCalls = 0
    private var nextCalls = 0
    private val holds = mutableListOf<Boolean>()
    private val openedPlaces = mutableListOf<TimelinePlace>()
    private var placesCalls = 0

    private fun media(id: Long) = UriMedia(
        id = id,
        label = "photo-$id.jpg",
        uri = Uri.parse("content://media/external/images/media/$id"),
        path = "/storage/emulated/0/DCIM/photo-$id.jpg",
        relativePath = "DCIM/",
        albumID = 10L,
        albumLabel = "Camera",
        timestamp = 1_700_000_000L + id,
        fullDate = "2023-10-14",
        mimeType = "image/jpeg",
        favorite = 0,
        trashed = 0,
        size = 1_024L,
    )

    private fun model(places: List<TimelinePlace>, year: Int = 2023): MonthHighlightsModel {
        val photos: List<Media> = (1L..4L).map { media(it) }
        return MonthHighlightsModel(
            month = TimelineMonth(
                key = year * 100 + 10,
                year = year,
                label = "October $year",
                name = "October",
                photoCount = photos.size,
                videoCount = 0,
                places = places,
                highlights = photos,
                mediaIds = photos.map { it.id }.toSet(),
                firstMediaId = 1L,
            ),
            slides = photos,
            collage = photos,
        )
    }

    private fun setPlayer(
        places: List<TimelinePlace> = listOf(lisbon, sintra, cascais, porto),
        title: String = "October",
        layoutDirection: LayoutDirection = LayoutDirection.Ltr,
        animate: Boolean = true,
    ) {
        val playback = RecapPlayback(count = 4, slideMillis = 5_000L)
        rule.setContent {
            GalleryTheme(ignoreUserPreference = true) {
                CompositionLocalProvider(
                    LocalSettingsStore provides MapSettingsStore(),
                    LocalMediaImageRenderer provides FlatRenderer,
                    LocalLayoutDirection provides layoutDirection,
                ) {
                    MonthRecapPlayer(
                        model = model(places),
                        playback = playback,
                        animationsEnabled = animate,
                        showPlaces = true,
                        onPrevious = { previousCalls++ },
                        onNext = { nextCalls++ },
                        onHoldChange = { holds += it },
                        title = title,
                        onOpenPlace = { openedPlaces += it },
                        onShowPlaces = { placesCalls++ },
                        onOpenPhoto = {},
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            }
        }
    }

    @Test
    fun placeChipsShowTheirLabelsAndOpenTheirPlace() {
        setPlayer()
        rule.onNodeWithContentDescription("Open Lisbon").assertIsDisplayed()
        rule.onNodeWithContentDescription("Open Sintra").assertIsDisplayed()
        rule.onNodeWithContentDescription("Open Cascais").assertIsDisplayed()

        rule.onNodeWithContentDescription("Open Sintra").performClick()
        rule.waitForIdle()
        assertEquals(listOf(sintra), openedPlaces)
        assertEquals(0, placesCalls)
    }

    @Test
    fun moreChipCallsThePlacesCallback() {
        setPlayer()
        rule.onNodeWithContentDescription("Show the places in this month").assertIsDisplayed()
        rule.onNodeWithContentDescription("Show the places in this month").performClick()
        rule.waitForIdle()
        assertEquals(1, placesCalls)
        assertTrue(openedPlaces.isEmpty())
    }

    @Test
    fun pastYearTitleShowsTheYear() {
        setPlayer(title = model(emptyList(), year = 2023).month.title(currentYear = 2026))
        rule.onNodeWithText("October 2023").assertIsDisplayed()
    }

    @Test
    fun currentYearTitleLeavesTheYearOut() {
        setPlayer(title = model(emptyList(), year = 2026).month.title(currentYear = 2026))
        rule.onNodeWithText("October").assertIsDisplayed()
        rule.onAllNodesWithText("October 2026").assertCountEquals(0)
    }

    @Test
    fun leftThirdGoesPreviousAndTheRightGoesNext() {
        setPlayer()
        tapAt(0.15f)
        tapAt(0.85f)
        rule.waitForIdle()
        assertEquals(1, previousCalls)
        assertEquals(1, nextCalls)
    }

    @Test
    fun rightThirdGoesPreviousInRtl() {
        setPlayer(layoutDirection = LayoutDirection.Rtl)
        tapAt(0.85f)
        rule.waitForIdle()
        assertEquals(1, previousCalls)
        assertEquals(0, nextCalls)
    }

    @Test
    fun holdPausesAndNeverNavigates() {
        rule.mainClock.autoAdvance = false
        setPlayer()
        rule.onRoot().performTouchInput { down(center) }
        rule.mainClock.advanceTimeBy(RECAP_HOLD_DELAY_MS + 100)
        rule.waitForIdle()
        assertEquals(listOf(true), holds)

        rule.onRoot().performTouchInput { up() }
        rule.waitForIdle()
        assertEquals(listOf(true, false), holds)
        assertEquals(0, previousCalls)
        assertEquals(0, nextCalls)
    }

    private fun tapAt(fraction: Float) {
        rule.onRoot().performTouchInput { click(Offset(width * fraction, height * 0.3f)) }
        rule.waitForIdle()
    }

    private object FlatRenderer : MediaImageRenderer {
        @Composable
        override fun RenderImage(
            modifier: Modifier,
            model: Any?,
            contentScale: ContentScale,
            contentDescription: String?,
            signature: Any?,
        ) {
            Box(modifier.background(Color.DarkGray))
        }

        @Composable
        override fun RenderCachedImage(modifier: Modifier, model: Any?, signature: Any?) {
            Box(modifier.background(Color.Gray))
        }
    }
}
