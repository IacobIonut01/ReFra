/*
 * SPDX-FileCopyrightText: 2023-2026 IacobIacob01
 * SPDX-License-Identifier: Apache-2.0
 */

package com.dot.gallery.domain.model

import androidx.compose.runtime.mutableStateMapOf

/**
 * Revisions of media files the app rewrote in place. A lossless rotation only turns the EXIF
 * orientation and restores the file date, so the timestamp and size that thumbnail and viewer
 * cache keys are built from stay the same, and every cache layer kept the old orientation (#1646).
 * Those keys add [contentRevisionSuffix], which changes on every rewrite. Reads are snapshot state,
 * so a composable building a key recomposes when the file is rewritten.
 */
object MediaContentRevisions {

    /** Keeps revisions across restarts, so disk-cache entries from before a rewrite stay unused. */
    interface Store {
        fun load(): Map<Long, Long>
        fun save(mediaId: Long, revision: Long)
    }

    private var store: Store? = null
    private var persisted: Lazy<Map<Long, Long>> = lazyOf(emptyMap())
    private val session = mutableStateMapOf<Long, Long>()

    /** Called once at app start, before any cache key is built. The store is read on first use. */
    fun install(store: Store) {
        this.store = store
        persisted = lazy { store.load() }
    }

    /** Revision of the latest in-place rewrite of [mediaId], or 0 when the app never rewrote it. */
    fun revisionOf(mediaId: Long): Long = session[mediaId] ?: persisted.value[mediaId] ?: 0L

    /** Records an in-place rewrite at [timeMillis]. Revisions only grow, so every rewrite gets a new key. */
    fun markRewritten(mediaId: Long, timeMillis: Long) {
        val revision = maxOf(timeMillis, revisionOf(mediaId) + 1)
        session[mediaId] = revision
        store?.save(mediaId, revision)
    }
}

/** Cache-key suffix for [mediaId]. Empty until the app rewrites the file, so other keys never change. */
fun contentRevisionSuffix(mediaId: Long): String =
    MediaContentRevisions.revisionOf(mediaId).let { if (it == 0L) "" else ":rev$it" }
