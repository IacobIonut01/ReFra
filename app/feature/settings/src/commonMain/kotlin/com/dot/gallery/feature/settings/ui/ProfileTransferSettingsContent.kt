/* SPDX-License-Identifier: Apache-2.0 */

package com.dot.gallery.feature.settings.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.backhandler.BackHandler
import androidx.compose.ui.unit.dp
import com.dot.gallery.core.Position
import com.dot.gallery.core.SettingsEntity
import com.dot.gallery.core.presentation.components.SheetButton
import com.dot.gallery.core.presentation.components.SheetButtonStyle
import com.dot.gallery.core.presentation.components.SheetTextField
import com.dot.gallery.core.presentation.components.sheetRowPosition
import com.dot.gallery.core.ui.components.BaseSettingsScreen
import com.dot.gallery.core.ui.components.ChooserPreferenceDetailScreen
import com.dot.gallery.core.ui.components.PreferenceOption
import com.dot.gallery.feature.settings.generated.resources.*
import org.jetbrains.compose.resources.stringResource

@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun ProfileTransferSettingsContent(
    state: ProfileTransferSettingsState,
    actions: ProfileTransferSettingsActions,
) {
    var showAlbums by rememberSaveable { mutableStateOf(false) }
    val policies = listOf(
        stringResource(Res.string.profile_transfer_preserve_albums),
        stringResource(Res.string.profile_transfer_fixed_album),
        stringResource(Res.string.profile_transfer_ask_album),
    )
    BackHandler(onBack = actions.onBack)
    if (showAlbums) {
        BackHandler { showAlbums = false }
        ChooserPreferenceDetailScreen(
            title = stringResource(Res.string.profile_transfer_destination_albums),
            description = stringResource(Res.string.profile_transfer_destination_description),
            options = policies.mapIndexed { index, label ->
                PreferenceOption(index, label, state.policy == index, enabled = state.loaded && !state.busy)
            },
            onOptionSelected = actions.onPolicyChange,
            onBack = { showAlbums = false },
            customContent = {
                Column(
                    Modifier.fillMaxWidth().padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    if (state.policy != 0) {
                        SheetTextField(
                            value = state.album, onValueChange = actions.onAlbumChange,
                            label = stringResource(if (state.policy == 1) Res.string.profile_transfer_album else Res.string.profile_transfer_default_album),
                        )
                        SheetButton(
                            text = stringResource(Res.string.profile_transfer_save_album),
                            enabled = state.loaded && !state.busy && state.album != state.savedAlbum,
                            onClick = actions.onSaveAlbum, style = SheetButtonStyle.Tonal,
                        )
                    }
                    state.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                }
            },
        )
        return
    }
    val settings = mutableStateListOf<SettingsEntity>(
        SettingsEntity.SwitchPreference(
            title = stringResource(Res.string.profile_transfer_enable),
            summary = stringResource(Res.string.profile_transfer_enable_summary),
            isChecked = state.enabled, enabled = state.loaded && !state.busy,
            screenPosition = Position.Top, onCheck = actions.onEnabledChange,
        ),
        SettingsEntity.Preference(
            title = stringResource(Res.string.profile_transfer_destination_albums),
            summary = policies[state.policy], enabled = state.loaded && !state.busy,
            screenPosition = Position.Bottom, onClick = { showAlbums = true },
        ),
        SettingsEntity.Header(title = stringResource(Res.string.profile_transfer_recent)),
    ).apply {
        if (state.history.isEmpty()) add(SettingsEntity.Preference(
            title = stringResource(if (state.historyLoaded) Res.string.profile_transfer_no_recent else Res.string.profile_transfer_loading),
        ))
        state.history.forEachIndexed { index, entry ->
            val summary = when {
                entry.incoming -> stringResource(Res.string.profile_transfer_verified_count, entry.verifiedCount, entry.fileCount)
                entry.originalsDeleted -> stringResource(Res.string.profile_transfer_originals_deleted)
                entry.cancelled -> stringResource(Res.string.profile_transfer_cancelled)
                else -> stringResource(Res.string.profile_transfer_check_import)
            }
            add(SettingsEntity.Preference(
                title = stringResource(if (entry.incoming) Res.string.profile_transfer_incoming else Res.string.profile_transfer_outgoing, entry.fileCount),
                summary = summary, screenPosition = sheetRowPosition(index, state.history.size),
                onClick = if (entry.canReview) ({ actions.onReviewTransfer(entry) }) else null,
            ))
        }
    }
    BaseSettingsScreen(
        title = stringResource(Res.string.profile_transfers_title),
        settingsList = settings, onBack = actions.onBack,
        bottomContent = {
            state.error?.let { Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(16.dp)) }
        },
    )
}
