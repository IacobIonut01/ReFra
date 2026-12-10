/*
 * SPDX-FileCopyrightText: 2023-2026 IacobIacob01
 * SPDX-License-Identifier: Apache-2.0
 */

package com.dot.gallery.cloud.image

import java.nio.file.Files
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.SocketPolicy
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.assertThrows
import org.junit.Before
import org.junit.Test
import com.dot.gallery.domain.util.isHeif
import com.dot.gallery.domain.util.isJxl


class CloudImageSourceTest {
    private lateinit var server: MockWebServer

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    @Test
    fun originalDownloadRetriesATruncatedBody() = runBlocking {
        val payload = ByteArray(64 * 1024) { (it % 253).toByte() }
        server.enqueue(
            MockResponse()
                .setBody(okio.Buffer().write(payload))
                .setSocketPolicy(SocketPolicy.DISCONNECT_DURING_RESPONSE_BODY)
        )
        server.enqueue(MockResponse().setBody(okio.Buffer().write(payload)))
        val target = Files.createTempFile("cloud-original-retry", ".img").toFile()

        try {
            downloadCloudOriginal(
                client = OkHttpClient(),
                request = Request.Builder().url(server.url("/original.jpg")).build(),
                target = target,
                logLabel = "test",
                backoffMillis = 1L,
            )

            assertArrayEquals(payload, target.readBytes())
            assertEquals(2, server.requestCount)
        } finally {
            target.delete()
        }
    }

    @Test
    fun originalDownloadDoesNotRetryNotFound() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(404).setBody("gone"))
        val target = Files.createTempFile("cloud-original-404", ".img").toFile()

        try {
            val error = assertThrows(CloudOriginalHttpException::class.java) {
                runBlocking {
                    downloadCloudOriginal(
                        client = OkHttpClient(),
                        request = Request.Builder().url(server.url("/original.jpg")).build(),
                        target = target,
                        logLabel = "test",
                        backoffMillis = 1L,
                    )
                }
            }

            assertEquals(404, error.code)
            assertEquals(1, server.requestCount)
        } finally {
            target.delete()
        }
    }

    @Test
    fun originalDownloadGivesUpAfterThreeServerErrors() = runBlocking {
        repeat(3) { server.enqueue(MockResponse().setResponseCode(500).setBody("boom")) }
        val target = Files.createTempFile("cloud-original-500", ".img").toFile()

        try {
            val error = assertThrows(CloudOriginalHttpException::class.java) {
                runBlocking {
                    downloadCloudOriginal(
                        client = OkHttpClient(),
                        request = Request.Builder().url(server.url("/original.jpg")).build(),
                        target = target,
                        logLabel = "test",
                        backoffMillis = 1L,
                    )
                }
            }

            assertEquals(500, error.code)
            assertEquals(3, server.requestCount)
        } finally {
            target.delete()
        }
    }

    @Test
    fun cloudSubsamplingUsesFormatSpecificDecoder() {
        assertEquals(
            CloudSubsamplingMode.JXL,
            resolveCloudSubsamplingMode(
                isJxl = true,
                hasCustomRegionDecoder = false,
                isHeif = false,
                isSpecialFormat = false,
                isAnimated = true,
                isAnimatedRaster = false
            )
        )
        assertEquals(
            CloudSubsamplingMode.CUSTOM,
            resolveCloudSubsamplingMode(
                isJxl = false,
                hasCustomRegionDecoder = true,
                isHeif = false,
                isSpecialFormat = false,
                isAnimated = false,
                isAnimatedRaster = false
            )
        )
        assertEquals(
            CloudSubsamplingMode.HEIF,
            resolveCloudSubsamplingMode(
                isJxl = false,
                hasCustomRegionDecoder = false,
                isHeif = true,
                isSpecialFormat = false,
                isAnimated = false,
                isAnimatedRaster = false
            )
        )
    }

    @Test
    fun cloudSubsamplingSkipsUnsupportedAnimations() {
        assertEquals(
            CloudSubsamplingMode.NONE,
            resolveCloudSubsamplingMode(
                isJxl = false,
                hasCustomRegionDecoder = false,
                isHeif = false,
                isSpecialFormat = false,
                isAnimated = true,
                isAnimatedRaster = false
            )
        )
        assertEquals(
            CloudSubsamplingMode.NONE,
            resolveCloudSubsamplingMode(
                isJxl = false,
                hasCustomRegionDecoder = false,
                isHeif = false,
                isSpecialFormat = false,
                isAnimated = false,
                isAnimatedRaster = true
            )
        )
        assertEquals(
            CloudSubsamplingMode.NONE,
            resolveCloudSubsamplingMode(
                isJxl = false,
                hasCustomRegionDecoder = false,
                isHeif = false,
                isSpecialFormat = true,
                isAnimated = false,
                isAnimatedRaster = false
            )
        )
    }

    @Test
    fun originalLoadsOnlyForSelectedSupportedMedia() {
        assertTrue(
            shouldLoadCloudOriginal(
                isSelected = true,
                subsamplingMode = CloudSubsamplingMode.PLATFORM
            )
        )
        assertFalse(
            shouldLoadCloudOriginal(
                isSelected = false,
                subsamplingMode = CloudSubsamplingMode.PLATFORM
            )
        )
        assertFalse(
            shouldLoadCloudOriginal(
                isSelected = true,
                subsamplingMode = CloudSubsamplingMode.NONE
            )
        )
    }

    @Test
    fun concurrentOriginalWritesAreSingleFlight() = runBlocking {
        val directory = Files.createTempDirectory("cloud-original-test").toFile()
        val target = directory.resolve("original.img")
        val payload = ByteArray(32 * 1024) { (it % 251).toByte() }
        val firstWriterStarted = CompletableDeferred<Unit>()
        val releaseWriter = CompletableDeferred<Unit>()
        val temporaryPaths = ConcurrentHashMap.newKeySet<String>()
        val writerCount = AtomicInteger()

        try {
            List(2) {
                async(Dispatchers.IO) {
                    storeCloudOriginal(target) { temporaryFile ->
                        writerCount.incrementAndGet()
                        temporaryPaths += temporaryFile.absolutePath
                        firstWriterStarted.complete(Unit)
                        releaseWriter.await()
                        temporaryFile.writeBytes(payload)
                    }
                }
            }.also { requests ->
                firstWriterStarted.await()
                releaseWriter.complete(Unit)
                requests.awaitAll()
            }

            assertEquals(1, writerCount.get())
            assertEquals(1, temporaryPaths.size)
            assertArrayEquals(payload, target.readBytes())
            assertFalse(directory.listFiles().orEmpty().any { it.name.endsWith(".tmp") })
        } finally {
            releaseWriter.complete(Unit)
            directory.deleteRecursively()
        }
    }
}
