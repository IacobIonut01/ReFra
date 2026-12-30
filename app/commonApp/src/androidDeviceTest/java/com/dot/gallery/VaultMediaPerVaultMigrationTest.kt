/*
 * SPDX-FileCopyrightText: 2026 IacobIacob01
 * SPDX-License-Identifier: Apache-2.0
 */

package com.dot.gallery

import androidx.room3.Room
import androidx.room3.testing.MigrationTestHelper
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.sqlite.execSQL
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.dot.gallery.data.InternalDatabase
import com.dot.gallery.domain.model.EncryptedMedia2
import java.io.File
import kotlin.uuid.Uuid
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Covers the v60 -> v61 AutoMigration that keys `encrypted_media` by (id, uuid). Keyed by `id`
 * alone, adding a photo that was already in another vault replaced that vault's row, so the item
 * disappeared from the first vault and its encrypted file was left orphaned.
 */
@RunWith(AndroidJUnit4::class)
class VaultMediaPerVaultMigrationTest {

    private val instrumentation = InstrumentationRegistry.getInstrumentation()

    @get:Rule
    val helper = MigrationTestHelper(
        instrumentation,
        File.createTempFile(
            "vault-media-per-vault-migration-test",
            ".db",
            instrumentation.targetContext.cacheDir
        ),
        BundledSQLiteDriver(),
        InternalDatabase::class
    )

    @Test
    fun migrate60To61KeepsVaultRowsAndAllowsTheSameItemInTwoVaults() = runBlocking {
        helper.createDatabase(60).use { db -> db.execSQL(insertSql(7L, VAULT_A)) }

        helper.runMigrationsAndValidate(61).use { db ->
            db.execSQL(insertSql(7L, VAULT_B))
            db.prepare("SELECT uuid, label FROM encrypted_media WHERE id = 7 ORDER BY uuid").use { statement ->
                assertTrue(statement.step())
                assertEquals(VAULT_A, statement.getText(0))
                assertEquals("clip.mp4", statement.getText(1))
                assertTrue(statement.step())
                assertEquals(VAULT_B, statement.getText(0))
                assertFalse(statement.step())
            }
        }
    }

    @Test
    fun addingAnItemToASecondVaultKeepsItInTheFirst() = runBlocking {
        val db = Room.inMemoryDatabaseBuilder(instrumentation.targetContext, InternalDatabase::class.java)
            .build()
        try {
            val dao = db.getVaultDao()
            val vaultA = Uuid.parse(VAULT_A)
            val vaultB = Uuid.parse(VAULT_B)
            dao.addMediaToVault(encryptedMedia(7L, vaultA))
            dao.addMediaToVault(encryptedMedia(7L, vaultB))

            assertEquals(listOf(7L), dao.getMediaFromVault(vaultA).first().map { it.id })
            assertEquals(listOf(7L), dao.getMediaFromVault(vaultB).first().map { it.id })

            assertEquals(1, dao.deleteMediaFromVault(vaultB, 7L))
            assertTrue(dao.mediaExistsInVault(vaultA, 7L))
            assertFalse(dao.mediaExistsInVault(vaultB, 7L))
        } finally {
            db.close()
        }
    }

    private fun insertSql(id: Long, vault: String) = """
        INSERT INTO encrypted_media (id, label, uuid, path, relativePath, albumID, albumLabel,
            timestamp, fullDate, mimeType, favorite, trashed, size)
        VALUES ($id, 'clip.mp4', '$vault', '/storage/emulated/0/DCIM/clip.mp4', 'DCIM/', 1, 'DCIM',
            100, '2026-01-01', 'video/mp4', 0, 0, 1000)
    """.trimIndent()

    private fun encryptedMedia(id: Long, vault: Uuid) = EncryptedMedia2(
        id = id,
        label = "clip.mp4",
        uuid = vault,
        path = "/storage/emulated/0/DCIM/clip.mp4",
        relativePath = "DCIM/",
        albumID = 1L,
        albumLabel = "DCIM",
        timestamp = 100L,
        fullDate = "2026-01-01",
        mimeType = "video/mp4",
        favorite = 0,
        trashed = 0,
        size = 1_000L
    )

    private companion object {
        const val VAULT_A = "00000000-0000-4000-8000-00000000000a"
        const val VAULT_B = "00000000-0000-4000-8000-00000000000b"
    }
}
