/*
 * SPDX-FileCopyrightText: 2023-2026 IacobIacob01
 * SPDX-License-Identifier: Apache-2.0
 */

package com.dot.gallery.core.ocr.model

import com.dot.gallery.core.ocr.catalog.OcrCatalogModel
import com.dot.gallery.core.ocr.catalog.OcrCatalogPack
import com.dot.gallery.core.ocr.catalog.OcrModelRole

/**
 * Packs that are partly on the device. A pack is incomplete when one of its own models (its recognizer)
 * is installed or linked but another model it needs is not. The shared text finder and text direction
 * models alone make no pack incomplete, since every pack uses them.
 */
object OcrPackCompleteness {
    /** The roles of [missing], the models [pack] still lacks, when the pack is incomplete; otherwise null. */
    fun missingRoles(pack: OcrCatalogPack, missing: List<OcrCatalogModel>): List<OcrModelRole>? {
        if (missing.isEmpty() || pack.rootModelIds.all { id -> missing.any { it.id == id } }) return null
        return missing.map { it.role }.distinct()
    }

    /** The incomplete packs among [packs], grouped by the roles they still need, in the order given. */
    fun stillNeeded(packs: List<OcrCatalogPack>, missing: (String) -> List<OcrCatalogModel>): Map<List<OcrModelRole>, List<String>> =
        packs.mapNotNull { pack -> missingRoles(pack, missing(pack.id))?.let { it to pack.id } }
            .groupBy({ it.first }, { it.second })
}
