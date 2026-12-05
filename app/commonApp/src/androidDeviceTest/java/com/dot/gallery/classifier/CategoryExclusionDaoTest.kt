/*
 * SPDX-FileCopyrightText: 2023-2026 IacobIacob01
 * SPDX-License-Identifier: Apache-2.0
 */

package com.dot.gallery.classifier

import android.net.Uri
import androidx.room3.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.dot.gallery.data.InternalDatabase
import com.dot.gallery.data.dao.CategoryDao
import com.dot.gallery.data.dao.MediaDao
import com.dot.gallery.domain.model.Category
import com.dot.gallery.domain.model.MediaCategory
import com.dot.gallery.domain.model.UriMedia
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Verifies the removal contract of a category:
 *  - a removed photo is not added back by reclassification;
 *  - a manual add clears the removal;
 *  - deleting the category removes its removals;
 *  - the deleted-media cleanup and the reset remove removals too.
 */
@RunWith(AndroidJUnit4::class)
class CategoryExclusionDaoTest {

    private lateinit var db: InternalDatabase
    private lateinit var categoryDao: CategoryDao
    private lateinit var mediaDao: MediaDao

    @Before
    fun setUp() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        db = Room.inMemoryDatabaseBuilder(context, InternalDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        categoryDao = db.getCategoryDao()
        mediaDao = db.getMediaDao()
    }

    @After
    fun tearDown() = db.close()

    private fun media(id: Long) = UriMedia(
        id = id,
        label = "media_$id",
        uri = Uri.parse("content://media/external/file/$id"),
        path = "/storage/emulated/0/DCIM/media_$id.jpg",
        relativePath = "DCIM/",
        albumID = 1L,
        albumLabel = "DCIM",
        timestamp = id,
        fullDate = "2026-01-01",
        mimeType = "image/jpeg",
        favorite = 0,
        trashed = 0,
        size = 1_000L
    )

    private fun mirror(vararg ids: Long) = runBlocking {
        mediaDao.updateMedia(ids.map { media(it) })
    }

    private fun membership(mediaId: Long, categoryId: Long, score: Float, isManual: Boolean = false) =
        MediaCategory(
            mediaId = mediaId,
            categoryId = categoryId,
            similarityScore = score,
            isManuallyAdded = isManual
        )

    @Test
    fun exclusionSurvivesReclassify() = runBlocking {
        val categoryId = categoryDao.insertCategory(Category(name = "Beach", searchTerms = "beach"))
        mirror(10, 20)
        categoryDao.reclassifyMediaForCategory(
            categoryId,
            listOf(membership(10, categoryId, 0.9f), membership(20, categoryId, 0.8f))
        )

        categoryDao.excludeMediaFromCategory(categoryId, 10)
        categoryDao.reclassifyMediaForCategory(
            categoryId,
            listOf(membership(10, categoryId, 0.9f), membership(20, categoryId, 0.8f))
        )

        assertNull(categoryDao.getSimilarityScore(10, categoryId))
        assertEquals(0.8f, categoryDao.getSimilarityScore(20, categoryId)!!, 0f)
        assertEquals(listOf(10L), categoryDao.getExcludedMediaIdsAsync(categoryId))
    }

    @Test
    fun manualAddClearsExclusion() = runBlocking {
        val categoryId = categoryDao.insertCategory(Category(name = "Beach", searchTerms = "beach"))
        mirror(10)
        categoryDao.excludeMediaFromCategory(categoryId, 10)

        categoryDao.addManualMediaCategory(membership(10, categoryId, 1f, isManual = true))

        assertTrue(categoryDao.getCategoryExclusions(categoryId).isEmpty())
        assertTrue(categoryDao.isMediaInCategory(10, categoryId))
    }

    @Test
    fun deletingCategoryRemovesItsExclusions() = runBlocking {
        val categoryId = categoryDao.insertCategory(Category(name = "Beach", searchTerms = "beach"))
        mirror(10)
        categoryDao.excludeMediaFromCategory(categoryId, 10)

        categoryDao.deleteCategoryById(categoryId)

        assertTrue(categoryDao.getCategoryExclusions(categoryId).isEmpty())
    }

    @Test
    fun deletedMediaCleanupRemovesExclusionsOfMissingMedia() = runBlocking {
        val categoryId = categoryDao.insertCategory(Category(name = "Beach", searchTerms = "beach"))
        mirror(10)
        categoryDao.excludeMediaFromCategory(categoryId, 10)
        categoryDao.excludeMediaFromCategory(categoryId, 30)

        categoryDao.cleanupCategoriesForDeletedMedia()

        assertEquals(listOf(10L), categoryDao.getExcludedMediaIdsAsync(categoryId))
    }

    @Test
    fun resetRemovesAllExclusions() = runBlocking {
        val categoryId = categoryDao.insertCategory(Category(name = "Beach", searchTerms = "beach"))
        mirror(10)
        categoryDao.excludeMediaFromCategory(categoryId, 10)

        categoryDao.resetAllCategoryData()

        assertTrue(categoryDao.getCategoryExclusions(categoryId).isEmpty())
    }

    @Test
    fun fingerprintMovesWhenLabelsChange() = runBlocking {
        val categoryId = categoryDao.insertCategory(Category(name = "Beach", searchTerms = "beach"))
        mirror(10, 20)
        val before = categoryDao.getLabelFingerprint(categoryId)

        categoryDao.excludeMediaFromCategory(categoryId, 10)
        categoryDao.addManualMediaCategory(membership(20, categoryId, 1f, isManual = true))
        val after = categoryDao.getLabelFingerprint(categoryId)

        assertEquals(0, before.exclusionCount)
        assertEquals(1, after.exclusionCount)
        assertEquals(1, after.manualCount)
        assertTrue(after.lastExcludedAt > 0L)
        assertTrue(after.lastAddedAt > 0L)
    }
}
