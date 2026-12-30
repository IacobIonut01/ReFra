/*
 * SPDX-FileCopyrightText: 2026 IacobIacob01
 * SPDX-License-Identifier: Apache-2.0
 */

package com.dot.gallery.feature.help

import com.dot.gallery.core.AppIdentity
import com.dot.gallery.feature.help.domain.HelpCategory
import com.dot.gallery.feature.help.domain.HelpRepository
import com.dot.gallery.feature.help.domain.HelpRoute
import org.junit.After
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Offline NoML builds ship without the ONNX runtime, so text recognition cannot run there. Help must
 * not offer a tip whose link opens the text recognition settings, where added packs never become usable.
 */
class HelpTextRecognitionTipTest {

    @After
    fun restoreRuntimeFlag() {
        AppIdentity.mlRuntimeIncluded = true
    }

    @Test
    fun textRecognitionTipIsListedWhenTheRuntimeShips() {
        AppIdentity.mlRuntimeIncluded = true

        assertNotNull(HelpRepository.getTip("view_text"))
        assertTrue(HelpRepository.getAllTips().any { it.deepLink == HelpRoute.Target.TEXT_RECOGNITION })
    }

    @Test
    fun textRecognitionTipsAreHiddenWithoutTheRuntime() {
        AppIdentity.mlRuntimeIncluded = false

        assertNull(HelpRepository.getTip("view_text"))
        assertTrue(HelpRepository.getAllTips().none { it.deepLink == HelpRoute.Target.TEXT_RECOGNITION })
        assertTrue(HelpRepository.getTipsByCategory(HelpCategory.VIEWING).none { it.deepLink == HelpRoute.Target.TEXT_RECOGNITION })
    }
}
