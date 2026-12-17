/*
 * SPDX-FileCopyrightText: 2023-2026 IacobIacob01
 * SPDX-License-Identifier: Apache-2.0
 */

package com.dot.gallery.domain.util

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VaultRestoreSpaceTest {

    private val headroom = VAULT_RESTORE_HEADROOM_BYTES

    @Test
    fun fitsExactlyAtHeadroomBoundary() {
        val required = 10_000L
        assertTrue(hasRoomToRestore(required, availableBytes = required + headroom))
    }

    @Test
    fun shortByOneByteFails() {
        val required = 10_000L
        assertFalse(hasRoomToRestore(required, availableBytes = required + headroom - 1))
    }

    @Test
    fun headroomIsRespected() {
        val required = 10_000L
        assertFalse(hasRoomToRestore(required, availableBytes = required + headroom / 2))
    }

    @Test
    fun zeroByteFileWithNoFreeSpaceFails() {
        assertFalse(hasRoomToRestore(requiredBytes = 0L, availableBytes = 0L))
    }

    @Test
    fun customHeadroomIsUsed() {
        assertTrue(hasRoomToRestore(requiredBytes = 100L, availableBytes = 150L, headroomBytes = 50L))
        assertFalse(hasRoomToRestore(requiredBytes = 100L, availableBytes = 149L, headroomBytes = 50L))
    }
}
