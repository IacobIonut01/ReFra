/* SPDX-License-Identifier: Apache-2.0 */

package com.dot.gallery.profiletransfer

import android.Manifest
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.lifecycle.lifecycleScope
import com.dot.gallery.R
import com.dot.gallery.core.activeDataStore
import com.dot.gallery.core.logging.printError
import com.dot.gallery.core.presentation.components.*
import com.dot.gallery.core.ui.settings.LocalSettingsStore
import com.dot.gallery.core.ui.util.rememberAppBottomSheetState
import com.dot.gallery.domain.settings.DataStoreSettingsStore
import com.dot.gallery.ui.theme.AppThemeLocals
import com.dot.gallery.ui.theme.GalleryTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** No content is installed for a normal import; the window remains transparent. */
class TransferReceiverActivity : ComponentActivity() {
    private var waitingForNotifications = false
    private var notificationPermissionAnswered = false
    private var importStarted = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        if (android.os.Build.VERSION.SDK_INT < 30) {
            showPanel(getString(R.string.profile_transfer_android_required))
            return
        }
        waitingForNotifications = savedInstanceState?.getBoolean("waitingForNotifications") ?: false
        notificationPermissionAnswered = savedInstanceState?.getBoolean("notificationPermissionAnswered") ?: false
        if (waitingForNotifications) return
        if (android.os.Build.VERSION.SDK_INT >= 33 && !notificationPermissionAnswered &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            waitingForNotifications = true
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), NOTIFICATIONS)
        } else receive()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (!waitingForNotifications && !importStarted) receive()
    }

    @Deprecated("Native notification permission is requested in the destination profile")
    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == NOTIFICATIONS) {
            waitingForNotifications = false
            notificationPermissionAnswered = true
            if (grantResults.firstOrNull() != PackageManager.PERMISSION_GRANTED) {
                Toast.makeText(this, getString(R.string.profile_transfer_notifications_off), Toast.LENGTH_LONG).show()
            }
            receive()
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putBoolean("waitingForNotifications", waitingForNotifications)
        outState.putBoolean("notificationPermissionAnswered", notificationPermissionAnswered)
        super.onSaveInstanceState(outState)
    }

    private fun receive() {
        lifecycleScope.launch {
            try {
                val (prefs, files) = withContext(Dispatchers.IO) {
                    val prefs = TransferPreferences(this@TransferReceiverActivity).also { it.load() }
                    require(prefs.enabled) { getString(R.string.profile_transfer_disabled) }
                    prefs to MediaImporter(this@TransferReceiverActivity).inspect(sharedUris(intent))
                }
                if (isFinishing || importStarted) return@launch
                fun startImport(album: String?) {
                    runCatching {
                        files.forEach { importPath(album ?: it.spec.relativePath, it.spec.mimeType) }
                        val service = Intent(intent).apply {
                            component = ComponentName(this@TransferReceiverActivity, ImportService::class.java)
                            removeExtra("overrideAlbum")
                            if (album != null) putExtra("overrideAlbum", album)
                            // Navigation stays in the activity; the service cannot bring profiles forward.
                            removeExtra(RETURN_TO_SOURCE)
                        }
                        startForegroundService(service)
                        importStarted = true
                        returnToSourceGallery()
                    }.onFailure {
                        printError("transfer.receive", "Import start failed: ${it.javaClass.simpleName}", scope = "media-ops")
                        showPanel(getString(R.string.profile_transfer_start_failed)) }
                }
                if (prefs.policy == 2) showPanel(getString(R.string.profile_transfer_choose_album), prefs.fixedAlbum, ::startImport)
                else startImport(if (prefs.policy == 1) prefs.fixedAlbum else null)
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                printError("transfer.receive", "Metadata rejected: ${e.javaClass.simpleName}", scope = "media-ops")
                showPanel(getString(R.string.profile_transfer_unavailable_originals))
            }
        }
    }

    @OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
    private fun showPanel(message: String, initialAlbum: String = "Pictures/", onImport: ((String) -> Unit)? = null) {
        setContent {
            val store = remember { DataStoreSettingsStore(activeDataStore) }
            CompositionLocalProvider(LocalSettingsStore provides store) {
                AppThemeLocals {
                    GalleryTheme {
                        val sheet = rememberAppBottomSheetState()
                        LaunchedEffect(Unit) { sheet.show() }
                        ExpressiveSheet(sheetState = sheet, paneTitle = getString(R.string.profile_transfer_panel_title),
                            onDismissRequest = { returnToSourceGallery() }) {
                            var album by remember { mutableStateOf(initialAlbum) }
                            var error by remember { mutableStateOf<String?>(null) }
                            SheetHeader(title = if (onImport == null) getString(R.string.profile_transfer_import_unavailable) else getString(R.string.profile_transfer_destination_album), body = message)
                            if (onImport != null) SheetTextField(value = album, onValueChange = { album = it }, label = getString(R.string.profile_transfer_album))
                            error?.let { Text(it) }
                            SheetActions {
                                SheetButton(text = getString(R.string.profile_transfer_keep), onClick = { returnToSourceGallery() },
                                    style = SheetButtonStyle.Tonal, modifier = Modifier.weight(1f))
                                SheetButton(text = if (onImport == null) getString(R.string.profile_transfer_retry) else getString(R.string.profile_transfer_import), modifier = Modifier.weight(1f),
                                    onClick = {
                                        if (onImport == null) receive()
                                        else runCatching { safePath(album) }.onSuccess { onImport(it) }
                                            .onFailure { error = getString(R.string.profile_transfer_valid_album) }
                                    })
                            }
                        }
                    }
                }
            }
        }
    }

    companion object { private const val NOTIFICATIONS = 453 }
}
