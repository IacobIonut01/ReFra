/*
 * SPDX-FileCopyrightText: 2023-2026 IacobIacob01
 * SPDX-License-Identifier: Apache-2.0
 */

package com.dot.gallery.cloud.core

import com.dot.gallery.data.entity.CloudServerConfigEntity
import com.dot.gallery.data.entity.CloudUploadPrefEntity

/**
 * Per-account limit on which remote folders count as the synced library for
 * path-based providers (WebDAV family). Stored in the legacy `syncFolders`
 * column — it predates this feature and was never written by any UI, so old
 * values like "Camera,Pictures" decode to [WholeAccount].
 *
 * [WholeAccount] is written as "all:" once a user picks it. The empty string
 * also decodes to [WholeAccount] but means the scope was never chosen; see [isChosen].
 * Older app versions decode "all:" to [WholeAccount] through their fallback branch.
 */
sealed interface CloudLibraryScope {
    data object WholeAccount : CloudLibraryScope
    data object BackupFolders : CloudLibraryScope
    data class Folder(val path: String) : CloudLibraryScope

    companion object {
        val PROVIDERS: Set<ProviderType> = setOf(ProviderType.WEBDAV, ProviderType.NEXTCLOUD, ProviderType.OWNCLOUD)

        fun decode(raw: String): CloudLibraryScope = when {
            raw == "all:" -> WholeAccount
            raw == "backup:" -> BackupFolders
            raw.startsWith("folder:") -> {
                val path = UploadTargetResolver.sanitizePath(raw.removePrefix("folder:"))
                if (path.isEmpty()) WholeAccount else Folder(path)
            }
            else -> WholeAccount
        }

        /** True when the raw value is an explicit scope, not the never-chosen default. */
        fun isChosen(raw: String): Boolean = when {
            raw == "all:" || raw == "backup:" -> true
            raw.startsWith("folder:") -> UploadTargetResolver.sanitizePath(raw.removePrefix("folder:")).isNotEmpty()
            else -> false
        }
    }
}

fun CloudLibraryScope.encode(): String = when (this) {
    CloudLibraryScope.WholeAccount -> "all:"
    CloudLibraryScope.BackupFolders -> "backup:"
    is CloudLibraryScope.Folder -> {
        val path = UploadTargetResolver.sanitizePath(path)
        if (path.isEmpty()) "all:" else "folder:$path"
    }
}

val CloudServerConfigEntity.libraryScope: CloudLibraryScope
    get() = CloudLibraryScope.decode(syncFolders)

/** A WebDAV-family account whose Library folder was never set. */
val CloudServerConfigEntity.needsLibraryScopeChoice: Boolean
    get() = providerType in CloudLibraryScope.PROVIDERS && !CloudLibraryScope.isChosen(syncFolders)

/** Library folder value stored for a newly created account. */
fun newAccountSyncFolders(providerType: ProviderType): String =
    if (providerType in CloudLibraryScope.PROVIDERS) CloudLibraryScope.BackupFolders.encode() else ""

fun CloudServerConfigEntity.withLibraryScope(scope: CloudLibraryScope): CloudServerConfigEntity =
    if (providerType in CloudLibraryScope.PROVIDERS) copy(syncFolders = scope.encode()) else this

/** Moves a whole-account WebDAV-family scope to backup folders; explicit scopes are kept. */
fun CloudServerConfigEntity.limitedToBackupFolders(): CloudServerConfigEntity =
    if (providerType in CloudLibraryScope.PROVIDERS && libraryScope == CloudLibraryScope.WholeAccount) {
        copy(syncFolders = CloudLibraryScope.BackupFolders.encode())
    } else {
        this
    }

/** Whether a config change alters the folders the library scan is limited to. */
fun cloudLibraryRootsChanged(before: CloudServerConfigEntity, after: CloudServerConfigEntity): Boolean =
    before.syncFolders != after.syncFolders ||
        (after.libraryScope == CloudLibraryScope.BackupFolders &&
            (before.uploadBasePath != after.uploadBasePath || before.uploadVideosPath != after.uploadVideosPath))

/** The first active account that still needs a Library folder choice and was not prompted yet. */
fun nextLibraryScopePrompt(
    configs: List<CloudServerConfigEntity>,
    promptedIds: Set<Long>
): CloudServerConfigEntity? = configs.firstOrNull { config ->
    config.isActive && config.needsLibraryScopeChoice && config.id !in promptedIds
}

/**
 * Remote folder roots (relative paths, no leading slash) the library scan and
 * sync are limited to. `[""]` means the account root — the historical
 * whole-account behaviour.
 */
fun cloudLibraryRoots(
    scope: CloudLibraryScope,
    config: CloudServerConfigEntity,
    enabledPrefs: List<CloudUploadPrefEntity>,
    defaultUploadFolder: String
): List<String> = when (scope) {
    CloudLibraryScope.WholeAccount -> listOf("")
    is CloudLibraryScope.Folder -> listOf(scope.path)
    CloudLibraryScope.BackupFolders -> backupLibraryRoots(config, enabledPrefs, defaultUploadFolder)
}

private fun backupLibraryRoots(
    config: CloudServerConfigEntity,
    enabledPrefs: List<CloudUploadPrefEntity>,
    defaultUploadFolder: String
): List<String> {
    val candidates = mutableListOf<String>()
    for (pref in enabledPrefs) {
        for (isVideo in listOf(false, true)) {
            candidates += UploadTargetResolver.resolve(config, pref, isVideo)
                ?: defaultUploadFolder
        }
    }
    candidates += UploadTargetResolver.sanitizePath(config.uploadBasePath)
    candidates += UploadTargetResolver.sanitizePath(config.uploadVideosPath)
    val distinct = candidates
        .map { UploadTargetResolver.sanitizePath(it) }
        .filter { it.isNotEmpty() }
        .ifEmpty { listOf(UploadTargetResolver.sanitizePath(defaultUploadFolder)) }
        .distinct()
    return distinct
        .filter { root -> distinct.none { other -> other != root && root.startsWith("$other/") } }
        .sorted()
}

/**
 * Whether a remote path (relative, no leading slash) sits inside one of the
 * library roots. Case-sensitive, like the remote filesystem listing.
 */
fun isInCloudLibrary(remotePath: String, roots: List<String>): Boolean =
    roots.any { root ->
        root.isEmpty() || remotePath == root || remotePath.startsWith("$root/")
    }
