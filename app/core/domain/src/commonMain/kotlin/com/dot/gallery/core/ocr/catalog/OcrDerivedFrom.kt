/*
 * SPDX-FileCopyrightText: 2023-2026 IacobIacob01
 * SPDX-License-Identifier: Apache-2.0
 */

package com.dot.gallery.core.ocr.catalog

import kotlinx.serialization.Serializable

/**
 * The upstream file an artifact was made from, when the hosted file is a derivative (same graph, different
 * storage). [url] is the pinned Hugging Face URL of that file; [sizeBytes] and [sha256] are its bytes.
 */
@Serializable
data class OcrDerivedFrom(
    val url: String,
    val sizeBytes: Long,
    val sha256: String,
    val transform: String,
)
