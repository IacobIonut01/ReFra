/*
 * SPDX-FileCopyrightText: 2026 IacobIacob01
 * SPDX-License-Identifier: Apache-2.0
 */

package com.dot.gallery.core.ml

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.sin

/**
 * Pins the face pipeline's pure math to the Python reference the tiers were benchmarked with
 * (`pipeline_app.py`); the fixtures come from that script and cv2.warpAffine.
 */
class FaceGeometryTest {

    @Test
    fun similarityTransformMatchesTheReferenceFixture() {
        val src = floatArrayOf(101.3f, 120.7f, 158.9f, 118.2f, 131.0f, 152.4f, 108.6f, 180.9f, 154.2f, 179.3f)
        val m = FaceAlignment.similarityTransform(src, FaceAlignment.ARCFACE_TEMPLATE)
        assertArrayEquals(
            floatArrayOf(0.649276f, -0.015218f, -26.611874f, 0.015218f, 0.649276f, -27.675798f),
            m,
            1e-4f
        )
    }

    @Test
    fun similarityTransformUndoesAKnownSimilarity() {
        val t = FaceAlignment.ARCFACE_TEMPLATE
        val angle = Math.toRadians(30.0)
        val s = 1.7
        val src = FloatArray(10) { i ->
            val x = t[i - i % 2].toDouble()
            val y = t[i - i % 2 + 1].toDouble()
            if (i % 2 == 0) (s * (cos(angle) * x - sin(angle) * y) + 40).toFloat()
            else (s * (sin(angle) * x + cos(angle) * y) - 12).toFloat()
        }
        val m = FaceAlignment.similarityTransform(src, t)
        for (k in 0 until 5) {
            val x = src[2 * k]
            val y = src[2 * k + 1]
            assertEquals(t[2 * k], m[0] * x + m[1] * y + m[2], 1e-3f)
            assertEquals(t[2 * k + 1], m[3] * x + m[4] * y + m[5], 1e-3f)
        }
    }

    @Test
    fun warpMatchesOpenCvBilinearWithZeroBorder() {
        val width = 24
        val height = 20
        val pixels = IntArray(width * height) { i ->
            val x = i % width
            val y = i / width
            val r = 7 * x + 3 * y
            val g = 200 - 4 * x - 2 * y
            val b = 10 + 3 * x + 5 * y
            (0xFF shl 24) or (r shl 16) or (g shl 8) or b
        }
        val src = floatArrayOf(8.5f, 9.0f, 16.0f, 8.5f, 12.2f, 13.1f, 9.3f, 17.0f, 15.6f, 16.8f)
        val dst = FloatArray(10) { FaceAlignment.ARCFACE_TEMPLATE[it] * 8f / 112f }
        val m = FaceAlignment.similarityTransform(src, dst)
        assertArrayEquals(floatArrayOf(0.3462f, -0.010469f, -0.128466f, 0.010469f, 0.3462f, 0.547739f), m, 1e-4f)

        val out = FloatArray(3 * 8 * 8)
        FaceAlignment.warpToRgbPlanes(pixels, width, height, m, 8, out)

        val zeros = List(8) { 0 }
        val expected = listOf(
            zeros + listOf(
                7, 27, 47, 67, 87, 106, 126, 146, 16, 36, 56, 76, 96, 116, 136, 156,
                25, 45, 65, 85, 105, 125, 145, 165, 35, 54, 74, 94, 114, 134, 154, 174,
                44, 64, 84, 104, 124, 144, 163, 183, 53, 73, 93, 113, 133, 153, 173, 193,
                62, 82, 102, 122, 142, 162, 182, 202,
            ),
            zeros + listOf(
                196, 184, 173, 162, 150, 139, 128, 116, 190, 178, 167, 156, 144, 133, 121, 110,
                184, 172, 161, 149, 138, 127, 115, 104, 177, 166, 155, 143, 132, 121, 109, 98,
                171, 160, 149, 137, 126, 114, 103, 92, 165, 154, 142, 131, 120, 108, 97, 86,
                159, 148, 136, 125, 114, 102, 91, 79,
            ),
            zeros + listOf(
                18, 26, 34, 42, 51, 59, 67, 75, 32, 41, 49, 57, 65, 73, 82, 90,
                47, 55, 64, 72, 80, 88, 96, 105, 62, 70, 78, 86, 95, 103, 111, 119,
                76, 85, 93, 101, 109, 118, 126, 134, 91, 99, 108, 116, 124, 132, 140, 149,
                106, 114, 122, 131, 139, 147, 155, 163,
            ),
        ).flatten()
        expected.forEachIndexed { i, value ->
            assertTrue("value $i: ${out[i]} vs $value", abs(out[i] - value) <= 1f)
        }
    }

