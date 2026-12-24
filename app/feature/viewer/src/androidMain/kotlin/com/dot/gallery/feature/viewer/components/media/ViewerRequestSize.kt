/*
 * SPDX-FileCopyrightText: 2023-2026 IacobIacob01
 * SPDX-License-Identifier: Apache-2.0
 */

package com.dot.gallery.feature.viewer.components.media

import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import com.github.panpf.sketch.AsyncImageState

/**
 * Feeds a Sketch [AsyncImageState] its request size from layout. Sketch otherwise takes the size from
 * the first draw of its painter, so a painter that is only drawn after it loads never starts.
 */
fun Modifier.requestSizeFrom(state: AsyncImageState): Modifier =
    onSizeChanged { state.setSizeWithLeast(it) }
