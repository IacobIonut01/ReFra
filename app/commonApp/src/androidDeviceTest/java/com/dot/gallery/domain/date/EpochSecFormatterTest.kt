package com.dot.gallery.domain.date

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import java.util.Locale
import kotlin.random.Random

/**
 * [EpochSecFormatter] (cached SimpleDateFormat) must produce the exact same
 * text as the per-row `getDate` path (android DateFormat) for the
 * [FULL_DATE_FORMAT] pattern across locales and DST boundaries.
 */
@RunWith(AndroidJUnit4::class)
class EpochSecFormatterTest {

    @Test
    fun matchesGetDateAcrossLocalesAndDst() {
        val locales = listOf(
            Locale.US, Locale.GERMANY, Locale.FRANCE, Locale.JAPAN,
            Locale("ru", "RU"), Locale("tr", "TR"),
            Locale("ar", "EG"), Locale("hi", "IN")
        )
        val timestamps = buildList {
            // ~500 timestamps spread over 1990-2030, including the days around
            // DST transitions in the device's zone.
            val random = Random(1519)
            repeat(500) {
                add(631_152_000L + random.nextLong(0L, 1_300_000_000L))
            }
            add(662_601_599L); add(662_601_600L); add(662_601_601L) // 1991-03-31
            add(683_139_599L); add(683_139_600L); add(683_139_601L) // 1991-09-29
            add(1_904_198_399L); add(1_904_198_400L); add(1_904_198_401L) // 2030-05-12
        }
        val previous = Locale.getDefault()
        try {
            for (locale in locales) {
                Locale.setDefault(locale)
                val fast = EpochSecFormatter(FULL_DATE_FORMAT)
                for (t in timestamps) {
                    assertEquals(
                        "locale=$locale t=$t",
                        t.getDate(FULL_DATE_FORMAT),
                        fast.format(t)
                    )
                }
            }
        } finally {
            Locale.setDefault(previous)
        }
    }
}
