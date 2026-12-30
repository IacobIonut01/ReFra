/*
 * SPDX-FileCopyrightText: 2023-2026 IacobIacob01
 * SPDX-License-Identifier: Apache-2.0
 */

package com.dot.gallery.core.logging

import com.dot.gallery.core.AppIdentity
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ReleaseBuildTypeTest {

    @Test
    fun `store build types count as release builds`() {
        assertTrue(AppIdentity.isReleaseBuildType("release"))
        assertTrue(AppIdentity.isReleaseBuildType("gplay"))
    }

    @Test
    fun `only debug and staging keep debug instrumentation`() {
        assertFalse(AppIdentity.isReleaseBuildType("debug"))
        assertFalse(AppIdentity.isReleaseBuildType("staging"))
    }
}
