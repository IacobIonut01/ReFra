/*
 * SPDX-FileCopyrightText: 2026 IacobIacob01
 * SPDX-License-Identifier: Apache-2.0
 */

package com.dot.gallery.settings

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollToNode
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.MediumTest
import com.dot.gallery.app.presentation.util.PreviewHost
import com.dot.gallery.core.ui.settings.LocalSettingsStore
import com.dot.gallery.domain.settings.MapSettingsStore
import com.dot.gallery.feature.settings.ui.SettingsScreenActions
import com.dot.gallery.feature.settings.ui.SettingsScreenContent
import com.dot.gallery.feature.settings.ui.SettingsScreenState
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

private const val HELP_SUMMARY = "Tutorials, tips and what's new"
private const val DEVELOPER_SUMMARY = "Logs, diagnostics and bug reports"
private const val FOOTNOTE = "ReFra keeps your library on this phone"

/**
 * Opening the Developer screen turns developer mode on, so the settings hub offers the
 * Developer row only while developer mode is on. With the row always shown, disabling
 * developer mode never stuck: the next tap on the row turned it back on (#1581).
 */
@MediumTest
@RunWith(AndroidJUnit4::class)
class SettingsHubDeveloperRowTest {
    @get:Rule
    val rule = createComposeRule()

    private fun show(developerMode: Boolean) {
        rule.setContent {
            CompositionLocalProvider(LocalSettingsStore provides MapSettingsStore()) {
                PreviewHost {
                    SettingsScreenContent(
                        state = SettingsScreenState(
                            developerMode = developerMode,
                            bannerDismissed = false,
                            hasCloudProviders = false,
                        ),
                        actions = SettingsScreenActions(
                            onNavigate = {},
                            onDismissBanner = {},
                            onRestoreBanner = {},
                            onShowSupport = {},
                            onDeveloperUnlocked = {},
                        ),
                    )
                }
            }
        }
        // The footnote closes the list, so the last rows are composed once it is in view.
        rule.onAllNodes(hasScrollToNodeAction()).onFirst()
            .performScrollToNode(hasText(FOOTNOTE, substring = true))
    }

    @Test
    fun developerRowIsHiddenWhileDeveloperModeIsOff() {
        show(developerMode = false)

        rule.onNodeWithText(HELP_SUMMARY).assertIsDisplayed()
        rule.onNodeWithText(DEVELOPER_SUMMARY).assertDoesNotExist()
    }

    @Test
    fun developerRowShowsWhileDeveloperModeIsOn() {
        show(developerMode = true)

        rule.onNodeWithText(DEVELOPER_SUMMARY).assertIsDisplayed()
    }
}
