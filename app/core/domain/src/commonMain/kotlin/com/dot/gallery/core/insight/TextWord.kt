/*
 * SPDX-FileCopyrightText: 2023-2026 IacobIacob01
 * SPDX-License-Identifier: Apache-2.0
 */

package com.dot.gallery.core.insight

import androidx.compose.runtime.Immutable

/** One word of a [TextLine]: its text, its UTF-16 range in the line's text, and where it is in the photo. */
@Immutable
data class TextWord(
    val text: String,
    val start: Int,
    val end: Int,
    val quad: ImageQuad,
)
