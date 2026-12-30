package com.dot.gallery.domain.util

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import com.dot.gallery.domain.model.Media
import com.dot.gallery.domain.model.contentRevisionSuffix
import com.github.panpf.zoomimage.subsampling.ContentImageSource
import com.github.panpf.zoomimage.subsampling.ImageSource
import com.github.panpf.zoomimage.subsampling.SubsamplingImage
import io.ktor.util.reflect.instanceOf
import kotlinx.serialization.json.Json
import java.util.UUID
import com.dot.gallery.domain.util.getUri



fun <T : Media> T.asSubsamplingImage(context: Context): SubsamplingImage {
    val source = ContentImageSource(context, getUri())
    val revision = contentRevisionSuffix(id)
    return if (revision.isEmpty()) SubsamplingImage(imageSource = source)
    else SubsamplingImage(imageSource = RevisedImageSourceFactory(source, revision))
}

/**
 * Joins an in-place rewrite's revision to the tile cache key and the image identity, so a file
 * rotated losslessly (same URI, timestamp and size) never reuses tiles of the old orientation.
 * Region decoders still receive the plain [ContentImageSource].
 */
private data class RevisedImageSourceFactory(
    val source: ContentImageSource,
    val revision: String,
) : ImageSource.Factory {
    override val key: String get() = source.key + revision
    override suspend fun create(): ImageSource = source
}

fun <T : Media> T.compatibleBitmapFormat(): Bitmap.CompressFormat {
    return when (mimeType) {
        "image/jpeg" -> Bitmap.CompressFormat.JPEG
        "image/png" -> Bitmap.CompressFormat.PNG
        else -> Bitmap.CompressFormat.PNG
    }
}
