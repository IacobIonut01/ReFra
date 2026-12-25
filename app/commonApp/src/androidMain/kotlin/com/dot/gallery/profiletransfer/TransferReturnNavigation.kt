/* SPDX-License-Identifier: Apache-2.0 */

package com.dot.gallery.profiletransfer

import android.app.Activity
import android.app.ActivityOptions
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import com.dot.gallery.app.presentation.main.MainActivity
import com.dot.gallery.core.logging.printWarn

const val RETURN_TO_SOURCE = "com.dot.gallery.profiletransfer.RETURN_TO_SOURCE"
const val RETURN_TRANSFER = "com.dot.gallery.profiletransfer.RETURN_TRANSFER"

/** Navigation only: this token never confirms an import or authorizes deletion. */
fun sourceGalleryReturn(context: Context, id: String): PendingIntent = PendingIntent.getActivity(
    context, 0, Intent(context, MainActivity::class.java).apply {
        action = "${context.packageName}.profiletransfer.RETURN.$id"
        putExtra(RETURN_TRANSFER, id)
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
    }, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_ONE_SHOT,
)

fun Activity.returnToSourceGallery() {
    @Suppress("DEPRECATION")
    val navigation = runCatching { intent.getParcelableExtra<PendingIntent>(RETURN_TO_SOURCE) }.getOrNull()
    if (navigation != null && navigation.creatorPackage == packageName) {
        val options = ActivityOptions.makeBasic().apply {
            if (Build.VERSION.SDK_INT >= 34) setPendingIntentBackgroundActivityStartMode(
                if (Build.VERSION.SDK_INT >= 36) ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOW_IF_VISIBLE
                else ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED)
        }
        runCatching { navigation.send(this, 0, null, null, null, null, options.toBundle()) }
            .onFailure { printWarn("transfer.navigation", "Return navigation unavailable: ${it.javaClass.simpleName}", scope = "media-ops") }
    }
    finish()
}
