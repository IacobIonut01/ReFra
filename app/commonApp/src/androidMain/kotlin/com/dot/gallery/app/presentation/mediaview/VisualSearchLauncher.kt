/*
 * SPDX-FileCopyrightText: 2023-2026 IacobIacob01
 * SPDX-License-Identifier: Apache-2.0
 */

package com.dot.gallery.app.presentation.mediaview

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import androidx.core.content.FileProvider
import com.dot.gallery.core.decoder.MediaBitmapDecoder
import com.dot.gallery.core.decoder.format.ImageReencoder
import com.dot.gallery.core.decoder.format.ImageReencoderCodecs
import com.dot.gallery.domain.model.Media
import com.dot.gallery.data.entity.MediaMetadata
import com.dot.gallery.domain.model.Vault
import com.dot.gallery.app.presentation.frameextract.FrameDecoderSession
import com.dot.gallery.app.presentation.frameextract.FrameSourceKind
import com.dot.gallery.app.presentation.frameextract.FrameSourceSpec
import com.dot.gallery.core.presentation.util.resolveShareableUri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import kotlin.uuid.Uuid
import javax.inject.Inject
import com.dot.gallery.core.injection.Singleton
import com.dot.gallery.core.util.or
import java.util.UUID
import com.dot.gallery.data.data_source.KeychainHolder
import com.dot.gallery.app.presentation.frameextract.FrameSourceMaterializer
import com.dot.gallery.domain.util.isCloud
import com.dot.gallery.domain.util.isEncrypted
import com.dot.gallery.domain.util.isVideo
import com.dot.gallery.core.presentation.util.FileProviderShareDirs
import com.dot.gallery.core.presentation.util.createDecryptedTempFile
import com.dot.gallery.BuildConfig
import com.dot.gallery.feature.viewer.PreparedVisualSearchImage
import com.dot.gallery.feature.viewer.VisualSearchStage


/**
 * Turns the current viewer media into something a visual-search provider can consume and fires
 * the share intent at it.
 *
 * - Images pass through the regular share path (MediaStore URI passthrough / FileProvider / cloud
 *   download); exotic formats optionally detour through decode → re-encode to JPEG/PNG/WebP.
 * - Vault items materialize via the same decrypt-to-temp path as share.
 * - Videos contribute the frame at the current playback position, decoded through the frame
 *   picker's materialize → session pipeline.
 */
