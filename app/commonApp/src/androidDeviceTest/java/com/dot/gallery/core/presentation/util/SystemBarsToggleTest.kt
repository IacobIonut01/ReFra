/*
 * SPDX-FileCopyrightText: 2026 IacobIacob01
 * SPDX-License-Identifier: Apache-2.0
 */

package com.dot.gallery.core.presentation.util

import android.os.Build
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.Lifecycle
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.MediumTest
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The system cancels a hide's controlled animation that is not ready yet when another hide
 * starts, or when the window goes away. Hiding again from inside that cancellation made
 * InsetsController throw "Cannot start a new insets animation ... while an existing ... is
 * being cancelled" and crashed the viewer.
 */
@MediumTest
@RunWith(AndroidJUnit4::class)
class SystemBarsToggleTest {

    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun cancellingAPendingHideDoesNotThrow() {
        assumeTrue(Build.VERSION.SDK_INT >= Build.VERSION_CODES.R)
        rule.setContent { Box(Modifier.fillMaxSize()) }
        rule.waitUntil(TIMEOUT) { rule.runOnUiThread { rule.activity.hasWindowFocus() } }
        val window = rule.activity.window
        rule.runOnUiThread {
            val controller = WindowCompat.getInsetsController(window, window.decorView)
            controller.toggleSystemBars(show = false)
            controller.toggleSystemBars(show = false)
        }
        rule.waitUntil(TIMEOUT) {
            rule.runOnUiThread {
                ViewCompat.getRootWindowInsets(window.decorView)
                    ?.isVisible(WindowInsetsCompat.Type.statusBars()) == false
            }
        }
        rule.activityRule.scenario.moveToState(Lifecycle.State.DESTROYED)
        InstrumentationRegistry.getInstrumentation().waitForIdleSync()
    }

    private companion object {
        const val TIMEOUT = 5_000L
    }
}
