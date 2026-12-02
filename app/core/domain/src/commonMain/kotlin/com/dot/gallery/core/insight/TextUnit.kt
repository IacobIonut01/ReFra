/*
 * SPDX-FileCopyrightText: 2023-2026 IacobIacob01
 * SPDX-License-Identifier: Apache-2.0
 */

package com.dot.gallery.core.insight

import androidx.compose.runtime.Immutable

/**
 * One selectable piece of a [TextInsight]: a word of [line], or the whole line when it has no words.
 * [start] and [end] are UTF-16 offsets into that line's text.
 */
@Immutable
data class TextUnit(
    val line: Int,
    val start: Int,
    val end: Int,
    val quad: ImageQuad,
)
