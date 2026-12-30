/*
 * SPDX-FileCopyrightText: 2023-2026 IacobIacob01
 * SPDX-License-Identifier: Apache-2.0
 */

package com.dot.gallery.core.ml

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.graphics.Bitmap
import androidx.core.graphics.scale
import java.nio.FloatBuffer
import java.util.Collections
import com.dot.gallery.core.logging.printWarn

/**
 * On-device face detection ([FaceModel.detectorGroup], YuNet with five landmarks) and face
 * embedding ([FaceModel.embedderGroup], SFace on a landmark-aligned 112x112 crop -> 128-d). Powers
 * the editor's auto face-blur and the Person-grouping indexer. Detection and recognition are
 * independent so auto-blur works with only the detector installed.
 *
 * Not thread-safe; create one instance per worker/session and [close] it when done.
 */
class FaceHelper(
    private val modelManager: ModelManager,
    private val model: FaceModel = FaceModel.DEFAULT,
) {

    // Lazy: creating it loads libonnxruntime.so, which offline NoML builds do not ship.
    // Session setup reaches it only after the model readiness check.
    private val ortEnv: OrtEnvironment by lazy { OrtEnvironment.getEnvironment() }

    private var detectSession: OrtSession? = null
    private var recogSession: OrtSession? = null
    private val detectInput = FloatArray(3 * model.detectionSize * model.detectionSize)
    private val recognitionInput = FloatArray(3 * RECOG_SIZE * RECOG_SIZE)

    val isDetectionAvailable: Boolean get() = modelManager.isReady(model.detectorGroup)
    val isRecognitionAvailable: Boolean get() = modelManager.isReady(model.embedderGroup)

    private fun options() = OrtSession.SessionOptions().apply {
        setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
        setIntraOpNumThreads(Runtime.getRuntime().availableProcessors().coerceIn(2, 4))
    }

    private fun detector(): OrtSession {
        detectSession?.let { return it }
        if (!isDetectionAvailable) throw ModelsNotAvailableException()
        val file = modelManager.getModelFile(model.detectorGroup.files.first())
        return ortEnv.createSession(file.absolutePath, options()).also { detectSession = it }
    }

    private fun recognizer(): OrtSession {
        recogSession?.let { return it }
        if (!isRecognitionAvailable) throw ModelsNotAvailableException()
        val file = modelManager.getModelFile(model.embedderGroup.files.first())
        return ortEnv.createSession(file.absolutePath, options()).also { recogSession = it }
    }

    /**
     * Detect faces in [bitmap]. Returns boxes and landmarks in normalized [0,1] coordinates of
     * [bitmap], filtered by [scoreThreshold] and de-duplicated with non-max suppression.
     */
    fun detect(bitmap: Bitmap, scoreThreshold: Float = 0.7f): List<DetectedFaceBox> {
        val session = detector()
        val size = model.detectionSize
        val fit = YuNetDecoder.fit(bitmap.width, bitmap.height, size)
        val resized = if (fit.width == bitmap.width && fit.height == bitmap.height) bitmap
            else bitmap.scale(fit.width, fit.height)
        val pixels = IntArray(fit.width * fit.height)
        resized.getPixels(pixels, 0, fit.width, 0, 0, fit.width, fit.height)
        if (resized !== bitmap) resized.recycle()
        YuNetDecoder.fillInput(pixels, fit.width, fit.height, size, detectInput)

        val tensor = OnnxTensor.createTensor(
            ortEnv, FloatBuffer.wrap(detectInput), longArrayOf(1, 3, size.toLong(), size.toLong())
        )
        val outputs = tensor.use {
            session.run(Collections.singletonMap(session.inputNames.first(), tensor)).use { results ->
                results.associate { (name, value) ->
                    val buffer = (value as OnnxTensor).floatBuffer
                    name to FloatArray(buffer.remaining()).also { buffer.get(it) }
                }
            }
        }
        val candidates = YuNetDecoder.decode(outputs, size, fit.scale, bitmap.width, bitmap.height, scoreThreshold)
        return YuNetDecoder.nonMaxSuppression(candidates, NMS_THRESHOLD)
    }

    /**
     * L2-normalized embeddings for [faces] detected in [bitmap], each aligned onto the ArcFace
     * template from its landmarks. An entry is null when the recognition model is unavailable, the
     * face has no landmarks or inference fails.
     */
    fun embed(bitmap: Bitmap, faces: List<DetectedFaceBox>): List<FloatArray?> {
        if (faces.isEmpty()) return emptyList()
        if (!isRecognitionAvailable) return faces.map { null }
        val width = bitmap.width
        val height = bitmap.height
        val pixels = IntArray(width * height)
        bitmap.getPixels(pixels, 0, width, 0, 0, width, height)
        return faces.map { face ->
            val landmarks = face.landmarks ?: return@map null
            try {
                val points = FloatArray(10) { i -> landmarks[i] * if (i % 2 == 0) width else height }
                val matrix = FaceAlignment.similarityTransform(points, FaceAlignment.ARCFACE_TEMPLATE)
                FaceAlignment.warpToRgbPlanes(pixels, width, height, matrix, RECOG_SIZE, recognitionInput)
                val session = recognizer()
                val tensor = OnnxTensor.createTensor(
                    ortEnv,
                    FloatBuffer.wrap(recognitionInput),
                    longArrayOf(1, 3, RECOG_SIZE.toLong(), RECOG_SIZE.toLong())
                )
                tensor.use {
                    session.run(Collections.singletonMap(session.inputNames.first(), tensor)).use { out ->
                        @Suppress("UNCHECKED_CAST")
                        l2Normalize((out[0].value as Array<FloatArray>)[0])
                    }
                }
            } catch (e: Exception) {
                printWarn("ml.faces", "Face embedding failed", mapOf("error" to e.toString()))
                null
            }
        }
    }

    fun close() {
        runCatching { detectSession?.close() }
        runCatching { recogSession?.close() }
        detectSession = null
        recogSession = null
    }

    companion object {
        private const val RECOG_SIZE = 112
        private const val NMS_THRESHOLD = 0.3f

        fun l2Normalize(v: FloatArray): FloatArray {
            var sum = 0f
            for (x in v) sum += x * x
            val norm = kotlin.math.sqrt(sum).coerceAtLeast(1e-10f)
            return FloatArray(v.size) { v[it] / norm }
        }

        /** Cosine similarity of two L2-normalized vectors (== dot product). */
        fun cosine(a: FloatArray, b: FloatArray): Float {
            if (a.size != b.size) return -1f
            var dot = 0f
            for (i in a.indices) dot += a[i] * b[i]
            return dot
        }
    }
}
