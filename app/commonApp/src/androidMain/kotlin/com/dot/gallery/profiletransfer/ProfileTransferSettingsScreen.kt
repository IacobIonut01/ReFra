/* SPDX-License-Identifier: Apache-2.0 */

package com.dot.gallery.profiletransfer

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.dot.gallery.R
import com.dot.gallery.core.logging.printError
import com.dot.gallery.core.presentation.components.ExpressiveSheet
import com.dot.gallery.core.presentation.components.SheetActions
import com.dot.gallery.core.presentation.components.SheetButton
import com.dot.gallery.core.presentation.components.SheetHeader
import com.dot.gallery.core.presentation.components.SheetSummaryTile
import com.dot.gallery.core.ui.util.rememberAppBottomSheetState
import com.dot.gallery.feature.settings.ui.ProfileTransferHistoryItem
import com.dot.gallery.feature.settings.ui.ProfileTransferSettingsActions
import com.dot.gallery.feature.settings.ui.ProfileTransferSettingsContent
import com.dot.gallery.feature.settings.ui.ProfileTransferSettingsState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject

/** Android host for settings persistence, journal IO and the native transfer launchers. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ProfileTransferSettingsScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val prefs = remember(context) { TransferPreferences(context) }
    val journal = remember(context) { Journal(context) }
    val scope = rememberCoroutineScope()
    var state by remember { mutableStateOf(ProfileTransferSettingsState()) }
    var incoming by remember { mutableStateOf<JSONObject?>(null) }
    val details = rememberAppBottomSheetState()
    val transfers = rememberProfileTransferActions(onDeleted = {})

    fun save(change: () -> Unit) {
        state = state.copy(busy = true, error = null)
        scope.launch {
            try {
                withContext(Dispatchers.IO) { change() }
                state = state.copy(enabled = prefs.enabled, policy = prefs.policy, savedAlbum = prefs.fixedAlbum)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                printError("transfer.settings", "Settings write failed: ${e.javaClass.simpleName}", scope = "media-ops")
                state = state.copy(error = context.getString(R.string.profile_transfer_save_error))
            } finally { state = state.copy(busy = false) }
        }
    }

    LaunchedEffect(prefs) {
        try {
            withContext(Dispatchers.IO) { prefs.load() }
            state = state.copy(loaded = true, enabled = prefs.enabled, policy = prefs.policy,
                album = prefs.fixedAlbum, savedAlbum = prefs.fixedAlbum)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            printError("transfer.settings", "Settings load failed: ${e.javaClass.simpleName}", scope = "media-ops")
            state = state.copy(error = context.getString(R.string.profile_transfer_load_error))
        }
    }
    LaunchedEffect(journal, lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (isActive) {
                try {
                    val history = withContext(Dispatchers.IO) {
                        (journal.list("out").map { false to it } + journal.list("in").map { true to it })
                            .sortedByDescending { it.second.optLong("created") }.take(10)
                            .map { (incoming, record) ->
                                val files = record.getJSONArray("files")
                                ProfileTransferHistoryItem(
                                    id = record.getString("id"), incoming = incoming, fileCount = files.length(),
                                    verifiedCount = (0 until files.length()).count {
                                        files.getJSONObject(it).optString("phase") == "DESTINATION_VERIFIED"
                                    },
                                    originalsDeleted = record.optString("state") == SourceState.COMPLETED_USER_CONFIRMED.name,
                                    cancelled = record.optString("state") == SourceState.CANCELLED.name,
                                )
                            }
                    }
                    state = state.copy(history = history, historyLoaded = true)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    printError("transfer.history", "History load failed: ${e.javaClass.simpleName}", scope = "media-ops")
                    state = state.copy(historyLoaded = true, error = context.getString(R.string.profile_transfer_history_error))
                }
                delay(1_500)
            }
        }
    }
    ProfileTransferSettingsContent(
        state = state,
        actions = ProfileTransferSettingsActions(
            onEnabledChange = { value -> save { prefs.enabled = value } },
            onPolicyChange = { value -> save { prefs.policy = value } },
            onAlbumChange = { state = state.copy(album = it) },
            onSaveAlbum = { val album = state.album; save { prefs.fixedAlbum = album } },
            onReviewTransfer = { entry ->
                if (!entry.incoming) transfers.review(entry.id)
                else scope.launch {
                    try {
                        incoming = withContext(Dispatchers.IO) { journal.read("in", entry.id) }
                        details.show()
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        printError("transfer.history", "Record load failed: ${e.javaClass.simpleName}", scope = "media-ops")
                        state = state.copy(error = context.getString(R.string.profile_transfer_history_error))
                    }
                }
            },
            onBack = onBack,
        ),
    )
    ExpressiveSheet(sheetState = details, paneTitle = context.getString(R.string.profile_transfer_saved_copies)) {
        SheetHeader(title = context.getString(R.string.profile_transfer_saved_copies))
        incoming?.getJSONArray("files")?.let { files ->
            for (i in 0 until files.length()) {
                val entry = files.getJSONObject(i)
                val verified = context.getString(if (entry.optString("phase") == "DESTINATION_VERIFIED")
                    R.string.profile_transfer_verified else R.string.profile_transfer_not_verified)
                SheetSummaryTile(title = entry.getJSONObject("spec").getString("filename"),
                    summary = "${entry.getString("path")} · $verified")
            }
        }
        SheetActions {
            SheetButton(text = context.getString(R.string.profile_transfer_close),
                onClick = { scope.launch { details.hide() } }, modifier = Modifier.fillMaxWidth())
        }
    }
}
