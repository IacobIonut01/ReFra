/*
 * SPDX-FileCopyrightText: 2023-2026 IacobIacob01
 * SPDX-License-Identifier: Apache-2.0
 */

package com.dot.gallery.data.dao

import androidx.room3.Dao
import androidx.room3.Delete
import androidx.room3.Insert
import androidx.room3.OnConflictStrategy
import androidx.room3.Query
import androidx.room3.Transaction
import androidx.room3.Update
import androidx.room3.Upsert
import com.dot.gallery.domain.model.Category
import com.dot.gallery.domain.model.CategoryExcludedMedia
import com.dot.gallery.domain.model.MediaCategory
import com.dot.gallery.data.FloatVectorCodec
import kotlinx.coroutines.flow.Flow


@Dao
interface CategoryDao {

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertCategory(category: Category): Long

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertCategories(categories: List<Category>)

    @Update
    suspend fun updateCategory(category: Category)

    @Query("UPDATE categories SET embedding = :embedding WHERE id = :categoryId")
    suspend fun updateCategoryEmbeddingBytes(categoryId: Long, embedding: ByteArray)

    suspend fun updateCategoryEmbedding(categoryId: Long, embedding: FloatArray) =
        updateCategoryEmbeddingBytes(categoryId, FloatVectorCodec.encode(embedding))

    @Delete
    suspend fun deleteCategory(category: Category)

    @Query("DELETE FROM categories WHERE id = :categoryId")
    suspend fun deleteCategoryById(categoryId: Long)

    @Query("SELECT * FROM categories WHERE id = :categoryId")
    suspend fun getCategoryById(categoryId: Long): Category?

    @Query("SELECT * FROM categories WHERE id = :categoryId")
    fun getCategoryByIdFlow(categoryId: Long): Flow<Category?>

    @Query("SELECT * FROM categories WHERE name = :name LIMIT 1")
    suspend fun getCategoryByName(name: String): Category?

    @Query("SELECT * FROM categories ORDER BY isPinned DESC, name ASC")
    fun getAllCategories(): Flow<List<Category>>

    @Query("SELECT * FROM categories ORDER BY isPinned DESC, name ASC")
    suspend fun getAllCategoriesAsync(): List<Category>

    @Query("SELECT * FROM categories WHERE isUserCreated = 1 ORDER BY name ASC")
    fun getUserCreatedCategories(): Flow<List<Category>>

    @Query("SELECT * FROM categories WHERE isUserCreated = 0 ORDER BY name ASC")
    fun getSystemCategories(): Flow<List<Category>>

    @Query("SELECT * FROM categories WHERE isPinned = 1 ORDER BY name ASC")
    fun getPinnedCategories(): Flow<List<Category>>

    @Query("UPDATE categories SET isPinned = :isPinned, updatedAt = :updatedAt WHERE id = :categoryId")
    suspend fun updateCategoryPinned(categoryId: Long, isPinned: Boolean, updatedAt: Long = kotlin.time.Clock.System.now().toEpochMilliseconds())

    @Query("UPDATE categories SET name = :name, updatedAt = :updatedAt WHERE id = :categoryId")
    suspend fun updateCategoryName(categoryId: Long, name: String, updatedAt: Long = kotlin.time.Clock.System.now().toEpochMilliseconds())

    @Query("UPDATE categories SET threshold = :threshold, updatedAt = :updatedAt WHERE id = :categoryId")
    suspend fun updateCategoryThreshold(categoryId: Long, threshold: Float, updatedAt: Long = kotlin.time.Clock.System.now().toEpochMilliseconds())

    @Query("SELECT COUNT(*) FROM categories")
    fun getCategoryCount(): Flow<Int>

    @Upsert
    suspend fun insertMediaCategory(mediaCategory: MediaCategory)

