/*
 * SPDX-FileCopyrightText: 2023-2026 IacobIacob01
 * SPDX-License-Identifier: Apache-2.0
 */

package com.dot.gallery.cloud.image

import java.io.IOException
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.ProxySelector
import java.net.SocketAddress
import java.net.URI
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LoopbackProxySelectorTest {

    private val httpProxy = Proxy(Proxy.Type.HTTP, InetSocketAddress.createUnresolved("10.0.0.9", 8080))
    private val proxyingFallback = object : ProxySelector() {
        override fun select(uri: URI): List<Proxy> = listOf(httpProxy)
        override fun connectFailed(uri: URI, sa: SocketAddress, ioe: IOException) = Unit
    }

    @Test
    fun loopbackRequestsBypassTheFallbackProxy() {
        val selector = LoopbackProxySelector { proxyingFallback }

        listOf("http://127.0.0.1:41593/x", "http://localhost/x", "http://[::1]:80/").forEach { url ->
            assertEquals(url, listOf(Proxy.NO_PROXY), selector.select(URI.create(url)))
        }
    }

    @Test
    fun otherHostsUseTheFallbackSelector() {
        val selector = LoopbackProxySelector { proxyingFallback }

        assertEquals(listOf(httpProxy), selector.select(URI.create("http://example.com/")))
    }

    @Test
    fun missingFallbackSelectorMeansDirectConnection() {
        val selector = LoopbackProxySelector { null }

        assertEquals(listOf(Proxy.NO_PROXY), selector.select(URI.create("http://example.com/")))
    }

    @Test
    fun loopbackHostCheckIsNotFooledByLookalikeNames() {
        assertTrue(isLoopbackHost("127.0.0.1"))
        assertTrue(isLoopbackHost("[::1]"))
        assertFalse(isLoopbackHost("127.evil.com"))
        assertFalse(isLoopbackHost("localhost.example.com"))
        assertFalse(isLoopbackHost(null))
    }
}
