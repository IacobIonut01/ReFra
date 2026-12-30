package com.dot.gallery.scrollbar

import org.junit.Assert.assertEquals
import org.junit.Test

/** #1616: the scrollbar's track ends are the grid's ends, both for the thumb and for a drag. */
class ScrollbarTravelTest {

    @Test
    fun thumbTravelIsTheShareOfHiddenItemsAboveTheViewport() {
        assertEquals(0f, scrollbarTravel(start = 0f, end = 40f, totalItems = 1000), 0f)
        assertEquals(0.5f, scrollbarTravel(start = 480f, end = 520f, totalItems = 1000), 1e-6f)
        assertEquals(1f, scrollbarTravel(start = 960f, end = 1000f, totalItems = 1000), 0f)
    }

    @Test
    fun lastRowPutsTheThumbAtTheBottomWhateverTheViewportHolds() {
        // A sparse end (5 items in view) and a dense one (60 in view) both reach the end of the track.
        assertEquals(1f, scrollbarTravel(start = 995f, end = 1000f, totalItems = 1000), 0f)
        assertEquals(1f, scrollbarTravel(start = 940f, end = 1000f, totalItems = 1000), 0f)
    }

    @Test
    fun gridThatFitsTheViewportKeepsTheThumbAtTheTop() {
        assertEquals(0f, scrollbarTravel(start = 0f, end = 30f, totalItems = 30), 0f)
        assertEquals(0f, scrollbarTravel(start = 0f, end = 0f, totalItems = 0), 0f)
    }

    @Test
    fun trackEndsTargetTheGridEndsWhateverTheRowsInView() {
        // 40 items in view in a dense month; the last screen of the grid may hold only 5.
        assertEquals(0f, scrollbarTargetProgress(travel = 0f, totalItems = 1000, visibleSpan = 40f), 0f)
        assertEquals(0f, scrollbarTargetProgress(travel = -0.2f, totalItems = 1000, visibleSpan = 40f), 0f)
        assertEquals(1000f, scrollbarTargetProgress(travel = 1f, totalItems = 1000, visibleSpan = 40f), 0f)
        assertEquals(1000f, scrollbarTargetProgress(travel = 1.3f, totalItems = 1000, visibleSpan = 40f), 0f)
    }

    @Test
    fun targetInvertsTheThumbTravelBetweenTheEnds() {
        val total = 1000
        val span = 40f
        for (travel in listOf(0.1f, 0.25f, 0.5f, 0.9f)) {
            val start = scrollbarTargetProgress(travel, total, span)
            assertEquals(travel, scrollbarTravel(start, start + span, total), 1e-5f)
        }
    }

    @Test
    fun fixedLengthThumbStillSpansTheWholeTrack() {
        // A thumb longer than the visible share (a 56 dp handle on a short grid) reaches both ends:
        // its offset is the travel times the track it leaves free.
        val thumb = 0.3f
        val bottom = scrollbarTravel(start = 90f, end = 100f, totalItems = 100) * (1f - thumb)
        assertEquals(1f, bottom + thumb, 1e-6f)
        assertEquals(0f, scrollbarTravel(start = 0f, end = 10f, totalItems = 100) * (1f - thumb), 0f)
    }
}
