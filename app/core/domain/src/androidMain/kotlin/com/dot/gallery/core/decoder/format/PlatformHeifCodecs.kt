/*
 * SPDX-FileCopyrightText: 2023-2026 IacobIacob01
 * SPDX-License-Identifier: Apache-2.0
 */

package com.dot.gallery.core.decoder.format

import android.media.MediaCodecInfo
import android.media.MediaCodecList
import com.dot.gallery.core.logging.printWarn
import java.util.concurrent.ConcurrentHashMap

/**
 * Coded sizes the device's platform decoders accept, read from [MediaCodecList].
 *
 * Decoders have size limits: a 7728x5152 AV1 stream is rejected at configure on devices whose AV1
 * decoders stop short of it, so such files cannot be decoded by the platform at all. When the
 * decoder list cannot be read (JVM unit tests, isolated processes) the size counts as supported,
 * which keeps the platform path for files whose support is unknown.
 */
object PlatformHeifCodecs {

    private const val MIME_HEVC = "video/hevc"
    private const val MIME_AV1 = "video/av01"

    private val sizeCache = ConcurrentHashMap<Triple<HeifCodec, Int, Int>, Boolean>()

    @Volatile
    private var enumerationWarned = false

    /** True when some platform decoder for [codec] accepts a [width]x[height] coded picture. */
    fun supportsCodedSize(codec: HeifCodec, width: Int, height: Int): Boolean =
        sizeCache.getOrPut(Triple(codec, width, height)) { computeSupport(codec, width, height) }

    private fun computeSupport(codec: HeifCodec, width: Int, height: Int): Boolean {
        val mime = if (codec == HeifCodec.HEVC) MIME_HEVC else MIME_AV1
        val capabilities = decoderCapabilities(mime) ?: return true
        if (capabilities.isEmpty()) return false
        return capabilities.any { runCatching { it.isSizeSupported(width, height) }.getOrDefault(false) }
    }

    /** Video capabilities of every platform decoder for [mime], or null when the list is unreadable. */
    private fun decoderCapabilities(mime: String): List<MediaCodecInfo.VideoCapabilities>? =
        try {
            MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.asSequence()
                .filter { !it.isEncoder && !it.isAlias && it.supportedTypes.any { type -> type.equals(mime, true) } }
                .mapNotNull { info -> runCatching { info.getCapabilitiesForType(mime).videoCapabilities }.getOrNull() }
                .toList()
        } catch (t: Throwable) {
            if (!enumerationWarned) {
                enumerationWarned = true
                runCatching {
                    printWarn("decode.heif", "MediaCodecList unavailable; assuming coded size is supported: ${t.message}")
                }
            }
            null
        }
}
