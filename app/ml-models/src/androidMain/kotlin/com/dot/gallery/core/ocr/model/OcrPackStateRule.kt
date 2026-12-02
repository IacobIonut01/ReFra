/*
 * SPDX-FileCopyrightText: 2023-2026 IacobIacob01
 * SPDX-License-Identifier: Apache-2.0
 */

package com.dot.gallery.core.ocr.model

/** Whether one model of a pack's closure is on the device: downloaded, validly linked, or not. */
enum class OcrModelAvailability { INSTALLED, LINKED, MISSING, BROKEN_LINK }

object OcrPackStateRule {
    /**
     * The state of a pack from its progress entry and its models in closure order. A download in flight wins.
     * A failed or stale entry gives way once every model is on the device, so a retry or a picked file that
     * completes the pack shows it as ready. Otherwise the first missing or broken model decides.
     */
    fun resolve(progress: OcrPackState?, models: List<OcrModelAvailability>): OcrPackState {
        val allAvailable = models.all { it == OcrModelAvailability.INSTALLED || it == OcrModelAvailability.LINKED }
        if (progress != null) {
            val stale = progress is OcrPackState.Failed || progress == OcrPackState.NeedsReadding
            if (!(stale && allAvailable)) return progress
        }
        var linked = false
        for (model in models) {
            when (model) {
                OcrModelAvailability.INSTALLED -> Unit
                OcrModelAvailability.LINKED -> linked = true
                OcrModelAvailability.MISSING -> return OcrPackState.NotInstalled
                OcrModelAvailability.BROKEN_LINK -> return OcrPackState.NeedsReadding
            }
        }
        return if (linked) OcrPackState.Linked else OcrPackState.Installed
    }
}
