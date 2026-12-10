/*
 * SPDX-FileCopyrightText: 2023-2026 IacobIacob01
 * SPDX-License-Identifier: Apache-2.0
 */

package com.dot.gallery.cloud.webdav

import com.dot.gallery.cloud.webdav.data.api.WebDavClient
import com.dot.gallery.cloud.webdav.data.api.WebDavException
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import java.util.concurrent.TimeUnit

class WebDavFindResourceTest {

    private lateinit var server: MockWebServer
    private lateinit var client: WebDavClient

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        client = WebDavClient(
            okHttpClient = OkHttpClient.Builder().callTimeout(5, TimeUnit.SECONDS).build(),
            baseUrl = server.url("/dav").toString(),
            username = "u",
            password = "p",
            filesEndpoint = ""
        )
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    @Test
    fun missingResourceReturnsNull() {
        server.enqueue(MockResponse().setResponseCode(404))

        assertNull(client.findResource("album/IMG_001.jpg"))
    }

    @Test
    fun existingResourceIsReturned() {
        server.enqueue(
            MockResponse()
                .setResponseCode(207)
                .setHeader("Content-Type", "application/xml; charset=utf-8")
                .setBody(
                    """<?xml version="1.0" encoding="utf-8"?>
                    <d:multistatus xmlns:d="DAV:">
                      <d:response>
                        <d:href>/dav/album/IMG_001.jpg</d:href>
                        <d:propstat><d:prop>
                          <d:displayname>IMG_001.jpg</d:displayname>
                          <d:getcontentlength>1234</d:getcontentlength>
                        </d:prop><d:status>HTTP/1.1 200 OK</d:status></d:propstat>
                      </d:response>
                    </d:multistatus>"""
                )
        )

        assertEquals("IMG_001.jpg", client.findResource("album/IMG_001.jpg")?.displayName)
    }

    @Test(expected = WebDavException::class)
    fun serverErrorIsThrown() {
        server.enqueue(MockResponse().setResponseCode(500))

        client.findResource("album/IMG_001.jpg")
    }
}
