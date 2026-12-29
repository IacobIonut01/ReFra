/*
 * SPDX-FileCopyrightText: 2023-2026 IacobIacob01
 * SPDX-License-Identifier: Apache-2.0
 */

package com.dot.gallery.cloud

import com.dot.gallery.cloud.core.CloudLibraryScope
import com.dot.gallery.cloud.core.ProviderType
import com.dot.gallery.cloud.core.cloudLibraryRoots
import com.dot.gallery.cloud.core.cloudLibraryRootsChanged
import com.dot.gallery.cloud.core.encode
import com.dot.gallery.cloud.core.isInCloudLibrary
import com.dot.gallery.cloud.core.libraryScope
import com.dot.gallery.cloud.core.limitedToBackupFolders
import com.dot.gallery.cloud.core.needsLibraryScopeChoice
import com.dot.gallery.cloud.core.newAccountSyncFolders
import com.dot.gallery.cloud.core.nextLibraryScopePrompt
import com.dot.gallery.cloud.core.withLibraryScope
import com.dot.gallery.cloud.ui.AddServerUiState
import com.dot.gallery.cloud.ui.mergeCloudServerConfig
import com.dot.gallery.cloud.ui.settings.LibraryScopeChoice
import com.dot.gallery.cloud.ui.settings.libraryScopeFor
import com.dot.gallery.cloud.ui.settings.toChoice
import com.dot.gallery.data.entity.CloudServerConfigEntity
import com.dot.gallery.data.entity.CloudUploadPrefEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CloudLibraryScopeTest {

    private fun config(
        uploadBasePath: String = "",
        uploadVideosPath: String = ""
    ) = CloudServerConfigEntity(
        id = 1L,
        providerType = ProviderType.WEBDAV,
        serverUrl = "http://127.0.0.1:18081",
        uploadBasePath = uploadBasePath,
        uploadVideosPath = uploadVideosPath
    )

    private fun pref(
        albumLabel: String,
        customPath: String = ""
    ) = CloudUploadPrefEntity(
        serverConfigId = 1L,
        albumId = albumLabel.hashCode().toLong(),
        providerType = ProviderType.WEBDAV,
        albumLabel = albumLabel,
        uploadEnabled = true,
        customPath = customPath
    )

    @Test
    fun encodeDecodeRoundTrips() {
        assertEquals("all:", CloudLibraryScope.WholeAccount.encode())
        assertEquals(CloudLibraryScope.WholeAccount, CloudLibraryScope.decode("all:"))
        assertEquals(CloudLibraryScope.WholeAccount, CloudLibraryScope.decode(""))
        assertEquals("all:", CloudLibraryScope.Folder("").encode())
        assertEquals("backup:", CloudLibraryScope.BackupFolders.encode())
        assertEquals(CloudLibraryScope.BackupFolders, CloudLibraryScope.decode("backup:"))
        assertEquals("folder:Photos/Family", CloudLibraryScope.Folder("Photos/Family").encode())
        assertEquals(CloudLibraryScope.Folder("Photos/Family"), CloudLibraryScope.decode("folder:Photos/Family"))
    }

    @Test
    fun decodeTreatsUnknownAndEmptyFolderValuesAsWholeAccount() {
        assertEquals(CloudLibraryScope.WholeAccount, CloudLibraryScope.decode("Camera,Pictures"))
        assertEquals(CloudLibraryScope.WholeAccount, CloudLibraryScope.decode("folder:../"))
        assertEquals(CloudLibraryScope.WholeAccount, CloudLibraryScope.decode("folder:"))
    }

    @Test
    fun libraryScopeReadsSyncFoldersColumn() {
        assertEquals(CloudLibraryScope.WholeAccount, config().copy(syncFolders = "").libraryScope)
        assertEquals(CloudLibraryScope.BackupFolders, config().copy(syncFolders = "backup:").libraryScope)
        assertEquals(
            CloudLibraryScope.Folder("Photos"),
            config().copy(syncFolders = "folder:Photos").libraryScope
        )
        assertEquals(CloudLibraryScope.WholeAccount, config().copy(syncFolders = "Camera,Pictures").libraryScope)
    }

    @Test
    fun wholeAccountRootsAtServerRoot() {
        assertEquals(listOf(""), cloudLibraryRoots(CloudLibraryScope.WholeAccount, config(), emptyList(), "Photos"))
    }

    @Test
    fun backupFoldersWithBlankBaseUsesPerAlbumTargets() {
        val roots = cloudLibraryRoots(
            CloudLibraryScope.BackupFolders,
            config(),
            listOf(pref("Screenshots"), pref("Camera")),
            "Photos"
        )
        assertEquals(listOf("Camera", "Screenshots"), roots)
    }

    @Test
    fun backupFoldersWithBaseCollapsesToBaseRoot() {
        val roots = cloudLibraryRoots(
            CloudLibraryScope.BackupFolders,
            config(uploadBasePath = "ReFra", uploadVideosPath = "ReFra/Videos"),
            listOf(pref("Screenshots"), pref("Camera")),
            "Photos"
        )
        assertEquals(listOf("ReFra"), roots)
    }

    @Test
    fun backupFoldersWithVideosPathKeepsBothRoots() {
        val roots = cloudLibraryRoots(
            CloudLibraryScope.BackupFolders,
            config(uploadVideosPath = "Videos"),
            listOf(pref("Camera")),
            "Photos"
        )
        assertEquals(listOf("Camera", "Videos"), roots)
    }

    @Test
    fun backupFoldersIncludesCustomPathOverride() {
        val roots = cloudLibraryRoots(
            CloudLibraryScope.BackupFolders,
            config(),
            listOf(pref("Camera", customPath = "Shared/Phone")),
            "Photos"
        )
        assertEquals(listOf("Shared/Phone"), roots)
    }

    @Test
    fun backupFoldersWithoutPrefsOrPathsFallsBackToDefaultFolder() {
        val roots = cloudLibraryRoots(
            CloudLibraryScope.BackupFolders,
            config(),
            emptyList(),
            "Photos"
        )
        assertEquals(listOf("Photos"), roots)
    }

    @Test
    fun folderScopeUsesChosenPath() {
        assertEquals(
            listOf("Photos/Family"),
            cloudLibraryRoots(CloudLibraryScope.Folder("Photos/Family"), config(), emptyList(), "Photos")
        )
    }

    @Test
    fun isInCloudLibraryMatchesRoots() {
        val roots = listOf("Screenshots")
        assertTrue(isInCloudLibrary("Screenshots/a.png", roots))
        assertTrue(isInCloudLibrary("Screenshots/Sub/b.png", roots))
        assertFalse(isInCloudLibrary("ScreenshotsOld/a.png", roots))
        assertFalse(isInCloudLibrary("Other/a.png", roots))
        assertTrue(isInCloudLibrary("anything/at/all.png", listOf("")))
    }

    @Test
    fun isChosenOnlyForExplicitScopes() {
        assertTrue(CloudLibraryScope.isChosen("all:"))
        assertTrue(CloudLibraryScope.isChosen("backup:"))
        assertTrue(CloudLibraryScope.isChosen("folder:Photos"))
        assertFalse(CloudLibraryScope.isChosen(""))
        assertFalse(CloudLibraryScope.isChosen("Camera,Pictures"))
        assertFalse(CloudLibraryScope.isChosen("folder:"))
        assertFalse(CloudLibraryScope.isChosen("folder:../"))
    }

    @Test
    fun needsLibraryScopeChoiceOnlyForUnchosenPathProviders() {
        assertTrue(config().copy(syncFolders = "").needsLibraryScopeChoice)
        assertFalse(config().copy(syncFolders = "all:").needsLibraryScopeChoice)
        assertFalse(config().copy(syncFolders = "backup:").needsLibraryScopeChoice)
        listOf(ProviderType.NEXTCLOUD, ProviderType.OWNCLOUD).forEach { type ->
            assertTrue(config().copy(providerType = type, syncFolders = "").needsLibraryScopeChoice)
        }
        listOf(ProviderType.IMMICH, ProviderType.SMB, ProviderType.NFS).forEach { type ->
            assertFalse(config().copy(providerType = type, syncFolders = "").needsLibraryScopeChoice)
            assertFalse(config().copy(providerType = type, syncFolders = "backup:").needsLibraryScopeChoice)
        }
    }

    @Test
    fun newAccountSyncFoldersStartsPathProvidersOnBackupFolders() {
        assertEquals("backup:", newAccountSyncFolders(ProviderType.WEBDAV))
        assertEquals("backup:", newAccountSyncFolders(ProviderType.NEXTCLOUD))
        assertEquals("backup:", newAccountSyncFolders(ProviderType.OWNCLOUD))
        assertEquals("", newAccountSyncFolders(ProviderType.IMMICH))
        assertEquals("", newAccountSyncFolders(ProviderType.SMB))
    }

    private fun addServerState(providerType: ProviderType, savedConfigId: Long? = null) = AddServerUiState(
        providerType = providerType,
        serverUrl = "https://example.test/",
        displayName = "Test",
        savedConfigId = savedConfigId
    )

    @Test
    fun mergeCreatesNewPathAccountOnBackupFolders() {
        val merged = mergeCloudServerConfig(null, addServerState(ProviderType.WEBDAV)) { it }
        assertEquals("backup:", merged.syncFolders)
    }

    @Test
    fun mergeCreatesNewImmichAccountWithoutLibraryScope() {
        val merged = mergeCloudServerConfig(null, addServerState(ProviderType.IMMICH)) { it }
        assertEquals("", merged.syncFolders)
    }

    @Test
    fun mergeKeepsLibraryScopeOfEditedAccount() {
        val wholeAccount = config().copy(id = 7L, syncFolders = "all:")
        val unchosen = config().copy(id = 8L, syncFolders = "")
        assertEquals(
            "all:",
            mergeCloudServerConfig(wholeAccount, addServerState(ProviderType.WEBDAV, 7L)) { it }.syncFolders
        )
        assertEquals(
            "",
            mergeCloudServerConfig(unchosen, addServerState(ProviderType.WEBDAV, 8L)) { it }.syncFolders
        )
    }

    @Test
    fun withLibraryScopeLeavesImmichUnchanged() {
        val immich = config().copy(providerType = ProviderType.IMMICH, syncFolders = "")
        assertEquals(immich, immich.withLibraryScope(CloudLibraryScope.BackupFolders))
        assertEquals("folder:Photos", config().withLibraryScope(CloudLibraryScope.Folder("Photos")).syncFolders)
    }

    @Test
    fun limitedToBackupFoldersMovesOnlyWholeAccountOfPathProviders() {
        assertEquals("backup:", config().copy(syncFolders = "").limitedToBackupFolders().syncFolders)
        assertEquals("backup:", config().copy(syncFolders = "all:").limitedToBackupFolders().syncFolders)
        assertEquals("folder:Photos", config().copy(syncFolders = "folder:Photos").limitedToBackupFolders().syncFolders)
        val immich = config().copy(providerType = ProviderType.IMMICH, syncFolders = "")
        assertEquals(immich, immich.limitedToBackupFolders())
    }

    @Test
    fun libraryRootsChangeOnScopeOrBackupPathsOnly() {
        val backup = config().copy(syncFolders = "backup:")
        assertTrue(cloudLibraryRootsChanged(config().copy(syncFolders = ""), config().copy(syncFolders = "backup:")))
        assertTrue(cloudLibraryRootsChanged(backup, backup.copy(uploadBasePath = "ReFra")))
        assertTrue(cloudLibraryRootsChanged(backup, backup.copy(uploadVideosPath = "Videos")))
        val whole = config().copy(syncFolders = "all:")
        assertFalse(cloudLibraryRootsChanged(whole, whole.copy(uploadBasePath = "ReFra")))
        assertFalse(cloudLibraryRootsChanged(backup, backup.copy(displayName = "Renamed")))
    }

    @Test
    fun libraryScopeForMapsChoicesAndSanitizesFolderPath() {
        assertEquals(CloudLibraryScope.BackupFolders, libraryScopeFor(LibraryScopeChoice.BackupFolders, ""))
        assertEquals(CloudLibraryScope.WholeAccount, libraryScopeFor(LibraryScopeChoice.WholeAccount, "Photos"))
        assertEquals(
            CloudLibraryScope.Folder("Photos/Family"),
            libraryScopeFor(LibraryScopeChoice.Folder, "Photos/Family")
        )
        assertEquals(CloudLibraryScope.Folder("Photos"), libraryScopeFor(LibraryScopeChoice.Folder, "/Photos/"))
        assertNull(libraryScopeFor(LibraryScopeChoice.Folder, ""))
        assertNull(libraryScopeFor(LibraryScopeChoice.Folder, "   "))
        assertNull(libraryScopeFor(LibraryScopeChoice.Folder, "../"))
    }

    @Test
    fun toChoiceRoundTripsEveryScope() {
        listOf(
            CloudLibraryScope.BackupFolders to LibraryScopeChoice.BackupFolders,
            CloudLibraryScope.Folder("Photos") to LibraryScopeChoice.Folder,
            CloudLibraryScope.WholeAccount to LibraryScopeChoice.WholeAccount,
        ).forEach { (scope, choice) ->
            assertEquals(choice, scope.toChoice())
            assertEquals(scope, libraryScopeFor(choice, (scope as? CloudLibraryScope.Folder)?.path.orEmpty()))
        }
    }

    @Test
    fun nextLibraryScopePromptSkipsInactivePromptedChosenAndImmich() {
        val active = config().copy(id = 1L, syncFolders = "")
        assertEquals(active, nextLibraryScopePrompt(listOf(active), emptySet()))
        assertNull(nextLibraryScopePrompt(listOf(active.copy(isActive = false)), emptySet()))
        assertNull(nextLibraryScopePrompt(listOf(active), setOf(1L)))
        assertNull(nextLibraryScopePrompt(listOf(active.copy(syncFolders = "all:")), emptySet()))
        assertNull(
            nextLibraryScopePrompt(
                listOf(active.copy(providerType = ProviderType.IMMICH)),
                emptySet()
            )
        )
        assertEquals(
            active.copy(id = 3L),
            nextLibraryScopePrompt(
                listOf(active.copy(id = 2L, syncFolders = "all:"), active.copy(id = 3L)),
                setOf(1L)
            )
        )
    }
}
