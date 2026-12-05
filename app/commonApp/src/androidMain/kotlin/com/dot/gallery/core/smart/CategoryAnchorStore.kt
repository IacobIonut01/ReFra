/*
 * SPDX-FileCopyrightText: 2023-2026 IacobIacob01
 * SPDX-License-Identifier: Apache-2.0
 */

package com.dot.gallery.core.smart

import android.content.Context
import com.dot.gallery.core.logging.printInfo
import com.dot.gallery.core.logging.printWarn
import com.dot.gallery.core.ml.CategoryAnchors
import com.dot.gallery.core.ml.CategoryCalibration
import com.dot.gallery.core.ml.SearchModel
import com.dot.gallery.core.ml.UserConstruction
import com.dot.gallery.core.ml.buildCategoryAnchors
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.security.MessageDigest
import javax.inject.Inject
import kotlin.system.measureTimeMillis

/**
 * Keeps [CategoryAnchors] on disk. Building them costs one text embedding per ensemble prompt of every default
 * category, so they are computed once per engine and revision and read back afterwards. The files are derived
 * data and live under noBackupFilesDir.
 */
class CategoryAnchorStore @Inject constructor(private val appContext: Context) {

    private val directory: File get() = File(appContext.noBackupFilesDir, DIRECTORY)

    /**
     * The anchors for [model] at [revision] (the categories revision tag and processor revision). Loads the stored
     * copy when it matches, otherwise computes it through [embed] and stores it.
     */
    fun anchorsFor(
        model: SearchModel,
        revision: String,
        dimension: Int,
        embed: (String) -> FloatArray,
    ): CategoryAnchors {
        val calibration = model.categoryCalibration
        val file = fileFor(model, revision)
        read(file, calibration, revision, dimension)?.let { return it }
        var anchors: CategoryAnchors? = null
        val elapsed = measureTimeMillis { anchors = buildCategoryAnchors(calibration, embed) }
        printInfo("ml.categories", "built anchors for ${model.name} in ${elapsed}ms")
        val built = checkNotNull(anchors)
        write(file, model, built, revision, dimension)
        return built
    }

    private fun fileFor(model: SearchModel, revision: String): File {
        val digest = MessageDigest.getInstance("SHA-256").digest(revision.toByteArray())
        val key = digest.take(8).joinToString("") { "%02x".format(it.toInt() and 0xff) }
        return File(directory, "${model.name}-$key.bin")
    }

    private fun read(file: File, calibration: CategoryCalibration, revision: String, dimension: Int): CategoryAnchors? {
        if (!file.isFile) return null
        return try {
            DataInputStream(file.inputStream().buffered()).use { input ->
                check(input.readInt() == MAGIC) { "bad magic" }
                check(input.readUTF() == revision) { "revision mismatch" }
                check(input.readInt() == dimension) { "dimension mismatch" }
                val count = input.readInt()
                check(count == calibration.defaults.size) { "default count mismatch" }
                val pooled = LinkedHashMap<String, FloatArray>(count)
                repeat(count) {
                    val name = input.readUTF()
                    pooled[name] = input.readVector(dimension)
                }
                check(pooled.keys == calibration.defaults.values.map { it.name }.toSet()) { "default names mismatch" }
                val joined = if (input.readBoolean()) input.readVector(dimension) else null
                check((joined != null) == (calibration.userConstruction == UserConstruction.JOINED)) {
                    "joined bank mismatch"
                }
                CategoryAnchors(pooled, joined)
            }
        } catch (error: Exception) {
            printWarn("ml.categories", "anchors unreadable, recomputing: ${file.name}", mapOf("error" to error.toString()))
            null
        }
    }

    private fun write(file: File, model: SearchModel, anchors: CategoryAnchors, revision: String, dimension: Int) {
        directory.mkdirs()
        val temp = File(directory, "${file.name}.tmp")
        DataOutputStream(temp.outputStream().buffered()).use { output ->
            output.writeInt(MAGIC)
            output.writeUTF(revision)
            output.writeInt(dimension)
            output.writeInt(anchors.pooled.size)
            for ((name, vector) in anchors.pooled) {
                output.writeUTF(name)
                output.writeVector(vector)
            }
            val joined = anchors.joinedBank
            output.writeBoolean(joined != null)
            joined?.let { output.writeVector(it) }
        }
        check(temp.renameTo(file)) { "could not store anchors at ${file.path}" }
        directory.listFiles { f -> f.name.startsWith("${model.name}-") && f != file }?.forEach { it.delete() }
    }

    private fun DataInputStream.readVector(dimension: Int): FloatArray = FloatArray(dimension) { readFloat() }

    private fun DataOutputStream.writeVector(vector: FloatArray) {
        for (value in vector) writeFloat(value)
    }

    private companion object {
        const val DIRECTORY = "categories/anchors"
        const val MAGIC = 0x43414e31
    }
}
