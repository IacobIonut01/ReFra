/*
 * SPDX-FileCopyrightText: 2023-2026 IacobIacob01
 * SPDX-License-Identifier: Apache-2.0
 */

package com.dot.gallery.cloud.webdav

import com.dot.gallery.cloud.webdav.data.api.WebDavClient
import com.dot.gallery.cloud.webdav.data.api.webDavDisplayName
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import java.util.concurrent.TimeUnit

class WebDavDisplayNameTest {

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
    fun missingDisplayNameFallsBackToDecodedHrefSegment() {
        server.enqueue(
            MockResponse()
                .setResponseCode(207)
                .setHeader("Content-Type", "application/xml; charset=utf-8")
                .setBody(
                    """<?xml version="1.0" encoding="utf-8"?>
                    <d:multistatus xmlns:d="DAV:">
                      <d:response>
                        <d:href>/dav/Doln%C3%AD%20Morava/</d:href>
                        <d:propstat><d:prop>
                          <d:resourcetype><d:collection/></d:resourcetype>
                        </d:prop><d:status>HTTP/1.1 200 OK</d:status></d:propstat>
                      </d:response>
                      <d:response>
                        <d:href>/dav/Doln%C3%AD%20Morava/IMG%20001.jpg</d:href>
                        <d:propstat><d:prop>
                          <d:getcontentlength>1234</d:getcontentlength>
                        </d:prop><d:status>HTTP/1.1 200 OK</d:status></d:propstat>
                      </d:response>
                    </d:multistatus>"""
                )
        )

        val resources = client.propFind("")
        assertEquals("Dolní Morava", resources[0].displayName)
        assertEquals("IMG 001.jpg", resources[1].displayName)
    }

    @Test
    fun displayNameEchoingEncodedSegmentIsDecoded() {
        server.enqueue(
            MockResponse()
                .setResponseCode(207)
                .setHeader("Content-Type", "application/xml; charset=utf-8")
                .setBody(
                    """<?xml version="1.0" encoding="utf-8"?>
                    <d:multistatus xmlns:d="DAV:">
                      <d:response>
                        <d:href>/dav/Doln%C3%AD%20Morava/</d:href>
                        <d:propstat><d:prop>
                          <d:displayname>Doln%C3%AD%20Morava</d:displayname>
                          <d:resourcetype><d:collection/></d:resourcetype>
                        </d:prop><d:status>HTTP/1.1 200 OK</d:status></d:propstat>
                      </d:response>
                    </d:multistatus>"""
                )
        )

        assertEquals("Dolní Morava", client.propFind("")[0].displayName)
    }

    @Test
    fun literalPercentInRealNameIsKept() {
        server.enqueue(
            MockResponse()
                .setResponseCode(207)
                .setHeader("Content-Type", "application/xml; charset=utf-8")
                .setBody(
                    """<?xml version="1.0" encoding="utf-8"?>
                    <d:multistatus xmlns:d="DAV:">
                      <d:response>
                        <d:href>/dav/100%25%20done.jpg</d:href>
                        <d:propstat><d:prop>
                          <d:displayname>100% done.jpg</d:displayname>
                        </d:prop><d:status>HTTP/1.1 200 OK</d:status></d:propstat>
                      </d:response>
                    </d:multistatus>"""
                )
        )

        assertEquals("100% done.jpg", client.propFind("")[0].displayName)
    }

    @Test
    fun pureFallbackDecodesPathSegment() {
        assertEquals("a b", webDavDisplayName("", "https://host/dav/a%20b/"))
        assertEquals("Proper Name", webDavDisplayName("Proper Name", "/dav/x"))
        assertEquals("a+b", webDavDisplayName("", "/dav/a+b"))
    }
}
