/* SPDX-License-Identifier: Apache-2.0 */

package com.dot.gallery.profiletransfer

import android.net.Uri

/** Both entry points use the same explicit confirmation and scoped-deletion flow. */
class ProfileTransferActions(
    val move: (List<Uri>) -> Unit,
    val review: (String) -> Unit,
)
