/*
 * SPDX-FileCopyrightText: 2023-2026 IacobIacob01
 * SPDX-License-Identifier: Apache-2.0
 */

package com.dot.gallery.domain.date

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Per-mapping-pass epoch-seconds formatter: one [SimpleDateFormat] instance
 * (default locale and time zone) with a reused [Date], producing the same
 * text as `Long.getDate` ([formatEpochSec]) for patterns without zone-offset
 * letters. `android.text.format.DateFormat` re-derives locale and calendar
 * state per call and measured ~7x slower on a 30k-row timeline scan.
 *
 * NOT thread-safe — create one instance per mapping pass.
 */
class EpochSecFormatter(pattern: String) {

    init {
        require(pattern.none { it == 'X' || it == 'x' }) {
            "Zone-offset patterns must go through formatEpochSec"
        }
    }

    private val format = SimpleDateFormat(pattern, Locale.getDefault())
    private val date = Date()

    fun format(epochSec: Long): String {
        date.time = epochSec * 1000L
        return format.format(date)
    }
}
