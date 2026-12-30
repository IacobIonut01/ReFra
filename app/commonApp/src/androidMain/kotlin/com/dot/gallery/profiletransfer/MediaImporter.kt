/* SPDX-License-Identifier: Apache-2.0 */

package com.dot.gallery.profiletransfer

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.provider.MediaStore
import com.dot.gallery.core.logging.printError
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.util.UUID
import org.json.JSONArray
import org.json.JSONObject

class MediaImporter(private val context: Context) {
    private val cr = context.contentResolver
    private val journal = Journal(context)

    /** Metadata is queried from each granted URI, independently of intent extras. */
    fun inspect(uris: List<Uri>): List<ReceivedFile> {
        require(uris.isNotEmpty() && uris.size <= FileSpec.MAX_FILES && uris.distinct().size == uris.size)
        val installationId = TransferPreferences(context).installationId
        val files = uris.map { uri ->
            require(uri.scheme == "content" && uri.authority != null)
            val raw = cr.query(uri, arrayOf(FileSpec.COLUMN), null, null, null)?.use {
                check(it.moveToFirst() && it.getColumnIndex(FileSpec.COLUMN) >= 0) { "Missing per-file transfer metadata" }
                it.getString(it.getColumnIndexOrThrow(FileSpec.COLUMN))
            } ?: throw IOException("Per-file metadata was not forwarded; source files retained")
            val spec = FileSpec.parse(raw)
            require(spec.origin != installationId) { "Same-installation transfer blocked" }
            require(cr.getType(uri) == spec.mimeType) { "MIME metadata mismatch" }
            ReceivedFile(uri, spec)
        }
        require(files.map { it.spec.transferId to it.spec.origin }.distinct().size == 1) { "Mixed transactions" }
        require(files.map { it.spec.fileId }.distinct().size == files.size) { "Duplicate file IDs" }
        return files
    }

    fun transactionId(files: List<ReceivedFile>): String = UUID.nameUUIDFromBytes(
        "${files.first().uri.authority}:${files.first().spec.origin}:${files.first().spec.transferId}".toByteArray(Charsets.UTF_8)
    ).toString()

    /** New MediaStore rows only. Existing media is never opened for writing. */
    fun import(files: List<ReceivedFile>, overrideAlbum: String?,
               cancelled: () -> Boolean = { false }, progress: (Int, Int) -> Unit = { _, _ -> }): Pair<Int, Int> {
        val id = transactionId(files)
        val existing = runCatching { journal.read("in", id) }.getOrNull()
        val record = existing ?: JSONObject().put("id", id).put("created", System.currentTimeMillis())
            .put("state", "IMPORTING").put("files", JSONArray())
        val entries = record.getJSONArray("files")
        // Make retries deterministic even if the destination setting later changes.
        for (f in files) {
            val spec = f.spec
            val entry = (0 until entries.length()).map { entries.getJSONObject(it) }
                .firstOrNull { it.getJSONObject("spec").getString("fileId") == spec.fileId }
            if (entry == null) {
                entries.put(JSONObject().put("spec", spec.json()).put("source", f.uri.toString())
                    .put("path", importPath(overrideAlbum ?: spec.relativePath, spec.mimeType)).put("phase", "QUEUED"))
            } else {
                require(entry.getJSONObject("spec").toString() == spec.json().toString() && entry.getString("source") == f.uri.toString()) {
                    "Transfer identity reused with different content"
                }
            }
        }
        record.put("state", "IMPORTING")
        journal.write("in", id, record)
        files.forEachIndexed { index, f ->
            val entry = (0 until entries.length()).map { entries.getJSONObject(it) }
                .first { it.getJSONObject("spec").getString("fileId") == f.spec.fileId }
            try {
                check(!cancelled()) { "Transfer cancelled" }
                importOne(id, record, entry, f, cancelled)
            } catch (e: Exception) {
                // Keep URI and phase for recovery. Never clean up a published verified item.
                entry.put("error", e.javaClass.simpleName)
                entry.put("phase", "FAILED")
                printError("transfer.import", "File import failed: ${e.javaClass.simpleName}", scope = "media-ops")
                record.put("state", "PARTIAL")
                journal.write("in", id, record)
            }
            progress(index + 1, files.size)
        }
        val verified = (0 until entries.length()).count { entries.getJSONObject(it).getString("phase") == "DESTINATION_VERIFIED" }
        val unverified = entries.length() - verified
        record.put("state", if (unverified == 0) "DESTINATION_VERIFIED" else if (verified == 0) "FAILED" else "PARTIAL")
        journal.write("in", id, record)
        return verified to unverified
    }

