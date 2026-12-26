/*
 * SPDX-FileCopyrightText: 2023-2026 IacobIacob01
 * SPDX-License-Identifier: Apache-2.0
 */

package com.dot.gallery.core.decoder.format

import com.dot.gallery.core.util.and
import com.dot.gallery.core.util.or
import java.io.InputStream



/** Coded-image format of a HEIF/AVIF file, as declared by its codec configuration box. */
enum class HeifCodec { HEVC, AV1 }

/**
 * What the platform has to decode for one HEIF/AVIF file, parsed from its item properties.
 *
 * @property codec codec of the first `hvcC`/`av1C` property, null when the file declares neither.
 * @property maxBitDepth max declared luma bit depth (`hvcC`, `av1C`, `pixi`); 0 when unknown.
 * @property unsupportedProfile true when any coded item uses a profile the platform decoders do not
 *   implement (HEVC range extensions or non-4:2:0 chroma, AV1 High/Professional).
 * @property maxCodedWidth largest `ispe` width among items that carry `hvcC`/`av1C`; 0 when unknown.
 *   Grid and derived items have no codec configuration and are not counted.
 * @property maxCodedHeight largest `ispe` height among coded items; 0 when unknown.
 */
data class HeifCoding(
    val codec: HeifCodec?,
    val maxBitDepth: Int,
    val unsupportedProfile: Boolean,
    val maxCodedWidth: Int,
    val maxCodedHeight: Int,
)

/**
 * Header-only probe for the coding of a HEIF/HEIC/AVIF (ISO-BMFF) image.
 *
 * The platform stack ([android.graphics.ImageDecoder] / [android.graphics.BitmapRegionDecoder] /
 * [android.provider.MediaStore] thumbnails) cannot decode every HEIF/AVIF the cameras write.
 * For some it returns corrupted pixels without failing (12-bit AVIF decodes as 8-bit); others it
 * rejects, and the platform-only paths then have nothing to fall back to. Callers use [platformDecodes] to refuse the
 * platform path up front and fall back to the bundled libheif/libavif software decoder.
 *
 * Coding is read from the item property container (`meta` → `iprp` → `ipco`, associations from
 * `ipma`):
 * - `av1C` (AV1 Codec Configuration Record) carries the sequence header's `high_bitdepth` /
 *   `twelve_bit` / `seq_profile` flags — authoritative for AVIF.
 * - `hvcC` (HEVC Decoder Configuration Record) carries the profile, chroma format and luma depth.
 * - `pixi` (Pixel Information) lists bits per channel — covers files whose codec record cannot be
 *   parsed.
 * - `ispe` on a coded item gives its coded size, which the platform decoders bound.
 *
 * Bit depth is the maximum across all declared items (a thumbnail/alpha item at a lower depth
 * never masks a 12-bit primary item). A depth of 0 means "unknown", which is not a refusal.
 */
object HeifBitstreamProbe {

    /** Bit depth above which the platform codec must not be trusted (12-bit and beyond). */
    const val MAX_SAFE_PLATFORM_BIT_DEPTH = 10

    /** Default head window for [readMetaBox]; matches the historical fixed-size probe read. */
    const val HEADER_PROBE_LIMIT = 256 * 1024

    /**
     * True when the platform cannot decode [bytes] correctly, so the software decoder must be
     * used. See [platformDecodes].
     */
    fun needsSoftwareDecode(bytes: ByteArray): Boolean = !platformDecodes(coding(bytes))

    /**
     * Whether the platform decoders can decode a file with [coding] correctly. False when the
     * declared bit depth exceeds [MAX_SAFE_PLATFORM_BIT_DEPTH], when a coded item uses a profile the
     * platform does not implement, or when the coded size is beyond what [sizeSupported] accepts for
     * the codec. An unknown size (0) skips the size check.
     */
    fun platformDecodes(
        coding: HeifCoding,
        sizeSupported: (HeifCodec, Int, Int) -> Boolean = PlatformHeifCodecs::supportsCodedSize,
    ): Boolean {
        if (coding.maxBitDepth > MAX_SAFE_PLATFORM_BIT_DEPTH) return false
        if (coding.unsupportedProfile) return false
        val codec = coding.codec
        if (codec != null && coding.maxCodedWidth > 0 && coding.maxCodedHeight > 0 &&
            !sizeSupported(codec, coding.maxCodedWidth, coding.maxCodedHeight)
        ) return false
        return true
    }

