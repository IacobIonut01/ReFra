package com.dot.gallery.editor.ui

import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlin.test.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class PlatformSliderDeviceTest {

    @get:Rule
    val rule = createComposeRule()

    @Test
    fun workbenchSliderTakesProgress() {
        var value by mutableStateOf(0f)
        rule.setContent {
            WorkbenchSlider(
                value = value,
                onValueChange = { value = it },
                onValueChangeFinished = {},
                interactionSource = remember { MutableInteractionSource() },
                modifier = Modifier.testTag("workbench.slider"),
                valueRange = 0f..100f
            )
        }
        rule.onNodeWithTag("workbench.slider").performSemanticsAction(
            SemanticsActions.SetProgress
        ) { setProgress -> setProgress(65f) }
        rule.waitForIdle()
        assertEquals(65f, value)
    }

    @Test
    fun slotRangeSliderTrackFollowsValue() {
        var range by mutableStateOf(0.2f..0.4f)
        var tracked = 0f to 0f
        rule.setContent {
            SlotRangeSlider(
                value = range,
                onValueChange = { range = it },
                onValueChangeFinished = {},
                valueRange = 0f..1f,
                enabled = true,
                startInteractionSource = remember { MutableInteractionSource() },
                endInteractionSource = remember { MutableInteractionSource() },
                startThumb = { Box(Modifier.size(10.dp)) },
                endThumb = { Box(Modifier.size(10.dp)) },
                track = { start, end ->
                    tracked = start to end
                    Box(Modifier.fillMaxWidth().height(4.dp))
                }
            )
        }
        rule.waitForIdle()
        assertEquals(0.2f to 0.4f, tracked)

        rule.runOnIdle { range = 0.6f..0.9f }
        rule.waitForIdle()
        assertEquals(0.6f to 0.9f, tracked)
    }
}
