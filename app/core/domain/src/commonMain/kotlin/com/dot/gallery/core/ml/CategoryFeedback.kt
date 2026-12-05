/*
 * SPDX-FileCopyrightText: 2023-2026 IacobIacob01
 * SPDX-License-Identifier: Apache-2.0
 */

package com.dot.gallery.core.ml

import com.dot.gallery.domain.util.dot
import kotlin.math.sqrt

/**
 * Members of the category among [library] (media id to embedding of the current dimension).
 *
 * With a text direction and at least [CategoryProbe.MIN_LABELS] usable labels, a probe is fit on the most
 * recent labels, with each image's [classify] text score as a fixed offset. The number of admitted images is
 * anchored by counting: images at or above the threshold, plus positives below it, minus negatives at or
 * above it. Removed media is taken out first, so the probe picks exactly that many images with the highest
 * logit from the rest. Reference-rule members are added, and removals are never members. Otherwise this is the
 * [classify] result without the removals.
 */
fun CategoryRule.classifyWithFeedback(
    sensitivity: Float,
    library: List<Pair<Long, FloatArray>>,
    referenceIds: Set<Long>,
    labels: CategoryLabels,
): CategoryFeedbackResult {
    val embeddingById = library.toMap()
    val references = referenceIds.mapNotNull(embeddingById::get)
    val positives = labels.positives.filterKeys { it in embeddingById }
    val negatives = labels.negatives.filterKeys { it in embeddingById && it !in labels.positives }
    val removed = labels.negatives.keys.filterNot { it in labels.positives }.toSet()
    val labelCount = positives.size + negatives.size

    val direction = vector
    if (direction == null || labelCount < CategoryProbe.MIN_LABELS) {
        return gate1Fallback(sensitivity, library, references, removed, labelCount)
    }

    val n = library.size
    val cut = threshold(sensitivity).toDouble()
    val baseOf = DoubleArray(n) { (baseScore(library[it].second) ?: 0f).toDouble() }
    val penaltyOf = DoubleArray(n) { penalty(library[it].second).toDouble() }
    val score = DoubleArray(n) { baseOf[it] - penaltyOf[it] }
    val mean = baseOf.average()
    val sigma = sqrt(baseOf.sumOf { (it - mean) * (it - mean) } / n)
    if (sigma <= 0.0) return gate1Fallback(sensitivity, library, references, removed, labelCount)

    val kappa = CategoryProbe.KAPPA / sigma
    val indexById = HashMap<Long, Int>(n)
    library.forEachIndexed { index, (mediaId, _) -> indexById[mediaId] = index }
    val offset = DoubleArray(n) { -kappa * penaltyOf[it] }

    class Label(val index: Int, val target: Double, val time: Long)
    val allLabels = positives.map { (id, time) -> Label(indexById.getValue(id), 1.0, time) } +
        negatives.map { (id, time) -> Label(indexById.getValue(id), 0.0, time) }
    val fitLabels = allLabels.sortedByDescending { it.time }.take(CategoryProbe.MAX_LABELS)

    val fit = ProbeTrainer.fit(
        x = Array(fitLabels.size) { library[fitLabels[it].index].second.toDoubles() },
        y = DoubleArray(fitLabels.size) { fitLabels[it].target },
        offset = DoubleArray(fitLabels.size) { offset[fitLabels[it].index] },
        w0 = DoubleArray(direction.size) { kappa * direction[it] },
        b0 = -kappa * cut,
        lam = CategoryProbe.LAMBDA,
    )

    var anchor = score.count { it >= cut }
    allLabels.forEach { label ->
        val labelScore = score[label.index]
        if (label.target == 1.0 && labelScore < cut) anchor++
        if (label.target == 0.0 && labelScore >= cut) anchor--
    }
    val anchorK = anchor.coerceIn(0, n)

    val logits = DoubleArray(n) { index ->
        var u = offset[index]
        val e = library[index].second
        for (j in e.indices) u += e[j] * fit.weights[j]
        u
    }
    val admitted = library.indices
        .filter { library[it].first !in removed }
        .sortedByDescending { logits[it] }
        .take(anchorK)
        .toSet()
    val members = library.indices.mapNotNull { index ->
        val referenceCosine = references.maxOfOrNull { library[index].second dot it }
        val isMember = index in admitted ||
            (referenceCosine != null && referenceCosine >= referenceThreshold)
        if (isMember && library[index].first !in removed) {
            CategoryMatch(library[index].first, score[index].toFloat())
        } else {
            null
        }
    }
    return CategoryFeedbackResult(members, labelCount, probe = true, anchorK = anchorK)
}

private fun CategoryRule.gate1Fallback(
    sensitivity: Float,
    library: List<Pair<Long, FloatArray>>,
    references: List<FloatArray>,
    removed: Set<Long>,
    labelCount: Int,
): CategoryFeedbackResult {
    val matches = classify(sensitivity, library, references).filterNot { it.mediaId in removed }
    return CategoryFeedbackResult(matches, labelCount, probe = false, anchorK = 0)
}

private fun FloatArray.toDoubles(): DoubleArray = DoubleArray(size) { this[it].toDouble() }
