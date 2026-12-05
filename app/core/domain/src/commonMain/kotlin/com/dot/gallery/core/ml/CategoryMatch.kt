/*
 * SPDX-FileCopyrightText: 2023-2026 IacobIacob01
 * SPDX-License-Identifier: Apache-2.0
 */

package com.dot.gallery.core.ml

/** One image admitted to a category, with the score stored as its similarity. */
data class CategoryMatch(val mediaId: Long, val similarityScore: Float)
