/*
 * SPDX-FileCopyrightText: 2026 IacobIacob01
 * SPDX-License-Identifier: Apache-2.0
 */

package com.dot.gallery.core

import com.dot.gallery.data.dao.ImageEmbeddingHeader
import com.dot.gallery.domain.model.ImageEmbedding
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Incrementally materialised embedding index. `SELECT *` on every table write
 * (the plain Room flow) re-decodes every 3 KB vector per insert — quadratic
 * during a Smart Scan over thousands of items. Headers carry no blob, so each
 * snapshot costs a light query plus a fetch of only the new/changed rows, at most
 * [FETCH_BATCH] per query. Every snapshot shares the cached rows, so callers never
 * hold a second copy of the index.
 */
internal class ImageEmbeddingRowCache(
    private val fetch: suspend (ids: List<Long>) -> List<ImageEmbedding>,
) {
    private val lock = Mutex()
    private val rows = HashMap<Long, Pair<ImageEmbeddingHeader, ImageEmbedding>>()

    /** The rows for [headers], in header order. Rows deleted before their fetch are left out. */
    suspend fun snapshot(headers: List<ImageEmbeddingHeader>): List<ImageEmbedding> = lock.withLock {
        val headerById = headers.associateBy { it.id }
        rows.keys.retainAll(headerById.keys)
        headers.filter { rows[it.id]?.first != it }.map { it.id }.chunked(FETCH_BATCH).forEach { batch ->
            fetch(batch).forEach { rows[it.id] = headerById.getValue(it.id) to it }
        }
        headers.mapNotNull { rows[it.id]?.second }
    }

    companion object {
        /** Rows fetched per `IN (:ids)` query — well under SQLite's 999 bind limit. */
        const val FETCH_BATCH = 500
    }
}
