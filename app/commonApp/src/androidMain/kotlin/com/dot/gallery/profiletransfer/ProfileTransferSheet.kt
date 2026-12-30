/* SPDX-License-Identifier: Apache-2.0 */

package com.dot.gallery.profiletransfer

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.MediaStore
import android.widget.Toast
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.DeleteForever
import androidx.compose.material.icons.outlined.SwapHoriz
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.dot.gallery.core.logging.printError
import com.dot.gallery.core.presentation.components.ExpressiveSheet
import com.dot.gallery.core.presentation.components.SheetActions
import com.dot.gallery.core.presentation.components.SheetButton
import com.dot.gallery.core.presentation.components.SheetButtonStyle
import com.dot.gallery.core.presentation.components.SheetHeader
import com.dot.gallery.core.presentation.components.SheetOptionRow
import com.dot.gallery.core.presentation.components.SheetRowTrailing
import com.dot.gallery.core.presentation.components.sheetRowPosition
import com.dot.gallery.core.ui.generated.resources.*
import com.dot.gallery.core.ui.util.rememberAppBottomSheetState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.jetbrains.compose.resources.stringResource

/** Gallery-owned launchers keep both Android sharing and cleanup over the existing gallery. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun rememberProfileTransferActions(onDeleted: () -> Unit): ProfileTransferActions {
    val context = LocalContext.current
    val activity = LocalActivity.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val scope = rememberCoroutineScope { Dispatchers.Main.immediate }
    val manager = remember(context) { ProfileTransferManager(context) }
    val journal = remember(context) { Journal(context) }
    val sheet = rememberAppBottomSheetState()
    var sourceUris by rememberSaveable { mutableStateOf(arrayListOf<String>()) }
    var transferId by rememberSaveable { mutableStateOf<String?>(null) }
    var deletionId by rememberSaveable { mutableStateOf<String?>(null) }
    var confirmed by rememberSaveable { mutableStateOf(arrayListOf<String>()) }
    var reviewFiles by rememberSaveable { mutableStateOf(false) }
    var files by remember { mutableStateOf(emptyList<FileSpec>()) }
    var busy by remember { mutableStateOf(false) }
    var error by rememberSaveable { mutableStateOf<String?>(null) }
    var guidanceToast by remember { mutableStateOf<Toast?>(null) }
    val chooseText = stringResource(Res.string.profile_transfer_choose)
    val preparingText = stringResource(Res.string.profile_transfer_preparing)
    val failedText = stringResource(Res.string.profile_transfer_failed)
    val deniedText = stringResource(Res.string.profile_transfer_permission_denied)
    val permissionText = stringResource(Res.string.profile_transfer_permission)
    val keptText = stringResource(Res.string.profile_transfer_kept)

    fun showError(message: String) {
        error = message
        scope.launch { sheet.show() }
    }

    fun showFailure(cause: Throwable, message: String) {
        if (cause is CancellationException) throw cause
        printError("transfer.source", "Transfer action failed: ${cause.javaClass.simpleName}", scope = "media-ops")
        showError(message)
    }

    suspend fun remainingFiles(id: String): List<FileSpec> = withContext(Dispatchers.IO) {
        val entries = journal.read("out", id).getJSONArray("files")
        (0 until entries.length()).map { entries.getJSONObject(it) }
            .filterNot { it.optBoolean("deleted") }
            .map { FileSpec.parse(it.getJSONObject("spec").toString()) }
    }

    suspend fun openReview(id: String) {
        transferId = id
        confirmed = arrayListOf()
        reviewFiles = false
        error = null
        files = emptyList()
        try { files = remainingFiles(id) }
        catch (e: Exception) { showFailure(e, failedText); return }
        sheet.show()
    }

    DisposableEffect(lifecycle, activity) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                val id = activity?.intent?.getStringExtra(RETURN_TRANSFER)
                if (id != null) {
                    activity.intent.removeExtra(RETURN_TRANSFER)
                    scope.launch { openReview(id) }
                }
            }
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }

    val chooser = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        // A closed chooser is navigation, never evidence that a destination imported anything.
        guidanceToast?.cancel()
        guidanceToast = null
        transferId?.let { id -> scope.launch { openReview(id) } }
    }
    fun share(id: String) {
        guidanceToast?.cancel()
        guidanceToast = Toast.makeText(context, chooseText, Toast.LENGTH_SHORT).also { it.show() }
        chooser.launch(Intent.createChooser(manager.shareIntent(id), chooseText))
    }
    fun prepare() {
        if (busy) return
        busy = true
        error = null
        val preparingToast = Toast.makeText(context, preparingText, Toast.LENGTH_SHORT).also { it.show() }
        scope.launch {
            try {
                val id = withContext(Dispatchers.IO) { manager.prepare(sourceUris.map(Uri::parse)) }
                transferId = id
                preparingToast.cancel()
                share(id)
            } catch (e: Exception) { showFailure(e, failedText) }
            finally { preparingToast.cancel(); busy = false }
        }
    }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        guidanceToast?.cancel()
        guidanceToast = null
        if (granted) prepare() else showError(deniedText)
    }
    fun prepareWithPermission() {
        if (context.checkSelfPermission(Manifest.permission.ACCESS_MEDIA_LOCATION) == PackageManager.PERMISSION_GRANTED) prepare()
        else {
            guidanceToast = Toast.makeText(context, permissionText, Toast.LENGTH_LONG).also { it.show() }
            permission.launch(Manifest.permission.ACCESS_MEDIA_LOCATION)
        }
    }
    val deletion = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) {
        val id = deletionId ?: return@rememberLauncherForActivityResult
        deletionId = null
        scope.launch {
            try {
                withContext(Dispatchers.IO) { manager.reconcileDeletion(id) }
                files = remainingFiles(id)
                confirmed = arrayListOf()
                if (files.isEmpty()) { sheet.hide(); transferId = null; onDeleted() }
                else { error = keptText; sheet.show() }
            } catch (e: Exception) { showFailure(e, keptText) }
            finally { busy = false }
        }
    }

    ExpressiveSheet(sheetState = sheet, paneTitle = stringResource(Res.string.profile_transfer_done)) {
        SheetHeader(
            title = stringResource(if (transferId != null) Res.string.profile_transfer_done else Res.string.profile_transfer_attention),
            body = if (transferId != null) stringResource(Res.string.profile_transfer_check) else failedText,
            icon = Icons.Outlined.SwapHoriz,
        )
        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth().padding(bottom = 12.dp))
        error?.let { Text(it, color = MaterialTheme.colorScheme.error,
            style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(8.dp)) }
        if (files.size > 1) {
            SheetOptionRow(
                title = stringResource(Res.string.profile_transfer_confirm_all),
                summary = stringResource(Res.string.profile_transfer_file_count, files.size),
                trailing = SheetRowTrailing.Checkbox(confirmed.size == files.size), enabled = !busy,
                onClick = { confirmed = if (confirmed.size == files.size) arrayListOf() else ArrayList(files.map { it.fileId }) },
            )
            SheetButton(text = stringResource(if (reviewFiles) Res.string.profile_transfer_hide_files else Res.string.profile_transfer_review_files),
                onClick = { reviewFiles = !reviewFiles }, style = SheetButtonStyle.Text)
        }
        if (files.size == 1 || reviewFiles) files.forEachIndexed { index, file ->
            SheetOptionRow(
                title = file.filename, summary = file.relativePath,
                position = sheetRowPosition(index, files.size),
                trailing = SheetRowTrailing.Checkbox(file.fileId in confirmed), enabled = !busy,
                onClick = { confirmed = ArrayList(if (file.fileId in confirmed) confirmed - file.fileId else confirmed + file.fileId) },
            )
        }
        SheetActions {
            SheetButton(text = stringResource(Res.string.profile_transfer_retry),
                style = SheetButtonStyle.Tonal, modifier = Modifier.weight(1f), enabled = !busy,
                onClick = {
                    error = null
                    busy = true
                    scope.launch {
                        sheet.hide()
                        busy = false
                        val id = transferId
                        if (id == null) prepareWithPermission()
                        else runCatching { share(id) }.onFailure { showFailure(it, failedText) }
                    }
                })
            SheetButton(text = stringResource(Res.string.profile_transfer_delete),
                style = SheetButtonStyle.Error, icon = Icons.Outlined.DeleteForever,
                modifier = Modifier.weight(1f), enabled = !busy && confirmed.isNotEmpty(),
                onClick = {
                    val id = transferId ?: return@SheetButton
                    val selected = confirmed.toSet()
                    busy = true
                    error = null
                    scope.launch {
                        try {
                            val request = withContext(Dispatchers.IO) {
                                MediaStore.createDeleteRequest(context.contentResolver, manager.deletionCandidates(id, selected))
                            }
                            deletionId = id
                            deletion.launch(IntentSenderRequest.Builder(request).build())
                        } catch (e: Exception) { busy = false; showFailure(e, keptText) }
                    }
                })
        }
        SheetButton(text = stringResource(Res.string.profile_transfer_keep),
            style = SheetButtonStyle.Text, modifier = Modifier.fillMaxWidth(), enabled = !busy,
            onClick = { scope.launch { sheet.hide() } })
        if (error != null && context.checkSelfPermission(Manifest.permission.ACCESS_MEDIA_LOCATION) != PackageManager.PERMISSION_GRANTED) {
            SheetButton(text = stringResource(Res.string.profile_transfer_app_permissions),
                style = SheetButtonStyle.Text, modifier = Modifier.fillMaxWidth(), onClick = {
                    context.startActivity(Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                        Uri.parse("package:${context.packageName}")))
                })
        }
    }

    return ProfileTransferActions(
        review = { id -> if (!busy) scope.launch { openReview(id) } },
        move = action@{ uris ->
            if (busy) return@action
            sourceUris = ArrayList(uris.map(Uri::toString))
            transferId = null
            confirmed = arrayListOf()
            reviewFiles = false
            files = emptyList()
            prepareWithPermission()
        },
    )
}
