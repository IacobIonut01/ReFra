/*
 * SPDX-FileCopyrightText: 2023-2026 IacobIacob01
 * SPDX-License-Identifier: Apache-2.0
 */

package com.dot.gallery.feature.timeline

import androidx.compose.runtime.staticCompositionLocalOf
import com.dot.gallery.core.presentation.components.TimelineIndex
import com.dot.gallery.data.model.MediaMetadataState
import com.dot.gallery.domain.model.MediaState

/**
 * The last [TimelineIndex] the timeline built, kept while the navigation root is composed. A
 * timeline entry that comes back from another screen reuses it instead of rebuilding the index
 * on the first frames, when the month cards would otherwise be missing. An entry is reused only
 * for the same media, metadata and grouping it was built from.
 */
class TimelineIndexCache {
    private var entry: Entry? = null

    fun get(state: MediaState<*>, metadata: MediaMetadataState, groupMethod: String): TimelineIndex? =
        entry?.takeIf { it.state === state && it.metadata === metadata && it.groupMethod == groupMethod }?.index

    fun put(state: MediaState<*>, metadata: MediaMetadataState, groupMethod: String, index: TimelineIndex) {
        entry = Entry(state, metadata, groupMethod, index)
    }

    private class Entry(
        val state: MediaState<*>,
        val metadata: MediaMetadataState,
        val groupMethod: String,
        val index: TimelineIndex,
    )
}

/** Provided once at the navigation root; a standalone timeline builds its own index without it. */
val LocalTimelineIndexCache = staticCompositionLocalOf { TimelineIndexCache() }
