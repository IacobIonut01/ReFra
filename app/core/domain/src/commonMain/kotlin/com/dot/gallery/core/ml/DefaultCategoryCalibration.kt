/*
 * SPDX-FileCopyrightText: 2023-2026 IacobIacob01
 * SPDX-License-Identifier: Apache-2.0
 */

package com.dot.gallery.core.ml

/** A shipped default category: its name, base threshold and the two default names it is scored against. */
data class DefaultCategoryCalibration(
    val name: String,
    val threshold: Float,
    val confusers: List<String>,
)
