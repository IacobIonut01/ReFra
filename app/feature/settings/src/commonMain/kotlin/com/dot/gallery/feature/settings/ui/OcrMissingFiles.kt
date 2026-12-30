/*
 * SPDX-FileCopyrightText: 2023-2026 IacobIacob01
 * SPDX-License-Identifier: Apache-2.0
 */

package com.dot.gallery.feature.settings.ui

import androidx.compose.runtime.Immutable
import com.dot.gallery.core.ocr.catalog.OcrModelRole

/** Packs that are partly on the device ([packIds], catalog order) and the files they still need, by role. */
@Immutable
data class OcrMissingFiles(
    val packIds: List<String>,
    val roles: List<OcrModelRole>,
)
