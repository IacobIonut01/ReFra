/*
 * SPDX-FileCopyrightText: 2026 IacobIacob01
 * SPDX-License-Identifier: Apache-2.0
 */

package com.dot.gallery.domain

import android.net.TestUri
import com.dot.gallery.domain.model.MediaItem
import com.dot.gallery.domain.model.TimelineSettings
import com.dot.gallery.domain.model.UriMedia
import com.dot.gallery.domain.model.pageGrouping
import com.dot.gallery.domain.util.mapMediaToItem
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

class PageGroupingTest {

    @Test
    fun nonTimelinePagesUseDailyGroupingRegardlessOfTimelineSettings() {
        val yearly = TimelineSettings(groupTimelineByYear = true)
        val monthly = TimelineSettings(groupTimelineByMonth = true)

        assertEquals(false, yearly.pageGrouping(isMainTimeline = false).byMonth)
        assertEquals(false, yearly.pageGrouping(isMainTimeline = false).byYear)
        assertEquals(false, monthly.pageGrouping(isMainTimeline = false).byMonth)
        assertEquals(false, monthly.pageGrouping(isMainTimeline = false).byYear)
    }

    @Test
    fun mainTimelineUsesTimelineGroupingSettings() {
        val settings = TimelineSettings(groupTimelineByMonth = true, groupTimelineByYear = true)

        val grouping = settings.pageGrouping(isMainTimeline = true)

        assertEquals(true, grouping.byMonth)
        assertEquals(true, grouping.byYear)
    }

    @Test
    fun nonTimelineStateContainsMediaInEveryGroupingList() = runTest {
        val settings = TimelineSettings(groupTimelineByYear = true)
        val grouping = settings.pageGrouping(isMainTimeline = false)
        val media = listOf(
            media(id = 1, timestamp = 1_672_531_200),
            media(id = 2, timestamp = 1_675_209_600),
            media(id = 3, timestamp = 1_704_067_200),
        )

        val state = mapMediaToItem(
            data = media,
            error = "",
            albumId = 10L,
            groupByMonth = grouping.byMonth,
            groupByYear = grouping.byYear,
            defaultDateFormat = "EEEE, MMMM dd, yyyy",
            extendedDateFormat = "MMMM dd, yyyy",
            weeklyDateFormat = "EEEE",
        )

        assertEquals(media.size, state.mappedMedia.mediaItemCount())
        assertEquals(media.size, state.mappedMediaWithMonthly.mediaItemCount())
        assertEquals(media.size, state.mappedMediaWithYearly.mediaItemCount())
    }

    private fun List<MediaItem<UriMedia>>.mediaItemCount() =
        count { it is MediaItem.MediaViewItem }

    private fun media(id: Long, timestamp: Long) = UriMedia(
        id = id,
        label = "photo-$id.jpg",
        uri = TestUri("content://media/external/images/media/$id"),
        path = "/storage/emulated/0/DCIM/Camera/photo-$id.jpg",
        relativePath = "DCIM/Camera",
        albumID = 1L,
        albumLabel = "Camera",
        timestamp = timestamp,
        fullDate = "",
        mimeType = "image/jpeg",
        favorite = 0,
        trashed = 0,
        size = 100L,
    )
}
