/*
 * SPDX-FileCopyrightText: 2023-2026 IacobIacob01
 * SPDX-License-Identifier: Apache-2.0
 */

package com.dot.gallery.cloud.ui.settings

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Backup
import androidx.compose.material.icons.outlined.Cloud
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import com.dot.gallery.cloud.core.CloudLibraryScope
import com.dot.gallery.cloud.core.UploadTargetResolver
import com.dot.gallery.cloud.ui.components.ProviderBadge
import com.dot.gallery.core.presentation.components.ExpressiveSheet
import com.dot.gallery.core.presentation.components.RequestSheetFieldFocus
import com.dot.gallery.core.presentation.components.SheetDismissConfirmActions
import com.dot.gallery.core.presentation.components.SheetHeader
import com.dot.gallery.core.presentation.components.SheetOptionRow
import com.dot.gallery.core.presentation.components.SheetRowTrailing
import com.dot.gallery.core.presentation.components.SheetSummaryTile
import com.dot.gallery.core.presentation.components.SheetTextField
import com.dot.gallery.core.presentation.components.sheetRowPosition
import com.dot.gallery.core.ui.util.AppBottomSheetState
import com.dot.gallery.data.entity.CloudServerConfigEntity
import com.dot.gallery.generated.resources.Res
import com.dot.gallery.generated.resources.action_cancel
import com.dot.gallery.generated.resources.action_save
import com.dot.gallery.generated.resources.cloud_library_backup_folders
import com.dot.gallery.generated.resources.cloud_library_backup_folders_summary
import com.dot.gallery.generated.resources.cloud_library_chosen_folder
import com.dot.gallery.generated.resources.cloud_library_chosen_folder_summary
import com.dot.gallery.generated.resources.cloud_library_folder
import com.dot.gallery.generated.resources.cloud_library_folder_desc
import com.dot.gallery.generated.resources.cloud_library_folder_hint
import com.dot.gallery.generated.resources.cloud_library_folder_path
import com.dot.gallery.generated.resources.cloud_library_prompt_desc
import com.dot.gallery.generated.resources.cloud_library_prompt_later
import com.dot.gallery.generated.resources.cloud_library_prompt_note
import com.dot.gallery.generated.resources.cloud_library_prompt_title
import com.dot.gallery.generated.resources.cloud_library_whole_account
import com.dot.gallery.generated.resources.cloud_library_whole_account_summary
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource

enum class LibraryScopeChoice { BackupFolders, Folder, WholeAccount }

internal fun CloudLibraryScope.toChoice(): LibraryScopeChoice = when (this) {
    CloudLibraryScope.BackupFolders -> LibraryScopeChoice.BackupFolders
    is CloudLibraryScope.Folder -> LibraryScopeChoice.Folder
    CloudLibraryScope.WholeAccount -> LibraryScopeChoice.WholeAccount
}

/** What Save stores for a choice, or null while Chosen folder has no usable path (Save is disabled). */
internal fun libraryScopeFor(choice: LibraryScopeChoice, folderText: String): CloudLibraryScope? = when (choice) {
    LibraryScopeChoice.BackupFolders -> CloudLibraryScope.BackupFolders
    LibraryScopeChoice.WholeAccount -> CloudLibraryScope.WholeAccount
    LibraryScopeChoice.Folder -> UploadTargetResolver.sanitizePath(folderText).takeIf { it.isNotEmpty() }
        ?.let { CloudLibraryScope.Folder(it) }
}

@Composable
internal fun libraryScopeSummary(scope: CloudLibraryScope): String = when (scope) {
    CloudLibraryScope.WholeAccount -> stringResource(Res.string.cloud_library_whole_account)
    CloudLibraryScope.BackupFolders -> stringResource(Res.string.cloud_library_backup_folders)
    is CloudLibraryScope.Folder -> scope.path
}

/**
 * Library folder picker. With [promptAccount] it is the one-time launch prompt (centred header, account tile, note,
 * "Not now"); without it, the settings picker ("Library folder", Cancel). Swiping away or tapping the scrim calls
 * [onDismiss], which counts as "Not now" for the prompt.
 */
