/*
 * SPDX-FileCopyrightText: 2023-2026 IacobIacob01
 * SPDX-License-Identifier: Apache-2.0
 */

package com.dot.gallery.data.dao

/**
 * Summary of a category's user labels: removals (exclusions) and manual adds. Any change moves one of these
 * values, which makes the category's Smart Scan source stale.
 */
data class CategoryLabelFingerprint(
    val exclusionCount: Int,
    val lastExcludedAt: Long,
    val manualCount: Int,
    val lastAddedAt: Long,
)
