/*
 * SPDX-FileCopyrightText: 2023-2026 IacobIacob01
 * SPDX-License-Identifier: Apache-2.0
 */

package com.dot.gallery.core.presentation.components

/** One month tick on the rail: [segment] indexes the month starts, [offsetPx] is from the rail top. */
data class ScrollerTick(val segment: Int, val offsetPx: Float, val isYear: Boolean)
