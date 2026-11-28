/*
 * SPDX-FileCopyrightText: 2026 IacobIacob01
 * SPDX-License-Identifier: Apache-2.0
 */

package com.dot.gallery.core.presentation.util

import org.junit.Assert.assertEquals
import org.junit.Test

class ShareMimeTypeTest {

    @Test
    fun exactTypeIsKeptWhenEveryItemMatches() {
        assertEquals("image/gif", shareMimeType(listOf("image/gif")))
        assertEquals("image/gif", shareMimeType(listOf("image/gif", "image/gif")))
        assertEquals("image/gif", shareMimeType(listOf("IMAGE/GIF", "image/gif")))
    }

    @Test
    fun sharedTopLevelTypeUsesThatWildcard() {
        assertEquals("image/*", shareMimeType(listOf("image/gif", "image/jpeg")))
        assertEquals("video/*", shareMimeType(listOf("video/mp4", "video/webm")))
    }

    @Test
    fun differentTopLevelTypesUseAllTypesWildcard() {
        assertEquals("*/*", shareMimeType(listOf("video/mp4", "image/jpeg")))
    }

    @Test
    fun emptyBlankOrMalformedInputUsesAllTypesWildcard() {
        assertEquals("*/*", shareMimeType(emptyList()))
        assertEquals("*/*", shareMimeType(listOf("image/gif", "not-a-mime-type")))
        assertEquals("*/*", shareMimeType(listOf("  ")))
    }
}