    @Query("SELECT * FROM media_category WHERE mediaId = :mediaId AND categoryId = :categoryId LIMIT 1")
    suspend fun getMediaCategory(mediaId: Long, categoryId: Long): MediaCategory?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertMediaCategories(mediaCategories: List<MediaCategory>)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertAutomaticMediaCategories(mediaCategories: List<MediaCategory>)

    @Query("DELETE FROM media_category WHERE mediaId = :mediaId AND categoryId = :categoryId")
    suspend fun removeMediaFromCategory(mediaId: Long, categoryId: Long)

    @Query("DELETE FROM media_category WHERE categoryId = :categoryId")
    suspend fun removeAllMediaFromCategory(categoryId: Long)

    @Query("DELETE FROM media_category WHERE categoryId = :categoryId AND isManuallyAdded = 0")
    suspend fun removeAutomaticMediaFromCategory(categoryId: Long)

    @Query("SELECT * FROM media_category WHERE categoryId = :categoryId AND isManuallyAdded = 0")
    suspend fun getAutomaticMediaCategories(categoryId: Long): List<MediaCategory>

    @Query("SELECT * FROM media_category WHERE isManuallyAdded = 0")
    suspend fun getAllAutomaticMediaCategories(): List<MediaCategory>

    @Query("SELECT * FROM media_category")
    suspend fun getAllMediaCategories(): List<MediaCategory>

    @Query("UPDATE media_category SET resultRevision = :revision WHERE categoryId = :categoryId AND isManuallyAdded = 0")
    suspend fun updateAutomaticResultRevision(categoryId: Long, revision: String): Int

    @Transaction
    suspend fun removeMediaFromAllCategories(mediaId: Long) {
        deleteMembershipsForMedia(mediaId)
        deleteExclusionsForMedia(mediaId)
    }

    @Query("DELETE FROM media_category WHERE mediaId = :mediaId")
    suspend fun deleteMembershipsForMedia(mediaId: Long)

    @Transaction
    suspend fun cleanupOrphanedMediaCategories(validMediaIds: List<Long>) {
        deleteMembershipsNotIn(validMediaIds)
        deleteExclusionsForDeletedMedia()
    }

    @Query("DELETE FROM media_category WHERE mediaId NOT IN (:validMediaIds)")
    suspend fun deleteMembershipsNotIn(validMediaIds: List<Long>)

    /**
     * A manual add is the user's positive label: it clears any removal of the same photo from the
     * category in the same transaction.
     */
    @Transaction
    suspend fun addManualMediaCategory(mediaCategory: MediaCategory) {
        deleteExclusion(mediaCategory.categoryId, mediaCategory.mediaId)
        insertMediaCategory(mediaCategory)
    }

    /** A removal from a category: drops the membership and records the exclusion. */
    @Transaction
    suspend fun excludeMediaFromCategory(categoryId: Long, mediaId: Long) {
        removeMediaFromCategory(mediaId, categoryId)
        insertCategoryExclusion(CategoryExcludedMedia(categoryId = categoryId, mediaId = mediaId))
    }

    /**
     * Restores a removal from a backup. A manual membership of the same photo is the stronger
     * positive label and wins, so the removal is skipped.
     *
     * @return true when the exclusion was restored.
     */
    @Transaction
    suspend fun restoreCategoryExclusion(exclusion: CategoryExcludedMedia): Boolean {
        if (getMembership(exclusion.mediaId, exclusion.categoryId)?.isManuallyAdded == true) return false
        deleteAutomaticMembership(exclusion.mediaId, exclusion.categoryId)
        insertCategoryExclusion(exclusion)
        return true
    }

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertCategoryExclusion(exclusion: CategoryExcludedMedia)

    @Query("DELETE FROM category_excluded_media WHERE categoryId = :categoryId AND mediaId = :mediaId")
    suspend fun deleteExclusion(categoryId: Long, mediaId: Long)

