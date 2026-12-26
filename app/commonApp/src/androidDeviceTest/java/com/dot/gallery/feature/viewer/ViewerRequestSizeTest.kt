/*
 * SPDX-FileCopyrightText: 2023-2026 IacobIacob01
 * SPDX-License-Identifier: Apache-2.0
 */

package com.dot.gallery.feature.viewer

import android.graphics.Bitmap
import android.graphics.Color
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.MediumTest
import com.dot.gallery.feature.viewer.components.media.requestSizeFrom
import com.github.panpf.sketch.AsyncImageState
import com.github.panpf.sketch.PainterState
import com.github.panpf.sketch.Sketch
import com.github.panpf.sketch.rememberAsyncImagePainter
import com.github.panpf.sketch.rememberAsyncImageState
import com.github.panpf.sketch.request.ImageRequest
import com.github.panpf.sketch.request.LoadState
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * Sketch sizes a request from the first draw of its painter, so a painter that is only drawn after
 * it loads never starts. [requestSizeFrom] feeds the size from layout instead.
 */
@RunWith(AndroidJUnit4::class)
@MediumTest
class ViewerRequestSizeTest {

    @get:Rule
    val rule = createComposeRule()

    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val sketch by lazy { Sketch.Builder(context).build() }

    private lateinit var state: AsyncImageState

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

    private fun setContentWithUndrawnPainter(sizeFromLayout: Boolean, uri: String = jpegUri()) {
        rule.setContent {
            val imageState = rememberAsyncImageState()
            state = imageState
            // The painter is hosted but never drawn, like the viewer's full painter before it loads.
            rememberAsyncImagePainter(
                request = ImageRequest(context, uri),
                sketch = sketch,
                state = imageState,
            )
            Box(
                Modifier
                    .fillMaxSize()
                    .then(if (sizeFromLayout) Modifier.requestSizeFrom(imageState) else Modifier)
            )
        }
    }

    @Test
    fun undrawnPainterLoadsWhenSizedFromLayout() {
        setContentWithUndrawnPainter(sizeFromLayout = true)
        rule.waitUntil(timeoutMillis = 5_000) { state.painterState is PainterState.Success }
        assertTrue(state.painterState is PainterState.Success)
    }

    @Test
    fun brokenImageReportsLoadStateErrorWithoutPainterError() {
        setContentWithUndrawnPainter(sizeFromLayout = true, uri = brokenJpegUri())
        rule.waitUntil(timeoutMillis = 5_000) { state.loadState is LoadState.Error }
        assertFalse(state.painterState is PainterState.Error)
    }

    @Test
    fun undrawnPainterDoesNotLoadWithoutLayoutSize() {
        setContentWithUndrawnPainter(sizeFromLayout = false)
        Thread.sleep(1_000)
        rule.waitForIdle()
        assertFalse(state.painterState is PainterState.Success)
    }
}