@Composable
fun CloudLibraryScopeSheet(
    sheetState: AppBottomSheetState,
    initial: CloudLibraryScope,
    onSave: (CloudLibraryScope) -> Unit,
    onDismiss: () -> Unit = {},
    promptAccount: CloudServerConfigEntity? = null,
) {
    val scope = rememberCoroutineScope()
    val title = stringResource(
        if (promptAccount != null) Res.string.cloud_library_prompt_title else Res.string.cloud_library_folder
    )
    ExpressiveSheet(sheetState = sheetState, paneTitle = title, onDismissRequest = { onDismiss() }) {
        var choice by rememberSaveable { mutableStateOf(initial.toChoice()) }
        var folderText by rememberSaveable {
            mutableStateOf((initial as? CloudLibraryScope.Folder)?.path.orEmpty())
        }
        var focusFolderField by rememberSaveable { mutableStateOf(false) }
        CloudLibraryScopeSheetContent(
            title = title,
            body = stringResource(
                if (promptAccount != null) Res.string.cloud_library_prompt_desc else Res.string.cloud_library_folder_desc
            ),
            choice = choice,
            onChoice = { picked ->
                choice = picked
                focusFolderField = picked == LibraryScopeChoice.Folder
            },
            folderText = folderText,
            onFolderTextChange = { folderText = it },
            dismissText = stringResource(
                if (promptAccount != null) Res.string.cloud_library_prompt_later else Res.string.action_cancel
            ),
            onDismiss = { scope.launch { sheetState.hide(); onDismiss() } },
            onSave = { chosen -> scope.launch { sheetState.hide(); onSave(chosen) } },
            promptAccount = promptAccount,
            focusFolderField = focusFolderField,
        )
    }
}

/** Stateless body of [CloudLibraryScopeSheet]: header, the three scope rows, the folder field and the actions. */
@Composable
fun ColumnScope.CloudLibraryScopeSheetContent(
    title: String,
    body: String,
    choice: LibraryScopeChoice,
    onChoice: (LibraryScopeChoice) -> Unit,
    folderText: String,
    onFolderTextChange: (String) -> Unit,
    dismissText: String,
    onDismiss: () -> Unit,
    onSave: (CloudLibraryScope) -> Unit,
    promptAccount: CloudServerConfigEntity? = null,
    focusFolderField: Boolean = false,
) {
    val focusRequester = remember { FocusRequester() }
    val chosenScope = libraryScopeFor(choice, folderText)
    val save: () -> Unit = { chosenScope?.let(onSave) }
    if (promptAccount != null) {
        SheetHeader(title = title, body = body, icon = Icons.Outlined.FolderOpen)
        SheetSummaryTile(
            title = promptAccount.displayName.ifBlank { promptAccount.providerType.displayName },
            summary = promptAccount.serverUrl,
            leading = { ProviderBadge(promptAccount.providerType) },
        )
        Spacer(Modifier.height(12.dp))
    } else {
        SheetHeader(title = title, body = body)
    }
    val sanitizedFolder = UploadTargetResolver.sanitizePath(folderText)
    Column(Modifier.selectableGroup()) {
        SheetOptionRow(
            title = stringResource(Res.string.cloud_library_backup_folders),
            summary = stringResource(Res.string.cloud_library_backup_folders_summary),
            icon = Icons.Outlined.Backup,
            position = sheetRowPosition(0, 3),
            trailing = SheetRowTrailing.Radio(choice == LibraryScopeChoice.BackupFolders),
            onClick = { onChoice(LibraryScopeChoice.BackupFolders) },
        )
        SheetOptionRow(
            title = stringResource(Res.string.cloud_library_chosen_folder),
            summary = if (sanitizedFolder.isNotEmpty()) sanitizedFolder
            else stringResource(Res.string.cloud_library_chosen_folder_summary),
            icon = Icons.Outlined.Folder,
            position = sheetRowPosition(1, 3),
            trailing = SheetRowTrailing.Radio(choice == LibraryScopeChoice.Folder),
            onClick = { onChoice(LibraryScopeChoice.Folder) },
        )
        SheetOptionRow(
            title = stringResource(Res.string.cloud_library_whole_account),
            summary = stringResource(Res.string.cloud_library_whole_account_summary),
            icon = Icons.Outlined.Cloud,
            position = sheetRowPosition(2, 3),
            trailing = SheetRowTrailing.Radio(choice == LibraryScopeChoice.WholeAccount),
            onClick = { onChoice(LibraryScopeChoice.WholeAccount) },
        )
    }
    AnimatedVisibility(
        visible = choice == LibraryScopeChoice.Folder,
        enter = expandVertically() + fadeIn(),
        exit = shrinkVertically() + fadeOut(),
    ) {
        SheetTextField(
            value = folderText,
            onValueChange = onFolderTextChange,
            label = stringResource(Res.string.cloud_library_folder_path),
            placeholder = stringResource(Res.string.cloud_library_folder_hint),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { save() }),
            modifier = Modifier
                .padding(top = 12.dp)
                .focusRequester(focusRequester),
        )
        if (focusFolderField) {
            RequestSheetFieldFocus(focusRequester)
        }
    }
    if (promptAccount != null) {
        Text(
            text = stringResource(Res.string.cloud_library_prompt_note),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 8.dp, end = 8.dp, top = 16.dp),
        )
    }
    SheetDismissConfirmActions(
        dismissText = dismissText,
        onDismiss = onDismiss,
        confirmText = stringResource(Res.string.action_save),
        onConfirm = save,
        confirmEnabled = chosenScope != null,
    )
}
