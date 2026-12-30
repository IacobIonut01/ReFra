/* SPDX-License-Identifier: Apache-2.0 */

package com.dot.gallery.feature.settings.ui

data class ProfileTransferSettingsActions(
    val onEnabledChange: (Boolean) -> Unit,
    val onPolicyChange: (Int) -> Unit,
    val onAlbumChange: (String) -> Unit,
    val onSaveAlbum: () -> Unit,
    val onReviewTransfer: (ProfileTransferHistoryItem) -> Unit,
    val onBack: () -> Unit,
)
