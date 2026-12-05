/*
 * SPDX-FileCopyrightText: 2023-2026 IacobIacob01
 * SPDX-License-Identifier: Apache-2.0
 */

package com.dot.gallery.core.ml

/**
 * Labels for one category, keyed by media id. Each value is when the label was set: a reference
 * photo uses the category's update time, a manual add its addedAt, a removal its excludedAt.
 */
class CategoryLabels(
    val positives: Map<Long, Long>,
    val negatives: Map<Long, Long>,
) {
    companion object {
        /** Positives are references and manual adds; a media that is both a positive and a removal stays positive. */
        fun of(
            referenceIds: Collection<Long>,
            referenceTime: Long,
            manualAdds: Map<Long, Long>,
            exclusions: Map<Long, Long>,
        ): CategoryLabels {
            val positives = referenceIds.associateWith { referenceTime } + manualAdds
            return CategoryLabels(positives, exclusions.filterKeys { it !in positives })
        }
    }
}
