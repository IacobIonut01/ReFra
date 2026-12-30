package com.dot.gallery.core.decoder.glide

import android.content.Context
import android.graphics.Bitmap
import com.bumptech.glide.load.Options
import com.bumptech.glide.load.ResourceDecoder
import com.bumptech.glide.load.engine.Resource
import com.bumptech.glide.load.engine.bitmap_recycle.BitmapPool
import com.bumptech.glide.load.resource.bitmap.BitmapResource
import com.bumptech.glide.load.resource.bitmap.DownsampleStrategy
import com.dot.gallery.core.decoder.format.HeifDecodeEngine
import com.dot.gallery.core.sandbox.SandboxedDecoderHolder
import com.dot.gallery.core.logging.printError

/**
 * HEIF/AVIF decoder operating on MimeInputStream so we can rely on MIME instead of header scan.
 * Skips when sandboxed decoding is enabled — [SandboxedHeifMimeDecoder] handles that path.
 */
class HeifMimeInputStreamDecoder(
    private val context: Context,
    private val bitmapPool: BitmapPool
) : ResourceDecoder<MimeInputStream, Bitmap> {
    private val core = HeifDecoderCore(bitmapPool, "HeifMimeDecoder")

    override fun handles(source: MimeInputStream, options: Options): Boolean {
        if (SandboxedDecoderHolder.isEnabled(context)) return false
        return HeifMime.isHeifMime(source.mimeType)
    }

    override fun decode(
        source: MimeInputStream,
        width: Int,
        height: Int,
        options: Options
    ): Resource<Bitmap>? {
        // Grid-sized platform-decodable HEIC: null falls through to the platform thumbnail.
        if (source.defersToPlatformThumbnail(context, width, height)) return null
        return try {
            val bytes = source.inputStream.readBytes()
            // A declined platform thumbnail used to fall through to Glide's Downsampler, which
            // decodes a centre-cropped cell to cover it. Keep that size so the crop is not upscaled.
            val (decodeW, decodeH) = if (
                source.platformThumbnailDeclined &&
                options.get(DownsampleStrategy.OPTION) == DownsampleStrategy.CENTER_OUTSIDE
            ) {
                HeifDecodeEngine.getSize(bytes)
                    ?.let { heifCoverBox(it.width, it.height, width, height) }
                    ?: (width to height)
            } else {
                width to height
            }
            core.decodeBytes(bytes, decodeW, decodeH, source.mimeType).resource
        } catch (e: Throwable) {
            printError("decode.heif", "stream read failed mime=${source.mimeType}: ${e.message}", e)
            null
        }
    }
}
