/*
 * SPDX-FileCopyrightText: 2023-2026 IacobIacob01
 * SPDX-License-Identifier: Apache-2.0
 */

package com.dot.gallery.core.smart

import com.dot.gallery.core.logging.printInfo
import com.dot.gallery.core.ml.CategoryAnchors
import com.dot.gallery.core.ml.CategoryFeedbackResult
import com.dot.gallery.core.ml.CategoryLabels
import com.dot.gallery.core.ml.CategoryRule
import com.dot.gallery.core.ml.SearchModel
import com.dot.gallery.core.ml.ruleFor
import com.dot.gallery.data.dao.CategoryDao
import com.dot.gallery.domain.model.Category

/**
 * Scores categories for one text session. Smart Scan, [com.dot.gallery.core.workers.CategoryWorker] and the
 * editor preview all build their rules here, so the anchors come from [CategoryAnchorStore] in every path.
 * The anchors are loaded on first use, which keeps the cost off categories that need no text vector.
 */
internal class CategoryScoringSession(
    private val model: SearchModel,
    private val revision: String,
    private val dimension: Int,
    private val embed: (String) -> FloatArray,
    private val anchorStore: CategoryAnchorStore,
) {
    private val anchors: CategoryAnchors by lazy {
        anchorStore.anchorsFor(model, revision, dimension, embed)
    }

    /** The scoring rule for [searchTerms]; [cachedVector] is only used on the user path. */
    fun ruleFor(searchTerms: String, cachedVector: FloatArray? = null): CategoryRule =
        model.categoryCalibration.ruleFor(searchTerms, { anchors }, embed, cachedVector)
}

/** The labels of [category]: its reference photos, manual adds and removals. */
internal suspend fun CategoryDao.categoryLabels(category: Category): CategoryLabels =
    draftLabels(category.id, category.referenceImageIds, category.updatedAt)

/**
 * Labels for a category as it is being edited. A null [categoryId] is a category not saved yet, which has no
 * manual adds or removals.
 */
internal suspend fun CategoryDao.draftLabels(
    categoryId: Long?,
    referenceImageIds: List<Long>,
    referenceTime: Long,
): CategoryLabels {
    val manualAdds = categoryId?.let { getManualMediaCategories(it) }.orEmpty()
        .associate { it.mediaId to it.addedAt }
    val exclusions = categoryId?.let { getCategoryExclusions(it) }.orEmpty()
        .associate { it.mediaId to it.excludedAt }
    return CategoryLabels.of(referenceImageIds, referenceTime, manualAdds, exclusions)
}

/** One `ml.categories` line per classified category. */
internal fun logCategoryClassification(category: Category, rule: CategoryRule, result: CategoryFeedbackResult) {
    val path = rule.path?.name?.lowercase() ?: "references"
    val threshold = rule.path?.let { rule.threshold(category.threshold) } ?: rule.referenceThreshold
    printInfo(
        "ml.categories",
        "'${category.name}' path=$path threshold=${"%.4f".format(threshold)} matched=${result.matches.size} " +
            "labels=${result.labelCount} probe=${if (result.probe) "on" else "off"} K=${result.anchorK}"
    )
}
