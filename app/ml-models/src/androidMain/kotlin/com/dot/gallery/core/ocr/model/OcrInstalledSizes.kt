/*
 * SPDX-FileCopyrightText: 2023-2026 IacobIacob01
 * SPDX-License-Identifier: Apache-2.0
 */

package com.dot.gallery.core.ocr.model

import com.dot.gallery.core.ocr.catalog.OcrModelRole

/**
 * Which installed pack is charged for each stored model, so a shared file is counted once. The first
 * installed pack in [packs] carries the shared finder (the detector and the orientation model); each
 * recognizer is charged to the first installed pack that uses it.
 */
object OcrInstalledSizes {
    data class Model(val id: String, val role: OcrModelRole, val sizeBytes: Long)

    /** The pack that carries the shared finder, or null when no pack is installed. */
    fun finderCarrier(packs: List<Pair<String, List<Model>>>): String? = packs.firstOrNull()?.first

    /** Bytes charged to each pack in [packs] (given in catalog order). */
    fun charged(packs: List<Pair<String, List<Model>>>): Map<String, Long> {
        val finder = finderCarrier(packs)
        val recognizerCarriers = HashMap<String, String>()
        packs.forEach { (packId, models) ->
            models.filter { it.role == OcrModelRole.RECOGNIZER }.forEach { recognizerCarriers.putIfAbsent(it.id, packId) }
        }
        return packs.associate { (packId, models) ->
            val recognizer = models
                .filter { it.role == OcrModelRole.RECOGNIZER && recognizerCarriers[it.id] == packId }
                .sumOf { it.sizeBytes }
            val shared = if (packId == finder) {
                models.filter { it.role == OcrModelRole.DETECTOR || it.role == OcrModelRole.ORIENTATION }.sumOf { it.sizeBytes }
            } else {
                0L
            }
            packId to recognizer + shared
        }
    }
}
