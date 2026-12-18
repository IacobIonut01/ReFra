/* SPDX-License-Identifier: Apache-2.0 */

package com.dot.gallery.profiletransfer

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import com.dot.gallery.core.activeDataStore
import com.dot.gallery.domain.settings.DataStoreSettingsStore
import com.dot.gallery.domain.settings.PrefKey
import com.dot.gallery.domain.settings.SettingsKeys
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking

/** ReFra's encrypted settings store. Call load and setters off the main thread. */
class TransferPreferences(private val context: Context) {
    private val store by lazy { DataStoreSettingsStore(context.activeDataStore) }
    private var values: Map<String, String> = emptyMap()
    fun load() { values = runBlocking(Dispatchers.IO) { store.snapshot() } }
    private fun <T> get(key: PrefKey<T>): T = values[key.name]?.let(key::decode) ?: key.default
    private fun <T> put(key: PrefKey<T>, value: T) {
        runBlocking(Dispatchers.IO) { store.put(key, value) }
        values = values + (key.name to key.encode(value))
    }
    val installationId: String
        get() = synchronized(idLock) {
            // Installation identity must not be copied by settings export or backup.
            val file = android.util.AtomicFile(java.io.File(context.noBackupFilesDir, "profile-transfer-installation"))
            runCatching { file.openRead().use { uuid(it.bufferedReader().readText()) } }.getOrElse {
                val value = newId()
                val out = file.startWrite()
                try { out.write(value.toByteArray()); file.finishWrite(out) }
                catch (e: Exception) { file.failWrite(out); throw e }
                value
            }
        }
    var enabled: Boolean
        get() = get(SettingsKeys.profileTransfersEnabled)
        set(value) {
            put(SettingsKeys.profileTransfersEnabled, value)
            context.packageManager.setComponentEnabledSetting(
                ComponentName(context, "${context.packageName}.ReceiveTransfer"),
                if (value) PackageManager.COMPONENT_ENABLED_STATE_ENABLED else PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
                PackageManager.DONT_KILL_APP,
            )
            if (!value) Journal(context).list("out").forEach { record ->
                runCatching { ProfileTransferManager(context).cancel(record.getString("id")) }
            }
        }
    var policy: Int
        get() = get(SettingsKeys.profileTransferAlbumPolicy).coerceIn(0, 2)
        set(value) { put(SettingsKeys.profileTransferAlbumPolicy, value.coerceIn(0, 2)) }
    var fixedAlbum: String
        get() = get(SettingsKeys.profileTransferAlbum)
        set(value) { put(SettingsKeys.profileTransferAlbum, safePath(value)) }
    companion object { private val idLock = Any() }
}
