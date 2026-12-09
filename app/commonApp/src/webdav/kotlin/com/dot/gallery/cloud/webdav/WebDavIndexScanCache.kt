/*
 * SPDX-FileCopyrightText: 2023-2026 IacobIacob01
 * SPDX-License-Identifier: Apache-2.0
 */

package com.dot.gallery.cloud.webdav

/**
 * One directory-tree walk shared across the pages of a single index refresh.
 *
 * WebDAV has no server-side paging: enumerating the library is a recursive
 * PROPFIND walk that materialises every entry, so re-walking per page would
 * multiply the server load by the page count. Every refresh (prefetch, Sync
 * now, account sync) starts at page 0, so a page-0 request performs a fresh
 * walk and higher pages
 * slice the cached walk while the library roots are unchanged. The cached list
 * is immutable once stored, so interleaved consumers with different page sizes
 * can share it; a later page-0 scan simply replaces it.
 *
 * Invalidated on reconfigure/disconnect. There is no time-based expiry: any
 * page>0 request implies a refresh that began at page 0, so the cached walk is
 * never older than the refresh it serves, and the reconciliation guard still
 * keys off the complete fresh page-0 scan.
 */
internal class WebDavIndexScanCache<T> {

    @Volatile
    private var cached: Pair<List<String>, T>? = null

    fun invalidate() {
        cached = null
    }

    /**
     * Returns the walk for [roots], scanning fresh on page 0, on a roots change,
     * or when no walk has been cached yet; otherwise reuses the cached walk.
     */
    fun scanForPage(page: Int, roots: List<String>, scan: () -> T): T {
        if (page > 0) {
            cached?.takeIf { it.first == roots }?.let { return it.second }
        }
        val fresh = scan()
        cached = roots to fresh
        return fresh
    }
}
