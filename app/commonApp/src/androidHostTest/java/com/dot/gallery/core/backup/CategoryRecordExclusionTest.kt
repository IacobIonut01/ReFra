package com.dot.gallery.core.backup

import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Test

class CategoryRecordExclusionTest {

    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    private val record = CategoryRecord(
        sourceId = 3L,
        name = "Beach",
        searchTerms = "beach, ocean, sea",
        threshold = 0.25f,
        isUserCreated = false,
        isPinned = false,
        excluded = listOf(
            MediaRef.Local(relativePath = "DCIM/Camera/", label = "IMG_1.jpg", size = 10L, timestamp = 20L),
            MediaRef.Local(relativePath = "Pictures/", label = "shot.png"),
        ),
    )

    @Test
    fun excludedMediaRoundTrips() {
        val encoded = json.encodeToString(CategoryRecord.serializer(), record)
        val decoded = json.decodeFromString(CategoryRecord.serializer(), encoded)

        assertEquals(record.excluded, decoded.excluded)
    }

    @Test
    fun backupWithoutExcludedFieldStillDecodesWithNoRemovals() {
        val legacy = """{"sourceId":3,"name":"Beach","searchTerms":"beach","threshold":0.25,""" +
            """"isUserCreated":false,"isPinned":false}"""

        val decoded = json.decodeFromString(CategoryRecord.serializer(), legacy)

        assertEquals(emptyList<MediaRef>(), decoded.excluded)
    }
}
