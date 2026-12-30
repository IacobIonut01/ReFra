/*
 * SPDX-FileCopyrightText: 2023-2026 IacobIacob01
 * SPDX-License-Identifier: Apache-2.0
 */
package com.dot.gallery.app.presentation.wallpaper

internal enum class CallerUriAccess {
    GRANTED,
    DENIED,
    UNKNOWN
}

/** An activity that handles `CROP_AND_SET_WALLPAPER`, as package visibility reports it. */
internal data class WallpaperCropper(
    val packageName: String,
    val className: String,
    val exported: Boolean,
    val preinstalled: Boolean,
)

internal object WallpaperUriPolicy {

    /**
     * Android before API 35 cannot reliably tell whether the launching app could read a URI,
     * so [CallerUriAccess.UNKNOWN] falls back to requiring the caller's read-grant flag. ReFra's
     * own FileProvider is never forwarded for external callers: they can name private files that
     * they were never granted, while ReFra can always redeem the outgoing grant itself.
     */
    fun shouldForward(
        scheme: String?,
        authority: String?,
        ownProviderAuthority: String?,
        callerIsSelf: Boolean,
        callerAccess: CallerUriAccess,
        incomingHasReadGrant: Boolean,
    ): Boolean {
        if (!scheme.equals(CONTENT_SCHEME, ignoreCase = true)) return false
        if (authority.isNullOrBlank()) return false
        if (callerIsSelf) return true
        if (ownProviderAuthority.isNullOrBlank()) return false
        if (isOwnProviderAuthority(authority, ownProviderAuthority)) return false
        return when (callerAccess) {
            CallerUriAccess.GRANTED -> true
            CallerUriAccess.DENIED -> false
            CallerUriAccess.UNKNOWN -> incomingHasReadGrant
        }
    }

    /**
     * `WallpaperManager.getCropAndSetWallpaperIntent` only tries the default home app and the
     * platform cropper package, and throws when neither handles the image. Some OEM builds ship
     * their cropper in another package (#1584), so the fallback picks a preinstalled cropper. It
     * is launched by explicit component, so the read grant never reaches a third-party receiver.
     */
    fun fallbackCropper(handlers: List<WallpaperCropper>): WallpaperCropper? =
        handlers.firstOrNull { it.preinstalled && it.exported }

    private fun isOwnProviderAuthority(authority: String, ownProviderAuthority: String): Boolean {
        if (authority.equals(ownProviderAuthority, ignoreCase = true)) return true
        val separator = authority.lastIndexOf('@')
        if (separator <= 0 || separator == authority.lastIndex) return false
        val userId = authority.substring(0, separator).toIntOrNull() ?: return false
        return userId >= 0 && authority.substring(separator + 1).equals(
            ownProviderAuthority,
            ignoreCase = true,
        )
    }

    private const val CONTENT_SCHEME = "content"
}
