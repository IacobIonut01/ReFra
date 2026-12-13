package com.dot.gallery.core.presentation.components

import org.junit.Assert.assertEquals
import org.junit.Test

class MonthRecapTest {

    @Test
    fun heroLeadsThenTheRestInDateOrder() {
        val slides = recapSlides(hero = 5L, picks = listOf(2L, 5L, 9L, 1L), timestampOf = { it })
        assertEquals(listOf(5L, 1L, 2L, 9L), slides)
    }

    @Test
    fun recapStopsAtTheSlideLimit() {
        val picks = (1L..20L).toList()
        val slides = recapSlides(hero = 20L, picks = picks, timestampOf = { it }, max = 12)
        assertEquals(12, slides.size)
        assertEquals(20L, slides.first())
    }

    @Test
    fun noHeroKeepsDateOrderOnly() {
        assertEquals(listOf(1L, 2L), recapSlides(hero = null, picks = listOf(2L, 1L), timestampOf = { it }))
    }

    @Test
    fun collageFillsSixTilesWithoutOverlap() {
        for (count in 1..6) {
            val cells = collageCells(count)
            assertEquals(count, cells.size)
            val occupied = HashSet<Pair<Int, Int>>()
            for (cell in cells) {
                assertEquals(true, cell.column + cell.columnSpan <= 3)
                for (c in cell.column until cell.column + cell.columnSpan) {
                    for (r in cell.row until cell.row + cell.rowSpan) {
                        assertEquals("overlap at $c,$r for $count", true, occupied.add(c to r))
                    }
                }
            }
        }
    }

    @Test
    fun heroIsTwoByTwoFromThreePicksOn() {
        for (count in 3..6) {
            val hero = collageCells(count).first { it.index == 0 }
            assertEquals(2, hero.columnSpan)
            assertEquals(2, hero.rowSpan)
        }
    }

    @Test
    fun aSinglePickFillsTheCollage() {
        assertEquals(listOf(CollageCell(0, 0, 0, 3, 1)), collageCells(1))
        assertEquals(emptyList<CollageCell>(), collageCells(0))
    }
}
