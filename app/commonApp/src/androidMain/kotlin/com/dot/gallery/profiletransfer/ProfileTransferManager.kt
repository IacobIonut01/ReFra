/* SPDX-License-Identifier: Apache-2.0 */

package com.dot.gallery.profiletransfer

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.MediaStore
import java.io.IOException
import org.json.JSONArray
import org.json.JSONObject

class ProfileTransferManager(private val context: Context) {
    private val cr = context.contentResolver
    private val journal = Journal(context)
    private val prefs = TransferPreferences(context)

    /** Preparation runs off the main thread. Media bytes are not staged in a cache. */
    fun prepare(uris: List<Uri>): String {
        prefs.load()
        require(prefs.enabled) { "Enable cross-profile transfers first" }
        require(uris.isNotEmpty() && uris.size <= FileSpec.MAX_FILES)
        require(uris.distinct().size == uris.size)
        val transferId = newId()
        val files = JSONArray()
        val installationId = prefs.installationId
        for (uri in uris) {
            require(uri.scheme == "content") { "Only local content URIs are supported" }
            require(uri.authority?.substringAfter('@') != "${context.packageName}.transfers")
            val info = sourceInfo(uri)
            val mime = safeMime(cr.getType(uri) ?: throw IOException("Missing media type"))
            // Fail closed if original access is unavailable. Android must not silently
            // redact EXIF location or deliver a transformed MediaStore representation.
            val readUri = originalReadUri(uri)
            val bytes = cr.openInputStream(readUri)?.use { digest(it) } ?: throw IOException("Source unavailable")
            // Providers may not expose RELATIVE_PATH. Do not silently flatten those albums.
            val relative = info.optString(MediaStore.MediaColumns.RELATIVE_PATH)
                .ifBlank { throw IOException("Source does not expose an album. Select MediaStore-backed local media.") }
            val spec = FileSpec(transferId, newId(), installationId,
                safeFilename(info.getString(MediaStore.MediaColumns.DISPLAY_NAME)), safePath(relative),
                mime, bytes.size, bytes.sha256, info.optLong(MediaStore.Images.ImageColumns.DATE_TAKEN).coerceAtLeast(0))
            files.put(JSONObject().put("spec", spec.json()).put("source", uri.toString())
                .put("readSource", readUri.toString())
                .put("snapshot", info).put("deleted", false))
        }
        journal.write("out", transferId, JSONObject().put("id", transferId)
            .put("created", System.currentTimeMillis()).put("operation", "MOVE")
            .put("state", SourceState.AWAITING_DESTINATION.name).put("files", files))
        return transferId
    }

    fun shareIntent(id: String): Intent {
        val record = journal.read("out", id)
        require(record.getString("state") != SourceState.CANCELLED.name)
        require(System.currentTimeMillis() - record.getLong("created") < GRANT_LIFETIME)
        val entries = record.getJSONArray("files")
        val specs = (0 until entries.length()).map { FileSpec.parse(entries.getJSONObject(it).getJSONObject("spec").toString()) }
        val uris = ArrayList(specs.map { spec ->
            Uri.Builder().scheme("content").authority("${context.packageName}.transfers")
                .appendPath("transfer").appendPath(id).appendPath(spec.fileId).build()
        })
        val mime = specs.map { it.mimeType }.distinct().let { types ->
            if (types.size == 1) types.single()
            else if (types.all { it.startsWith("image/") }) "image/*"
            else if (types.all { it.startsWith("video/") }) "video/*" else "*/*"
        }
        return Intent(if (uris.size == 1) Intent.ACTION_SEND else Intent.ACTION_SEND_MULTIPLE).apply {
            type = mime
            if (uris.size == 1) putExtra(Intent.EXTRA_STREAM, uris.first()) else putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
            clipData = ClipData.newRawUri("Media transfer", uris.first()).apply {
                uris.drop(1).forEach { addItem(ClipData.Item(it)) }
            }
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            putExtra(RETURN_TO_SOURCE, sourceGalleryReturn(context, id))
        }
    }

