/*
 * SPDX-FileCopyrightText: 2026 IacobIacob01
 * SPDX-License-Identifier: Apache-2.0
 */

package com.dot.gallery.cloud.webdav

import com.dot.gallery.cloud.core.auth.CloudConnectionErrorKind
import com.dot.gallery.cloud.webdav.data.api.WebDavException
import org.junit.Assert.assertEquals
import org.junit.Test
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.SocketException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import javax.net.ssl.SSLHandshakeException

class WebDavConnectionErrorKindTest {

    @Test
    fun unreachableServerErrorsAreNetwork() {
        listOf(
            ConnectException("Connection refused"),
            NoRouteToHostException("No route to host"),
            SocketException("Connection reset"),
            SocketTimeoutException("timeout"),
            UnknownHostException("nas.local")
        ).forEach { error ->
            assertEquals(error.toString(), CloudConnectionErrorKind.NETWORK, webDavConnectionErrorKind(error))
        }
    }

    @Test
    fun httpStatusErrorsAreClassified() {
        assertEquals(CloudConnectionErrorKind.AUTHENTICATION, webDavConnectionErrorKind(webDavException(401)))
        assertEquals(CloudConnectionErrorKind.AUTHENTICATION, webDavConnectionErrorKind(webDavException(403)))
        assertEquals(CloudConnectionErrorKind.NOT_FOUND, webDavConnectionErrorKind(webDavException(404)))
        assertEquals(CloudConnectionErrorKind.SERVER, webDavConnectionErrorKind(webDavException(503)))
        assertEquals(CloudConnectionErrorKind.UNKNOWN, webDavConnectionErrorKind(webDavException(418)))
    }

    @Test
    fun tlsErrorsStayTls() {
        assertEquals(CloudConnectionErrorKind.TLS, webDavConnectionErrorKind(SSLHandshakeException("bad cert")))
    }

    @Test
    fun otherErrorsAreUnknown() {
        assertEquals(CloudConnectionErrorKind.UNKNOWN, webDavConnectionErrorKind(IllegalStateException("boom")))
    }

    private fun webDavException(statusCode: Int) =
        WebDavException("PROPFIND", statusCode, "status")
}
