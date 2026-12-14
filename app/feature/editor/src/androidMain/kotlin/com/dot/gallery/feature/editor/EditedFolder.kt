/*
 * SPDX-FileCopyrightText: 2023-2026 IacobIacob01
 * SPDX-License-Identifier: Apache-2.0
 */

package com.dot.gallery.feature.editor

import android.os.Environment
import com.dot.gallery.feature.editor.generated.resources.Res
import com.dot.gallery.feature.editor.generated.resources.edited_folder_name
import org.jetbrains.compose.resources.getString

/** Public folder that edited copies are saved to. Its name follows the app language. */
object EditedFolder {

    private const val FALLBACK_NAME = "Edited"
    private const val INVALID_CHARS = "/\\:*?\"<>|"

    /** Localized, MediaStore-safe name of the edited folder, e.g. `Edited`. */
    suspend fun name(): String = folderName(getString(Res.string.edited_folder_name))

    /** MediaStore relative path of the edited folder, e.g. `Pictures/Edited`. */
    suspend fun relativePath(): String = Environment.DIRECTORY_PICTURES + "/" + name()

    /** Makes [raw] a safe folder name: no path or control characters, no trailing dots, `Edited` if blank. */
    fun folderName(raw: String): String {
        val cleaned = raw
            .filterNot { it in INVALID_CHARS || it.isISOControl() }
            .trim()
            .trimEnd('.')
            .trim()
        return cleaned.ifBlank { FALLBACK_NAME }
    }
}
