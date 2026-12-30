/*
 * SPDX-FileCopyrightText: 2023-2026 IacobIacob01
 * SPDX-License-Identifier: Apache-2.0
 */

package com.dot.gallery.cloud

import android.net.TestUri
import com.dot.gallery.cloud.core.ProviderType
import com.dot.gallery.cloud.core.SyncState
import com.dot.gallery.cloud.sync.withLocalOriginalDates
import com.dot.gallery.data.entity.CloudMediaEntity
import com.dot.gallery.domain.model.UriMedia
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class UploadedRowDatesTest {

    private val uploadedAt = 1_798_000_000_000L
    private val modifiedSeconds = 1_700_000_000L

    private fun uploadRow() = CloudMediaEntity(
        remoteId = "/dav/Screenshots/shot.png",
        providerType = ProviderType.WEBDAV,
        serverConfigId = 3L,
        label = "shot.png",
        mimeType = "image/png",
        timestamp = uploadedAt,
        syncState = SyncState.SYNCED,
        localCopyPath = "content://media/external/images/media/7"
    )

    private fun local(timestamp: Long, takenTimestamp: Long? = null) = UriMedia(
        id = 7L,
        label = "shot.png",
        uri = TestUri("content://media/external/images/media/7"),
        path = "/storage/emulated/0/Pictures/Screenshots/shot.png",
        relativePath = "Pictures/Screenshots/",
        albumID = 1L,
        albumLabel = "Screenshots",
        timestamp = timestamp,
        takenTimestamp = takenTimestamp,
        fullDate = "",
        mimeType = "image/png",
        favorite = 0,
        trashed = 0,
        size = 100L
    )

    @Test
    fun undatedUploadKeepsTheOriginalsModifiedDateInsteadOfTheUploadTime() {
        val row = uploadRow().withLocalOriginalDates(local(modifiedSeconds))

        assertEquals(modifiedSeconds * 1000L, row.timestamp)
        assertNull(row.takenTimestamp)
    }

    @Test
    fun uploadCarriesTheOriginalsCaptureDate() {
        val taken = 1_650_000_000_123L

        assertEquals(taken, uploadRow().withLocalOriginalDates(local(modifiedSeconds, taken)).takenTimestamp)
    }

    @Test
    fun unknownLocalModifiedDateKeepsTheRowsOwnTimestamp() {
        assertEquals(uploadedAt, uploadRow().withLocalOriginalDates(local(0L)).timestamp)
    }
}
