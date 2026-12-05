/*
 * SPDX-FileCopyrightText: 2023-2026 IacobIacob01
 * SPDX-License-Identifier: Apache-2.0
 */

package com.dot.gallery.core.ml

/**
 * Anchor vectors shared by every category of one engine: [pooled] holds the pooled text vector of each default
 * category (keyed by default name); [joinedBank] is the mean whole-string embedding of the 15 bank categories and
 * exists only when the engine's user construction is JOINED.
 */
class CategoryAnchors(
    val pooled: Map<String, FloatArray>,
    val joinedBank: FloatArray?,
) {
    /** Plain mean of the 15 original bank categories' pooled vectors. */
    val ensembleBank: FloatArray = CategoryMath.mean(CategoryPrompts.BANK_TERMS.keys.map { pooled.getValue(it) })

    /** Text direction of a default category, relative to the bank. */
    fun defaultVector(name: String): FloatArray = CategoryMath.subtract(pooled.getValue(name), ensembleBank)
}

/**
 * Computes every anchor for [calibration]. [embed] embeds one text string through the engine's text encoder;
 * the caller owns the session. Costs one embedding per ensemble text for each default, plus 15 whole-string
 * embeddings when the engine uses the JOINED construction.
 */
fun buildCategoryAnchors(calibration: CategoryCalibration, embed: (String) -> FloatArray): CategoryAnchors {
    val pooled = calibration.defaults.entries.associate { (searchTerms, default) ->
        default.name to CategoryMath.pooled(CategoryPrompts.ensembleTexts(searchTerms).map(embed))
    }
    val joinedBank = if (calibration.userConstruction == UserConstruction.JOINED) {
        CategoryMath.mean(CategoryPrompts.BANK_TERMS.values.map(embed))
    } else {
        null
    }
    return CategoryAnchors(pooled, joinedBank)
}
