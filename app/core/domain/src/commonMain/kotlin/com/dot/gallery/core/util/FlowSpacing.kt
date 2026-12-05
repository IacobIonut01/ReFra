/*
 * SPDX-FileCopyrightText: 2023-2026 IacobIacob01
 * SPDX-License-Identifier: Apache-2.0
 */

package com.dot.gallery.core.util

import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.transform

/**
 * Emits the first value immediately, then at most one value per
 * [periodMillis]. Relies on a conflating upstream (Room invalidation,
 * StateFlow) so values produced during the delay collapse into the latest
 * one, which is delivered when the next period starts.
 */
fun <T> Flow<T>.spacedBy(periodMillis: Long): Flow<T> = transform {
    emit(it)
    delay(periodMillis)
}
