package com.dot.gallery.feature.editor

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FullResBakeCapTest {

    private val gib = 1L shl 30

    @Test
    fun sourceThatFitsIsNotCapped() {
        assertNull(fullResBakeCap(7728, 5152, 4 * gib))
    }

    @Test
    fun oversizedSourceIsScaledIntoBudget() {
        val budget = 512L * (1L shl 20) * 2 / 5
        val (w, h) = fullResBakeCap(7728, 5152, 512L * (1L shl 20))!!
        assertTrue(w < 7728 && h < 5152)
        assertTrue(w.toLong() * h * 8 <= budget)
        assertTrue(w.toLong() * h * 8 > budget * 9 / 10)
        assertEquals(7728.0 / 5152.0, w.toDouble() / h, 0.01)
    }

    @Test
    fun unknownSizeIsNotCapped() {
        assertNull(fullResBakeCap(0, 0, 512L * (1L shl 20)))
    }
}
