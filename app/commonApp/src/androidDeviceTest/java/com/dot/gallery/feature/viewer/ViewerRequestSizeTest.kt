/*
 * SPDX-FileCopyrightText: 2023-2026 IacobIacob01
 * SPDX-License-Identifier: Apache-2.0
 */

package com.dot.gallery.feature.viewer

import android.graphics.Bitmap
import android.graphics.Color
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.MediumTest
import com.github.panpf.sketch.AsyncImageState
import com.github.panpf.sketch.PainterState
import com.github.panpf.sketch.Sketch
import com.github.panpf.sketch.rememberAsyncImagePainter
import com.github.panpf.sketch.rememberAsyncImageState
import com.github.panpf.sketch.request.ImageRequest
import com.github.panpf.sketch.request.ImageResult
import com.github.panpf.sketch.request.LoadState
import com.github.panpf.sketch.resize.Precision
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList

/**
 * Sketch sizes a request from the first draw of its painter, so a painter that is only drawn after
 * it loads never starts. The viewer's full painter carries an explicit window size instead, and
 * stays in Success while a new size reloads, so the page keeps its full image on screen.
 */
@RunWith(AndroidJUnit4::class)
@MediumTest
class ViewerRequestSizeTest {

    @get:Rule
    val rule = createComposeRule()

    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val sketch by lazy { Sketch.Builder(context).build() }

    private lateinit var state: AsyncImageState
    private val states = CopyOnWriteArrayList<PainterState>()
    private val size = mutableStateOf<IntSize?>(null)

    private fun jpegUri(): String {
        val file = File(context.cacheDir, "viewer-request-size.jpg")
        val bitmap = Bitmap.createBitmap(800, 600, Bitmap.Config.ARGB_8888)
        bitmap.eraseColor(Color.rgb(40, 120, 200))
        file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.JPEG, 90, it) }
        bitmap.recycle()
        return "file://${file.absolutePath}"
    }

    private fun brokenJpegUri(): String {
        val file = File(context.cacheDir, "viewer-request-size-broken.jpg")
        file.writeBytes(ByteArray(65_536).also { java.util.Random(42).nextBytes(it) })
        return "file://${file.absolutePath}"
    }

    private fun setContentWithUndrawnPainter(uri: String = jpegUri()) {
        rule.setContent {
            val imageState = rememberAsyncImageState()
            state = imageState
            imageState.onPainterState = { states += it }
            val request = remember(size.value) {
                ImageRequest(context, uri) {
                    size.value?.let { resize(it.width, it.height, precision = Precision.LESS_PIXELS) }
                }
            }
            // The painter is hosted but never drawn, like the viewer's full painter before it loads.
            rememberAsyncImagePainter(
                request = request,
                sketch = sketch,
                state = imageState,
            )
        }
    }

    private fun AsyncImageState.resultWidth(): Int? =
        (result as? ImageResult.Success)?.image?.width

    @Test
    fun undrawnPainterLoadsWithExplicitSize() {
        size.value = IntSize(1080, 2400)
        setContentWithUndrawnPainter()
        rule.waitUntil(timeoutMillis = 5_000) { state.painterState is PainterState.Success }
        val image = (state.result as ImageResult.Success).image
        assertTrue(image.width == 800 && image.height == 600)
    }

    @Test
    fun brokenImageReportsLoadStateErrorWithoutPainterError() {
        size.value = IntSize(1080, 2400)
        setContentWithUndrawnPainter(uri = brokenJpegUri())
        rule.waitUntil(timeoutMillis = 5_000) { state.loadState is LoadState.Error }
        assertFalse(state.painterState is PainterState.Error)
    }

    @Test
    fun undrawnPainterDoesNotLoadWithoutSize() {
        setContentWithUndrawnPainter()
        Thread.sleep(1_000)
        rule.waitForIdle()
        assertFalse(state.painterState is PainterState.Success)
    }

    @Test
    fun newSizeReloadsWithoutLeavingSuccess() {
        size.value = IntSize(400, 300)
        setContentWithUndrawnPainter()
        rule.waitUntil(timeoutMillis = 5_000) {
            state.painterState is PainterState.Success && state.resultWidth() == 400
        }

        size.value = IntSize(1080, 2400)
        rule.waitUntil(timeoutMillis = 5_000) {
            state.painterState is PainterState.Success && state.resultWidth() == 800
        }

        // Without a placeholder Sketch never reports Loading for the new size, so the viewer's
        // isFullImageLoaded stays true and the page keeps its full image while it reloads.
        val firstSuccess = states.indexOfFirst { it is PainterState.Success }
        val afterFirst = states.drop(firstSuccess)
        assertTrue(
            "painter states after the first success: $afterFirst",
            afterFirst.all { it is PainterState.Success },
        )
        assertTrue(afterFirst.size >= 2)
    }
}
