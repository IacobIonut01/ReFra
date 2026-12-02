/*
 * SPDX-FileCopyrightText: 2023-2026 IacobIacob01
 * SPDX-License-Identifier: Apache-2.0
 */

package com.dot.gallery.core.ocr.engine

import kotlin.math.roundToInt

/**
 * The detector's input size, as the PP-OCRv5 pipeline sets it (`limit_side_len: 64`,
 * `limit_type: min`, `max_side_limit: 4000`): the image keeps its own resolution unless its short side
 * is under 64 (scaled up) or its long side is over 4000 (scaled down), then each side is rounded to a
 * multiple of 32. The model's own 960 px default shrank a 2048 px photo by half and lost small text.
 */
object OcrDetectorInput {
    const val MIN_SIDE = 64
    const val MAX_SIDE = 4_000

    fun size(width: Int, height: Int, maxSide: Int = MAX_SIDE): Pair<Int, Int>? {
        if (width <= 0 || height <= 0 || maxSide < MIN_SIDE) return null
        var scale = if (minOf(width, height) < MIN_SIDE) MIN_SIDE.toDouble() / minOf(width, height) else 1.0
        var scaledWidth = width * scale
        var scaledHeight = height * scale
        if (maxOf(scaledWidth, scaledHeight) > maxSide) {
            scale = maxSide / maxOf(scaledWidth, scaledHeight)
            scaledWidth *= scale
            scaledHeight *= scale
        }
        return roundTo32(scaledWidth.toInt()) to roundTo32(scaledHeight.toInt())
    }

    /** Long side of the first, cheap detection pass (the detector model's own default). */
    const val COARSE_SIDE = 960

    /** A box whose short side is at most this many detector pixels holds text too small to trust. */
    const val SMALL_TEXT_PIXELS = 12f

    /**
     * Whether a photo needs the full-resolution detection pass after the coarse one: some box found
     * at the coarse scale is so thin that its text, and lines like it, are likely missed or misread.
     * On a Pixel 10 Pro, 13 px text in a 2048 px photo was read on 13 of 24 lines at 960 px and on
     * all 24 at full size, while full size cost about 4 times the memory. Photos with no box at
     * the coarse scale are not read again.
     *
     * [boxShortSides] are in pixels of the image the boxes were found in; [coarseScale] is the
     * coarse detector input size divided by that image's size.
     */
    fun needsFinePass(boxShortSides: List<Float>, coarseScale: Float): Boolean =
        coarseScale < 1f && boxShortSides.any { it * coarseScale <= SMALL_TEXT_PIXELS }

    private fun roundTo32(value: Int): Int = maxOf(32, (value / 32.0).roundToInt() * 32)
}

/**
 * Groups recognizer crops into batches like PaddleOCR: sorted by width so a batch pads little, at most
 * [MAX_BATCH] crops (the pipeline's `batch_size: 6`), and no wider in total than [COLUMN_BUDGET]
 * input columns, which bounds the output (time steps × dictionary size) for large dictionaries.
 */
object OcrRecognitionBatches {
    const val MAX_BATCH = 6
    const val COLUMN_BUDGET = MAX_BATCH * 320

    /** Batches of indices into [textWidths]; each batch's input width is its widest crop (at least [minimumWidth]). */
    fun plan(textWidths: List<Int>, minimumWidth: Int): List<List<Int>> {
        require(minimumWidth > 0)
        val order = textWidths.indices.sortedWith(compareBy({ textWidths[it] }, { it }))
        val batches = ArrayList<List<Int>>()
        var current = ArrayList<Int>()
        for (index in order) {
            val width = maxOf(minimumWidth, textWidths[index])
            val fits = current.size < MAX_BATCH && (current.size + 1) * width <= COLUMN_BUDGET
            if (current.isNotEmpty() && !fits) {
                batches += current
                current = ArrayList()
            }
            current += index
        }
        if (current.isNotEmpty()) batches += current
        return batches
    }
}

/**
 * One recognizer model that reads the lines of some enabled packs: the packs share it, so they are one
 * reader. [id] is the recognizer model id; [primary] is the first pack, which the lines are attributed to.
 */
data class OcrReader(val id: String, val packIds: List<String>) {
    val primary: String get() = packIds.first()
}

object OcrReaders {
    /** Groups [packIds] (in recognition order) by the recognizer each pack uses; a group keeps its first pack's place. */
    fun plan(packIds: List<String>, recognizerOf: (String) -> String): List<OcrReader> =
        packIds.groupBy(recognizerOf).map { (id, packs) -> OcrReader(id, packs) }
}

