/*
 * SPDX-FileCopyrightText: 2023-2026 IacobIacob01
 * SPDX-License-Identifier: Apache-2.0
 */

package com.dot.gallery.core.util

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.MediumTest
import androidx.test.platform.app.InstrumentationRegistry
import com.bumptech.glide.Glide
import com.bumptech.glide.load.DataSource
import com.bumptech.glide.load.engine.GlideException
import com.bumptech.glide.request.RequestListener
import com.bumptech.glide.request.target.Target
import com.dot.gallery.core.image.thumbnail.LocalThumbnailMotion
import com.dot.gallery.core.ui.settings.LocalSettingsStore
import com.dot.gallery.domain.settings.MapSettingsStore
import com.dot.gallery.ui.theme.GalleryTheme
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.Collections

/**
 * The cached-only thumbnail peek must draw what the grid's MOTION request already cached and nothing
 * else: a cell that was never loaded by the grid stays on the loading tint.
 */
@MediumTest
@RunWith(AndroidJUnit4::class)
class GlideCachedThumbnailTest {

    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private val context: Context = InstrumentationRegistry.getInstrumentation().targetContext
    private val run = System.nanoTime()
    private val seen = writeGreenJpeg("seen-$run.jpg")
    private val seenSig = "seen-$run"
    private val unseen = writeGreenJpeg("unseen-$run.jpg")
    private val unseenSig = "unseen-$run"

    private var showGrid by mutableStateOf(true)
    private var showCached by mutableStateOf(false)

    private fun writeGreenJpeg(name: String): Uri {
        val file = File(context.cacheDir, name)
        val bitmap = Bitmap.createBitmap(640, 480, Bitmap.Config.ARGB_8888)
        bitmap.eraseColor(0xFF00C853.toInt())
        file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.JPEG, 90, it) }
        bitmap.recycle()
        return Uri.fromFile(file)
    }

    private fun centerIsGreen(tag: String): Boolean {
        val map = rule.onNodeWithTag(tag).captureToImage().toPixelMap()
        val center = map[map.width / 2, map.height / 2]
        return center.green > 0.6f && center.red < 0.3f && center.blue < 0.45f
    }

    private fun setGridAndCachedContent() {
        rule.setContent {
            GalleryTheme(ignoreUserPreference = true) {
                CompositionLocalProvider(
                    LocalSettingsStore provides MapSettingsStore(),
                    LocalThumbnailMotion provides remember { mutableStateOf(true) },
                ) {
                    Column {
                        if (showGrid) {
                            GlideMediaImageRenderer.RenderImage(
                                modifier = Modifier.size(96.dp).testTag("grid"),
                                model = seen,
                                contentScale = ContentScale.Crop,
                                contentDescription = null,
                                signature = seenSig,
                            )
                        }
                        if (showCached) {
                            GlideMediaImageRenderer.RenderCachedImage(
                                modifier = Modifier.size(96.dp).testTag("cached"),
                                model = seen,
                                signature = seenSig,
                            )
                            GlideMediaImageRenderer.RenderCachedImage(
                                modifier = Modifier.size(96.dp).testTag("unseen"),
                                model = unseen,
                                signature = unseenSig,
                            )
                        }
                    }
                }
            }
        }
    }

    @Test
    fun cachedImageShowsThumbnailTheGridLoaded() {
        setGridAndCachedContent()
        rule.waitUntil(10_000) { centerIsGreen("grid") }

        rule.mainClock.autoAdvance = false
        rule.runOnUiThread { showCached = true }
        rule.mainClock.advanceTimeByFrame()
        assertTrue("a thumbnail in memory must be drawn in the cell's first frame", centerIsGreen("cached"))

        rule.mainClock.autoAdvance = true
        rule.mainClock.advanceTimeBy(500)
        Thread.sleep(500)
        rule.waitForIdle()
        assertFalse(
            "a cached-only request must not decode a thumbnail it never loaded",
            centerIsGreen("unseen")
        )
    }

    @Test
    fun cachedImageFallsBackToDiskCache() {
        setGridAndCachedContent()
        rule.waitUntil(10_000) { centerIsGreen("grid") }

        rule.runOnUiThread { showGrid = false }
        rule.waitForIdle()
        // Lets Glide finish writing the resource to its disk cache before the memory cache is dropped.
        Thread.sleep(500)
        rule.runOnUiThread { Glide.get(context).clearMemory() }

        rule.runOnUiThread { showCached = true }
        rule.mainClock.advanceTimeBy(500)
        rule.waitUntil(5_000) { centerIsGreen("cached") }
    }

    @Test
    fun cellLeavingBeforeDwellNeverReadsDisk() {
        setGridAndCachedContent()
        rule.waitUntil(10_000) { centerIsGreen("grid") }

        rule.runOnUiThread { showGrid = false }
        rule.waitForIdle()
        Thread.sleep(500)
        rule.runOnUiThread { Glide.get(context).clearMemory() }

        val loads = Collections.synchronizedList(mutableListOf<Pair<Any, DataSource>>())
        rule.runOnUiThread {
            Glide.with(rule.activity).addDefaultRequestListener(object : RequestListener<Any> {
                override fun onLoadFailed(e: GlideException?, model: Any?, target: Target<Any>, isFirstResource: Boolean) = false

                override fun onResourceReady(
                    resource: Any,
                    model: Any,
                    target: Target<Any>?,
                    dataSource: DataSource,
                    isFirstResource: Boolean,
                ): Boolean {
                    loads += model to dataSource
                    return false
                }
            })
        }

        rule.mainClock.autoAdvance = false
        rule.runOnUiThread { showCached = true }
        rule.mainClock.advanceTimeByFrame()
        assertFalse(centerIsGreen("cached"))

        rule.runOnUiThread { showCached = false }
        rule.mainClock.advanceTimeByFrame()
        rule.mainClock.autoAdvance = true
        Thread.sleep(500)
        rule.waitForIdle()
        assertFalse(
            "a cell gone before the dwell must not read the disk cache",
            loads.any { it.first == seen && it.second == DataSource.RESOURCE_DISK_CACHE }
        )

        rule.runOnUiThread { showCached = true }
        rule.mainClock.advanceTimeBy(500)
        rule.waitUntil(5_000) { centerIsGreen("cached") }
        assertTrue(
            "a cell that stays reads the disk cache",
            loads.any { it.first == seen && it.second == DataSource.RESOURCE_DISK_CACHE }
        )
    }
}
