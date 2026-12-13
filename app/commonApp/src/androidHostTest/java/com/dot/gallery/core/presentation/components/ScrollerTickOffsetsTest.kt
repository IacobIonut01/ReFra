package com.dot.gallery.core.presentation.components

import org.junit.Assert.assertEquals
import org.junit.Test

class ScrollerTickOffsetsTest {

    @Test
    fun ticksSitAtTheirItemShareOfTheRail() {
        val ticks = scrollerTickOffsets(
            starts = intArrayOf(0, 25, 50, 75),
            yearFlags = booleanArrayOf(true, false, false, false),
            totalItems = 100,
            heightPx = 400f,
            minGapPx = 3f,
        )

        assertEquals(listOf(0f, 100f, 200f, 300f), ticks.map { it.offsetPx })
        assertEquals(listOf(true, false, false, false), ticks.map { it.isYear })
        assertEquals(listOf(0, 1, 2, 3), ticks.map { it.segment })
    }

    @Test
    fun closeMonthTicksAreThinnedToTheMinimumGap() {
        val starts = IntArray(20) { it * 2 }

        val ticks = scrollerTickOffsets(
            starts = starts,
            yearFlags = BooleanArray(starts.size),
            totalItems = 100,
            heightPx = 100f,
            minGapPx = 5f,
        )

        assertEquals(listOf(0, 6, 12, 18, 24, 30, 36), ticks.map { Math.round(it.offsetPx) })
    }

    @Test
    fun yearStartReplacesAMonthTickItLandsOn() {
        val ticks = scrollerTickOffsets(
            starts = intArrayOf(0, 50, 51),
            yearFlags = booleanArrayOf(false, false, true),
            totalItems = 100,
            heightPx = 100f,
            minGapPx = 3f,
        )

        assertEquals(listOf(0f, 51f), ticks.map { it.offsetPx })
        assertEquals(listOf(false, true), ticks.map { it.isYear })
        assertEquals(listOf(0, 2), ticks.map { it.segment })
    }

    @Test
    fun emptyStartsGiveNoTicks() {
        val ticks = scrollerTickOffsets(
            starts = IntArray(0),
            yearFlags = BooleanArray(0),
            totalItems = 0,
            heightPx = 100f,
            minGapPx = 3f,
        )

        assertEquals(emptyList<Float>(), ticks.map { it.offsetPx })
    }

    @Test
    fun snapSegmentFindsTheMonthHoldingAnItem() {
        val starts = intArrayOf(0, 10, 30)

        assertEquals(0, snapSegmentAtOrBelow(starts, 0))
        assertEquals(0, snapSegmentAtOrBelow(starts, 9))
        assertEquals(1, snapSegmentAtOrBelow(starts, 10))
        assertEquals(2, snapSegmentAtOrBelow(starts, 99))
    }
}