    @Query("DELETE FROM category_excluded_media WHERE mediaId = :mediaId")
    suspend fun deleteExclusionsForMedia(mediaId: Long)

    /** Removals of media no longer present in either the local mirror or the cloud mirror. */
    @Query(
        """
        DELETE FROM category_excluded_media
        WHERE NOT EXISTS (SELECT 1 FROM media WHERE media.id = category_excluded_media.mediaId)
          AND NOT EXISTS (SELECT 1 FROM cloud_media WHERE cloud_media.globalMediaId = category_excluded_media.mediaId)
        """
    )
    suspend fun deleteExclusionsForDeletedMedia(): Int

    @Query("DELETE FROM category_excluded_media")
    suspend fun deleteAllCategoryExclusions()

    @Query("SELECT mediaId FROM category_excluded_media WHERE categoryId = :categoryId")
    suspend fun getExcludedMediaIdsAsync(categoryId: Long): List<Long>

    @Query("SELECT * FROM category_excluded_media WHERE categoryId = :categoryId")
    suspend fun getCategoryExclusions(categoryId: Long): List<CategoryExcludedMedia>

    @Query("SELECT * FROM media_category WHERE categoryId = :categoryId AND isManuallyAdded = 1")
    suspend fun getManualMediaCategories(categoryId: Long): List<MediaCategory>

    @Query(
        """
        SELECT
            (SELECT COUNT(*) FROM category_excluded_media e WHERE e.categoryId = :categoryId) AS exclusionCount,
            (SELECT COALESCE(MAX(e.excludedAt), 0) FROM category_excluded_media e WHERE e.categoryId = :categoryId) AS lastExcludedAt,
            (SELECT COUNT(*) FROM media_category m WHERE m.categoryId = :categoryId AND m.isManuallyAdded = 1) AS manualCount,
            (SELECT COALESCE(MAX(m.addedAt), 0) FROM media_category m WHERE m.categoryId = :categoryId AND m.isManuallyAdded = 1) AS lastAddedAt
        """
    )
    suspend fun getLabelFingerprint(categoryId: Long): CategoryLabelFingerprint

    @Query("DELETE FROM media_category WHERE mediaId = :mediaId AND categoryId = :categoryId AND isManuallyAdded = 0")
    suspend fun deleteAutomaticMembership(mediaId: Long, categoryId: Long)

    @Query("SELECT * FROM media_category WHERE mediaId = :mediaId AND categoryId = :categoryId LIMIT 1")
    suspend fun getMembership(mediaId: Long, categoryId: Long): MediaCategory?

    /**
     * Removes automatic category memberships whose media no longer exists in the authoritative
     * internal `media` mirror (kept in sync with MediaStore by [DatabaseUpdaterWorker]).
     *
     * Uses a correlated subquery instead of a bound `IN (...)` list so it is safe for
     * arbitrarily large libraries (no SQLite bind-variable limit). Callers MUST ensure the
     * `media` table has been populated first, otherwise every automatic membership would be removed.
     *
     * @return the number of orphaned rows deleted.
     */
    @Transaction
    suspend fun cleanupCategoriesForDeletedMedia(): Int =
        deleteAutomaticMembershipsForDeletedMedia() + deleteExclusionsForDeletedMedia()

    @Query(
        """
        DELETE FROM media_category
        WHERE isManuallyAdded = 0
          AND NOT EXISTS (SELECT 1 FROM media WHERE media.id = media_category.mediaId)
          AND NOT EXISTS (SELECT 1 FROM cloud_media WHERE cloud_media.globalMediaId = media_category.mediaId)
        """
    )
    suspend fun deleteAutomaticMembershipsForDeletedMedia(): Int

    /** Number of rows currently mirrored in the internal `media` table. */
    @Query("SELECT COUNT(*) FROM media")
    suspend fun getMirroredMediaCount(): Int