    private fun importOne(id: String, record: JSONObject, e: JSONObject, file: ReceivedFile, cancelled: () -> Boolean) {
        val spec = file.spec
        val old = e.optString("destination").takeIf { it.isNotBlank() }?.let(Uri::parse)
        if (old != null) {
            // Handles death before/after publication and duplicate delivery without a second copy.
            val pending = pending(old)
            if (pending != null && verified(old, spec)) {
                if (pending) publish(old)
                require(pending(old) == false)
                e.put("phase", "DESTINATION_VERIFIED").remove("error")
                journal.write("in", id, record)
                return
            }
            // A published item can have been edited after import: never replace/delete it on retry.
            if (pending == false) throw IOException("Previously imported media changed; original retained")
            if (pending == true) require(cr.delete(old, null, null) == 1) { "Pending cleanup failed" }
            e.remove("destination")
        }
        val collection = if (spec.mimeType.startsWith("video/")) MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        else MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        val destination = cr.insert(collection, ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, spec.filename)
            put(MediaStore.MediaColumns.MIME_TYPE, spec.mimeType)
            put(MediaStore.MediaColumns.RELATIVE_PATH, e.getString("path"))
            if (spec.dateTaken > 0) put(MediaStore.Images.ImageColumns.DATE_TAKEN, spec.dateTaken)
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }) ?: throw IOException("Cannot allocate destination")
        e.put("destination", destination.toString()).put("phase", "IMPORTING")
        journal.write("in", id, record)
        var published = false
        try {
            val actual = cr.openInputStream(file.uri)?.use { input ->
                val fd = cr.openFileDescriptor(destination, "w") ?: throw IOException("Cannot open destination")
                fd.use {
                    FileOutputStream(it.fileDescriptor).use { output ->
                        digest(input, output, spec.sizeBytes, cancelled).also { output.flush(); output.fd.sync() }
                    }
                }
            } ?: throw IOException("Source grant lost")
            require(actual == Digest(spec.sizeBytes, spec.sha256)) { "Source checksum/size mismatch" }
            check(!cancelled())
            require(verified(destination, spec)) { "Persisted checksum/size mismatch" }
            e.put("phase", "VERIFIED_PENDING")
            journal.write("in", id, record)
            check(!cancelled())
            publish(destination)
            published = true
            require(pending(destination) == false && verified(destination, spec)) { "Publication verification failed" }
            e.put("phase", "DESTINATION_VERIFIED").remove("error")
            journal.write("in", id, record)
        } finally {
            if (!published && pending(destination) == true) {
                // On death this is handled on reshare; MediaStore also expires stale pending rows.
                if (runCatching { cr.delete(destination, null, null) == 1 }.getOrDefault(false)) {
                    e.remove("destination")
                    e.put("phase", "FAILED")
                    journal.write("in", id, record)
                }
            }
        }
    }

    private fun publish(uri: Uri) {
        require(cr.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null) == 1)
    }

    private fun pending(uri: Uri): Boolean? = cr.query(uri,
        arrayOf(MediaStore.MediaColumns.IS_PENDING), null, null, null)?.use {
        if (it.moveToFirst()) it.getInt(0) == 1 else null
    }

    private fun verified(uri: Uri, spec: FileSpec): Boolean = runCatching {
        // SIZE can remain zero while IS_PENDING=1. Verify the persisted descriptor,
        // rather than trusting an index column which MediaStore updates on publication.
        cr.openFileDescriptor(uri, "r")?.use { fd ->
            fd.statSize == spec.sizeBytes && FileInputStream(fd.fileDescriptor).use {
                digest(it, limit = spec.sizeBytes) == Digest(spec.sizeBytes, spec.sha256)
            }
        } == true
    }.getOrDefault(false)
}
