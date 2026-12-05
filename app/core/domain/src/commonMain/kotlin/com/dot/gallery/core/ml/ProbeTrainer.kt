/*
 * SPDX-FileCopyrightText: 2023-2026 IacobIacob01
 * SPDX-License-Identifier: Apache-2.0
 */

package com.dot.gallery.core.ml

import kotlin.math.exp
import kotlin.math.ln1p
import kotlin.math.sqrt

/**
 * Damped Newton for sum_i [softplus(z_i) - y_i z_i] + lam/2 (|w - w0|^2 + (b - b0)^2), with
 * z_i = x_i.w + b + offset_i. The bias is the last coordinate of theta. The step uses the Woodbury
 * identity, so each solve is n x n (K = X X^T + lam diag(1/D)) rather than (d+1) x (d+1).
 */
object ProbeTrainer {
    class Fit(val weights: DoubleArray, val bias: Double, val loss: Double, val iterations: Int)

    private const val MAX_ITERATIONS = 200
    private const val GRADIENT_TOLERANCE = 1e-6

    /** Fits [w, b] from the start point [w0, b0]. [x] rows must all have the same length. */
    fun fit(
        x: Array<DoubleArray>,
        y: DoubleArray,
        offset: DoubleArray,
        w0: DoubleArray,
        b0: Double,
        lam: Double,
    ): Fit {
        val n = x.size
        val d = w0.size
        val m = d + 1
        val a = Array(n) { i -> DoubleArray(m) { j -> if (j < d) x[i][j] else 1.0 } }
        val gram = DoubleArray(n * n)
        for (i in 0 until n) for (k in 0..i) {
            val s = dot(a[i], a[k])
            gram[i * n + k] = s
            gram[k * n + i] = s
        }

        val theta0 = DoubleArray(m) { if (it < d) w0[it] else b0 }
        val theta = theta0.copyOf()
        val trial = DoubleArray(m)
        val p = DoubleArray(n)
        val g = DoubleArray(m)
        val k = DoubleArray(n * n)
        val ag = DoubleArray(n)
        var iterations = 0
        while (true) {
            for (i in 0 until n) p[i] = sigmoid(dot(a[i], theta) + offset[i])
            for (j in 0 until m) g[j] = lam * (theta[j] - theta0[j])
            for (i in 0 until n) {
                val r = p[i] - y[i]
                for (j in 0 until m) g[j] += a[i][j] * r
            }
            if (sqrt(dot(g, g)) < GRADIENT_TOLERANCE || iterations >= MAX_ITERATIONS) break

            for (i in 0 until n) {
                val dInv = 1.0 / maxOf(p[i] * (1 - p[i]), 1e-12)
                gram.copyInto(k, destinationOffset = i * n, startIndex = i * n, endIndex = i * n + n)
                k[i * n + i] += lam * dInv
                ag[i] = dot(a[i], g)
            }
            choleskySolveInPlace(k, n, ag)
            val step = DoubleArray(m)
            for (j in 0 until m) {
                var u = 0.0
                for (i in 0 until n) u += a[i][j] * ag[i]
                step[j] = (g[j] - u) / lam
            }

            val gs = dot(g, step)
            val l0 = lossOf(a, y, offset, theta, theta0, lam)
            fun lossAt(scale: Double): Double {
                for (j in 0 until m) trial[j] = theta[j] - scale * step[j]
                return lossOf(a, y, offset, trial, theta0, lam)
            }
            var alpha = 1.0
            while (alpha > 1e-10 && lossAt(alpha) > l0 - 1e-4 * alpha * gs) alpha /= 2
            for (j in 0 until m) theta[j] -= alpha * step[j]
            iterations++
        }
        return Fit(
            weights = theta.copyOfRange(0, d),
            bias = theta[d],
            loss = lossOf(a, y, offset, theta, theta0, lam),
            iterations = iterations,
        )
    }

    private fun lossOf(
        a: Array<DoubleArray>,
        y: DoubleArray,
        offset: DoubleArray,
        theta: DoubleArray,
        theta0: DoubleArray,
        lam: Double,
    ): Double {
        var s = 0.0
        for (i in a.indices) {
            val z = dot(a[i], theta) + offset[i]
            s += softplus(z) - y[i] * z
        }
        var reg = 0.0
        for (j in theta.indices) {
            val e = theta[j] - theta0[j]
            reg += e * e
        }
        return s + 0.5 * lam * reg
    }

    private fun dot(u: DoubleArray, v: DoubleArray): Double {
        var s = 0.0
        for (j in u.indices) s += u[j] * v[j]
        return s
    }

    private fun sigmoid(z: Double): Double = if (z >= 0) 1.0 / (1.0 + exp(-z)) else exp(z) / (1.0 + exp(z))

    private fun softplus(z: Double): Double = if (z > 0) z + ln1p(exp(-z)) else ln1p(exp(z))

    /** Solves K v = b in place: k (row-major n x n, SPD) is overwritten by its Cholesky factor, b by v. */
    private fun choleskySolveInPlace(k: DoubleArray, n: Int, b: DoubleArray) {
        for (j in 0 until n) {
            var sum = k[j * n + j]
            for (t in 0 until j) sum -= k[j * n + t] * k[j * n + t]
            val l = sqrt(sum)
            k[j * n + j] = l
            for (i in j + 1 until n) {
                var s = k[i * n + j]
                for (t in 0 until j) s -= k[i * n + t] * k[j * n + t]
                k[i * n + j] = s / l
            }
        }
        for (i in 0 until n) {
            var s = b[i]
            for (t in 0 until i) s -= k[i * n + t] * b[t]
            b[i] = s / k[i * n + i]
        }
        for (i in n - 1 downTo 0) {
            var s = b[i]
            for (t in i + 1 until n) s -= k[t * n + i] * b[t]
            b[i] = s / k[i * n + i]
        }
    }
}
