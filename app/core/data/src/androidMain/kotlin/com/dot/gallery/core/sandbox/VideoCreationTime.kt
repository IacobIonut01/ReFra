/*
 * SPDX-FileCopyrightText: 2023-2026 IacobIacob01
 * SPDX-License-Identifier: Apache-2.0
 */

package com.dot.gallery.core.sandbox

import com.dot.gallery.domain.model.parseCaptureTimestamp
import com.drew.metadata.Metadata
import java.util.Date

/**
 * Creation time of a parsed video in epoch milliseconds, or null when the file has none.
 *
 * metadata-extractor keeps the times of MP4 and MOV headers as a [Date] and describes them as
 * `Sun Jul 14 15:30:15 +00:00 2024`, which [parseCaptureTimestamp] does not read, so the date
 * itself is used. The headers count from 1904 and hold zero when the time is unknown. Like
 * MediaStore, this skips everything up to 1970.
 */
fun Metadata.videoCreationTimestamp(): Long? = directories.asSequence()
    .flatMap { directory -> directory.tags.asSequence().map { tag -> directory to tag } }
    .filter { (_, tag) ->
        tag.tagName.contains("creation", ignoreCase = true) ||
            tag.tagName.contains("date/time original", ignoreCase = true)
    }
    .firstNotNullOfOrNull { (directory, tag) ->
        val time = (directory.getObject(tag.tagType) as? Date)?.time
            ?: parseCaptureTimestamp(tag.description)
        time?.takeIf { it > 0L }
    }
