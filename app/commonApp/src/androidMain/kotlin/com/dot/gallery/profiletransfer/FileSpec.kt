/* SPDX-License-Identifier: Apache-2.0 */

package com.dot.gallery.profiletransfer

import org.json.JSONObject

/** Metadata belongs to one granted stream, never to a filename or an array position. */
data class FileSpec(
    val transferId: String,
    val fileId: String,
    val origin: String,
    val filename: String,
    val relativePath: String,
    val mimeType: String,
    val sizeBytes: Long,
    val sha256: String,
    val dateTaken: Long,
) {
    fun json() = JSONObject().put("protocolVersion", 1).put("transferId", transferId)
        .put("fileId", fileId).put("origin", origin).put("filename", filename)
        .put("relativePath", relativePath).put("mimeType", mimeType)
        .put("sizeBytes", sizeBytes).put("sha256", sha256).put("dateTaken", dateTaken)

    companion object {
        const val COLUMN = "refra_transfer_v1"
        const val MAX_FILES = 200
        const val MAX_METADATA_BYTES = 16_384

        fun parse(raw: String): FileSpec {
            require(raw.length <= MAX_METADATA_BYTES)
            val o = JSONObject(raw)
            require(o.getInt("protocolVersion") == 1) { "Unsupported protocol" }
            return FileSpec(
                uuid(o.getString("transferId")), uuid(o.getString("fileId")),
                uuid(o.getString("origin")), safeFilename(o.getString("filename")),
                safePath(o.getString("relativePath")), safeMime(o.getString("mimeType")),
                o.getLong("sizeBytes").also { require(it >= 0) },
                o.getString("sha256").also { require(it.matches(Regex("[0-9a-f]{64}"))) },
                o.getLong("dateTaken").also { require(it >= 0) },
            )
        }
    }
}
