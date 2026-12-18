/* SPDX-License-Identifier: Apache-2.0 */

package com.dot.gallery.profiletransfer

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import java.io.FileNotFoundException
import org.json.JSONObject

/** Exact, read-only URI grants. Never exposes filesystem paths or arbitrary backing URIs. */
class TransferProvider : ContentProvider() {
    override fun onCreate() = true

    private fun entry(uri: Uri): JSONObject {
        val p = uri.pathSegments
        require(p.size == 3 && p[0] == "transfer" && uri.query == null && uri.fragment == null)
        val record = Journal(requireNotNull(context)).read("out", uuid(p[1]))
        require(record.getString("state") != SourceState.CANCELLED.name)
        require(System.currentTimeMillis() - record.getLong("created") < ProfileTransferManager.GRANT_LIFETIME) { "Transfer expired" }
        val id = uuid(p[2])
        val files = record.getJSONArray("files")
        return (0 until files.length()).map { files.getJSONObject(it) }
            .firstOrNull { it.getJSONObject("spec").getString("fileId") == id && !it.optBoolean("deleted") }
            ?: throw FileNotFoundException()
    }

    override fun getType(uri: Uri): String = entry(uri).getJSONObject("spec").getString("mimeType")

    override fun query(uri: Uri, projection: Array<out String>?, selection: String?,
                       selectionArgs: Array<out String>?, sortOrder: String?): Cursor {
        require(selection == null && selectionArgs == null && sortOrder == null)
        val spec = entry(uri).getJSONObject("spec")
        val cols = projection ?: arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE, FileSpec.COLUMN)
        return MatrixCursor(cols).apply {
            addRow(cols.map<String, Any?> { when (it) {
                OpenableColumns.DISPLAY_NAME -> spec.getString("filename")
                OpenableColumns.SIZE -> spec.getLong("sizeBytes")
                FileSpec.COLUMN -> spec.toString()
                else -> null
            } }.toTypedArray())
        }
    }

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        if (mode != "r") throw FileNotFoundException("Read-only transfer")
        val source = Uri.parse(entry(uri).getString("readSource"))
        return requireNotNull(context).contentResolver.openFileDescriptor(source, "r")
            ?: throw FileNotFoundException()
    }
    override fun insert(uri: Uri, values: ContentValues?): Uri = throw UnsupportedOperationException()
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = throw UnsupportedOperationException()
    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int = throw UnsupportedOperationException()
}
