package com.dot.gallery.cloud

import com.dot.gallery.cloud.immich.IMMICH_TRASH_SEARCH_FILTER
import com.dot.gallery.cloud.immich.data.dto.ImmichAssetDto
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ImmichLibraryAssetTest {

    @Test
    fun hiddenAssetIsNotLibrary() {
        assertFalse(ImmichAssetDto(visibility = "hidden").isLibraryAsset)
    }

    @Test
    fun lockedAssetIsNotLibraryWhateverTheCase() {
        assertFalse(ImmichAssetDto(visibility = "locked").isLibraryAsset)
        assertFalse(ImmichAssetDto(visibility = "Locked").isLibraryAsset)
    }

    @Test
    fun timelineArchiveAndUnsetVisibilityAreLibrary() {
        assertTrue(ImmichAssetDto(visibility = "timeline").isLibraryAsset)
        assertTrue(ImmichAssetDto(visibility = "archive").isLibraryAsset)
        assertTrue(ImmichAssetDto(visibility = null).isLibraryAsset)
    }

    @Test
    fun hiddenAssetNotTrashedWhenServerSaysSo() {
        val entity = ImmichAssetDto(id = "a", visibility = "hidden", isTrashed = false)
            .toCloudMediaEntity(serverConfigId = 1L, baseUrl = "https://immich.test")
        assertFalse(entity.trashed)
    }

    @Test
    fun trashedAssetMapsToTrashed() {
        val entity = ImmichAssetDto(id = "a", visibility = "timeline", isTrashed = true)
            .toCloudMediaEntity(serverConfigId = 1L, baseUrl = "https://immich.test")
        assertTrue(entity.trashed)
    }

    @Test
    fun trashSearchFilterSelectsDeletedAssetsWithoutTheNonexistentIsTrashedField() {
        assertEquals(true, IMMICH_TRASH_SEARCH_FILTER["withDeleted"])
        assertTrue(IMMICH_TRASH_SEARCH_FILTER.containsKey("trashedAfter"))
        assertFalse(IMMICH_TRASH_SEARCH_FILTER.containsKey("isTrashed"))
    }
}
