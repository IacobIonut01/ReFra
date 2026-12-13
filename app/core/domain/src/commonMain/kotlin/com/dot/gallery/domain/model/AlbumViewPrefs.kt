/*
 * SPDX-FileCopyrightText: 2023-2026 IacobIacob01
 * SPDX-License-Identifier: Apache-2.0
 */

package com.dot.gallery.domain.model

import kotlinx.serialization.Serializable

/** The sort and filters one album keeps when it saves its own view instead of the shared album order. */
@Serializable
data class AlbumViewPrefs(
    val sort: LastSort,
    val filter: TimelineFilter = TimelineFilter(),
)

/** The sort an album shows: its own saved sort when it has one, otherwise the shared album order. */
fun resolveAlbumSort(
    global: LastSort,
    overrides: Map<Long, AlbumViewPrefs>,
    albumId: Long,
): LastSort = overrides[albumId]?.sort ?: global

/** Turning "Save for this album" on: the album keeps the view it shows now. */
fun saveAlbumView(
    overrides: Map<Long, AlbumViewPrefs>,
    albumId: Long,
    sort: LastSort,
    filter: TimelineFilter,
): Map<Long, AlbumViewPrefs> = overrides + (albumId to AlbumViewPrefs(sort, filter))

/** Turning "Save for this album" off: the album goes back to the shared album order. */
fun forgetAlbumView(overrides: Map<Long, AlbumViewPrefs>, albumId: Long): Map<Long, AlbumViewPrefs> =
    overrides - albumId

/**
 * What the switch writes. On saves the sheet's draft order (not the order the page shows) with the
 * current filter; off forgets the album.
 */
fun toggleAlbumView(
    overrides: Map<Long, AlbumViewPrefs>,
    albumId: Long,
    on: Boolean,
    draftSort: LastSort,
    filter: TimelineFilter,
): Map<Long, AlbumViewPrefs> =
    if (on) saveAlbumView(overrides, albumId, draftSort, filter) else forgetAlbumView(overrides, albumId)