@Singleton
class VisualSearchLauncher @Inject constructor(
    private val context: Context,
    private val frameSourceMaterializer: FrameSourceMaterializer,
    private val keychainHolder: KeychainHolder,
) {

    suspend fun prepare(
        media: Media,
        metadata: MediaMetadata?,
        currentVault: Vault?,
        positionMs: Long?,
        convertTo: ImageReencoder.ImageWriteFormat?,
        onStage: (VisualSearchStage, Int?) -> Unit = { _, _ -> },
    ): PreparedVisualSearchImage = withContext(Dispatchers.IO) {
        sweepTempDir()
        when {
            media.isVideo -> prepareVideoFrame(media, metadata, currentVault, positionMs, onStage)

            convertTo != null -> {
                // Resolve a readable source first (decrypt for vault, download for cloud),
                // then decode → re-encode the exotic format.
                val sourceUri = resolveReadableSource(media, onStage)
                onStage(VisualSearchStage.CONVERTING, null)
                val bitmap = decodeForVisualSearch(sourceUri, media)
                    ?: throw IOException("Could not decode ${media.mimeType}")
                try {
                    val file = writeTempImage(bitmap, convertTo)
                    PreparedVisualSearchImage(fileProviderUri(file), convertTo.mimeType)
                } finally {
                    bitmap.recycle()
                }
            }

            else -> PreparedVisualSearchImage(
                uri = resolveReadableSource(media, onStage),
                mimeType = media.mimeType,
            )
        }
    }

    /** A URI the rest of the pipeline (or the provider itself) can open. */
    private suspend fun resolveReadableSource(
        media: Media,
        onStage: (VisualSearchStage, Int?) -> Unit,
    ): Uri = when {
        media.isEncrypted -> {
            onStage(VisualSearchStage.DECRYPTING, null)
            fileProviderUri(createDecryptedTempFile(media, keychainHolder, context.cacheDir))
        }

        media.isCloud -> {
            onStage(VisualSearchStage.DOWNLOADING, null)
            context.resolveShareableUri(media)
        }

        else -> context.resolveShareableUri(media)
    }

    private suspend fun prepareVideoFrame(
        media: Media,
        metadata: MediaMetadata?,
        currentVault: Vault?,
        positionMs: Long?,
        onStage: (VisualSearchStage, Int?) -> Unit,
    ): PreparedVisualSearchImage {
        val spec = FrameSourceSpec.from(
            media = media,
            metadata = metadata,
            currentVault = currentVault,
            initialPositionMs = positionMs,
        )
        val sourceStage = when (spec.sourceKind) {
            FrameSourceKind.CLOUD -> VisualSearchStage.DOWNLOADING
            FrameSourceKind.VAULT -> VisualSearchStage.DECRYPTING
            FrameSourceKind.LOCAL, FrameSourceKind.DOCUMENT -> VisualSearchStage.PREPARING
        }
        val prepared = frameSourceMaterializer.materialize(spec) { progress ->
            onStage(sourceStage, progress)
        }
        try {
            onStage(VisualSearchStage.EXTRACTING, null)
            val session = FrameDecoderSession(context, prepared.sourceUri, prepared.localFile)
            try {
                session.prepare()
                val identity = session.resolveInitial(preferredTimeUs = -1L, initialPositionMs = positionMs)
                val bitmap = session.decodeFullResolution(identity)
                try {
                    val file = writeTempImage(bitmap, ImageReencoder.ImageWriteFormat.JPEG)
                    return PreparedVisualSearchImage(fileProviderUri(file), "image/jpeg")
                } finally {
                    bitmap.recycle()
                }
            } finally {
                session.closeSafely()
            }
        } finally {
            prepared.deleteIfOwned()
        }
    }

    private fun decodeForVisualSearch(uri: Uri, media: Media): Bitmap? =
        MediaBitmapDecoder.decodeFullResolution(context, uri, media.mimeType, media.label, VISUAL_SEARCH_MAX_DIM)

    private fun writeTempImage(
        bitmap: Bitmap,
        format: ImageReencoder.ImageWriteFormat,
    ): File {
        val dir = tempDir()
        val file = File(dir, "vs_${Uuid.random()}.${format.fileExtension}")
        FileOutputStream(file).use { out ->
            ImageReencoderCodecs.writeToStream(bitmap, format, ENCODE_CONFIG, out)
        }
        return file
    }

    private fun fileProviderUri(file: File): Uri =
        FileProvider.getUriForFile(context, BuildConfig.CONTENT_AUTHORITY, file)

    private fun tempDir(): File =
        FileProviderShareDirs.cache(context, FileProviderShareDirs.VISUAL_SEARCH_DIRECTORY)

    /** Best-effort sweep of stale converted frames so the cache dir does not accumulate them. */
    private fun sweepTempDir(nowMs: Long = System.currentTimeMillis()) {
        val legacyDir = File(context.cacheDir, LEGACY_TEMP_DIR_NAME)
        legacyDir.listFiles()?.forEach { file ->
            if (file.isFile) file.delete()
        }
        legacyDir.delete()
        tempDir().listFiles()?.forEach { file ->
            if (nowMs - file.lastModified() > MAX_TEMP_AGE_MS) file.delete()
        }
    }

    companion object {
        private const val LEGACY_TEMP_DIR_NAME = "visual_search"
        private const val MAX_TEMP_AGE_MS = 24L * 60L * 60L * 1000L
        private const val VISUAL_SEARCH_MAX_DIM = 2048
        private val ENCODE_CONFIG = ImageReencoder.ReencodeConfig(lossyQuality = 95)
    }
}
