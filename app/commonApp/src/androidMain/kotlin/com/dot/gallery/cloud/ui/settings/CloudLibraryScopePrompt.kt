/*
 * SPDX-FileCopyrightText: 2023-2026 IacobIacob01
 * SPDX-License-Identifier: Apache-2.0
 */

package com.dot.gallery.cloud.ui.settings

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.dot.gallery.cloud.core.CloudLibraryScope
import com.dot.gallery.cloud.core.nextLibraryScopePrompt
import com.dot.gallery.cloud.core.withLibraryScope
import com.dot.gallery.core.MediaDistributor
import com.dot.gallery.core.Settings
import com.dot.gallery.core.ui.util.rememberAppBottomSheetState
import com.dot.gallery.data.dao.CloudServerConfigDao
import com.dot.gallery.data.entity.CloudServerConfigEntity
import com.dot.gallery.injection.injectViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

/**
 * Asks about one unchosen account per app launch. Save, "Not now" and swiping the sheet away each answer it; the
 * next unchosen account is asked on the next launch, so the prompt does not chain straight into another sheet.
 */
class CloudLibraryScopePromptViewModel @Inject constructor(
    private val context: Context,
    private val configDao: CloudServerConfigDao,
    private val mediaDistributor: MediaDistributor
) : ViewModel() {

    private val answered = MutableStateFlow(false)

    val pending: StateFlow<CloudServerConfigEntity?> = combine(
        configDao.getAll(),
        Settings.Misc.cloudLibraryScopePromptedIds(context),
        answered,
    ) { configs, prompted, done -> if (done) null else nextLibraryScopePrompt(configs, prompted) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)

    fun choose(configId: Long, scope: CloudLibraryScope) {
        answered.value = true
        viewModelScope.launch {
            Settings.Misc.markCloudLibraryScopePrompted(context, configId)
            configDao.getById(configId)?.let { configDao.update(it.withLibraryScope(scope)) }
            mediaDistributor.invalidate()
        }
    }

    fun dismiss(configId: Long) {
        answered.value = true
        viewModelScope.launch {
            Settings.Misc.markCloudLibraryScopePrompted(context, configId)
        }
    }
}

@Composable
fun CloudLibraryScopePrompt() {
    val viewModel = injectViewModel<CloudLibraryScopePromptViewModel> { cloudLibraryScopePromptViewModel }
    val pending by viewModel.pending.collectAsStateWithLifecycle()
    val sheetState = rememberAppBottomSheetState()
    pending?.let { account ->
        key(account.id) {
            LaunchedEffect(Unit) { sheetState.show() }
            CloudLibraryScopeSheet(
                sheetState = sheetState,
                initial = CloudLibraryScope.BackupFolders,
                promptAccount = account,
                onDismiss = { viewModel.dismiss(account.id) },
                onSave = { viewModel.choose(account.id, it) },
            )
        }
    }
}