    /**
     * Ids of every media item with a video mimeType, across the local `media`
     * mirror and `cloud_media`. Used to exclude videos from classification.
     */
    @Query("""
        SELECT id FROM media WHERE mimeType LIKE 'video/%'
        UNION
        SELECT globalMediaId AS id FROM cloud_media WHERE mimeType LIKE 'video/%'
    """)
    suspend fun getVideoMediaIds(): List<Long>

    /**
     * Count of `media_category` memberships whose media resolves to a video —
     * drives the purge confirmation when the exclude-videos toggle is enabled.
     * Correlated subqueries instead of a bound `IN (...)` list, safe for large libraries.
     */
    @Query("""
        SELECT COUNT(*) FROM media_category mc
        WHERE EXISTS (SELECT 1 FROM media WHERE media.id = mc.mediaId AND media.mimeType LIKE 'video/%')
           OR EXISTS (SELECT 1 FROM cloud_media WHERE cloud_media.globalMediaId = mc.mediaId AND cloud_media.mimeType LIKE 'video/%')
    """)
    suspend fun getVideoCategoryMembershipCount(): Int

    /**
     * Removes every `media_category` membership (automatic and manual) whose media is
     * a video — the confirmed purge behind the exclude-videos toggle.
     */
    @Query("""
        DELETE FROM media_category
        WHERE EXISTS (SELECT 1 FROM media WHERE media.id = media_category.mediaId AND media.mimeType LIKE 'video/%')
           OR EXISTS (SELECT 1 FROM cloud_media WHERE cloud_media.globalMediaId = media_category.mediaId AND cloud_media.mimeType LIKE 'video/%')
    """)
    suspend fun deleteVideoCategoryMemberships(): Int

    @Query(
        """
        SELECT COUNT(DISTINCT mc.mediaId)
        FROM media_category mc
        WHERE NOT EXISTS (SELECT 1 FROM encrypted_media WHERE encrypted_media.id = mc.mediaId)
          AND (
               EXISTS (SELECT 1 FROM media WHERE media.id = mc.mediaId)
            OR EXISTS (
                SELECT 1 FROM cloud_media
                WHERE cloud_media.globalMediaId = mc.mediaId
                  AND cloud_media.trashed = 0 AND cloud_media.archived = 0
            )
          )
        """
    )
    fun getDistinctClassifiedMediaCount(): Flow<Int>

    // Vaulted (encrypted_media) ids are excluded: memberships are kept so un-vaulting
    // restores categorisation, but they must never surface in category listings.
    @Query("""
        SELECT mediaId FROM media_category mc
        WHERE categoryId = :categoryId
          AND NOT EXISTS (SELECT 1 FROM encrypted_media WHERE encrypted_media.id = mc.mediaId)
        ORDER BY similarityScore DESC
    """)
    fun getMediaIdsInCategory(categoryId: Long): Flow<List<Long>>

    @Query("""
        SELECT mediaId FROM media_category mc
        WHERE categoryId = :categoryId
          AND NOT EXISTS (SELECT 1 FROM encrypted_media WHERE encrypted_media.id = mc.mediaId)
        ORDER BY similarityScore DESC
    """)
    suspend fun getMediaIdsInCategoryAsync(categoryId: Long): List<Long>

    // Counts only members that are displayable: mirrored in `media` or live in
    // `cloud_media`, and never vaulted — same validity contract as
    // getCategoriesWithMediaCount so cards and detail screens agree.
    @Query("""
        SELECT COUNT(*) FROM media_category mc
        WHERE mc.categoryId = :categoryId
          AND NOT EXISTS (SELECT 1 FROM encrypted_media WHERE encrypted_media.id = mc.mediaId)
          AND (
               EXISTS (SELECT 1 FROM media WHERE media.id = mc.mediaId)
            OR EXISTS (
                SELECT 1 FROM cloud_media
                WHERE cloud_media.globalMediaId = mc.mediaId
                  AND cloud_media.trashed = 0 AND cloud_media.archived = 0
            )
          )
    """)
    fun getMediaCountInCategory(categoryId: Long): Flow<Int>

