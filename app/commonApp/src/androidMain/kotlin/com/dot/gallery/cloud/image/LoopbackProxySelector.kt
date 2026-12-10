/*
 * SPDX-FileCopyrightText: 2023-2026 IacobIacob01
 * SPDX-License-Identifier: Apache-2.0
 */

package com.dot.gallery.cloud.image

import java.io.IOException
import java.net.Proxy
import java.net.ProxySelector
import java.net.SocketAddress
import java.net.URI

/** Sends loopback hosts direct and everything else through [fallback]. */
class LoopbackProxySelector(
    private val fallback: () -> ProxySelector? = { ProxySelector.getDefault() },
) : ProxySelector() {
    override fun select(uri: URI): List<Proxy> {
        if (isLoopbackHost(uri.host)) return listOf(Proxy.NO_PROXY)
        return fallback()?.select(uri) ?: listOf(Proxy.NO_PROXY)
    }

    override fun connectFailed(uri: URI, sa: SocketAddress, ioe: IOException) {
        if (!isLoopbackHost(uri.host)) fallback()?.connectFailed(uri, sa, ioe)
    }
}

internal fun isLoopbackHost(host: String?): Boolean {
    val name = host?.removePrefix("[")?.removeSuffix("]") ?: return false
    return when {
        name.equals("localhost", ignoreCase = true) -> true
        name == "::1" || name == "0:0:0:0:0:0:0:1" -> true
        name.startsWith("127.") -> name.all { it.isDigit() || it == '.' }
        else -> false
    }
}
