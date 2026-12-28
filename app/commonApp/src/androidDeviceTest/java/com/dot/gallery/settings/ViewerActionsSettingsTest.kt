/*
 * SPDX-FileCopyrightText: 2026 IacobIacob01
 * SPDX-License-Identifier: Apache-2.0
 */

package com.dot.gallery.settings

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.MediumTest
import com.dot.gallery.app.presentation.util.PreviewHost
import com.dot.gallery.core.ui.mediaview.ViewerActionBarConfig
import com.dot.gallery.core.ui.mediaview.ViewerQuickAction
import com.dot.gallery.core.ui.mediaview.viewerActionBarConfigKey
import com.dot.gallery.core.ui.settings.LocalSettingsStore
import com.dot.gallery.domain.settings.MapSettingsStore
import com.dot.gallery.domain.settings.PrefKey
import com.dot.gallery.domain.settings.SettingsStore
import com.dot.gallery.feature.settings.ui.SettingsViewerActionsContent
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

private const val WRITE_DELAY_MS = 500L
private const val SWIPE_STEPS = 30

/**
 * A [SettingsStore] whose writes take [WRITE_DELAY_MS] to land. It stands in for
 * DataStore's write latency, so the swiped row settles fully dismissed before the
 * config change removes it, as on a device. With an instant store the row would
 * leave mid-drag and the bug would not reproduce.
 */
private class DelayedWriteSettingsStore : SettingsStore {

    private val backing = MapSettingsStore()

    fun seed(vararg pairs: Pair<PrefKey<*>, *>) = backing.seed(*pairs)

    override fun <T> observe(key: PrefKey<T>): Flow<T> = backing.observe(key)

    override suspend fun <T> put(key: PrefKey<T>, value: T) {
        delay(WRITE_DELAY_MS)
        backing.put(key, value)
    }

    override suspend fun snapshot(): Map<String, String> = backing.snapshot()
}

/**
 * The viewer quick-actions editor: a row swiped away must be addable again in the
 * same visit. The settings module keeps its string resources internal, so rows are
 * matched by their English labels.
 */
@MediumTest
@RunWith(AndroidJUnit4::class)
class ViewerActionsSettingsTest {

    @get:Rule
    val rule = createComposeRule()

    private val store = DelayedWriteSettingsStore()

    private fun show() {
        store.seed(
            viewerActionBarConfigKey to ViewerActionBarConfig(
                actions = listOf(ViewerQuickAction.SHARE, ViewerQuickAction.TRASH),
            ),
        )
        rule.setContent {
            CompositionLocalProvider(LocalSettingsStore provides store) {
                PreviewHost { SettingsViewerActionsContent() }
            }
        }
    }

    private fun storedActions(): List<ViewerQuickAction> =
        runBlocking { store.observe(viewerActionBarConfigKey).first() }.actions

    @Test
    fun swipedAwayActionCanBeAddedBack() {
        show()

        val share = rule.onNodeWithText("Share").fetchSemanticsNode().boundsInRoot
        rule.onRoot().performTouchInput {
            val startX = width * 0.9f
            val endX = width * 0.05f
            down(Offset(startX, share.center.y))
            repeat(SWIPE_STEPS) { step ->
                val x = startX + (endX - startX) * (step + 1) / SWIPE_STEPS
                moveTo(Offset(x, share.center.y))
            }
            up()
        }
        rule.waitUntil { storedActions() == listOf(ViewerQuickAction.TRASH) }

        rule.onNodeWithText("Add action").performScrollTo().performClick()
        rule.waitForIdle()
        rule.onNodeWithText("Share").performClick()
        rule.waitUntil { ViewerQuickAction.SHARE in storedActions() }

        rule.mainClock.autoAdvance = false
        rule.mainClock.advanceTimeBy(WRITE_DELAY_MS * 4)
        rule.waitForIdle()

        assertEquals(listOf(ViewerQuickAction.TRASH, ViewerQuickAction.SHARE), storedActions())
        rule.onNodeWithText("Share").assertIsDisplayed()
    }
}
