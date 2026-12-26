package com.dot.gallery.domain.model

import com.dot.gallery.core.presentation.components.FilterKind
import com.dot.gallery.domain.util.OrderType
import org.junit.Assert.assertEquals
import org.junit.Test

class AlbumViewPrefsTest {

    private val shared = LastSort(OrderType.Descending, FilterKind.DATE)
    private val byName = LastSort(OrderType.Ascending, FilterKind.NAME)
    private val videos = TimelineFilter(mediaType = MediaTypeFilter.VIDEOS)

    @Test
    fun albumWithoutASavedViewUsesTheSharedOrder() {
        assertEquals(shared, resolveAlbumSort(shared, emptyMap(), albumId = 7))
    }

    @Test
    fun savedAlbumKeepsItsOwnSortAndOthersKeepTheSharedOrder() {
        val overrides = saveAlbumView(emptyMap(), albumId = 7, sort = byName, filter = videos)
        assertEquals(byName, resolveAlbumSort(shared, overrides, albumId = 7))
        assertEquals(shared, resolveAlbumSort(shared, overrides, albumId = 8))
    }

    @Test
    fun savingKeepsTheCurrentFilterWithTheAlbum() {
        val overrides = saveAlbumView(emptyMap(), albumId = 7, sort = byName, filter = videos)
        assertEquals(videos, overrides.getValue(7).filter)
    }

    @Test
    fun switchingOnSavesTheDraftOrderNotTheSharedOne() {
        val saved = toggleAlbumView(emptyMap(), albumId = 7, on = true, draftSort = byName, filter = videos)
        assertEquals(byName, saved.getValue(7).sort)
        assertEquals(videos, saved.getValue(7).filter)
    }

    @Test
    fun switchingOffForgetsTheAlbumWhateverTheDraftIs() {
        val saved = toggleAlbumView(emptyMap(), albumId = 7, on = true, draftSort = byName, filter = videos)
        val off = toggleAlbumView(saved, albumId = 7, on = false, draftSort = shared, filter = videos)
        assertEquals(emptyMap<Long, AlbumViewPrefs>(), off)
    }

    @Test
    fun turningTheSwitchOffRemovesOnlyThatAlbum() {
        val overrides = saveAlbumView(
            saveAlbumView(emptyMap(), albumId = 7, sort = byName, filter = videos),
            albumId = 8, sort = shared, filter = TimelineFilter(),
        )
        val afterOff = forgetAlbumView(overrides, albumId = 7)
        assertEquals(shared, resolveAlbumSort(shared, afterOff, albumId = 7))
        assertEquals(setOf(8L), afterOff.keys)
    }
}
