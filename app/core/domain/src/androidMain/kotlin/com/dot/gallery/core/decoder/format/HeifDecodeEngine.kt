/*
 * SPDX-FileCopyrightText: 2023-2026 IacobIacob01
 * SPDX-License-Identifier: Apache-2.0
 */

package com.dot.gallery.core.decoder.format

import android.graphics.Bitmap
import android.os.Build
import android.util.Size
import com.dot.gallery.core.logging.printDebug
import com.dot.gallery.core.logging.printError
import com.radzivon.bartoshyk.avif.coder.HeifCoder
import com.radzivon.bartoshyk.avif.coder.PreferredColorConfig
import com.radzivon.bartoshyk.avif.coder.ScaleMode
import com.radzivon.bartoshyk.avif.coder.ScalingQuality
import java.util.concurrent.Callable
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.FutureTask
import java.util.zip.CRC32
import kotlin.math.roundToInt
import com.dot.gallery.core.util.and
import com.dot.gallery.core.util.or
import com.dot.gallery.domain.util.isHeif

/** Output of [planSharedDecode]: the capped base to decode once, and the size to deliver. */
data class SharedDecodePlan(val baseW: Int, val baseH: Int, val targetW: Int, val targetH: Int)

/**
 * Plans a request that is served from a shared base decode. The base is the original fitted into
 * [edge]x[edge] (never upscaled); the target is the original fitted into [reqW]x[reqH] with the same
 * rounding as [HardwareHeifDecoder]. Returns null when the request is unbounded, the original size
 * is unknown, or the target does not fit inside the base (those keep the direct decode).
 */
fun planSharedDecode(origW: Int, origH: Int, reqW: Int, reqH: Int, edge: Int = SHARED_BASE_EDGE): SharedDecodePlan? {
    if (reqW <= 0 || reqH <= 0 || origW <= 0 || origH <= 0) return null
    val baseScale = minOf(edge.toFloat() / origW, edge.toFloat() / origH, 1f)
    val baseW = (origW * baseScale).roundToInt().coerceAtLeast(1)
    val baseH = (origH * baseScale).roundToInt().coerceAtLeast(1)
    val fit = minOf(reqW.toFloat() / origW, reqH.toFloat() / origH, 1f)
    val targetW = (origW * fit).roundToInt().coerceAtLeast(1)
    val targetH = (origH * fit).roundToInt().coerceAtLeast(1)
    if (targetW > baseW || targetH > baseH) return null
    return SharedDecodePlan(baseW, baseH, targetW, targetH)
}

private const val SHARED_BASE_EDGE = 2048
private const val SHARED_BASE_CACHE_SIZE = 2
private const val FINGERPRINT_BYTES = 64 * 1024

private data class SharedBaseKey(val length: Int, val headCrc: Long, val tailCrc: Long, val allowHdr: Boolean)


/**
 * Single source of truth for HEIC/HEIF (and AVIF, same container) still-image decoding.
 *
 * Hardware-first: routes to the device HEVC/AV1 hardware codec via the platform
 * [android.graphics.ImageDecoder] ([HardwareHeifDecoder]) when available, which is dramatically
 * faster and — when [allowHdr] is set and the device supports it — can preserve HDR / wide-gamut
 * output automatically.
 *
 * Software fallback: the native libheif/libavif [HeifCoder]. It handles all major color spaces
 * (BT.601/709/2020), HDR transfer functions (PQ/HLG, tone-mapped to SDR here), and every chroma
 * subsampling mode (4:2:0/4:2:2/4:4:4). The fallback always produces a CPU-accessible
 * [PreferredColorConfig.RGBA_8888] bitmap so downstream transforms (Glide centerCrop, Sketch
 * resize, region cropping) never hit HARDWARE/F16 artifacts.
 *
 * Every native call is guarded so a failure degrades to `null` instead of crashing. The engine
 * holds no mutable bitmap state; only the stateless [HeifCoder] instance is retained.
 */
object HeifDecodeEngine {

    private const val TAG = "decode.heif"

    private val coder = HeifCoder()

    /** Reads the intrinsic pixel size without decoding, or `null` if it can't be determined. */
    fun getSize(bytes: ByteArray): Size? = try {
        coder.getSize(bytes)
    } catch (_: Throwable) {
        null
    }

    /** True if libheif recognizes these bytes as a supported HEIF/AVIF image. */
    fun isHeif(bytes: ByteArray): Boolean = try {
        coder.isSupportedImage(bytes)
    } catch (_: Throwable) {
        false
    }

    /**
     * Decodes a still HEIC/HEIF frame, optionally downscaled to fit [reqW]x[reqH] (pass 0 for the
     * full resolution). Tries the hardware path first, then the software coder. Returns `null` when
     * both fail so callers can apply their own last-resort behavior.
     *
     * @param allowHdr when true and supported, the hardware path may return an HDR / wide-gamut
     *   bitmap. When false (e.g. the grid, which centerCrops), output stays SDR-safe.
     */
    fun decode(bytes: ByteArray, reqW: Int, reqH: Int, allowHdr: Boolean = false): Bitmap? {
        val size = getSize(bytes)
        val plan = size?.let { planSharedDecode(it.width, it.height, reqW, reqH) }
        if (plan != null) {
            val baseHdr = allowHdr && !HeifBitstreamProbe.needsSoftwareDecode(bytes)
            val key = fingerprint(bytes, baseHdr)
            sharedBase(key, bytes, plan.baseW, plan.baseH, baseHdr)?.let { base ->
                printDebug(
                    TAG,
                    "shared decode req=${reqW}x${reqH} base=${plan.baseW}x${plan.baseH}" +
                        " -> ${plan.targetW}x${plan.targetH} allowHdr=$baseHdr"
                )
                return scaleBase(base, plan.targetW, plan.targetH)
            }
        }
        return decodeDirect(bytes, reqW, reqH, allowHdr, size)
    }

