/*
 * SPDX-FileCopyrightText: 2023-2026 IacobIacob01
 * SPDX-License-Identifier: Apache-2.0
 */

package com.dot.gallery.cloud

import com.dot.gallery.cloud.sync.FREE_UP_SPACE_ANY_AGE_CUTOFF
import com.dot.gallery.cloud.sync.countKeptByAge
import org.junit.Assert.assertEquals
import org.junit.Test

class FreeUpSpaceKeptByAgeTest {

    private data class Item(
        val timestampSeconds: Long,
        val favorite: Boolean = false,
        val backedUp: Boolean = true
    )

    private val nowMs = 1_800_000_000_000L
    private val recentSeconds = (nowMs - 2L * 86_400_000L) / 1000L
    private val oldSeconds = (nowMs - 120L * 86_400_000L) / 1000L

    private fun countKept(
        items: List<Item>,
        cutoffDays: Int = 90,
        keepFavorites: Boolean = true
    ) = countKeptByAge(
        items = items,
        cutoffDays = cutoffDays,
        keepFavorites = keepFavorites,
        nowMs = nowMs,
        definedTimestampSeconds = { it.timestampSeconds },
        isFavorite = { it.favorite },
        isBackedUp = { it.backedUp }
    )

    @Test
    fun newerBackedUpItemIsCountedAndOlderOneIsNot() {
        val items = listOf(
            Item(timestampSeconds = recentSeconds),
            Item(timestampSeconds = oldSeconds)
        )
        assertEquals(1, countKept(items))
    }

    @Test
    fun newerItemInNonBackedUpAlbumIsNotCounted() {
        val items = listOf(Item(timestampSeconds = recentSeconds, backedUp = false))
        assertEquals(0, countKept(items))
    }

    @Test
    fun keepFavoritesExcludesNewerFavoriteAndOtherwiseCountsIt() {
        val items = listOf(Item(timestampSeconds = recentSeconds, favorite = true))
        assertEquals(0, countKept(items, keepFavorites = true))
        assertEquals(1, countKept(items, keepFavorites = false))
    }

    @Test
    fun anyAgeCutoffKeepsNothingByAge() {
        val items = listOf(Item(timestampSeconds = recentSeconds))
        assertEquals(0, countKept(items, cutoffDays = FREE_UP_SPACE_ANY_AGE_CUTOFF))
    }
}
