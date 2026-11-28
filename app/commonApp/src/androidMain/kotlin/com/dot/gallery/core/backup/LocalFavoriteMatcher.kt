/*
 * SPDX-FileCopyrightText: 2026 IacobIacob01
 * SPDX-License-Identifier: Apache-2.0
 */

package com.dot.gallery.core.backup

import android.net.Uri
import com.dot.gallery.core.Resource
import com.dot.gallery.core.logging.printInfo
import com.dot.gallery.domain.model.UriMedia
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first

internal suspend fun matchLocalFavorites(
    favorites: List<LocalFavoriteEntry>,
    deviceMedia: Flow<Resource<List<UriMedia>>>,
): List<Uri> {
    if (favorites.isEmpty()) return emptyList()
    val media = deviceMedia
        .first { (it is Resource.Success && !it.isPartial) || it is Resource.Error }
        .data.orEmpty()
    if (media.isEmpty()) return emptyList()

    val byPathName = media.associateBy { it.relativePath + "/" + it.label }
    val result = LinkedHashSet<Uri>()
    favorites.forEach { fav ->
        val match = byPathName[fav.relativePath + "/" + fav.displayName]
            ?: media.firstOrNull { it.label == fav.displayName && it.size == fav.size }
        if (match != null) result.add(match.uri)
    }
    printInfo("ConfigBackupManager: matched ${result.size}/${favorites.size} local favorites")
    return result.toList()
}