    private val sharedBaseLock = Any()
    private val sharedBases = object : LinkedHashMap<SharedBaseKey, Bitmap>(4, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<SharedBaseKey, Bitmap>?): Boolean =
            size > SHARED_BASE_CACHE_SIZE
    }
    private val sharedBaseInFlight = ConcurrentHashMap<SharedBaseKey, FutureTask<Bitmap?>>()

    private fun fingerprint(bytes: ByteArray, allowHdr: Boolean): SharedBaseKey {
        val headLength = minOf(bytes.size, FINGERPRINT_BYTES)
        val tailStart = maxOf(0, bytes.size - FINGERPRINT_BYTES)
        val head = CRC32().apply { update(bytes, 0, headLength) }.value
        val tail = CRC32().apply { update(bytes, tailStart, bytes.size - tailStart) }.value
        return SharedBaseKey(bytes.size, head, tail, allowHdr)
    }

    /**
     * Returns the capped base for [key], decoding it once when callers race: later callers wait on
     * the in-flight decode. A base carrying a gain map is not shared (null), so callers decode directly.
     */
    private fun sharedBase(
        key: SharedBaseKey,
        bytes: ByteArray,
        baseW: Int,
        baseH: Int,
        allowHdr: Boolean,
    ): Bitmap? {
        synchronized(sharedBaseLock) { sharedBases[key] }?.let { return it }
        val task = FutureTask<Bitmap?>(Callable {
            synchronized(sharedBaseLock) { sharedBases[key] } ?: decodeDirect(bytes, baseW, baseH, allowHdr, null)?.let { base ->
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE && base.hasGainmap()) {
                    null
                } else {
                    synchronized(sharedBaseLock) { sharedBases[key] = base }
                    base
                }
            }
        })
        val running = sharedBaseInFlight.putIfAbsent(key, task)
        if (running == null) {
            try {
                task.run()
            } finally {
                sharedBaseInFlight.remove(key, task)
            }
        }
        return runCatching { (running ?: task).get() }
            .onFailure { printError(TAG, "shared base decode failed: ${it.message}") }
            .getOrNull()
    }

    /** New bitmap of [tw]x[th] from [base], halving first so the final filter step stays sharp. */
    private fun scaleBase(base: Bitmap, tw: Int, th: Int): Bitmap {
        val src = if (base.config == Bitmap.Config.HARDWARE) base.copy(Bitmap.Config.ARGB_8888, false) else base
        var current = src
        while (current.width / 2 >= tw && current.height / 2 >= th) {
            val next = Bitmap.createScaledBitmap(current, current.width / 2, current.height / 2, true)
            if (current !== src) current.recycle()
            current = next
        }
        val out = if (current.width == tw && current.height == th) {
            current.copy(current.config ?: Bitmap.Config.ARGB_8888, false)
        } else {
            Bitmap.createScaledBitmap(current, tw, th, true)
        }
        if (current !== src) current.recycle()
        if (src !== base) src.recycle()
        return out
    }

    private fun decodeDirect(bytes: ByteArray, reqW: Int, reqH: Int, allowHdr: Boolean, size: Size?): Bitmap? {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            HardwareHeifDecoder.decode(bytes, reqW, reqH, allowHdr)?.let {
                printDebug(
                    TAG,
                    "base decode HARDWARE req=${reqW}x${reqH} orig=${size?.width}x${size?.height}" +
                        " -> ${it.width}x${it.height} allowHdr=$allowHdr"
                )
                return it
            }
        }
        return decodeSoftware(bytes, reqW, reqH)?.also {
            printDebug(
                TAG,
                "base decode SOFTWARE req=${reqW}x${reqH} orig=${size?.width}x${size?.height}" +
                    " -> ${it.width}x${it.height}"
            )
        }
    }

    /**
     * Software-only decode via [HeifCoder], forced to SDR [PreferredColorConfig.RGBA_8888]. Pass 0
     * for [reqW]/[reqH] to decode at full resolution.
     */
    fun decodeSoftware(bytes: ByteArray, reqW: Int, reqH: Int): Bitmap? = try {
        val size = coder.getSize(bytes)
        if (size == null) {
            null
        } else {
            val tw = if (reqW > 0) reqW else size.width
            val th = if (reqH > 0) reqH else size.height
            coder.decodeSampled(
                bytes,
                tw,
                th,
                PreferredColorConfig.RGBA_8888,
                ScaleMode.FIT,
                ScalingQuality.HIGH,
            )
        }
    } catch (e: Throwable) {
        printError(TAG, "software HEIF decode failed: ${e.message}")
        null
    }

    /**
     * Full-resolution software decode, but capped so the long edge never exceeds [maxDim]. Used by
     * the subsampling region-decoder fallback to bound peak RAM on very large (e.g. 48MP / HDR)
     * images while still supplying more detail than the screen-resolution base painter.
     */
    fun decodeCapped(bytes: ByteArray, maxDim: Int): Bitmap? {
        val size = getSize(bytes) ?: return decodeSoftware(bytes, 0, 0)
        val longEdge = maxOf(size.width, size.height)
        if (maxDim <= 0 || longEdge <= maxDim) return decodeSoftware(bytes, 0, 0)
        val scale = maxDim.toFloat() / longEdge
        val tw = (size.width * scale).roundToInt().coerceAtLeast(1)
        val th = (size.height * scale).roundToInt().coerceAtLeast(1)
        return decodeSoftware(bytes, tw, th)
    }
}
