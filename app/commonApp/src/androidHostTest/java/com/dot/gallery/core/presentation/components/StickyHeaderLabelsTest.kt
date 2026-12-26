package com.dot.gallery.core.presentation.components

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class StickyHeaderLabelsTest {

    @Test
    fun normalGroupingResolvesEachMediaToItsDayHeader() {
        val labels = stickyHeaderLabels(
            keys = listOf("header_d1", "m1", "m2", "header_d2", "m3"),
            headerTexts = listOf("Today", null, null, "Yesterday", null),
        )
        assertEquals("Today", labels.labelFor("m2", null))
        assertEquals("Yesterday", labels.labelFor("m3", "Today"))
        assertEquals("Today", labels.labelFor("header_d1", null))
    }

    @Test
    fun monthlyGroupingUsesTheMonthBeforeItsDayHeaders() {
        val labels = stickyHeaderLabels(
            keys = listOf("header_big_m_apr", "header_apr27", "a1", "a2", "header_big_m_dec", "header_dec18", "a3"),
            headerTexts = listOf("April 2022", "Apr 27", null, null, "December 2021", "Dec 18", null),
        )
        assertEquals("April 2022", labels.labelFor("header_big_m_apr", null))
        assertEquals("Apr 27", labels.labelFor("a2", null))
        assertEquals("December 2021", labels.labelFor("header_big_m_dec", "Apr 27"))
        assertEquals("Dec 18", labels.labelFor("a3", null))
    }

    @Test
    fun monthlyGroupingWithoutDayHeadersStillResolvesTheMonth() {
        val labels = stickyHeaderLabels(
            keys = listOf("header_big_m_apr", "a1", "a2", "header_big_m_dec", "a3"),
            headerTexts = listOf("April 2022", null, null, "December 2021", null),
        )
        assertEquals("April 2022", labels.labelFor("a2", null))
        assertEquals("December 2021", labels.labelFor("a3", null))
    }

    @Test
    fun yearlyGroupingResolvesEachMediaToItsYear() {
        val labels = stickyHeaderLabels(
            keys = listOf("header_big_y_2022", "a1", "a2", "header_big_y_2021", "a3"),
            headerTexts = listOf("2022", null, null, "2021", null),
        )
        assertEquals("2022", labels.labelFor("a2", null))
        assertEquals("2021", labels.labelFor("a3", null))
    }

    @Test
    fun aLeadingItemNotInTheDataKeepsThePreviousLabel() {
        val labels = stickyHeaderLabels(
            keys = listOf("header_big_m_apr", "a1"),
            headerTexts = listOf("April 2022", null),
        )
        assertEquals("April 2022", labels.labelFor("aboveGrid_0", "April 2022"))
        assertNull(labels.labelFor("aboveGrid_0", null))
        assertNull(labels.labelFor(null, null))
    }

    @Test
    fun mediaBeforeTheFirstHeaderHasNoLabel() {
        val labels = stickyHeaderLabels(
            keys = listOf("a1", "header_d1", "a2"),
            headerTexts = listOf(null, "Today", null),
        )
        assertNull(labels.labelFor("a1", null))
        assertEquals("Today", labels.labelFor("a2", null))
    }
}
