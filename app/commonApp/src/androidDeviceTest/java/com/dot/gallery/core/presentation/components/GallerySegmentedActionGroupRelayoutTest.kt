/*
 * SPDX-FileCopyrightText: 2026 IacobIacob01
 * SPDX-License-Identifier: Apache-2.0
 */

package com.dot.gallery.core.presentation.components

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.LookaheadScope
import androidx.compose.ui.layout.approachLayout
import androidx.compose.ui.layout.layout
import androidx.compose.ui.node.RootForTest
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.ViewRootForTest
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertWidthIsEqualTo
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.MediumTest
import com.dot.gallery.ui.theme.GalleryTheme
import java.util.concurrent.atomic.AtomicReference
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Regression coverage for a child collapsing to zero width in the approach pass of a
 * LookaheadScope, where the group is relaid out before the child's remeasure. The app root is a
 * SharedTransitionLayout, so the group must place each child exactly once and then settle.
 */
@MediumTest
@RunWith(AndroidJUnit4::class)
class GallerySegmentedActionGroupRelayoutTest {

    @get:Rule
    val rule = createComposeRule()

    @Test
    fun childCollapsingDuringPlacementOnlyPassIsPlacedOnce() {
        var shift by mutableIntStateOf(0)
        var collapsed by mutableStateOf(false)
        val failure = AtomicReference<Throwable?>(null)
        var root: ViewRootForTest? = null

        rule.setContent {
            root = LocalView.current as ViewRootForTest
            GalleryTheme(ignoreUserPreference = true) {
                LookaheadScope {
                    GallerySegmentedActionGroup(
                        modifier = Modifier.layout { measurable, constraints ->
                            val placeable = measurable.measure(constraints)
                            layout(placeable.width, placeable.height) {
                                placeable.place(shift, 0)
                            }
                        },
                    ) {
                        Box(Modifier.size(48.dp))
                        Box(
                            Modifier
                                .testTag("collapsing")
                                .approachLayout(isMeasurementApproachInProgress = { true }) { measurable, _ ->
                                    val width = if (collapsed) 0 else lookaheadSize.width
                                    val placeable = measurable.measure(
                                        Constraints.fixed(width, lookaheadSize.height)
                                    )
                                    layout(placeable.width, placeable.height) {
                                        placeable.place(0, 0)
                                    }
                                }
                                .size(48.dp)
                        )
                    }
                }
            }
        }
        rule.waitForIdle()

        rule.runOnIdle {
            root!!.setUncaughtExceptionHandler(object : RootForTest.UncaughtExceptionHandler {
                override fun onUncaughtException(t: Throwable) {
                    failure.compareAndSet(null, t)
                }
            })
            shift = 1
            collapsed = true
            Snapshot.sendApplyNotifications()
            root!!.measureAndLayoutForTest()
        }
        failure.get()?.let { throw AssertionError("Segmented group failed to lay out after a child collapsed", it) }
        rule.waitForIdle()

        rule.onNodeWithTag(GallerySegmentedActionGroupTag).assertIsDisplayed()
        rule.onNodeWithTag("collapsing", useUnmergedTree = true).assertWidthIsEqualTo(0.dp)
    }
}
