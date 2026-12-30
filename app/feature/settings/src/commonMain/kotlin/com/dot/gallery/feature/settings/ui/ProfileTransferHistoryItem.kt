/* SPDX-License-Identifier: Apache-2.0 */

package com.dot.gallery.feature.settings.ui

data class ProfileTransferHistoryItem(
    val id: String,
    val incoming: Boolean,
    val fileCount: Int,
    val verifiedCount: Int,
    val originalsDeleted: Boolean,
    val cancelled: Boolean,
) {
    val canReview: Boolean get() = incoming || (!originalsDeleted && !cancelled)
}
