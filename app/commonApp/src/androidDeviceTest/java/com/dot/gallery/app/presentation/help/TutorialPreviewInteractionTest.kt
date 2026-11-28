/*
 * SPDX-FileCopyrightText: 2026 IacobIacob01
 * SPDX-License-Identifier: Apache-2.0
 */

package com.dot.gallery.app.presentation.help

import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.MediumTest
import com.dot.gallery.app.presentation.util.PreviewHost
import com.dot.gallery.feature.help.ui.LocalReduceMotion
import com.dot.gallery.feature.help.ui.TutorialDetailContent
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Regression coverage for issue #1512: tutorial previews are live screens over mock media,
 * so touches inside the preview must never reach their interactive controls.
 */
@MediumTest
@RunWith(AndroidJUnit4::class)
class TutorialPreviewInteractionTest {

    @get:Rule
    val rule = createComposeRule()

    private val clicks = AtomicInteger(0)
    private val firstPreviewKey = AtomicReference<Any?>()
    private val firstPreviewBounds = AtomicReference<Rect?>()

    @Test
    fun touchesInsidePreviewDoNotReachInteractiveContent() {
        clicks.set(0)
        firstPreviewKey.set(null)
        firstPreviewBounds.set(null)

        rule.setContent {
            CompositionLocalProvider(LocalReduceMotion provides true) {
                PreviewHost {
                    TutorialDetailContent(
                        tipId = "albums_sections",
                        onNavigate = {},
                        preview = {
                            val instanceKey = remember { Any() }
                            Box(
                                Modifier
                                    .fillMaxWidth()
                                    .height(300.dp)
                                    .onGloballyPositioned { coordinates ->
                                        if (firstPreviewKey.compareAndSet(null, instanceKey) ||
                                            firstPreviewKey.get() === instanceKey
                                        ) {
                                            firstPreviewBounds.set(coordinates.boundsInRoot())
                                        }
                                    }
                                    .pointerInput(Unit) {
                                        detectTapGestures { clicks.incrementAndGet() }
                                    }
                                    .testTag(PreviewTargetTag)
                            )
                        },
                    )
                }
            }
        }
        rule.waitForIdle()

        val bounds = firstPreviewBounds.get()
        assertNotNull("preview was not laid out", bounds)
        rule.onRoot().performTouchInput {
            click(position = Offset(bounds!!.center.x, bounds.center.y))
        }
        rule.waitForIdle()

        assertEquals(0, clicks.get())
        assertEquals(
            "preview semantics must stay hidden",
            0,
            rule.onAllNodesWithTag(PreviewTargetTag)
                .fetchSemanticsNodes().size,
        )
    }

    private companion object {
        const val PreviewTargetTag = "preview-target"
    }
}