    @Query("""
        SELECT COUNT(*) FROM media_category mc
        WHERE mc.categoryId = :categoryId
          AND NOT EXISTS (SELECT 1 FROM encrypted_media WHERE encrypted_media.id = mc.mediaId)
          AND (
               EXISTS (SELECT 1 FROM media WHERE media.id = mc.mediaId)
            OR EXISTS (
                SELECT 1 FROM cloud_media
                WHERE cloud_media.globalMediaId = mc.mediaId
                  AND cloud_media.trashed = 0 AND cloud_media.archived = 0
            )
          )
    """)
    suspend fun getMediaCountInCategoryAsync(categoryId: Long): Int

    @Query("""
        SELECT c.* FROM categories c
        INNER JOIN media_category mc ON c.id = mc.categoryId
        WHERE mc.mediaId = :mediaId
        ORDER BY mc.similarityScore DESC
    """)
    fun getCategoriesForMedia(mediaId: Long): Flow<List<Category>>

    @Query("""
        SELECT c.* FROM categories c
        INNER JOIN media_category mc ON c.id = mc.categoryId
        WHERE mc.mediaId = :mediaId
        ORDER BY mc.similarityScore DESC
    """)
    suspend fun getCategoriesForMediaAsync(mediaId: Long): List<Category>

    @Query("""
        SELECT mediaId FROM media_category 
        WHERE categoryId = :categoryId 
        ORDER BY similarityScore DESC 
        LIMIT 1
    """)
    fun getThumbnailMediaIdForCategory(categoryId: Long): Flow<Long?>

    @Query("""
        SELECT mediaId FROM media_category 
        WHERE categoryId = :categoryId 
        ORDER BY similarityScore DESC 
        LIMIT 1
    """)
    suspend fun getThumbnailMediaIdForCategoryAsync(categoryId: Long): Long?

    @Query("SELECT similarityScore FROM media_category WHERE mediaId = :mediaId AND categoryId = :categoryId")
    suspend fun getSimilarityScore(mediaId: Long, categoryId: Long): Float?

    @Query("SELECT EXISTS(SELECT 1 FROM media_category WHERE mediaId = :mediaId AND categoryId = :categoryId)")
    suspend fun isMediaInCategory(mediaId: Long, categoryId: Long): Boolean

    @Query("SELECT DISTINCT mediaId FROM media_category")
    suspend fun getAllClassifiedMediaIds(): List<Long>

    // Only counts memberships whose media still exists in the internal `media` mirror, and
    // uses the user-picked cover while it is still an existing member, otherwise picks the
    // highest-scored *existing* media as the cover, so a deleted cover falls back to
    // the next valid member and stale counts never show phantom items.
    // valid_media excludes vaulted ids (encrypted_media) — memberships survive vaulting for
    // restore, but must not count or surface while vaulted. UNION (not UNION ALL)
    // dedups ids present in both `media` and `cloud_media` so a synced item counts once.
    // A user-created category with no displayable member stays listed at count zero.
    // A generated category with none stays off the list.
    @Query("""
        WITH valid_media AS (
            SELECT id FROM media
            WHERE NOT EXISTS (SELECT 1 FROM encrypted_media WHERE encrypted_media.id = media.id)
            UNION
            SELECT globalMediaId AS id FROM cloud_media
            WHERE trashed = 0 AND archived = 0
              AND NOT EXISTS (SELECT 1 FROM encrypted_media WHERE encrypted_media.id = cloud_media.globalMediaId)
        )
        SELECT c.*, COUNT(vm.id) as mediaCount,
               COALESCE(
                   (SELECT mc3.mediaId FROM media_category mc3
                    INNER JOIN valid_media vm3 ON vm3.id = mc3.mediaId
                    WHERE mc3.categoryId = c.id AND mc3.mediaId = c.coverMediaId LIMIT 1),
                   (SELECT mc2.mediaId FROM media_category mc2
                    INNER JOIN valid_media vm2 ON vm2.id = mc2.mediaId
                    WHERE mc2.categoryId = c.id
                    ORDER BY mc2.similarityScore DESC LIMIT 1)
               ) as thumbnailMediaId
        FROM categories c
        LEFT JOIN media_category mc ON c.id = mc.categoryId
        LEFT JOIN valid_media vm ON vm.id = mc.mediaId
        GROUP BY c.id
        HAVING mediaCount > 0 OR c.isUserCreated = 1
        ORDER BY c.isPinned DESC, c.name ASC
    """)
    fun getCategoriesWithMediaCount(): Flow<List<CategoryWithMediaCount>>

