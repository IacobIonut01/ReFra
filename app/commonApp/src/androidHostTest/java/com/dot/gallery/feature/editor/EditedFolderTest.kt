package com.dot.gallery.feature.editor

import org.junit.Assert.assertEquals
import org.junit.Test

class EditedFolderTest {

    @Test
    fun normalWordIsUnchanged() {
        assertEquals("Modifiées", EditedFolder.folderName("Modifiées"))
    }

    @Test
    fun pathSeparatorsAreRemoved() {
        assertEquals("ab", EditedFolder.folderName("a/b"))
    }

    @Test
    fun blankFallsBackToEdited() {
        assertEquals("Edited", EditedFolder.folderName("  "))
    }

    @Test
    fun trailingDotsAreRemoved() {
        assertEquals("Edited", EditedFolder.folderName("Edited."))
    }
}
