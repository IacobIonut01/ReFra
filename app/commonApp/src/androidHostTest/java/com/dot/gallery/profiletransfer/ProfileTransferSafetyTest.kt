/* SPDX-License-Identifier: Apache-2.0 */

package com.dot.gallery.profiletransfer

import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream

class ProfileTransferSafetyTest {
    @Test fun incomingPathsRejectTraversalAndUnsupportedMediaRoots() {
        listOf("../DCIM/", "/DCIM/", "DCIM/../Pictures/", "DCIM//x/", "DCIM/.hidden/", "DCIM\\x")
            .forEach { path -> assertTrue(path, runCatching { safePath(path) }.isFailure) }
        assertTrue(runCatching { importPath("Android/data/app/", "image/jpeg") }.isFailure)
        assertTrue(runCatching { importPath("Movies/Trip/", "image/jpeg") }.isFailure)
        assertEquals("Pictures/Holiday/", importPath("Pictures/Holiday", "image/jpeg"))
    }

    @Test fun filenameValidationPreventsPathInjection() {
        listOf("..", ".hidden", "dir/file.jpg", "dir\\file.jpg", "line\nbreak.jpg", "é".repeat(101))
            .forEach { name -> assertTrue(runCatching { safeFilename(name) }.isFailure) }
    }

    @Test fun verificationHashesExactlyTheStreamAndRejectsOversizeOrCancelledInput() {
        val source = ByteArray(300_000) { (it % 251).toByte() }
        val target = ByteArrayOutputStream()
        val copied = digest(ByteArrayInputStream(source), target, source.size.toLong())
        assertArrayEquals(source, target.toByteArray())
        assertEquals(digest(ByteArrayInputStream(source)), copied)
        assertTrue(runCatching { digest(ByteArrayInputStream(source), limit = 100) }.isFailure)
        assertTrue(runCatching { digest(ByteArrayInputStream(source), cancelled = { true }) }.isFailure)
    }
}
