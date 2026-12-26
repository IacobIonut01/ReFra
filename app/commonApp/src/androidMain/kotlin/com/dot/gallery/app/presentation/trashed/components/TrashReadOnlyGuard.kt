/*
 * SPDX-FileCopyrightText: 2023-2026 IacobIacob01
 * SPDX-License-Identifier: Apache-2.0
 */

package com.dot.gallery.app.presentation.trashed.components

import android.content.Context
import android.widget.Toast
import com.dot.gallery.cloud.core.CloudAccountRuntimeSettings
import com.dot.gallery.domain.model.Media
import com.dot.gallery.feature.viewer.isReadOnlyCloudMedia

/**
 * Drops items from read-only cloud accounts before a trash, restore or delete call and shows
 * [readOnlyMessage] when any were dropped. The media handler enforces the same rule; this keeps
 * the feedback in one place for the trash sheets.
 */
internal fun <T : Media> List<T>.withoutReadOnlyCloud(
    context: Context,
    settingsByConfigId: Map<Long, CloudAccountRuntimeSettings>,
    readOnlyMessage: String,
): List<T> {
    val writable = filterNot { it.isReadOnlyCloudMedia(settingsByConfigId) }
    if (writable.size != size) Toast.makeText(context, readOnlyMessage, Toast.LENGTH_SHORT).show()
    return writable
}