    /**
     * Max declared bit depth among the image items in [bytes] (8, 10, 12 …), or 0 when nothing
     * readable is declared. Input may be a bounded header prefix — boxes truncated by the prefix
     * are skipped, so a caller reading only the head of the file still gets a correct answer for
     * typical `meta`-before-`mdat` layouts.
     */
    fun maxBitDepth(bytes: ByteArray): Int = coding(bytes).maxBitDepth

    /** Codec, bit depth, profile and coded size of the image items in [bytes]; see [maxBitDepth]. */
    fun coding(bytes: ByteArray): HeifCoding {
        var codec: HeifCodec? = null
        var maxDepth = 0
        var unsupported = false
        var maxWidth = 0
        var maxHeight = 0
        forEachBox(bytes, 0, bytes.size) { type, contentStart, contentEnd ->
            if (type != "meta") return@forEachBox
            // 'meta' is a FullBox: skip its 4-byte version/flags header before the children.
            forEachBox(bytes, contentStart + 4, contentEnd) { t2, c2, e2 ->
                if (t2 != "iprp") return@forEachBox
                val props = ArrayList<Property>()
                var ipmaStart = -1
                var ipmaEnd = -1
                forEachBox(bytes, c2, e2) { t3, c3, e3 ->
                    when (t3) {
                        "ipco" -> forEachBox(bytes, c3, e3) { t4, c4, e4 -> props.add(Property(t4, c4, e4)) }
                        "ipma" -> {
                            ipmaStart = c3
                            ipmaEnd = e3
                        }
                    }
                }
                for (prop in props) {
                    when (prop.type) {
                        "av1C" -> {
                            if (codec == null) codec = HeifCodec.AV1
                            av1cRecord(bytes, prop.start, prop.end)?.let {
                                maxDepth = maxOf(maxDepth, it.bitDepth)
                                unsupported = unsupported || it.unsupported
                            }
                        }
                        "hvcC" -> {
                            if (codec == null) codec = HeifCodec.HEVC
                            hvcCRecord(bytes, prop.start, prop.end)?.let {
                                maxDepth = maxOf(maxDepth, it.bitDepth)
                                unsupported = unsupported || it.unsupported
                            }
                        }
                        "pixi" -> maxDepth = maxOf(maxDepth, pixiBitDepth(bytes, prop.start, prop.end))
                    }
                }
                if (ipmaStart >= 0) {
                    for (indices in ipmaAssociations(bytes, ipmaStart, ipmaEnd)) {
                        val codedItem = indices.any { isCodecConfigProperty(props.getOrNull(it - 1)) }
                        if (!codedItem) continue
                        for (index in indices) {
                            val prop = props.getOrNull(index - 1) ?: continue
                            if (prop.type == "ispe" && prop.end - prop.start >= 12) {
                                maxWidth = maxOf(maxWidth, clampedU32(bytes, prop.start + 4))
                                maxHeight = maxOf(maxHeight, clampedU32(bytes, prop.start + 8))
                            }
                        }
                    }
                }
            }
        }
        return HeifCoding(codec, maxDepth, unsupported, maxWidth, maxHeight)
    }

