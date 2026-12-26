package com.dot.gallery.core.presentation.components

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RecapPlaybackTest {

    @Test
    fun advancesThroughSlidesByTheirDuration() {
        val playback = RecapPlayback(count = 3, slideMillis = 1000)
        playback.advance(400)
        assertEquals(0, playback.index)
        assertEquals(0.4f, playback.fill(0), 0.001f)
        playback.advance(700)
        assertEquals(1, playback.index)
        assertEquals(0.1f, playback.fill(1), 0.001f)
        assertEquals(1f, playback.fill(0), 0f)
        assertEquals(0f, playback.fill(2), 0f)
    }

    @Test
    fun nextAndPreviousMoveAndRestartTheSlide() {
        val playback = RecapPlayback(count = 3, slideMillis = 1000)
        playback.advance(500)
        playback.next()
        assertEquals(1, playback.index)
        assertEquals(0L, playback.progressMillis)
        playback.previous()
        assertEquals(0, playback.index)
        playback.previous()
        assertEquals(0, playback.index)
    }

    @Test
    fun endRestsOnTheLastSlideFullAndOffersReplay() {
        val playback = RecapPlayback(count = 2, slideMillis = 1000)
        playback.advance(3000)
        assertTrue(playback.isEnded)
        assertEquals(1, playback.index)
        assertEquals(1f, playback.fill(0), 0f)
        assertEquals(1f, playback.fill(1), 0f)
        playback.advance(5000)
        assertEquals(1, playback.index)
        playback.togglePause()
        assertFalse(playback.isEnded)
        assertEquals(0, playback.index)
    }

    @Test
    fun aReasonPausesUntilItClears() {
        val playback = RecapPlayback(count = 3, slideMillis = 1000)
        playback.pause(RecapPauseReason.HOLD)
        assertTrue(playback.isPaused)
        playback.advance(2000)
        assertEquals(0, playback.index)
        playback.resume(RecapPauseReason.HOLD)
        assertFalse(playback.isPaused)
        playback.advance(1000)
        assertEquals(1, playback.index)
    }

    @Test
    fun severalReasonsKeepItPausedUntilAllClear() {
        val playback = RecapPlayback(count = 3, slideMillis = 1000)
        playback.pause(RecapPauseReason.OFFSCREEN)
        playback.pause(RecapPauseReason.SHEET)
        playback.resume(RecapPauseReason.OFFSCREEN)
        assertTrue(playback.isPaused)
        playback.resume(RecapPauseReason.SHEET)
        assertFalse(playback.isPaused)
    }

    @Test
    fun aReasonDoesNotResumeAPauseThePersonAskedFor() {
        val playback = RecapPlayback(count = 3, slideMillis = 1000)
        playback.togglePause()
        assertTrue(playback.isUserPaused)
        playback.pause(RecapPauseReason.BACKGROUND)
        playback.resume(RecapPauseReason.BACKGROUND)
        assertTrue(playback.isPaused)
        playback.advance(1000)
        assertEquals(0, playback.index)
        playback.togglePause()
        assertFalse(playback.isPaused)
    }

    @Test
    fun emptyRecapNeverMoves() {
        val playback = RecapPlayback(count = 0, slideMillis = 1000)
        playback.advance(5000)
        playback.next()
        assertEquals(0, playback.index)
    }
}
