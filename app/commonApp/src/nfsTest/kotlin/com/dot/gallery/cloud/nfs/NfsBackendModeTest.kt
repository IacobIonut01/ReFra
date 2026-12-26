/*
 * SPDX-FileCopyrightText: 2023-2026 IacobIacob01
 * SPDX-License-Identifier: Apache-2.0
 */

package com.dot.gallery.cloud.nfs

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class NfsBackendModeTest {

    // #1619: mkdir/create must carry an explicit mode; an empty sattr3 became 0000
    // on an all_squash NFS export and uploads could not traverse/write the result.
    @Test
    fun directoryAttributesCarry0755Mode() {
        assertEquals(0b111_101_101L, NfsBackend.DIRECTORY_MODE)
        assertTrue(NfsBackend.directoryAttributes().toString().contains("mode :493"))
    }

    @Test
    fun fileAttributesCarry0644Mode() {
        assertEquals(0b110_100_100L, NfsBackend.FILE_MODE)
        assertTrue(NfsBackend.fileAttributes().toString().contains("mode :420"))
    }
}
