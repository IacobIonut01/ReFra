/*
 * SPDX-FileCopyrightText: 2026 IacobIacob01
 * SPDX-License-Identifier: Apache-2.0
 */

package com.dot.gallery.core.ml

import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * YuNet input/output handling, free of Android types so host tests can pin it to the Python
 * reference pipeline the tiers were benchmarked with.
 */
object YuNetDecoder {
    val STRIDES = intArrayOf(8, 16, 32)

    /** Detector input pixels per image pixel, and the image size scaled by it. */
    data class Fit(val scale: Float, val width: Int, val height: Int)

    /** Scales a [width] x [height] image so its longest side fills [inputSize] (small images grow). */
    fun fit(width: Int, height: Int, inputSize: Int): Fit {
        val scale = inputSize.toFloat() / max(width, height)
        return Fit(scale, max(1, (width * scale).roundToInt()), max(1, (height * scale).roundToInt()))
    }

    /**
     * Writes [pixels] (ARGB, [width] x [height], already scaled so the longest side fits
     * [inputSize]) into [out] as a 1x3xSxS NCHW tensor: B, G, R planes of raw 0..255 values, the
     * image at the top-left and zeros in the bottom/right padding.
     */
    fun fillInput(pixels: IntArray, width: Int, height: Int, inputSize: Int, out: FloatArray) {
        val plane = inputSize * inputSize
        val green = plane
        val red = 2 * plane
        for (y in 0 until height) {
            var i = y * width
            var o = y * inputSize
            for (x in 0 until width) {
                val px = pixels[i++]
                out[o] = (px and 0xFF).toFloat()
                out[green + o] = ((px shr 8) and 0xFF).toFloat()
                out[red + o] = ((px shr 16) and 0xFF).toFloat()
                o++
            }
            if (width < inputSize) {
                for (c in 0 until 3) out.fill(0f, c * plane + y * inputSize + width, c * plane + (y + 1) * inputSize)
            }
        }
        if (height < inputSize) {
            for (c in 0 until 3) out.fill(0f, c * plane + height * inputSize, (c + 1) * plane)
        }
    }

    /**
     * Decodes the `cls_`, `obj_`, `bbox_` and `kps_` outputs of every stride (flat, row-major)
     * into faces scoring at least [scoreThreshold], in stride-then-anchor order and before NMS.
     * [scale] is detector input pixels per image pixel; the result is normalized to the image.
     */
    fun decode(
        outputs: Map<String, FloatArray>,
        inputSize: Int,
        scale: Float,
        imageWidth: Int,
        imageHeight: Int,
        scoreThreshold: Float,
    ): List<DetectedFaceBox> {
        val faces = ArrayList<DetectedFaceBox>()
        for (stride in STRIDES) {
            val cls = outputs.getValue("cls_$stride")
            val obj = outputs.getValue("obj_$stride")
            val bbox = outputs.getValue("bbox_$stride")
            val kps = outputs.getValue("kps_$stride")
            val cols = inputSize / stride
            for (i in cls.indices) {
                val score = sqrt(cls[i].coerceIn(0f, 1f) * obj[i].coerceIn(0f, 1f))
                if (score < scoreThreshold) continue
                val row = i / cols
                val col = i % cols
                val cx = (col + bbox[4 * i]) * stride
                val cy = (row + bbox[4 * i + 1]) * stride
                val w = exp(bbox[4 * i + 2]) * stride
                val h = exp(bbox[4 * i + 3]) * stride
                val landmarks = FloatArray(10) { k ->
                    if (k % 2 == 0) (col + kps[10 * i + k]) * stride / scale / imageWidth
                    else (row + kps[10 * i + k]) * stride / scale / imageHeight
                }
                faces += DetectedFaceBox(
                    left = ((cx - w / 2) / scale).coerceIn(0f, imageWidth.toFloat()) / imageWidth,
                    top = ((cy - h / 2) / scale).coerceIn(0f, imageHeight.toFloat()) / imageHeight,
                    right = ((cx + w / 2) / scale).coerceIn(0f, imageWidth.toFloat()) / imageWidth,
                    bottom = ((cy + h / 2) / scale).coerceIn(0f, imageHeight.toFloat()) / imageHeight,
                    confidence = score,
                    landmarks = landmarks,
                )
            }
        }
        return faces
    }

    fun iou(a: DetectedFaceBox, b: DetectedFaceBox): Float {
        val iw = (minOf(a.right, b.right) - maxOf(a.left, b.left)).coerceAtLeast(0f)
        val ih = (minOf(a.bottom, b.bottom) - maxOf(a.top, b.top)).coerceAtLeast(0f)
        val inter = iw * ih
        val union = (a.right - a.left) * (a.bottom - a.top) + (b.right - b.left) * (b.bottom - b.top) - inter
        return if (inter <= 0f || union <= 0f) 0f else inter / union
    }

