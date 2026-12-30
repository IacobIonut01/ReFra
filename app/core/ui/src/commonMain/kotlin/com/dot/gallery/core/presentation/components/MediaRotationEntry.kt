/*
 * SPDX-FileCopyrightText: 2023-2026 IacobIacob01
 * SPDX-License-Identifier: Apache-2.0
 */

package com.dot.gallery.core.presentation.components

import androidx.compose.runtime.Immutable


/**
 * A cell's in-flight rotation. The rewritten file is re-keyed through
 * [com.dot.gallery.domain.model.MediaContentRevisions], which the viewer rotation also updates.
 */
@Immutable
data class MediaRotationEntry(val pending: PendingMediaRotation? = null)
