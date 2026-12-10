/*
 * SPDX-FileCopyrightText: 2023-2026 IacobIacob01
 * SPDX-License-Identifier: Apache-2.0
 */

package com.dot.gallery.cloud

import com.dot.gallery.cloud.core.ProviderType
import com.dot.gallery.cloud.sync.withUploadedChecksum
import com.dot.gallery.data.dao.shouldInvalidateBackupRevision
import com.dot.gallery.data.entity.CloudMediaEntity
import com.dot.gallery.data.entity.backupFingerprint
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UploadRevisionFingerprintTest {

    private val sha1 = "000102030405060708090a0b0c0d0e0f10111213"

    private fun entity(timestamp: Long, contentHash: String? = null) = CloudMediaEntity(
        remoteId = "/dav/album/IMG_001.jpg",
        providerType = ProviderType.WEBDAV,
        serverConfigId = 6L,
        size = 1234L,
        timestamp = timestamp,
        contentHash = contentHash
    )

    @Test
    fun hashlessUploadRevisionIsInvalidatedByPropfindRevision() {
        val stored = entity(timestamp = 1_000L)
        val incoming = entity(timestamp = 2_000L)

        assertTrue(shouldInvalidateBackupRevision(incoming.backupFingerprint(), false, stored.backupFingerprint()))
    }

    @Test
    fun uploadRevisionWithSha1SurvivesHashlessPropfindRevision() {
        val stored = entity(timestamp = 1_000L).withUploadedChecksum(sha1)
        val incoming = entity(timestamp = 2_000L)

        assertFalse(shouldInvalidateBackupRevision(incoming.backupFingerprint(), false, stored.backupFingerprint()))
    }

    @Test
    fun providerHashIsKeptWhenUploadChecksumIsKnown() {
        val providerHash = "ffeeddccbbaa99887766554433221100ffeeddcc"

        assertEquals(providerHash, entity(timestamp = 1_000L, contentHash = providerHash).withUploadedChecksum(sha1).contentHash)
    }
}