    /**
     * Streams the top-level boxes of [stream] and returns the bytes of the first `meta` box, or
     * null when none ends within the first [limit] bytes of the stream.
     *
     * Equivalent to running [maxBitDepth] on a [limit]-byte head prefix, but only the box headers
     * and the `meta` payload are read — every other box (`ftyp` payload, `mdat`, `free`) is
     * skipped, which on a seekable descriptor is an lseek instead of a read. On slow, FUSE-backed
     * storage such as SD cards that turns a fixed 256 KB read per file into a few KB.
     */
    fun readMetaBox(stream: InputStream, limit: Int = HEADER_PROBE_LIMIT): ByteArray? {
        val header = ByteArray(16)
        var pos = 0L
        while (pos + 8 <= limit) {
            if (stream.readFully(header, 0, 8) < 8) return null
            val type = String(header, 4, 4, Charsets.US_ASCII)
            var headerLength = 8
            val size = when (val size32 = readU32(header, 0)) {
                1L -> {
                    if (pos + 16 > limit || stream.readFully(header, 8, 8) < 8) return null
                    headerLength = 16
                    readU64(header, 8)
                }
                // size==0 runs to end of file: only a trailing 'meta' is still readable.
                0L -> if (type == "meta") limit - pos else return null
                else -> size32
            }
            if (size < headerLength || pos + size > limit) return null
            if (type == "meta") {
                val box = ByteArray(size.toInt())
                System.arraycopy(header, 0, box, 0, headerLength)
                val read = stream.readFully(box, headerLength, box.size - headerLength)
                return when {
                    read == box.size - headerLength -> box
                    size32IsZero(box) -> box.copyOf(headerLength + read)
                    else -> null
                }
            }
            if (!stream.skipFully(size - headerLength)) return null
            pos += size
        }
        return null
    }

    private fun size32IsZero(box: ByteArray): Boolean = readU32(box, 0) == 0L

    /** Reads up to [length] bytes into [buffer] at [offset]; returns the count actually read. */
    private fun InputStream.readFully(buffer: ByteArray, offset: Int, length: Int): Int {
        var total = 0
        while (total < length) {
            val n = read(buffer, offset + total, length - total)
            if (n <= 0) break
            total += n
        }
        return total
    }

    /** Skips exactly [count] bytes; false on end of stream. `skip` may return 0 before EOF. */
    private fun InputStream.skipFully(count: Long): Boolean {
        var remaining = count
        while (remaining > 0) {
            val skipped = skip(remaining)
            if (skipped > 0) {
                remaining -= skipped
            } else {
                if (read() < 0) return false
                remaining--
            }
        }
        return true
    }

    /**
     * Iterates the sibling ISO-BMFF boxes in `[start, end)`, invoking [action] with
     * (4-char box type, content start, content end) for each well-formed box. Stops at the first
     * truncated or malformed box — callers' content range is authoritative, not the declared size.
     */
    private inline fun forEachBox(
        bytes: ByteArray,
        start: Int,
        end: Int,
        action: (type: String, contentStart: Int, contentEnd: Int) -> Unit,
    ) {
        var pos = start
        while (pos + 8 <= end) {
            val size32 = readU32(bytes, pos)
            val type = String(bytes, pos + 4, 4, Charsets.US_ASCII)
            var header = 8
            var size = size32
            when (size32) {
                // 64-bit extended size in the 8 bytes following the box type.
                1L -> {
                    if (pos + 16 > end) return
                    size = readU64(bytes, pos + 8)
                    header = 16
                }
                // size==0 means "to end of file/parent".
                0L -> size = (end - pos).toLong()
            }
            if (size < header || pos + size > end) return
            action(type, pos + header, (pos + size).toInt())
            pos += size.toInt()
        }
    }

    /** Decoded fields of a codec configuration property. */
    private class CodecRecord(val bitDepth: Int, val unsupported: Boolean)

    /** An ipco child: its 4-char type and content range. */
    private class Property(val type: String, val start: Int, val end: Int)

    private fun isCodecConfigProperty(prop: Property?): Boolean =
        prop != null && (prop.type == "av1C" || prop.type == "hvcC")

    /**
     * Decodes an `av1C` (AV1CodecConfigurationRecord) payload.
     * Layout: marker(1)=1 | version(7) | seq_profile(3) | seq_level_idx_0(5) | seq_tier_0(1) |
     * high_bitdepth(1) | twelve_bit(1) | monochrome(1) | subsampling_x(1) | subsampling_y(1) |
     * chroma_sample_position(2). Per the AV1 spec: 12-bit requires profile 2 with the twelve_bit
     * flag; otherwise high_bitdepth selects 10 vs 8. Profiles other than 0 (Main) are reported as
     * unsupported: the platform AV1 decoders implement Main only.
     */
    private fun av1cRecord(bytes: ByteArray, start: Int, end: Int): CodecRecord? {
        if (end - start < 4) return null
        if (bytes[start].toInt() and 0xFF != 0x81) return null // marker=1, version=1
        val seqProfile = (bytes[start + 1].toInt() and 0xFF) ushr 5
        val flags = bytes[start + 2].toInt() and 0xFF
        val highBitdepth = (flags ushr 6) and 1
        val twelveBit = (flags ushr 5) and 1
        val depth = when {
            highBitdepth == 0 -> 8
            seqProfile == 2 && twelveBit == 1 -> 12
            else -> 10
        }
        return CodecRecord(depth, unsupported = seqProfile != 0)
    }

