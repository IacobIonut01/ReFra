/*
 * SPDX-FileCopyrightText: 2023-2026 IacobIacob01
 * SPDX-License-Identifier: Apache-2.0
 */

package com.dot.gallery.core.util

import com.dot.gallery.core.logging.printWarn
import com.dot.gallery.domain.model.MediaContentRevisions
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/**
 * [MediaContentRevisions.Store] in a small text file, one `id=revision` line per rewritten media.
 * It belongs in `noBackupFilesDir`: media ids do not carry over to another device. Only the newest
 * [maxEntries] revisions are kept.
 */
class MediaContentRevisionFile(
    private val file: File,
    private val maxEntries: Int = MAX_ENTRIES,
) : MediaContentRevisions.Store {

    @Synchronized
    override fun load(): Map<Long, Long> = runCatching {
        if (!file.exists()) return@runCatching emptyMap()
        file.readLines().mapNotNull { line ->
            val id = line.substringBefore('=').toLongOrNull()
            val revision = line.substringAfter('=', "").toLongOrNull()
            if (id != null && revision != null) id to revision else null
        }.toMap()
    }.getOrElse { error ->
        printWarn("media-ops.revision", "Content revisions unreadable", ctx = mapOf("error" to "${error.message}"))
        emptyMap()
    }

    @Synchronized
    override fun save(mediaId: Long, revision: Long) {
        runCatching {
            val kept = (load() + (mediaId to revision)).entries
                .sortedByDescending { it.value }
                .take(maxEntries)
            val staging = File(file.parentFile, "${file.name}.tmp")
            staging.writeText(kept.joinToString(separator = "\n", postfix = "\n") { "${it.key}=${it.value}" })
            Files.move(staging.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
        }.onFailure { error ->
            printWarn("media-ops.revision", "Content revision not saved", ctx = mapOf("error" to "${error.message}"))
        }
    }

    private companion object {
        const val MAX_ENTRIES = 2_048
    }
}
