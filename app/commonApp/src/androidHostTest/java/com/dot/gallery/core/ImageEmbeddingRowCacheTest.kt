/*
 * SPDX-FileCopyrightText: 2026 IacobIacob01
 * SPDX-License-Identifier: Apache-2.0
 */

package com.dot.gallery.core

import com.dot.gallery.data.dao.ImageEmbeddingHeader
import com.dot.gallery.domain.model.ImageEmbedding
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class ImageEmbeddingRowCacheTest {

    private class FakeTable(rows: List<ImageEmbedding>) {
        val rows = rows.associateBy { it.id }.toMutableMap()
        val batches = mutableListOf<List<Long>>()

        suspend fun fetch(ids: List<Long>): List<ImageEmbedding> {
            batches += ids
            yield()
            return ids.mapNotNull(rows::get)
        }

        fun headers() = rows.values.map { ImageEmbeddingHeader(it.id, it.date, it.resultRevision, it.embedding.size * 4) }
    }

    private fun row(id: Long, revision: String = "r1") = ImageEmbedding(id, id * 10, FloatArray(512) { id.toFloat() }, revision)

    @Test
    fun fetchesBlobsInBoundedBatches() = runTest {
        val table = FakeTable((1L..1_234L).map { row(it) })
        val cache = ImageEmbeddingRowCache(table::fetch)

        val snapshot = cache.snapshot(table.headers())

        assertEquals(listOf(500, 500, 234), table.batches.map { it.size })
        assertEquals(table.headers().map { it.id }, snapshot.map { it.id })
    }

    @Test
    fun laterSnapshotsShareTheCachedRows() = runTest {
        val table = FakeTable((1L..50L).map { row(it) })
        val cache = ImageEmbeddingRowCache(table::fetch)
        val first = cache.snapshot(table.headers())
        table.batches.clear()

        val second = cache.snapshot(table.headers())

        assertTrue(table.batches.isEmpty())
        first.zip(second).forEach { (a, b) -> assertSame(a, b) }
    }

    @Test
    fun concurrentSnapshotsReadEachBlobOnce() = runTest {
        val table = FakeTable((1L..1_200L).map { row(it) })
        val cache = ImageEmbeddingRowCache(table::fetch)

        val snapshots = List(3) { async { cache.snapshot(table.headers()) } }.awaitAll()

        assertEquals(1_200, table.batches.sumOf { it.size })
        snapshots.forEach { assertEquals(1_200, it.size) }
    }

    @Test
    fun refetchesOnlyChangedRowsAndDropsRemovedOnes() = runTest {
        val table = FakeTable((1L..5L).map { row(it) })
        val cache = ImageEmbeddingRowCache(table::fetch)
        cache.snapshot(table.headers())
        table.batches.clear()
        table.rows[2L] = row(2L, revision = "r2")
        table.rows.remove(4L)
        table.rows[6L] = row(6L)

        val snapshot = cache.snapshot(table.headers())

        assertEquals(listOf(listOf(2L, 6L)), table.batches)
        assertEquals(listOf(1L, 2L, 3L, 5L, 6L), snapshot.map { it.id }.sorted())
        assertEquals("r2", snapshot.single { it.id == 2L }.resultRevision)
    }

    @Test
    fun skipsRowsDeletedBetweenHeaderReadAndFetch() = runTest {
        val table = FakeTable((1L..3L).map { row(it) })
        val cache = ImageEmbeddingRowCache(table::fetch)
        val headers = table.headers()
        table.rows.remove(2L)

        val snapshot = cache.snapshot(headers)

        assertEquals(listOf(1L, 3L), snapshot.map { it.id }.sorted())
    }
}
