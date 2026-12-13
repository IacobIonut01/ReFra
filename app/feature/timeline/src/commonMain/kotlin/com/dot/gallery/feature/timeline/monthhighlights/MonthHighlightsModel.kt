/*
 * SPDX-FileCopyrightText: 2023-2026 IacobIacob01
 * SPDX-License-Identifier: Apache-2.0
 */

package com.dot.gallery.feature.timeline.monthhighlights

import androidx.compose.runtime.Immutable
import com.dot.gallery.core.presentation.components.TimelineMonth
import com.dot.gallery.domain.model.Media

/** What the month page shows, built from the month's media. */
@Immutable
data class MonthHighlightsModel(
    val month: TimelineMonth,
    /** The recap's photos: the card's hero first, then the rest in date order. */
    val slides: List<Media>,
    /** The collage's six best photos, in rank order. */
    val collage: List<Media>,
)
