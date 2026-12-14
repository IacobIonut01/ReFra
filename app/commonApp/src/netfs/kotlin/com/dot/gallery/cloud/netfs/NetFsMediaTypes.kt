/*
 * SPDX-FileCopyrightText: 2023-2026 IacobIacob01
 * SPDX-License-Identifier: Apache-2.0
 */

package com.dot.gallery.cloud.netfs

/** File extensions the SMB/NFS scanner indexes as media. */
internal val NETFS_MEDIA_EXTENSIONS = setOf(
    "jpg", "jpeg", "png", "gif", "webp", "bmp", "heif", "heic", "hif", "avif", "jxl",
    "mp4", "mkv", "mov", "avi", "webm", "3gp"
)

/** MIME type for a NetFS file path, from its extension; `application/octet-stream` when unknown. */
internal fun netFsMimeOf(path: String): String = when (path.substringAfterLast('.', "").lowercase()) {
    "jpg", "jpeg" -> "image/jpeg"
    "png" -> "image/png"
    "gif" -> "image/gif"
    "webp" -> "image/webp"
    "bmp" -> "image/bmp"
    "heif", "heic", "hif" -> "image/heif"
    "avif" -> "image/avif"
    "jxl" -> "image/jxl"
    "mp4" -> "video/mp4"
    "mkv" -> "video/x-matroska"
    "mov" -> "video/quicktime"
    "avi" -> "video/x-msvideo"
    "webm" -> "video/webm"
    "3gp" -> "video/3gpp"
    else -> "application/octet-stream"
}
