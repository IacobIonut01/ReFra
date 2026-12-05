/*
 * SPDX-FileCopyrightText: 2026 IacobIacob01
 * SPDX-License-Identifier: Apache-2.0
 */

package com.dot.gallery.app.presentation.vault

import android.view.View
import androidx.activity.ComponentActivity
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imeAnimationTarget
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.test.assertHeightIsEqualTo
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.MediumTest
import com.dot.gallery.core.ui.settings.LocalSettingsStore
import com.dot.gallery.domain.settings.MapSettingsStore
import com.dot.gallery.feature.vault.domain.model.VaultAuthType
import com.dot.gallery.feature.vault.ui.components.VaultPasswordUnlockDialog
import com.dot.gallery.ui.theme.GalleryTheme
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Issue 1533: the PIN unlock page must keep every keypad row when a stale keyboard inset is
 * still reported after the keyboard closed, while the password page must still make room for
 * a real keyboard.
 */
@MediumTest
@RunWith(AndroidJUnit4::class)
class VaultPasswordUnlockDialogTest {

    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private lateinit var view: View
    private var probeIme = 0
    private var probeImeTarget = 0

    @Before
    fun edgeToEdge() {
        // Compose only reports keyboard insets once the window draws behind the system bars.
        rule.runOnUiThread { rule.activity.enableEdgeToEdge() }
    }

    @OptIn(ExperimentalLayoutApi::class)
    @Composable
    private fun ImeProbe() {
        val density = LocalDensity.current
        val ime = WindowInsets.ime.getBottom(density)
        val imeTarget = WindowInsets.imeAnimationTarget.getBottom(density)
        SideEffect {
            probeIme = ime
            probeImeTarget = imeTarget
        }
    }

    private fun showUnlock(type: VaultAuthType) {
        rule.setContent {
            view = LocalView.current
            CompositionLocalProvider(LocalSettingsStore provides MapSettingsStore()) {
                GalleryTheme(ignoreUserPreference = true) {
                    ImeProbe()
                    VaultPasswordUnlockDialog(
                        authType = type,
                        title = "Trips",
                        subtitle = "Body",
                        onDismiss = {},
                        onSubmit = {},
                    )
                }
            }
        }
    }

    @Test
    fun pinKeypadKeepsEveryRowWhileAStaleKeyboardInsetIsReported() {
        showUnlock(VaultAuthType.PIN)
        rule.waitForIdle()

        val px = (view.height * 0.45f).toInt()
        rule.runOnUiThread {
            ViewCompat.dispatchApplyWindowInsets(
                view,
                WindowInsetsCompat.Builder()
                    .setInsets(WindowInsetsCompat.Type.ime(), Insets.of(0, 0, 0, px))
                    .setVisible(WindowInsetsCompat.Type.ime(), true)
                    .build(),
            )
        }
        rule.waitUntil(10_000) { probeIme == px }
        rule.waitForIdle()

        for (key in listOf("1", "4", "7", "0")) {
            rule.onNodeWithText(key).assertIsDisplayed().assertHeightIsEqualTo(64.dp)
        }
        rule.onNodeWithContentDescription("Delete last digit")
            .assertIsDisplayed().assertHeightIsEqualTo(64.dp)
        rule.onNodeWithContentDescription("Confirm")
            .assertIsDisplayed().assertHeightIsEqualTo(64.dp)
    }

    @Test
    fun passwordEntryStillMakesRoomForTheKeyboard() {
        showUnlock(VaultAuthType.PASSWORD)
        rule.waitForIdle()

        rule.onNode(hasSetTextAction()).performClick()
        rule.waitUntil(10_000) { probeIme > 0 && probeIme == probeImeTarget }
        rule.waitForIdle()

        val imeHeight = with(rule.density) { probeIme.toDp() }
        val buttonBottom = rule.onNodeWithText("Unlock vault").getBoundsInRoot().bottom
        val rootBottom = rule.onRoot().getBoundsInRoot().bottom
        assertTrue(
            "submit button must stay above the keyboard",
            buttonBottom <= rootBottom - imeHeight + 0.5.dp,
        )
    }
}
