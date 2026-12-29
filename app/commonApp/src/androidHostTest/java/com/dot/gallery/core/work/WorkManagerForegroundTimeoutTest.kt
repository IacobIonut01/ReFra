/*
 * SPDX-FileCopyrightText: 2026 IacobIacob01
 * SPDX-License-Identifier: Apache-2.0
 */

package com.dot.gallery.core.work

import org.junit.Assert.assertNotNull
import org.junit.Test

/**
 * WorkManager must stop its foreground service when Android 15+ times out a dataSync or
 * mediaProcessing foreground service (issue 1611). Without Service.onTimeout(int, int) the
 * service is not stopped in time and the app crashes with ForegroundServiceDidNotStopInTimeException.
 */
class WorkManagerForegroundTimeoutTest {

    @Test
    fun systemForegroundServiceHandlesForegroundServiceTimeout() {
        val serviceClass = Class.forName("androidx.work.impl.foreground.SystemForegroundService")
        val onTimeout = serviceClass.getDeclaredMethod(
            "onTimeout",
            Int::class.javaPrimitiveType,
            Int::class.javaPrimitiveType,
        )
        assertNotNull(onTimeout)
    }
}
