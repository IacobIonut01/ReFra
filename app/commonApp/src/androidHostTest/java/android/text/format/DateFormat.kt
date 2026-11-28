/*
 * SPDX-FileCopyrightText: 2026 IacobIacob01
 * SPDX-License-Identifier: Apache-2.0
 */

package android.text.format

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Minimal host-JVM DateFormat implementation for pure date-formatting unit tests. */
class DateFormat {
    companion object {
        @JvmStatic
        fun format(inFormat: CharSequence?, inTimeInMillis: Long): CharSequence =
            SimpleDateFormat(inFormat?.toString().orEmpty(), Locale.getDefault()).format(Date(inTimeInMillis))

        @JvmStatic
        fun getBestDateTimePattern(locale: Locale?, skeleton: String?): String = skeleton.orEmpty()
    }
}
