/*
 * SPDX-FileCopyrightText: 2023-2026 IacobIacob01
 * SPDX-License-Identifier: Apache-2.0
 */

package com.dot.gallery.cloud.webdav

import com.dot.gallery.cloud.webdav.data.api.WebDavClient
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import java.util.concurrent.TimeUnit

/**
 * Album and file names come from `DAV:displayname`, or from the href when the
 * server has none (Apache mod_dav and lighttpd never send one). Hrefs are
 * percent-encoded, so that fallback must be decoded before it reaches the UI.
 */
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
    fun nameFromHrefIsDecodedWhenDisplayNameIsMissing() {
        // Apache-style: displayname listed as 404 (empty element), lowercase escapes;
        // the file response carries no displayname element at all.
        server.enqueue(
            multistatus(
                """
                <d:response>
                  <d:href>/dav/Doln%c3%ad%20Morava/</d:href>
                  <d:propstat><d:prop><d:resourcetype><d:collection/></d:resourcetype></d:prop>
                  <d:status>HTTP/1.1 200 OK</d:status></d:propstat>
                  <d:propstat><d:prop><d:displayname/></d:prop>
                  <d:status>HTTP/1.1 404 Not Found</d:status></d:propstat>
                </d:response>
                <d:response>
                  <d:href>/dav/Doln%C3%AD%20Morava/Z%C3%A1mek%20(1).jpg</d:href>
                  <d:propstat><d:prop><d:getcontentlength>1234</d:getcontentlength></d:prop>
                  <d:status>HTTP/1.1 200 OK</d:status></d:propstat>
                </d:response>
                """
            )
        )

        val names = client.propFind("Dolní Morava", depth = 1).map { it.displayName }

        assertEquals(listOf("Dolní Morava", "Zámek (1).jpg"), names)
    }

    @Test
    fun displayNameThatEchoesTheEncodedHrefIsDecoded() {
        // nginx dav-ext sends the percent-encoded href segment as the displayname.
        server.enqueue(
            multistatus(
                """
                <d:response>
                  <d:href>/dav/Doln%C3%AD%20Morava</d:href>
                  <d:propstat><d:prop>
                    <d:displayname>Doln%C3%AD%20Morava</d:displayname>
                    <d:resourcetype><d:collection/></d:resourcetype>
                  </d:prop><d:status>HTTP/1.1 200 OK</d:status></d:propstat>
                </d:response>
                """
            )
        )

        assertEquals("Dolní Morava", client.propFind("", depth = 0).single().displayName)
    }

    @Test
    fun literalCharactersInNamesAreKept() {
        server.enqueue(
            multistatus(
                """
                <d:response>
                  <d:href>/dav/a+b.jpg</d:href>
                  <d:propstat><d:prop><d:getcontentlength>1</d:getcontentlength></d:prop>
                  <d:status>HTTP/1.1 200 OK</d:status></d:propstat>
                </d:response>
                <d:response>
                  <d:href>/dav/50%25%20off.jpg</d:href>
                  <d:propstat><d:prop><d:getcontentlength>1</d:getcontentlength></d:prop>
                  <d:status>HTTP/1.1 200 OK</d:status></d:propstat>
                </d:response>
                <d:response>
                  <d:href>/dav/100%.jpg</d:href>
                  <d:propstat><d:prop><d:getcontentlength>1</d:getcontentlength></d:prop>
                  <d:status>HTTP/1.1 200 OK</d:status></d:propstat>
                </d:response>
                <d:response>
                  <d:href>/dav/Doln%25C3%25AD.jpg</d:href>
                  <d:propstat><d:prop>
                    <d:displayname>Doln%C3%AD.jpg</d:displayname>
                  </d:prop><d:status>HTTP/1.1 200 OK</d:status></d:propstat>
                </d:response>
                """
            )
        )

        val names = client.propFind("", depth = 1).map { it.displayName }

        // `+` is not a space in a path, a malformed escape passes through, and a
        // real displayname that only looks encoded is the file's actual name.
        assertEquals(listOf("a+b.jpg", "50% off.jpg", "100%.jpg", "Doln%C3%AD.jpg"), names)
    }

    private fun multistatus(responses: String): MockResponse = MockResponse()
        .setResponseCode(207)
        .setHeader("Content-Type", "application/xml; charset=utf-8")
        .setBody(
            """<?xml version="1.0" encoding="utf-8"?>
            <d:multistatus xmlns:d="DAV:">$responses</d:multistatus>"""
        )
}
