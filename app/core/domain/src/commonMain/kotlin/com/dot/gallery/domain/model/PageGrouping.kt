/*
 * SPDX-FileCopyrightText: 2026 IacobIacob01
 * SPDX-License-Identifier: Apache-2.0
 */

package com.dot.gallery.domain.model

/** Header grouping baked into a page's media state. Only the main timeline follows the timeline group method; every other page picks its own group method from the daily-based lists. */
data class PageGrouping(val byMonth: Boolean, val byYear: Boolean)

fun TimelineSettings?.pageGrouping(isMainTimeline: Boolean): PageGrouping =
    if (isMainTimeline) {
        PageGrouping(
            byMonth = this?.groupTimelineByMonth == true,
            byYear = this?.groupTimelineByYear == true
        )
    } else {
        PageGrouping(byMonth = false, byYear = false)
    }
