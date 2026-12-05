/*
 * SPDX-FileCopyrightText: 2023-2026 IacobIacob01
 * SPDX-License-Identifier: Apache-2.0
 */

package com.dot.gallery.core.ml

/**
 * [matches] are the category members with their stored similarity; [labelCount] is the usable labels
 * (embedding present, positives and negatives after the positive-wins rule); [probe] is true when the
 * feedback probe produced the members; [anchorK] is its admitted count.
 */
data class CategoryFeedbackResult(
    val matches: List<CategoryMatch>,
    val labelCount: Int,
    val probe: Boolean,
    val anchorK: Int,
)
