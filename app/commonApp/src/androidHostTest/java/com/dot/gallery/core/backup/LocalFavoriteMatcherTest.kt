/*
 * SPDX-FileCopyrightText: 2026 IacobIacob01
 * SPDX-License-Identifier: Apache-2.0
 */

package com.dot.gallery.core.backup

import android.net.TestUri
import com.dot.gallery.core.Resource
import com.dot.gallery.domain.model.UriMedia
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class LocalFavoriteMatcherTest {

    private fun favorite(
        name: String = "photo.jpg",
        relativePath: String = "DCIM/Camera",
        size: Long = 1234L,
    ) = LocalFavoriteEntry(
        displayName = name,
        relativePath = relativePath,
        path = "/storage/emulated/0/$relativePath/$name",
        size = size,
        timestamp = 10L,
    )

    private fun media(
        id: Long,
        name: String = "photo.jpg",
        relativePath: String = "DCIM/Camera",
        size: Long = 1234L,
    ) = UriMedia(
        id = id,
        label = name,
        uri = TestUri("content://media/external/images/media/$id"),
        path = "/storage/emulated/0/$relativePath/$name",
        relativePath = relativePath,
        albumID = 1L,
        albumLabel = "Camera",
        timestamp = 10L,
        fullDate = "2026-01-01",
        mimeType = "image/jpeg",
        favorite = 0,
        trashed = 0,
        size = size,
    )

    @Test
    fun waitsForTheCompleteSuccessBeforeMatching() = runTest {
        val match = media(id = 42)
        val result = matchLocalFavorites(
            favorites = listOf(favorite()),
            deviceMedia = flow {
                emit(Resource.Success(listOf(media(id = 1, name = "other.jpg")), isPartial = true))
                emit(Resource.Success(listOf(match)))
            },
        )

        assertEquals(listOf(match.uri), result)
    }

    @Test
    fun fallsBackToDisplayNameAndSizeWhenTheRelativePathDiffers() = runTest {
        val match = media(id = 43, relativePath = "Pictures/Restored")
        val result = matchLocalFavorites(
            favorites = listOf(favorite(relativePath = "DCIM/Camera")),
            deviceMedia = flowOf(Resource.Success(listOf(match))),
        )

        assertEquals(listOf(match.uri), result)
    }

    @Test
    fun errorMediaResourceReturnsNoMatches() = runTest {
        val result = matchLocalFavorites(
            favorites = listOf(favorite()),
            deviceMedia = flowOf<Resource<List<UriMedia>>>(Resource.Error("unavailable")),
        )

        assertEquals(emptyList<TestUri>(), result)
    }

    @Test
    fun emptyFavoritesReturnsWithoutCollectingMedia() = runTest {
        var collected = false
        val mediaFlow = flow<Resource<List<UriMedia>>> {
            collected = true
            emit(Resource.Success(listOf(media(id = 44))))
        }

        val result = matchLocalFavorites(emptyList(), mediaFlow)

        assertEquals(emptyList<TestUri>(), result)
        assertFalse(collected)
    }
}
