/* SPDX-License-Identifier: Apache-2.0 */

package com.dot.gallery.profiletransfer

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import com.dot.gallery.R
import com.dot.gallery.app.presentation.main.MainActivity
import com.dot.gallery.core.logging.printError
import com.dot.gallery.core.logging.printInfo
import java.util.concurrent.Executors

/** Started only from the visible receiver. Native profile locking is never bypassed. */
class ImportService : Service() {
    private val executor = Executors.newSingleThreadExecutor()
    @Volatile private var cancelled = false
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel("transfers", getString(R.string.profile_transfer_progress_channel), NotificationManager.IMPORTANCE_LOW))
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(RESULTS_CHANNEL, getString(R.string.profile_transfer_results_channel), NotificationManager.IMPORTANCE_HIGH))
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent == null) { stopSelf(startId); return START_NOT_STICKY }
        val notification = Notification.Builder(this, "transfers").setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle(getString(R.string.profile_transfer_importing)).setVisibility(Notification.VISIBILITY_SECRET)
            .setOngoing(true).setContentIntent(galleryIntent())
        startForeground(PROGRESS, notification.build(), ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        executor.execute {
            try {
                val importer = MediaImporter(this)
                val files = importer.inspect(sharedUris(intent))
                val result = importer.import(files, intent.getStringExtra("overrideAlbum"), { cancelled }) { done, total ->
                    getSystemService(NotificationManager::class.java).notify(PROGRESS,
                        notification.setProgress(total, done, false).build())
                }
                printInfo("transfer.import", "Import finished: verified=${result.first}, failed=${result.second}")
                postResult(importer.transactionId(files), getString(importResultTitle(result.first, result.second)),
                    getString(R.string.profile_transfer_import_result, result.first, result.first + result.second))
            } catch (e: Exception) {
                printError("transfer.import", "Import rejected: ${e.javaClass.simpleName}", scope = "media-ops")
                postResult("unavailable", getString(R.string.profile_transfer_import_unavailable_keep),
                    getString(R.string.profile_transfer_reshare))
            } finally { stopSelf(startId) }
        }
        return START_NOT_STICKY
    }

    private fun postResult(tag: String, title: String, text: String) {
        // A notification failure must not change the result of a verified import.
        runCatching {
            getSystemService(NotificationManager::class.java).notify(tag, RESULT,
                Notification.Builder(this, RESULTS_CHANNEL).setSmallIcon(android.R.drawable.stat_sys_download_done)
                    .setContentTitle(title).setContentText(text)
                    .setStyle(Notification.BigTextStyle().bigText(text))
                    .setVisibility(Notification.VISIBILITY_SECRET).setAutoCancel(true)
                    .setContentIntent(galleryIntent())
                    .build())
        }.onFailure { printError("transfer.notification", "Result notification unavailable: ${it.javaClass.simpleName}", scope = "media-ops") }
    }

    private fun galleryIntent(): PendingIntent = PendingIntent.getActivity(this, 0,
        Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP),
        PendingIntent.FLAG_IMMUTABLE)

    override fun onDestroy() {
        cancelled = true
        executor.shutdownNow()
        super.onDestroy()
    }

    override fun onTimeout(startId: Int, fgsType: Int) { cancelled = true; stopSelf(startId) }
    companion object {
        private const val RESULTS_CHANNEL = "profile_transfer_results"
        private const val PROGRESS = 0x524654
        private const val RESULT = 0x524655
    }
}

private fun importResultTitle(verified: Int, failed: Int): Int = when {
    verified > 0 && failed == 0 -> R.string.profile_transfer_import_success
    verified > 0 -> R.string.profile_transfer_import_partial
    else -> R.string.profile_transfer_import_failed
}
