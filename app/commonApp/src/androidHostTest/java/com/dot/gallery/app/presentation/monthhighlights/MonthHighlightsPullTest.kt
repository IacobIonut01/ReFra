/*
 * SPDX-FileCopyrightText: 2023-2026 IacobIacob01
 * SPDX-License-Identifier: Apache-2.0
 */

package com.dot.gallery.app.presentation.monthhighlights

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MonthHighlightsPullTest {

    @Test
    fun downwardDragAtTopStartsPull() {
        assertTrue(shouldStartPull(atTop = true, gridScrolledThisGesture = false, deltaY = 12f))
    }

    @Test
    fun dragNotAtTopDoesNotPull() {
        assertFalse(shouldStartPull(atTop = false, gridScrolledThisGesture = false, deltaY = 12f))
    }

    @Test
    fun scrollingBackUpToTopDoesNotPullInSameGesture() {
        assertFalse(shouldStartPull(atTop = true, gridScrolledThisGesture = true, deltaY = 12f))
    }

    @Test
    fun upwardDeltaDoesNotPull() {
        assertFalse(shouldStartPull(atTop = true, gridScrolledThisGesture = false, deltaY = -12f))
    }
}
