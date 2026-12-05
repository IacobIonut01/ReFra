/*
 * SPDX-FileCopyrightText: 2023-2026 IacobIacob01
 * SPDX-License-Identifier: Apache-2.0
 */

package com.dot.gallery.core.ml

import com.dot.gallery.domain.util.normalizeL2

/** Vector arithmetic for category scoring. Inputs are L2-normalized embeddings of one engine. */
object CategoryMath {
    /** L2-normalized mean of the given embeddings. */
    fun pooled(embeddings: List<FloatArray>): FloatArray = normalizeL2(mean(embeddings))

    /** Plain element-wise mean, without re-normalization. */
    fun mean(vectors: List<FloatArray>): FloatArray {
        val out = FloatArray(vectors.first().size)
        for (vector in vectors) for (i in out.indices) out[i] += vector[i]
        for (i in out.indices) out[i] /= vectors.size.toFloat()
        return out
    }

    fun subtract(a: FloatArray, b: FloatArray): FloatArray = FloatArray(a.size) { a[it] - b[it] }
}