    /** Greedy NMS: best score first (stable on ties), dropping boxes with IoU above [iouThreshold]. */
    fun nonMaxSuppression(boxes: List<DetectedFaceBox>, iouThreshold: Float): List<DetectedFaceBox> {
        val sorted = boxes.sortedByDescending { it.confidence }.toMutableList()
        val kept = ArrayList<DetectedFaceBox>()
        while (sorted.isNotEmpty()) {
            val best = sorted.removeAt(0)
            kept.add(best)
            sorted.removeAll { iou(best, it) > iouThreshold }
        }
        return kept
    }
}

/** Five-point face alignment onto the ArcFace template the SFace embedder expects. */
object FaceAlignment {
    /** Landmark positions in a 112x112 aligned crop, in [DetectedFaceBox.landmarks] order. */
    val ARCFACE_TEMPLATE = floatArrayOf(
        38.2946f, 51.6963f,
        73.5318f, 51.5014f,
        56.0252f, 71.7366f,
        41.5493f, 92.3655f,
        70.7299f, 92.2041f,
    )

    /**
     * Least-squares similarity (rotation, uniform scale, translation, no reflection) mapping the
     * points in [src] onto [dst], both x0, y0, x1, y1, ... Returns the 2x3 matrix row-major as
     * `[a, -b, tx, b, a, ty]`.
     */
    fun similarityTransform(src: FloatArray, dst: FloatArray): FloatArray {
        val n = src.size / 2
        var msx = 0.0; var msy = 0.0; var mdx = 0.0; var mdy = 0.0
        for (i in 0 until n) {
            msx += src[2 * i]; msy += src[2 * i + 1]; mdx += dst[2 * i]; mdy += dst[2 * i + 1]
        }
        msx /= n; msy /= n; mdx /= n; mdy /= n
        var denom = 0.0; var a = 0.0; var b = 0.0
        for (i in 0 until n) {
            val px = src[2 * i] - msx
            val py = src[2 * i + 1] - msy
            val qx = dst[2 * i] - mdx
            val qy = dst[2 * i + 1] - mdy
            denom += px * px + py * py
            a += px * qx + py * qy
            b += px * qy - py * qx
        }
        a /= denom
        b /= denom
        val tx = mdx - (a * msx - b * msy)
        val ty = mdy - (b * msx + a * msy)
        return floatArrayOf(a.toFloat(), (-b).toFloat(), tx.toFloat(), b.toFloat(), a.toFloat(), ty.toFloat())
    }

    /**
     * Warps [pixels] (ARGB, [width] x [height]) through [matrix] (source -> output, as returned by
     * [similarityTransform]) into a [size] x [size] crop, like OpenCV's bilinear `warpAffine` with
     * a zero border. Writes R, G, B planes of rounded 0..255 values into [out].
     */
    fun warpToRgbPlanes(pixels: IntArray, width: Int, height: Int, matrix: FloatArray, size: Int, out: FloatArray) {
        val a = matrix[0].toDouble(); val b = matrix[1].toDouble(); val c = matrix[2].toDouble()
        val d = matrix[3].toDouble(); val e = matrix[4].toDouble(); val f = matrix[5].toDouble()
        val det = a * e - b * d
        val i00 = e / det; val i01 = -b / det; val i10 = -d / det; val i11 = a / det
        val i02 = -(i00 * c + i01 * f); val i12 = -(i10 * c + i11 * f)
        val plane = size * size
        for (v in 0 until size) {
            for (u in 0 until size) {
                val sx = i00 * u + i01 * v + i02
                val sy = i10 * u + i11 * v + i12
                val x0 = floor(sx).toInt()
                val y0 = floor(sy).toInt()
                val fx = sx - x0
                val fy = sy - y0
                val p00 = pixelAt(pixels, width, height, x0, y0)
                val p10 = pixelAt(pixels, width, height, x0 + 1, y0)
                val p01 = pixelAt(pixels, width, height, x0, y0 + 1)
                val p11 = pixelAt(pixels, width, height, x0 + 1, y0 + 1)
                val w00 = (1 - fx) * (1 - fy)
                val w10 = fx * (1 - fy)
                val w01 = (1 - fx) * fy
                val w11 = fx * fy
                var o = v * size + u
                var shift = 16
                while (shift >= 0) {
                    val value = ((p00 shr shift) and 0xFF) * w00 + ((p10 shr shift) and 0xFF) * w10 +
                        ((p01 shr shift) and 0xFF) * w01 + ((p11 shr shift) and 0xFF) * w11
                    out[o] = value.roundToInt().coerceIn(0, 255).toFloat()
                    o += plane
                    shift -= 8
                }
            }
        }
    }

    /** The ARGB pixel at ([x], [y]), or 0 (black) outside the image. */
    private fun pixelAt(pixels: IntArray, width: Int, height: Int, x: Int, y: Int): Int =
        if (x < 0 || y < 0 || x >= width || y >= height) 0 else pixels[y * width + x]
}
