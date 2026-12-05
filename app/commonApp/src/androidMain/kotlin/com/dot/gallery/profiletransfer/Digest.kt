/* SPDX-License-Identifier: Apache-2.0 */

package com.dot.gallery.profiletransfer

import java.io.InputStream
import java.io.OutputStream
import java.security.MessageDigest

data class Digest(val size: Long, val sha256: String)

/** Bounded memory; the optional sink receives exactly the bytes that are hashed. */
fun digest(input: InputStream, output: OutputStream? = null, limit: Long = Long.MAX_VALUE,
           cancelled: () -> Boolean = { false }): Digest {
    require(limit >= 0)
    val hash = MessageDigest.getInstance("SHA-256")
    val buffer = ByteArray(128 * 1024)
    var size = 0L
    while (true) {
        check(!cancelled() && !Thread.currentThread().isInterrupted) { "Transfer cancelled" }
        val n = input.read(buffer)
        if (n == -1) break
        require(size <= limit - n) { "Stream exceeds declared size" }
        output?.write(buffer, 0, n)
        hash.update(buffer, 0, n)
        size += n
    }
    return Digest(size, hash.digest().joinToString("") { "%02x".format(it) })
}
