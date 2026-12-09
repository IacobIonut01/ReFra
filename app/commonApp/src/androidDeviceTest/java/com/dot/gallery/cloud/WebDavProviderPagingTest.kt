/*
 * SPDX-FileCopyrightText: 2023-2026 IacobIacob01
 * SPDX-License-Identifier: Apache-2.0
 */

package com.dot.gallery.cloud

import androidx.room3.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.dot.gallery.cloud.core.CloudServerConfig
import com.dot.gallery.cloud.core.ProviderType
import com.dot.gallery.cloud.webdav.WebDavDialect
import com.dot.gallery.cloud.webdav.WebDavMediaProvider
import com.dot.gallery.core.Resource
import com.dot.gallery.data.InternalDatabase
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.ConcurrentHashMap

/**
 * Pins the WebDAV indexing regression where every page of a library refresh
 * re-walked the whole remote tree: WebDAV has no server-side paging, so the
 * pages of one refresh must share a single recursive PROPFIND walk. The mock
 * server below serves a tree of 5 media files across 2 collections, fetched in
 * 3 pages of 2 — one walk is exactly 2 PROPFIND requests, not 3 × 2.
 *
 * Talks cleartext HTTP to 127.0.0.1, permitted by the test network security config.
 */
@RunWith(AndroidJUnit4::class)
class WebDavProviderPagingTest {

    private lateinit var server: MockWebServer
    private lateinit var db: InternalDatabase
    private lateinit var provider: WebDavMediaProvider
    private val propFindPaths = ConcurrentHashMap<String, Int>()

    private class TestDialect : WebDavDialect() {
        override val providerType = ProviderType.WEBDAV
        override val displayName = "WebDAV"
    }

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        db = Room.inMemoryDatabaseBuilder(context, InternalDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        provider = WebDavMediaProvider(
            context,
            db.getCloudMediaDao(),
            db.getCloudServerConfigDao(),
            db.getCloudUploadPrefDao(),
            TestDialect()
        )
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val rawPath = request.path ?: "/"
                // Collection hrefs carry a trailing slash, so the recursive walk
                // asks for "/sub/" while the root is plain "/".
                val path = if (rawPath.length > 1) rawPath.trimEnd('/') else rawPath
                propFindPaths.merge(path, 1, Int::plus)
                return when (path) {
                    "/" -> multistatus(
                        collection("/") +
                            (1..4).joinToString("") { file("/IMG_00$it.jpg") } +
                            collection("/sub/")
                    )
                    "/sub" -> multistatus(
                        collection("/sub/") + file("/sub/IMG_005.jpg")
                    )
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }
        // Pin the loopback to IPv4: on some devices `localhost` resolves to ::1
        // first, and both the socket connect and the cleartext domain rule would
        // then miss the IPv4 listener MockWebServer binds.
        provider.configure(
            CloudServerConfig(
                id = 1,
                providerType = ProviderType.WEBDAV,
                serverUrl = "http://127.0.0.1:${server.port}",
                username = "u",
                password = "p"
            )
        )
    }

    @After
    fun tearDown() {
        db.close()
        server.shutdown()
    }

    @Test
    fun pagedRefreshWalksTheTreeOnce() = runBlocking {
        val pages = mutableListOf<List<String>>()
        var page = 0
        while (page < 10) {
            val resource = provider.getRemoteAssets(page, 2).first()
            val items = (resource as? Resource.Success)?.data.orEmpty()
            if (items.isEmpty()) break
            pages += items.map { it.remoteId }
            if (items.size < 2) break
            page++
        }

        assertEquals("expected 3 pages of 2, 2, 1", listOf(2, 2, 1), pages.map { it.size })
        val all = pages.flatten()
        assertEquals("all five remote files must be indexed", 5, all.distinct().size)
        val totalPropFinds = propFindPaths.values.sum()
        assertEquals(
            "one refresh must share a single directory walk across pages, " +
                "but PROPFIND counts by path were: $propFindPaths",
            2, totalPropFinds
        )
    }

    @Test
    fun newRefreshStartingAtPageZeroWalksAgain() = runBlocking {
        repeat(2) {
            var page = 0
            while (page < 10) {
                val resource = provider.getRemoteAssets(page, 2).first()
                val items = (resource as? Resource.Success)?.data.orEmpty()
                if (items.size < 2) break
                page++
            }
        }

        assertEquals(
            "each refresh re-enumerates once, so two refreshes are two walks: $propFindPaths",
            4, propFindPaths.values.sum()
        )
    }

    private fun multistatus(entries: String): MockResponse = MockResponse()
        .setResponseCode(207)
        .setHeader("Content-Type", "application/xml; charset=utf-8")
        .setBody(
            """<?xml version="1.0" encoding="utf-8"?>
            <d:multistatus xmlns:d="DAV:">$entries</d:multistatus>"""
        )

    private fun collection(href: String): String =
        """<d:response>
            <d:href>$href</d:href>
            <d:propstat><d:prop><d:resourcetype><d:collection/></d:resourcetype></d:prop>
            <d:status>HTTP/1.1 200 OK</d:status></d:propstat>
          </d:response>"""

    private fun file(href: String): String {
        val name = href.substringAfterLast('/')
        return """<d:response>
            <d:href>$href</d:href>
            <d:propstat><d:prop>
              <d:displayname>$name</d:displayname>
              <d:getcontenttype>image/jpeg</d:getcontenttype>
              <d:getcontentlength>1234</d:getcontentlength>
              <d:getlastmodified>Thu, 01 Jan 2026 00:00:00 GMT</d:getlastmodified>
              <d:resourcetype/>
            </d:prop><d:status>HTTP/1.1 200 OK</d:status></d:propstat>
          </d:response>"""
    }
}
