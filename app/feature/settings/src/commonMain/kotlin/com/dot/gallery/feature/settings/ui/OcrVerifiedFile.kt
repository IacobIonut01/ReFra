/*
 * SPDX-FileCopyrightText: 2023-2026 IacobIacob01
 * SPDX-License-Identifier: Apache-2.0
 */

package com.dot.gallery.feature.settings.ui

import androidx.compose.runtime.Immutable
import com.dot.gallery.core.ocr.catalog.OcrModelRole

/**
 * One picked file in the verification sheet. [role] is the model's role and [packIds] every pack whose
 * closure contains the model (a shared recognizer lists each pack that uses it); both are empty or null
 * for unknown files.
 */
@Immutable
data class OcrVerifiedFile(
    val name: String,
    val result: OcrVerifiedResult,
    val role: OcrModelRole? = null,
    val packIds: List<String> = emptyList(),
)
