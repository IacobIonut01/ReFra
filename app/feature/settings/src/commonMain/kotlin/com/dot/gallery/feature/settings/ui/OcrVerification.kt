/*
 * SPDX-FileCopyrightText: 2023-2026 IacobIacob01
 * SPDX-License-Identifier: Apache-2.0
 */

package com.dot.gallery.feature.settings.ui

import androidx.compose.runtime.Immutable

/**
 * The result of Add model files: every picked file, the packs that became ready, and the packs the
 * added files belong to that still need other files.
 */
@Immutable
data class OcrVerification(
    val files: List<OcrVerifiedFile>,
    val readyPackIds: List<String>,
    val stillNeeded: List<OcrMissingFiles> = emptyList(),
)
