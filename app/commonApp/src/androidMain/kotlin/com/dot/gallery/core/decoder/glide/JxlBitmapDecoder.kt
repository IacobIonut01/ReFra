package com.dot.gallery.core.decoder.glide

import android.graphics.Bitmap
import com.awxkee.jxlcoder.JxlCoder
import com.bumptech.glide.load.Options
import com.bumptech.glide.load.ResourceDecoder
import com.bumptech.glide.load.engine.Resource
import com.bumptech.glide.load.engine.bitmap_recycle.BitmapPool
import com.bumptech.glide.load.resource.bitmap.BitmapResource
import com.dot.gallery.core.decoder.JxlDecodePolicy
import com.dot.gallery.core.decoder.NativeJxlDecoder
import com.dot.gallery.core.decoder.format.ImageFormatSniffer
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream

class JxlBitmapDecoder(
    private val bitmapPool: BitmapPool,
    private val cacheDir: File? = null,
) : ResourceDecoder<InputStream, Bitmap> {

    override fun handles(source: InputStream, options: Options): Boolean {
        source.mark(12)
        val head = ByteArray(12)
        val read = source.read(head)
        source.reset()
        return ImageFormatSniffer.isJxl(head, read)
    }

    override fun decode(
        source: InputStream,
        width: Int,
        height: Int,
        options: Options
    ): Resource<Bitmap>? {
        // Bounded read: spill streams exceeding STREAMING_FILE_BYTES_THRESHOLD to a temp file so a
        // 500+ MB JXL falling through Glide's InputStream pipeline never OOMs the Java heap.
        val limit = JxlDecodePolicy.STREAMING_FILE_BYTES_THRESHOLD.toInt()
        val buf = ByteArray(64 * 1024)
        val mem = ByteArrayOutputStream(64 * 1024)
        var spilled: File? = null
        var spillOut: FileOutputStream? = null
        try {
            while (true) {
                val n = source.read(buf)
                if (n < 0) break
                if (spillOut != null) {
                    spillOut.write(buf, 0, n)
                } else if (mem.size() + n > limit) {
                    val dir = cacheDir ?: return null
                    if (!NativeJxlDecoder.isAvailable) return null
                    val tmp = File.createTempFile("jxl_glide_", ".tmp", dir)
                    spilled = tmp
                    spillOut = FileOutputStream(tmp).apply {
                        write(mem.toByteArray())
                        write(buf, 0, n)
                    }
                    mem.reset()
                } else {
                    mem.write(buf, 0, n)
                }
            }
            spillOut?.close()
            spillOut = null

            val spilledFile = spilled
            if (spilledFile != null) {
                val header = NativeJxlDecoder.probe(spilledFile) ?: return null
                val tw = if (width > 0) width else header.width
                val th = if (height > 0) height else header.height
                val bmp = NativeJxlDecoder.decodeSampled(
                    spilledFile, tw, th, fastDc = maxOf(tw, th) <= 512
                ) ?: return null
                return BitmapResource.obtain(bmp, bitmapPool)
            }

            val bytes = mem.toByteArray()
            val nativeHeader = NativeJxlDecoder.probe(bytes)
            val size = nativeHeader?.size ?: runCatching { JxlCoder.getSize(bytes) }.getOrNull()
                ?: return null
            val tw = if (width > 0) width else size.width
            val th = if (height > 0) height else size.height
            val preferStreaming = NativeJxlDecoder.isAvailable &&
                JxlDecodePolicy.shouldUseStreamingDecode(size.width, size.height, bytes.size.toLong(), maxOf(tw, th))
            val bmp = if (preferStreaming) {
                NativeJxlDecoder.decodeSampled(bytes, tw, th, fastDc = maxOf(tw, th) <= 512)
                    ?: runCatching { JxlCoder.decodeSampled(bytes, tw, th) }.getOrNull()
            } else {
                runCatching { JxlCoder.decodeSampled(bytes, tw, th) }.getOrNull()
                    ?: NativeJxlDecoder.decodeSampled(bytes, tw, th, fastDc = maxOf(tw, th) <= 512)
            } ?: return null
            return BitmapResource.obtain(bmp, bitmapPool)
        } finally {
            runCatching { spillOut?.close() }
            spilled?.let { runCatching { it.delete() } }
        }
    }
}