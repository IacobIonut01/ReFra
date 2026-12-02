/*
 * SPDX-FileCopyrightText: 2023-2026 IacobIacob01
 * SPDX-License-Identifier: Apache-2.0
 */

package com.dot.gallery.core.ocr.text

/**
 * Which dictionary classes a shared recognizer may emit for the scripts of the packs that use it. A
 * class is allowed when every code point of its token is in one of those scripts (COMMON and INHERITED
 * always are: digits, punctuation, combining marks). The blank and the appended space class always are.
 * A catalog script code with no mapping here allows nothing of its own.
 */
object OcrScriptMask {
    private val scriptsByCode: Map<String, Set<Character.UnicodeScript>> = mapOf(
        "Latn" to setOf(Character.UnicodeScript.LATIN),
        "Grek" to setOf(Character.UnicodeScript.GREEK),
        "Cyrl" to setOf(Character.UnicodeScript.CYRILLIC),
        "Hans" to setOf(Character.UnicodeScript.HAN),
        "Hant" to setOf(Character.UnicodeScript.HAN),
        "Jpan" to setOf(Character.UnicodeScript.HAN, Character.UnicodeScript.HIRAGANA, Character.UnicodeScript.KATAKANA),
        "Kore" to setOf(Character.UnicodeScript.HANGUL, Character.UnicodeScript.HAN),
        "Arab" to setOf(Character.UnicodeScript.ARABIC),
        "Deva" to setOf(Character.UnicodeScript.DEVANAGARI),
        "Thai" to setOf(Character.UnicodeScript.THAI),
        "Taml" to setOf(Character.UnicodeScript.TAMIL),
        "Telu" to setOf(Character.UnicodeScript.TELUGU),
    )

    fun allowedClasses(dictionary: List<String>, classCount: Int, blankIndex: Int, scripts: Collection<String>): BooleanArray {
        val allowedScripts = scripts.flatMapTo(HashSet()) { scriptsByCode[it].orEmpty() }
        return BooleanArray(classCount) { classIndex ->
            if (classIndex == blankIndex) return@BooleanArray true
            val token = CtcDecoder.dictionaryToken(dictionary, classCount, blankIndex, classIndex) ?: return@BooleanArray false
            token.codePoints().allMatch { codePoint ->
                val script = Character.UnicodeScript.of(codePoint)
                script == Character.UnicodeScript.COMMON || script == Character.UnicodeScript.INHERITED || script in allowedScripts
            }
        }
    }
}
