/*
 * SPDX-FileCopyrightText: 2023-2026 IacobIacob01
 * SPDX-License-Identifier: Apache-2.0
 */

package com.dot.gallery.core.decoder

import android.content.ContentValues
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import android.provider.MediaStore
import androidx.exifinterface.media.ExifInterface
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.awxkee.jxlcoder.JxlChannelsConfiguration
import com.awxkee.jxlcoder.JxlCoder
import com.awxkee.jxlcoder.JxlCompressionOption
import com.awxkee.jxlcoder.JxlDecodingSpeed
import com.awxkee.jxlcoder.JxlEffort
import com.dot.gallery.core.smart.SmartThumbnailLoader
import com.dot.gallery.domain.model.UriMedia
import java.io.File
import java.util.UUID
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Shared background decode: the Sketch entry point and the full-resolution entry point must both
 * produce a bitmap for a JPEG XL, and honour EXIF orientation for the full-resolution path.
 */
@RunWith(AndroidJUnit4::class)
class MediaBitmapDecoderTest {

    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private val resolver get() = context.contentResolver
    private val files = mutableListOf<File>()
    private val insertedUris = mutableListOf<Uri>()

    private val jxlPayload: ByteArray by lazy {
        val width = 1600
        val height = 1000
        val pixels = IntArray(width * height) { i ->
            val x = i % width
            val y = i / width
            (0xFF shl 24) or ((x * 255 / (width - 1)) shl 16) or ((y * 255 / (height - 1)) shl 8) or ((x + y) and 0xFF)
        }
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        bitmap.setPixels(pixels, 0, width, 0, 0, width, height)
        try {
            JxlCoder.encode(
                bitmap,
                JxlChannelsConfiguration.RGBA,
                JxlCompressionOption.LOSSY,
                JxlEffort.FALCON,
                90,
                JxlDecodingSpeed.SLOWEST
            )
        } finally {
            bitmap.recycle()
        }
    }

    @After
    fun tearDown() {
        insertedUris.forEach { uri -> runCatching { resolver.delete(uri, null, null) } }
        files.forEach { it.delete() }
    }

    private fun writeJxlFile(): File {
        val file = File(context.cacheDir, "decoder_test_${UUID.randomUUID()}.jxl")
        file.writeBytes(jxlPayload)
        files += file
        return file
    }

    private fun insertClassifiedJxl(displayName: String): Uri? = runCatching {
        val collection = MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, displayName)
            put(MediaStore.Images.Media.MIME_TYPE, "image/jxl")
            put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/ReFraDecoderTest")
            put(MediaStore.Images.Media.IS_PENDING, 1)
        }
        val uri = resolver.insert(collection, values) ?: return@runCatching null
        insertedUris += uri
        resolver.openOutputStream(uri)?.use { it.write(jxlPayload) }
        resolver.update(
            uri,
            ContentValues().apply { put(MediaStore.Images.Media.IS_PENDING, 0) },
            null,
            null
        )
        uri
    }.getOrNull()

    private fun writeOrientedJpeg(): File {
        val file = File(context.cacheDir, "decoder_test_${UUID.randomUUID()}.jpg")
        files += file
        val bitmap = Bitmap.createBitmap(40, 20, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.RED) }
        try {
            file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.JPEG, 95, it) }
        } finally {
            bitmap.recycle()
        }
        ExifInterface(file.absolutePath).apply {
            setAttribute(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_ROTATE_90.toString())
            saveAttributes()
        }
        return file
    }

    private fun uriMedia(uri: Uri, label: String, mimeType: String) = UriMedia(
        id = 1L,
        label = label,
        uri = uri,
        path = uri.path.orEmpty(),
        relativePath = "Pictures/ReFraDecoderTest",
        albumID = -99L,
        albumLabel = "",
        timestamp = System.currentTimeMillis() / 1000,
        fullDate = "",
        mimeType = mimeType,
        favorite = 0,
        trashed = 0,
        size = jxlPayload.size.toLong(),
    )

    @Test
    fun decodeJxlFileUriWithRealMimeStaysWithinBound() = runBlocking {
        val file = writeJxlFile()

        val bitmap = MediaBitmapDecoder.decode(context, Uri.fromFile(file).toString(), "image/jxl", 768)

        assertNotNull(bitmap)
        assertTrue(maxOf(bitmap!!.width, bitmap.height) <= 768)
        assertEquals(1.6, bitmap.width.toDouble() / bitmap.height, 0.02)
        assertEquals(Bitmap.Config.ARGB_8888, bitmap.config)
    }

    @Test
    fun decodeMediaStoreJxlWithoutMimeResolvesFromResolver() = runBlocking {
        val uri = insertClassifiedJxl("decoder_classified.jxl")
        assumeTrue("MediaStore rejected the JXL insert on this platform", uri != null)

        val bitmap = MediaBitmapDecoder.decode(context, uri!!.toString(), null, 768)

        assertNotNull(bitmap)
        assertTrue(maxOf(bitmap!!.width, bitmap.height) <= 768)
    }

    @Test
    fun smartThumbnailLoaderDecodesMediaStoreJxl() = runBlocking {
        val uri = insertClassifiedJxl("decoder_smart.jxl")
        assumeTrue("MediaStore rejected the JXL insert on this platform", uri != null)

        val bitmap = SmartThumbnailLoader(context).load(uriMedia(uri!!, "decoder_smart.jxl", "image/jxl"), 768)

        assertNotNull(bitmap)
        assertTrue(maxOf(bitmap!!.width, bitmap.height) <= 768)
    }

    @Test
    fun decodeFullResolutionJxlKeepsIntrinsicSize() {
        val file = writeJxlFile()

        val bitmap = MediaBitmapDecoder.decodeFullResolution(context, Uri.fromFile(file), "image/jxl")

        assertNotNull(bitmap)
        assertEquals(1600, bitmap!!.width)
        assertEquals(1000, bitmap.height)
    }

    @Test
    fun decodeFullResolutionAppliesExifOrientation() {
        val file = writeOrientedJpeg()

        val bitmap = MediaBitmapDecoder.decodeFullResolution(context, Uri.fromFile(file), "image/jpeg")

        assertNotNull(bitmap)
        assertEquals(20, bitmap!!.width)
        assertEquals(40, bitmap.height)
    }
}
