/*
 * SPDX-FileCopyrightText: 2023-2026 IacobIacob01
 * SPDX-License-Identifier: Apache-2.0
 */

package com.dot.gallery.cloud.offline

import java.io.File
import java.util.Random
import okio.Buffer
import okio.buffer
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CacheTeeSourceTest {

    @Test
    fun teeStreamsBytesToDiskBeforeEofAndCompletesOnce() {
        val payload = ByteArray(2 * 1024 * 1024).also { Random(7).nextBytes(it) }
        val tmp = File.createTempFile("cache-tee", ".tmp")
        var completions = 0

        try {
            val tee = CacheTeeSource(Buffer().write(payload), tmp) { completions++ }.buffer()

            val head = tee.readByteArray(1024L * 1024)

            assertEquals(1024 * 1024, head.size)
            assertTrue(tmp.length() >= 1_000_000L)
            assertEquals(0, completions)

            val tail = tee.readByteArray()

            assertEquals(payload.size - head.size, tail.size)
            assertEquals(1, completions)
            assertArrayEquals(payload, tmp.readBytes())
            tee.close()
            assertEquals(1, completions)
        } finally {
            tmp.delete()
        }
    }

    @Test
    fun teeClosedBeforeEofDiscardsTheTempFileWithoutCompleting() {
        val payload = ByteArray(2 * 1024 * 1024).also { Random(9).nextBytes(it) }
        val tmp = File.createTempFile("cache-tee-close", ".tmp")
        var completions = 0

        try {
            val tee = CacheTeeSource(Buffer().write(payload), tmp) { completions++ }.buffer()

            tee.readByteArray(100L * 1024)
            tee.close()

            assertFalse(tmp.exists())
            assertEquals(0, completions)
        } finally {
            tmp.delete()
        }
    }
}
