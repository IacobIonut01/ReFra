/*
 * SPDX-FileCopyrightText: 2023-2026 IacobIacob01
 * SPDX-License-Identifier: Apache-2.0
 */

package com.dot.gallery.core.ocr.model

import com.dot.gallery.core.ocr.catalog.OcrModelCatalog
import java.io.File

/**
 * Deletes what no current catalog model needs under [root] (`<model id>/<sha256>/<file>`): directories of
 * models the catalog no longer has, and hash directories other than a model's current one. Returns the
 * removed paths relative to [root].
 */
object OcrModelFilesPruner {
    fun prune(root: File, catalog: OcrModelCatalog): List<String> {
        val models = catalog.models.associateBy { it.id }
        val removed = ArrayList<String>()
        root.listFiles().orEmpty().filter { it.isDirectory }.forEach { dir ->
            val model = models[dir.name]
            if (model == null) {
                if (dir.deleteRecursively()) removed += dir.name
                return@forEach
            }
            dir.listFiles().orEmpty()
                .filter { it.isDirectory && it.name != model.onnx.sha256 }
                .forEach { stale -> if (stale.deleteRecursively()) removed += "${dir.name}/${stale.name}" }
        }
        return removed
    }
}
