/* SPDX-License-Identifier: Apache-2.0 */

package com.dot.gallery.profiletransfer

import android.content.Intent

@Suppress("DEPRECATION")
fun sharedUris(intent: Intent): List<android.net.Uri> {
    require(intent.action in setOf(Intent.ACTION_SEND, Intent.ACTION_SEND_MULTIPLE))
    val streams = if (intent.action == Intent.ACTION_SEND) listOfNotNull(intent.getParcelableExtra<android.net.Uri>(Intent.EXTRA_STREAM))
    else intent.getParcelableArrayListExtra<android.net.Uri>(Intent.EXTRA_STREAM).orEmpty()
    require(streams.isNotEmpty() && streams.size <= FileSpec.MAX_FILES)
    // ClipData carries grants, EXTRA_STREAM identifies the exact media set. Require both to agree.
    val clip = requireNotNull(intent.clipData) { "URI grants were not forwarded" }
    val granted = (0 until clip.itemCount).map { clip.getItemAt(it).uri }
    require(streams == granted && streams.distinct().size == streams.size) { "Ambiguous URI association" }
    return streams
}
