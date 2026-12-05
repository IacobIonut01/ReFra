/*
 * SPDX-FileCopyrightText: 2023-2026 IacobIacob01
 * SPDX-License-Identifier: Apache-2.0
 */

package com.dot.gallery.core.ml

import com.dot.gallery.domain.util.dot

/**
 * Scoring rule for one category: a text direction ([vector], null when the category has no terms),
 * the confuser directions it is penalised against, and its thresholds.
 */
class CategoryRule(
    val path: CategoryPath?,
    val vector: FloatArray?,
    val confuserVectors: List<FloatArray>,
    private val confuserLambda: Float,
    private val baseThreshold: Float,
    private val slope: Float,
    val referenceThreshold: Float,
) {
    /** Dot of [embedding] with the category direction, before any confuser penalty. */
    fun baseScore(embedding: FloatArray): Float? = vector?.let { embedding dot it }

    /** Penalty from the strongest confuser of [embedding]; zero when there are none. */
    fun penalty(embedding: FloatArray): Float =
        if (confuserVectors.isEmpty()) 0f else confuserLambda * confuserVectors.maxOf { embedding dot it }

    /** Text score of [embedding]: [baseScore] minus [penalty]. */
    fun textScore(embedding: FloatArray): Float? = baseScore(embedding)?.minus(penalty(embedding))

    /** Text threshold for a stored sensitivity (a [Category.threshold] value). */
    fun threshold(sensitivity: Float): Float =
        baseThreshold + (sensitivity - CategoryCalibration.BASE_SENSITIVITY) * slope
}

/**
 * Builds the rule for a category. A category whose [searchTerms] equal a default's key is calibrated (with that
 * default's confusers); any other non-blank category uses the user path. [anchors] is only evaluated when the
 * category has terms. [cachedUserVector] is used for user-path categories when present, otherwise the vector is
 * computed through [embed].
 */
fun CategoryCalibration.ruleFor(
    searchTerms: String,
    anchors: () -> CategoryAnchors,
    embed: (String) -> FloatArray,
    cachedUserVector: FloatArray? = null,
): CategoryRule {
    if (searchTerms.isBlank()) {
        return CategoryRule(null, null, emptyList(), confuserLambda, 0f, 0f, referenceThreshold)
    }
    val default = defaults[searchTerms]
    if (default != null) {
        val resolved = anchors()
        return CategoryRule(
            path = CategoryPath.CALIBRATED,
            vector = resolved.defaultVector(default.name),
            confuserVectors = default.confusers.map { resolved.defaultVector(it) },
            confuserLambda = confuserLambda,
            baseThreshold = default.threshold,
            slope = defaultSensitivitySlope,
            referenceThreshold = referenceThreshold,
        )
    }
    val resolved = anchors()
    val vector = cachedUserVector ?: when (userConstruction) {
        UserConstruction.ENSEMBLE ->
            CategoryMath.subtract(CategoryMath.pooled(CategoryPrompts.ensembleTexts(searchTerms).map(embed)), resolved.ensembleBank)
        UserConstruction.JOINED ->
            CategoryMath.subtract(embed(searchTerms), checkNotNull(resolved.joinedBank))
    }
    return CategoryRule(
        path = CategoryPath.USER,
        vector = vector,
        confuserVectors = emptyList(),
        confuserLambda = confuserLambda,
        baseThreshold = userBaseThreshold,
        slope = userSensitivitySlope,
        referenceThreshold = referenceThreshold,
    )
}


/**
 * Members of the category among [images] (media id to embedding). An image is a member when its text score
 * reaches the sensitivity threshold, or when its best cosine to any [references] embedding reaches the reference
 * threshold. The stored score is the text score when the category has terms, otherwise the best reference cosine.
 */
fun CategoryRule.classify(
    sensitivity: Float,
    images: List<Pair<Long, FloatArray>>,
    references: List<FloatArray>,
): List<CategoryMatch> {
    val threshold = threshold(sensitivity)
    val matches = ArrayList<CategoryMatch>()
    for ((mediaId, embedding) in images) {
        val text = textScore(embedding)
        val reference = references.maxOfOrNull { embedding dot it }
        val score = text ?: reference ?: continue
        val isMember = (text != null && text >= threshold) ||
            (reference != null && reference >= referenceThreshold)
        if (isMember) matches += CategoryMatch(mediaId, score)
    }
    return matches
}
