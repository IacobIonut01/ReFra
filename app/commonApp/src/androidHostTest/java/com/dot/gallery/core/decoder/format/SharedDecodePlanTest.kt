package com.dot.gallery.core.decoder.format

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SharedDecodePlanTest {

    @Test
    fun grid40MpRequestsShareTheCappedBase() {
        assertEquals(
            SharedDecodePlan(baseW = 2048, baseH = 1365, targetW = 600, targetH = 400),
            planSharedDecode(7728, 5152, 600, 600),
        )
        assertEquals(
            SharedDecodePlan(baseW = 2048, baseH = 1365, targetW = 1080, targetH = 720),
            planSharedDecode(7728, 5152, 1080, 2400),
        )
    }

    @Test
    fun smallOriginalIsNeverUpscaled() {
        assertEquals(
            SharedDecodePlan(baseW = 1000, baseH = 800, targetW = 1000, targetH = 800),
            planSharedDecode(1000, 800, 2000, 2000),
        )
    }

    @Test
    fun unboundedOrUnknownRequestsHaveNoPlan() {
        assertNull(planSharedDecode(7728, 5152, 0, 0))
        assertNull(planSharedDecode(7728, 5152, -1, 600))
        assertNull(planSharedDecode(0, 0, 600, 600))
    }

    @Test
    fun targetLargerThanTheBaseKeepsTheDirectDecode() {
        assertNull(planSharedDecode(4000, 3000, 4096, 4096))
    }
}
