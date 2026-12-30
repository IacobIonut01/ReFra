/* SPDX-License-Identifier: Apache-2.0 */

package com.dot.gallery.profiletransfer

import java.util.UUID

fun uuid(s: String): String = s.also { require(UUID.fromString(it).toString() == it) }
fun newId(): String = UUID.randomUUID().toString()

fun safeFilename(s: String): String = s.also {
    require(it.isNotBlank() && it.toByteArray(Charsets.UTF_8).size <= 200)
    require(it != "." && it != ".." && !it.startsWith('.'))
    require(it.none { ch -> ch == '/' || ch == '\\' || ch.isISOControl() })
}

/** Reject unsafe paths instead of trying to repair traversal. MediaStore enforces its own roots too. */
fun safePath(s: String): String {
    require(s.isNotBlank() && s.length <= 1024 && !s.startsWith('/'))
    require(s.none { it == '\\' || it.isISOControl() })
    val parts = s.removeSuffix("/").split('/')
    require(parts.all { it.isNotBlank() && it != "." && it != ".." && !it.startsWith('.') })
    require(parts.all { it.toByteArray(Charsets.UTF_8).size <= 200 })
    return parts.joinToString("/", postfix = "/")
}

fun safeMime(s: String): String = s.also {
    require(it.matches(Regex("(image|video)/[a-zA-Z0-9.+-]+"))) { "Only image/video streams supported" }
}

fun importPath(path: String, mime: String): String {
    val safe = safePath(path)
    val allowed = if (safeMime(mime).startsWith("video/")) setOf("DCIM", "Pictures", "Movies")
    else setOf("DCIM", "Pictures")
    require(safe.substringBefore('/') in allowed) { "Choose an album under Pictures or DCIM" }
    return safe
}