/**
 * Chooses which readers read a line. The reader that has read most lines of the photo so far goes first
 * (a photo is mostly in one script; ties keep the caller's order); when it reads a line below
 * [ACCEPT_CONFIDENCE], up to [MAX_EXTRA_PACKS] more readers try and the most confident wins. Lines read
 * below [FLIP_BELOW] are tried again turned 180°, which upside-down text needs, and the turned reading
 * wins only by [FLIP_MARGIN] and at least [FLIP_MIN_CONFIDENCE]: short noise on foliage reads as weak text,
 * and turned upside down it would otherwise replace an upright read.
 */
class OcrPackRouter(private val packIds: List<String>) {
    private val wins = HashMap<String, Int>()

    fun order(): List<String> = packIds.withIndex()
        .sortedWith(compareBy({ -(wins[it.value] ?: 0) }, { it.index }))
        .map { it.value }
        .take(1 + MAX_EXTRA_PACKS)

    fun record(packId: String) {
        wins[packId] = (wins[packId] ?: 0) + 1
    }

    companion object {
        const val ACCEPT_CONFIDENCE = 0.80f
        const val MAX_EXTRA_PACKS = 2
        const val FLIP_BELOW = 0.70f
        const val FLIP_MARGIN = 0.05f
        const val FLIP_MIN_CONFIDENCE = 0.85f

        /** Whether a line read with [confidence] (null: nothing read) should be tried by the next pack. */
        fun needsAnotherPack(confidence: Float?): Boolean = confidence == null || confidence < ACCEPT_CONFIDENCE

        fun triesFlip(confidence: Float): Boolean = confidence < FLIP_BELOW

        fun prefersFlipped(upright: Float, flipped: Float): Boolean =
            flipped >= upright + FLIP_MARGIN && flipped >= FLIP_MIN_CONFIDENCE
    }
}

/**
 * Which recognized lines are kept. Text on foliage, fences and gates is read as short low-confidence
 * noise, so a line must be confident and carry a letter or digit, and a line of two or fewer display
 * columns (a CJK character counts as two) must be very confident. [VERSION] goes into the text index
 * revision: changing the rule re-reads the indexed photos.
 */
object OcrLineAcceptance {
    const val MIN_CONFIDENCE = 0.60f
    const val SHORT_WIDTH = 2
    const val SHORT_CONFIDENCE = 0.90f
    const val VERSION = "a1"

    fun accepts(text: String, confidence: Float): Boolean {
        val trimmed = text.trim()
        if (trimmed.isEmpty() || confidence < MIN_CONFIDENCE) return false
        if (trimmed.codePoints().noneMatch(::isLetterOrDigit)) return false
        return displayWidth(trimmed) > SHORT_WIDTH || confidence >= SHORT_CONFIDENCE
    }

    private fun isLetterOrDigit(codePoint: Int): Boolean = when (Character.getType(codePoint)) {
        Character.UPPERCASE_LETTER.toInt(), Character.LOWERCASE_LETTER.toInt(), Character.TITLECASE_LETTER.toInt(),
        Character.MODIFIER_LETTER.toInt(), Character.OTHER_LETTER.toInt(), Character.DECIMAL_DIGIT_NUMBER.toInt(),
        Character.LETTER_NUMBER.toInt(), Character.OTHER_NUMBER.toInt() -> true
        else -> false
    }

    private fun displayWidth(text: String): Int = text.codePoints().map { codePoint ->
        when (Character.UnicodeScript.of(codePoint)) {
            Character.UnicodeScript.HAN, Character.UnicodeScript.HIRAGANA, Character.UnicodeScript.KATAKANA -> 2
            else -> 1
        }
    }.sum()
}

/**
 * The text index revision: changes when the detector, the orientation model, the line rule or any
 * recognizer changes, so indexed photos are read again. [packs] pairs each enabled pack with its
 * recognizer's SHA-256; a model's hash is cut to 12 characters.
 */
object OcrRevision {
    fun of(detectorSha: String, orientationSha: String?, packs: Collection<Pair<String, String>>): String =
        "ocr2:" + detectorSha.take(12) + ":" + (orientationSha?.take(12) ?: "-") + ":" + OcrLineAcceptance.VERSION +
            ":" + packs.sortedBy { it.first }.joinToString(",") { (packId, sha) -> "$packId:${sha.take(12)}" }
}
