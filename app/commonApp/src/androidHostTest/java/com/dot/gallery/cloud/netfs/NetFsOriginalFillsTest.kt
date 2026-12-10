/*
 * SPDX-FileCopyrightText: 2023-2026 IacobIacob01
 * SPDX-License-Identifier: Apache-2.0
 */

package com.dot.gallery.cloud.netfs

import java.io.ByteArrayInputStream
import java.nio.file.Files
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NetFsOriginalFillsTest {

    @Test
    fun awaitWithNothingInFlightReturnsImmediately() {
        assertFalse(NetFsOriginalFills().await("file.bin", 5_000L))
    }

    @Test
    fun secondClaimOfTheSameKeyFailsUntilReleased() {
        val fills = NetFsOriginalFills()
        val release = checkNotNull(fills.claim("file.bin"))

        assertNull(fills.claim("file.bin"))
        release()
        assertNotNull(fills.claim("file.bin"))
    }

    @Test
    fun waiterReturnsPromptlyWhenTheFillIsReleased() {
        val fills = NetFsOriginalFills()
        val release = checkNotNull(fills.claim("file.bin"))
        val started = CountDownLatch(1)
        val waited = AtomicReference<Boolean?>()
        val thread = Thread {
            started.countDown()
            waited.set(fills.await("file.bin", 5_000L))
        }

        thread.start()
        assertTrue(started.await(5, TimeUnit.SECONDS))
        Thread.sleep(50)
        val releasedAt = System.nanoTime()
        release()
        thread.join(5_000L)

        assertEquals(true, waited.get())
        assertTrue((System.nanoTime() - releasedAt) < 2_000_000_000L)
    }

    @Test
    fun awaitTimesOutWhenTheFillNeverReleases() {
        val fills = NetFsOriginalFills()
        val release = checkNotNull(fills.claim("file.bin"))

        try {
            assertFalse(fills.await("file.bin", 50L))
        } finally {
            release()
        }
    }

    @Test
    fun cachingStreamPromotesTheFileAndReleasesOnceAtEof() {
        val directory = Files.createTempDirectory("netfs-fill-eof").toFile()
        val target = directory.resolve("original.bin")
        val tmp = directory.resolve("original.tmp")
        val payload = ByteArray(1_000) { (it % 251).toByte() }
        val releases = AtomicInteger()

        try {
            val stream = NetFsCachingInputStream(
                delegate = ByteArrayInputStream(payload),
                target = target,
                tmp = tmp,
                expectedSize = payload.size.toLong(),
                onRelease = { releases.incrementAndGet() },
                onStored = {}
            )

            val read = stream.readBytes()

            assertArrayEquals(payload, read)
            assertArrayEquals(payload, target.readBytes())
            assertFalse(tmp.exists())
            assertEquals(1, releases.get())
            stream.close()
            assertEquals(1, releases.get())
        } finally {
            directory.deleteRecursively()
        }
    }

    @Test
    fun cachingStreamClosedEarlyDiscardsTheFillAndReleasesOnce() {
        val directory = Files.createTempDirectory("netfs-fill-close").toFile()
        val target = directory.resolve("original.bin")
        val tmp = directory.resolve("original.tmp")
        val payload = ByteArray(1_000) { (it % 251).toByte() }
        val releases = AtomicInteger()

        try {
            val stream = NetFsCachingInputStream(
                delegate = ByteArrayInputStream(payload),
                target = target,
                tmp = tmp,
                expectedSize = payload.size.toLong(),
                onRelease = { releases.incrementAndGet() },
                onStored = {}
            )

            stream.read(ByteArray(100))
            stream.close()

            assertFalse(target.exists())
            assertFalse(tmp.exists())
            assertEquals(1, releases.get())
        } finally {
            directory.deleteRecursively()
        }
    }
}
