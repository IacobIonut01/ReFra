/*
 * SPDX-FileCopyrightText: 2026 IacobIacob01
 * SPDX-License-Identifier: Apache-2.0
 */

package android.net

import android.os.Parcel

/** Minimal host-JVM Uri; the matcher tests only need identity, equality, and a stable string. */
class TestUri(private val value: String) : Uri() {
    override fun buildUpon(): Uri.Builder = unsupported()
    override fun getScheme(): String? = value.substringBefore(':', "").ifEmpty { null }
    override fun getAuthority(): String? = null
    override fun getEncodedAuthority(): String? = null
    override fun getEncodedFragment(): String? = null
    override fun getEncodedPath(): String? = value
    override fun getEncodedQuery(): String? = null
    override fun getEncodedSchemeSpecificPart(): String? = value
    override fun getEncodedUserInfo(): String? = null
    override fun getFragment(): String? = null
    override fun getHost(): String? = null
    override fun getLastPathSegment(): String? = value.substringAfterLast('/')
    override fun getPath(): String? = value
    override fun getPathSegments(): List<String> = value.split('/')
    override fun getPort(): Int = -1
    override fun getQuery(): String? = null
    override fun getSchemeSpecificPart(): String? = value
    override fun getUserInfo(): String? = null
    override fun isHierarchical(): Boolean = true
    override fun isRelative(): Boolean = false
    override fun toString(): String = value
    override fun hashCode(): Int = value.hashCode()
    override fun equals(other: Any?): Boolean = other is TestUri && other.value == value
    override fun describeContents(): Int = 0
    override fun writeToParcel(dest: Parcel, flags: Int) = unsupported()

    private fun unsupported(): Nothing = throw UnsupportedOperationException("host test stub")
}
