/*
 * SPDX-FileCopyrightText: 2023-2026 IacobIacob01
 * SPDX-License-Identifier: Apache-2.0
 */

package com.dot.gallery.feature.timeline.monthhighlights

import com.dot.gallery.core.presentation.components.RECAP_MAX_SLIDES
import com.dot.gallery.core.presentation.components.buildTimelineIndex
import com.dot.gallery.core.presentation.components.pickMonthHighlights
import com.dot.gallery.core.presentation.components.recapSlides
import com.dot.gallery.data.entity.MediaMetadata
import com.dot.gallery.domain.model.Media
import com.dot.gallery.domain.model.MediaItem
import com.dot.gallery.domain.model.TimelineDateSource
import com.dot.gallery.domain.model.timestampFor

/**
 * The month page's model for [media] (one month, flat) and its [mapped] day groups. The month is
 * the one [buildTimelineIndex] builds, so its title, counts and hero match the timeline card. Null
 * when the month has no media left.
 */
fun <T : Media> monthHighlightsModel(
    media: List<T>,
    mapped: List<MediaItem<T>>,
    metadata: Map<Long, MediaMetadata>,
    dateSource: TimelineDateSource,
): MonthHighlightsModel? {
    val month = buildTimelineIndex(media, mapped, metadata, dateSource).months.firstOrNull() ?: return null
    val picks = pickMonthHighlights(media, metadata, dateSource, count = RECAP_MAX_SLIDES)
    val slides = recapSlides(
        hero = month.highlights.firstOrNull(),
        picks = picks,
        timestampOf = { it.timestampFor(dateSource) },
    )
    val collage = pickMonthHighlights(media, metadata, dateSource, count = COLLAGE_COUNT)
    return MonthHighlightsModel(month = month, slides = slides, collage = collage)
}

/** The collage shows six photos. */
const val COLLAGE_COUNT = 6
