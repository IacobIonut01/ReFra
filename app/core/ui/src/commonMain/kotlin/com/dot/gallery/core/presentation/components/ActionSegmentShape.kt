/*
 * SPDX-FileCopyrightText: 2026 IacobIacob01
 * SPDX-License-Identifier: Apache-2.0
 */

package com.dot.gallery.core.presentation.components

import androidx.compose.ui.geometry.Rect

/** One segment of a connected group: its rect and the radius of each corner, in pixels. */
data class ActionSegmentShape(
    val rect: Rect,
    val topLeft: Float,
    val topRight: Float,
    val bottomRight: Float,
    val bottomLeft: Float,
)