    // A cover that stops being a displayable member is ignored by the thumbnail queries, so a
    // stale id never needs clearing; null restores the best-scored member.
    @Query("UPDATE categories SET coverMediaId = :mediaId, updatedAt = :updatedAt WHERE id = :categoryId")
    suspend fun updateCategoryCover(categoryId: Long, mediaId: Long?, updatedAt: Long = kotlin.time.Clock.System.now().toEpochMilliseconds())

    /** Replaces the automatic memberships of [categoryId]; removed photos are never reinserted. */
    @Transaction
    suspend fun reclassifyMediaForCategory(categoryId: Long, mediaCategories: List<MediaCategory>) {
        removeAutomaticMediaFromCategory(categoryId)
        val excluded = getExcludedMediaIdsAsync(categoryId).toHashSet()
        val kept = mediaCategories.filterNot { it.mediaId in excluded }
        if (kept.isNotEmpty()) insertAutomaticMediaCategories(kept)
    }

    @Query("DELETE FROM media_category")
    suspend fun deleteAllMediaCategories()

    @Query("DELETE FROM categories")
    suspend fun deleteAllCategories()

    @Transaction
    suspend fun resetAllCategoryData() {
        deleteAllCategoryExclusions()
        deleteAllMediaCategories()
        deleteAllCategories()
    }

    // Same existence validation as getCategoriesWithMediaCount so carousels never surface a
    // stale count or a deleted cover; vaulted ids excluded and ids deduped.
    @Query("""
        WITH valid_media AS (
            SELECT id FROM media
            WHERE NOT EXISTS (SELECT 1 FROM encrypted_media WHERE encrypted_media.id = media.id)
            UNION
            SELECT globalMediaId AS id FROM cloud_media
            WHERE trashed = 0 AND archived = 0
              AND NOT EXISTS (SELECT 1 FROM encrypted_media WHERE encrypted_media.id = cloud_media.globalMediaId)
        )
        SELECT c.*, COUNT(mc.mediaId) as mediaCount,
               COALESCE(
                   (SELECT mc3.mediaId FROM media_category mc3
                    INNER JOIN valid_media vm3 ON vm3.id = mc3.mediaId
                    WHERE mc3.categoryId = c.id AND mc3.mediaId = c.coverMediaId LIMIT 1),
                   (SELECT mc2.mediaId FROM media_category mc2
                    INNER JOIN valid_media vm2 ON vm2.id = mc2.mediaId
                    WHERE mc2.categoryId = c.id
                    ORDER BY mc2.similarityScore DESC LIMIT 1)
               ) as thumbnailMediaId
        FROM categories c
        INNER JOIN media_category mc ON c.id = mc.categoryId
        INNER JOIN valid_media vm ON vm.id = mc.mediaId
        GROUP BY c.id
        ORDER BY mediaCount DESC
        LIMIT :limit
    """)
    fun getTopCategoriesByMediaCount(limit: Int = 10): Flow<List<CategoryWithMediaCount>>
}

/**
 * Helper class for queries that return category with media count
 */
