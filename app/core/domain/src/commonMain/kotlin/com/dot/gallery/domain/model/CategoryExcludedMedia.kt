/*
 * SPDX-FileCopyrightText: 2023-2026 IacobIacob01
 * SPDX-License-Identifier: Apache-2.0
 */

package com.dot.gallery.domain.model

import androidx.room3.Entity
import androidx.room3.ForeignKey
import androidx.room3.Index
import kotlinx.serialization.Serializable

/**
 * A photo the user removed from a category. Classification never adds it back, and the
 * removal is a negative label for the category's feedback probe.
 *
 * @param categoryId The category the photo was removed from
 * @param mediaId The removed media item
 * @param excludedAt Timestamp of the removal
 */
@Entity(
    tableName = "category_excluded_media",
    primaryKeys = ["categoryId", "mediaId"],
    foreignKeys = [
        ForeignKey(
            entity = Category::class,
            parentColumns = ["id"],
            childColumns = ["categoryId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [
        Index(value = ["mediaId"])
    ]
)
@Serializable
data class CategoryExcludedMedia(
    val categoryId: Long,
    val mediaId: Long,
    val excludedAt: Long = kotlin.time.Clock.System.now().toEpochMilliseconds(),
)
