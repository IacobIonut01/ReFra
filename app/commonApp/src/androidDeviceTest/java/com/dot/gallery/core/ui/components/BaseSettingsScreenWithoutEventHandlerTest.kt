/*
 * SPDX-FileCopyrightText: 2026 IacobIacob01
 * SPDX-License-Identifier: Apache-2.0
 */

package com.dot.gallery.core.ui.components

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.MediumTest
import com.dot.gallery.core.SettingsEntity
import com.dot.gallery.core.ui.settings.LocalSettingsStore
import com.dot.gallery.domain.settings.MapSettingsStore
import com.dot.gallery.domain.settings.SettingsKeys
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The photo and video editors render their settings pages with [BaseSettingsScreen] in their own
 * activities, where no `LocalEventHandler` is provided. Opening those pages crashed with
 * "No EventHandler provided" while the back button read the handler even with an explicit
 * `onBack` (#1573).
 */
@MediumTest
@RunWith(AndroidJUnit4::class)
class BaseSettingsScreenWithoutEventHandlerTest {
    @get:Rule
    val rule = createComposeRule()

    @Test
    fun settingsPageWithOwnBackRendersAndNavigatesBackWithoutAnEventHandler() {
        var backs = 0
        val store = MapSettingsStore().apply { seed(SettingsKeys.allowBlur to false) }
        val rows = mutableStateListOf<SettingsEntity>(
            SettingsEntity.Header(title = "Timeline"),
            SettingsEntity.Preference(title = "Format", rightText = "H.264 · MP4"),
        )
        rule.setContent {
            CompositionLocalProvider(LocalSettingsStore provides store) {
                PreviewHost(darkTheme = true) {
                    BaseSettingsScreen(
                        title = "Video editor",
                        settingsList = rows,
                        onBack = { backs++ },
                    )
                }
            }
        }

        rule.onNodeWithText("Format").assertIsDisplayed()
        rule.onNodeWithContentDescription("Back").performClick()
        rule.waitForIdle()

        assertEquals(1, backs)
    }
}
