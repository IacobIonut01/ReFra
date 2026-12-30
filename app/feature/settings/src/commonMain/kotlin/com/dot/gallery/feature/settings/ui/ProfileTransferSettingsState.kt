/* SPDX-License-Identifier: Apache-2.0 */

package com.dot.gallery.feature.settings.ui

/** Platform-free snapshot; persistence and journal reads belong to the Android host. */
data class ProfileTransferSettingsState(
    val loaded: Boolean = false,
    val busy: Boolean = false,
    val enabled: Boolean = false,
    val policy: Int = 0,
    val album: String = "Pictures/",
    val savedAlbum: String = "Pictures/",
    val historyLoaded: Boolean = false,
    val history: List<ProfileTransferHistoryItem> = emptyList(),
    val error: String? = null,
)