    @Test
    fun detectorInputIsBgrPlanesPaddedWithZeros() {
        val pixels = IntArray(3 * 2) { i ->
            val x = i % 3
            val y = i / 3
            (0xFF shl 24) or ((10 * x + y) shl 16) or ((100 + x) shl 8) or (200 + y)
        }
        val out = FloatArray(3 * 4 * 4) { -1f }
        YuNetDecoder.fillInput(pixels, 3, 2, 4, out)
        for (y in 0 until 4) for (x in 0 until 4) {
            val inside = x < 3 && y < 2
            val o = y * 4 + x
            assertEquals(if (inside) 200f + y else 0f, out[o])
            assertEquals(if (inside) 100f + x else 0f, out[16 + o])
            assertEquals(if (inside) 10f * x + y else 0f, out[32 + o])
        }
    }

    @Test
    fun fitScalesTheLongestSideToTheInput() {
        assertEquals(YuNetDecoder.Fit(0.5f, 64, 32), YuNetDecoder.fit(128, 64, 64))
        assertEquals(YuNetDecoder.Fit(2f, 640, 480), YuNetDecoder.fit(320, 240, 640))
    }

    @Test
    fun decodeFollowsTheYuNetAnchorLayoutAndNmsDropsDuplicates() {
        val inputSize = 64
        val outputs = HashMap<String, FloatArray>()
        for (stride in YuNetDecoder.STRIDES) {
            val n = (inputSize / stride) * (inputSize / stride)
            outputs["cls_$stride"] = FloatArray(n)
            outputs["obj_$stride"] = FloatArray(n)
            outputs["bbox_$stride"] = FloatArray(4 * n)
            outputs["kps_$stride"] = FloatArray(10 * n)
        }
        fun anchor(stride: Int, index: Int, cls: Float, bbox: FloatArray, kps: Float = 0f) {
            outputs.getValue("cls_$stride")[index] = cls
            outputs.getValue("obj_$stride")[index] = 1f
            bbox.copyInto(outputs.getValue("bbox_$stride"), 4 * index)
            outputs.getValue("kps_$stride").fill(kps, 10 * index, 10 * index + 10)
        }
        // Stride 16, row 1, col 2: score sqrt(0.81) = 0.9, box (20,16)-(52,32) in input px.
        anchor(16, 1 * 4 + 2, 0.81f, floatArrayOf(0.25f, 0.5f, ln(2f), 0f), kps = 0.5f)
        // The same box from stride 8 at a lower score: removed by NMS.
        anchor(8, 3 * 8 + 4, 0.64f, floatArrayOf(0.5f, 0f, ln(4f), ln(2f)))
        // Below the score threshold.
        anchor(32, 0, 0.25f, floatArrayOf(0f, 0f, 0f, 0f))
        // Runs past the bottom-right corner: clipped to the image.
        anchor(32, 3, 1f, floatArrayOf(0.9f, 0.9f, ln(2f), ln(2f)))

        val candidates = YuNetDecoder.decode(outputs, inputSize, scale = 0.5f, imageWidth = 128, imageHeight = 64, scoreThreshold = 0.7f)
        assertArrayEquals(floatArrayOf(0.8f, 0.9f, 1f), candidates.map { it.confidence }.toFloatArray(), 1e-6f)

        val kept = YuNetDecoder.nonMaxSuppression(candidates, 0.3f)
        assertEquals(2, kept.size)
        val edge = kept[0]
        assertEquals(1f, edge.confidence, 1e-6f)
        assertArrayEquals(floatArrayOf(0.45f, 0.9f, 1f, 1f), floatArrayOf(edge.left, edge.top, edge.right, edge.bottom), 1e-5f)
        val face = kept[1]
        assertEquals(0.9f, face.confidence, 1e-6f)
        assertArrayEquals(floatArrayOf(0.3125f, 0.5f, 0.8125f, 1f), floatArrayOf(face.left, face.top, face.right, face.bottom), 1e-5f)
        assertArrayEquals(FloatArray(10) { if (it % 2 == 0) 0.625f else 0.75f }, face.landmarks, 1e-5f)
    }
}