    private fun sourceInfo(uri: Uri): JSONObject {
        val fields = listOf(MediaStore.MediaColumns.DISPLAY_NAME, MediaStore.MediaColumns.SIZE,
            MediaStore.MediaColumns.RELATIVE_PATH, MediaStore.MediaColumns.DATE_MODIFIED,
            MediaStore.MediaColumns.DATE_ADDED, MediaStore.MediaColumns.GENERATION_MODIFIED,
            MediaStore.Images.ImageColumns.DATE_TAKEN, MediaStore.MediaColumns.OWNER_PACKAGE_NAME)
        return cr.query(uri, null, null, null, null)?.use { cursor ->
            check(cursor.moveToFirst()) { "Source no longer exists" }
            JSONObject().apply {
                fields.forEach { key ->
                    val i = cursor.getColumnIndex(key)
                    if (i >= 0 && !cursor.isNull(i)) put(key, cursor.getString(i))
                }
                if (uri.authority == MediaStore.AUTHORITY) {
                    put("storeVersion", MediaStore.getVersion(context, MediaStore.getVolumeName(uri)))
                }
            }
        } ?: throw IOException("Source metadata unavailable")
    }

    /** Explicit confirmation still cannot authorize a different/replaced source row. */
    fun deletionCandidates(id: String, confirmedIds: Set<String>): List<Uri> {
        val r = journal.read("out", id)
        require(r.getString("operation") == "MOVE")
        require(r.getString("state") !in setOf(SourceState.CANCELLED.name, SourceState.COMPLETED_USER_CONFIRMED.name)) {
            "Sharing is closed. Originals retained."
        }
        val result = mutableListOf<Uri>()
        val files = r.getJSONArray("files")
        for (i in 0 until files.length()) {
            val entry = files.getJSONObject(i)
            val spec = FileSpec.parse(entry.getJSONObject("spec").toString())
            if (spec.fileId !in confirmedIds || entry.optBoolean("deleted")) continue
            val source = Uri.parse(entry.getString("source"))
            val current = sourceInfo(source)
            val same = current.toString() == entry.getJSONObject("snapshot").toString()
            val typedMedia = source.authority == MediaStore.AUTHORITY &&
                source.pathSegments.let { it.size == 4 && it[1] in setOf("images", "video") && it[2] == "media" }
            require(same && typedMedia) {
                "Source changed or does not support scoped deletion"
            }
            val actual = cr.openInputStream(Uri.parse(entry.getString("readSource")))?.use { digest(it) } ?: throw IOException("Source unavailable")
            require(actual == Digest(spec.sizeBytes, spec.sha256)) { "Source bytes changed" }
            require(sourceInfo(source).toString() == current.toString()) { "Source changed during verification" }
            result += source
        }
        require(result.isNotEmpty()) { "No confirmed source files" }
        journal.update("out", id) { it.put("state", SourceState.DELETION_REQUESTED.name) }
        return result
    }

    fun reconcileDeletion(id: String) {
        journal.update("out", id) { r ->
            if (r.getString("state") == SourceState.CANCELLED.name) return@update
            val files = r.getJSONArray("files")
            for (i in 0 until files.length()) {
                val f = files.getJSONObject(i)
                val exists = runCatching { cr.query(Uri.parse(f.getString("source")), arrayOf("_id"), null, null, null)
                    ?.use { it.moveToFirst() } ?: true }.getOrDefault(true)
                if (!exists) f.put("deleted", true)
            }
            val allDeleted = (0 until files.length()).all { files.getJSONObject(it).optBoolean("deleted") }
            r.put("state", if (allDeleted) SourceState.COMPLETED_USER_CONFIRMED.name else SourceState.AWAITING_USER_CONFIRMATION.name)
        }
    }

    fun cancel(id: String) {
        journal.update("out", id) { it.put("state", SourceState.CANCELLED.name) }
        val entries = journal.read("out", id).getJSONArray("files")
        for (i in 0 until entries.length()) {
            val file = entries.getJSONObject(i).getJSONObject("spec").getString("fileId")
            context.revokeUriPermission(Uri.parse("content://${context.packageName}.transfers/transfer/$id/$file"), Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    }

    companion object { const val GRANT_LIFETIME = 24 * 60 * 60 * 1000L }
}

private fun originalReadUri(uri: Uri): Uri =
    if (uri.authority == MediaStore.AUTHORITY) MediaStore.setRequireOriginal(uri) else uri