    /**
     * Decodes an `hvcC` (HEVCDecoderConfigurationRecord) payload. The fields used are
     * general_profile_idc (byte 1, low 5 bits), chroma_format_idc (byte 16, low 2 bits) and
     * bit_depth_luma_minus8 (byte 17, low 3 bits). Profile 0 (unspecified) is accepted; the
     * range-extension profile (4) and non-4:2:0 chroma are not implemented by the platform.
     */
    private fun hvcCRecord(bytes: ByteArray, start: Int, end: Int): CodecRecord? {
        if (end - start < 19) return null
        val profile = bytes[start + 1].toInt() and 0x1F
        val chroma = bytes[start + 16].toInt() and 0x03
        val depth = (bytes[start + 17].toInt() and 0x07) + 8
        return CodecRecord(depth, unsupported = chroma != 1 || profile !in 0..3)
    }

    /**
     * Reads the `ipma` FullBox and returns, per item entry, the 1-based ipco property indices
     * associated with it (0 entries are "no association" and are dropped). Stops at the first
     * truncated entry, keeping the entries read so far.
     */
    private fun ipmaAssociations(bytes: ByteArray, start: Int, end: Int): List<IntArray> {
        val result = ArrayList<IntArray>()
        if (end - start < 8) return result
        val version = bytes[start].toInt() and 0xFF
        val wideIndex = bytes[start + 3].toInt() and 1 == 1
        val entryCount = readU32(bytes, start + 4)
        val idSize = if (version < 1) 2 else 4
        val indexSize = if (wideIndex) 2 else 1
        var pos = start + 8
        var entry = 0L
        while (entry < entryCount) {
            if (pos + idSize + 1 > end) break
            pos += idSize
            val count = bytes[pos].toInt() and 0xFF
            pos += 1
            if (pos + count * indexSize > end) break
            val indices = IntArray(count) { i ->
                val at = pos + i * indexSize
                if (wideIndex) {
                    ((bytes[at].toInt() and 0x7F) shl 8) or (bytes[at + 1].toInt() and 0xFF)
                } else {
                    bytes[at].toInt() and 0x7F
                }
            }
            pos += count * indexSize
            result.add(indices)
            entry++
        }
        return result
    }

    /** Reads a u32 at [pos] clamped to the Int range; box dimensions above 2^31 are not decodable. */
    private fun clampedU32(bytes: ByteArray, pos: Int): Int =
        readU32(bytes, pos).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()

    /**
     * Decodes the max bits-per-channel from a `pixi` (Pixel Information) FullBox payload:
     * version(1) | flags(3) | num_channels(1) | bits_per_channel[num_channels].
     */
    private fun pixiBitDepth(bytes: ByteArray, start: Int, end: Int): Int {
        if (end - start < 6) return 0
        val numChannels = bytes[start + 4].toInt() and 0xFF
        var max = 0
        var i = 0
        while (i < numChannels && start + 5 + i < end) {
            max = maxOf(max, bytes[start + 5 + i].toInt() and 0xFF)
            i++
        }
        return max
    }

    private fun readU32(bytes: ByteArray, pos: Int): Long =
        ((bytes[pos].toInt() and 0xFF).toLong() shl 24) or
                ((bytes[pos + 1].toInt() and 0xFF).toLong() shl 16) or
                ((bytes[pos + 2].toInt() and 0xFF).toLong() shl 8) or
                (bytes[pos + 3].toInt() and 0xFF).toLong()

    private fun readU64(bytes: ByteArray, pos: Int): Long =
        (readU32(bytes, pos) shl 32) or readU32(bytes, pos + 4)
}
