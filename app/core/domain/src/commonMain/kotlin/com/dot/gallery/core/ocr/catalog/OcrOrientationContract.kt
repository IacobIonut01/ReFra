/*
 * SPDX-FileCopyrightText: 2023-2026 IacobIacob01
 * SPDX-License-Identifier: Apache-2.0
 */

package com.dot.gallery.core.ocr.catalog

import kotlinx.serialization.Serializable

/**
 * A text-line orientation classifier: [labels] in output order, the index of the 180° label, and the
 * probability a crop must reach to be turned.
 */
@Serializable
data class OcrOrientationContract(val labels: List<String>, val flipLabelIndex: Int, val threshold: Double)
