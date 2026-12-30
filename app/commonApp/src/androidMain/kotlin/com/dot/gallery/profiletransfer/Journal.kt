/* SPDX-License-Identifier: Apache-2.0 */

package com.dot.gallery.profiletransfer

import android.content.Context
import android.util.AtomicFile
import java.io.File
import org.json.JSONObject

/** Local URIs and hashes never go to logs, backup, or external storage. */
class Journal(context: Context) {
    private val dir = File(context.noBackupFilesDir, "profile-transfers")

    fun read(kind: String, id: String): JSONObject = synchronized(lock) {
        val file = AtomicFile(file(kind, id))
        file.openRead().use { JSONObject(it.bufferedReader().readText()) }
    }

    fun write(kind: String, id: String, o: JSONObject) = synchronized(lock) {
        val file = AtomicFile(file(kind, id))
        val out = file.startWrite()
        try {
            out.write(o.toString().toByteArray(Charsets.UTF_8))
            file.finishWrite(out)
        } catch (e: Exception) {
            file.failWrite(out)
            throw e
        }
    }

    fun update(kind: String, id: String, edit: (JSONObject) -> Unit): JSONObject = synchronized(lock) {
        read(kind, id).also { edit(it); write(kind, id, it) }
    }

    fun list(kind: String): List<JSONObject> = synchronized(lock) {
        dir.listFiles().orEmpty().filter { it.name.startsWith("$kind-") && it.extension == "json" }
            .mapNotNull { runCatching { read(kind, it.name.removePrefix("$kind-").removeSuffix(".json")) }.getOrNull() }
    }

    private fun file(kind: String, id: String): File {
        require(kind in setOf("out", "in"))
        return File(dir, "$kind-${uuid(id)}.json")
    }

    companion object { private val lock = Any() }
}
