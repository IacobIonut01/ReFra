/*
 * SPDX-FileCopyrightText: 2023-2026 IacobIacob01
 * SPDX-License-Identifier: Apache-2.0
 */

package com.dot.gallery

import androidx.room3.testing.MigrationTestHelper
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.sqlite.SQLiteConnection
import androidx.sqlite.execSQL
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.dot.gallery.data.InternalDatabase
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Covers the v59 -> v60 AutoMigration that creates `category_excluded_media`, the removals a user makes
 * from a category. Existing categories and memberships must survive it.
 */
@RunWith(AndroidJUnit4::class)
class CategoryExclusionMigrationTest {

    private val instrumentation = InstrumentationRegistry.getInstrumentation()

    @get:Rule
    val helper = MigrationTestHelper(
        instrumentation,
        File.createTempFile(
            "category-exclusion-migration-test",
            ".db",
            instrumentation.targetContext.cacheDir
        ),
        BundledSQLiteDriver(),
        InternalDatabase::class
    )

    @Test
    fun migrate59To60CreatesCategoryExclusionsAndKeepsCategories() = runBlocking {
        helper.createDatabase(59).use { db ->
            db.execSQL(
                """
                INSERT INTO categories (id, name, searchTerms, threshold, isUserCreated, isPinned, createdAt, updatedAt)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?)
                """.trimIndent(),
                arrayOf<Any>(5L, "Beach", "beach, sea", 0.25f, 1, 0, 1L, 2L)
            )
            db.execSQL(
                """
                INSERT INTO media_category (mediaId, categoryId, similarityScore, addedAt, isManuallyAdded, resultRevision)
                VALUES (?, ?, ?, ?, ?, ?)
                """.trimIndent(),
                arrayOf<Any>(7L, 5L, 0.9f, 3L, 0, "rev")
            )
        }

        helper.runMigrationsAndValidate(60).use { db ->
            db.prepare(
                """
                SELECT COUNT(*) FROM sqlite_master
                WHERE type = 'table' AND name = 'category_excluded_media'
                """.trimIndent()
            ).use { statement ->
                statement.step()
                assertEquals(1, statement.getInt(0))
            }
            db.prepare("SELECT name FROM categories WHERE id = 5").use { statement ->
                statement.step()
                assertEquals("Beach", statement.getText(0))
            }
            db.prepare("SELECT COUNT(*) FROM media_category WHERE categoryId = 5 AND mediaId = 7").use { statement ->
                statement.step()
                assertEquals(1, statement.getInt(0))
            }
            db.execSQL(
                "INSERT INTO category_excluded_media (categoryId, mediaId, excludedAt) VALUES (5, 9, 100)"
            )
            db.prepare("PRAGMA foreign_key_check").use { statement ->
                assertFalse(statement.step())
            }
        }
    }
}

/** Args-style exec for fixture inserts, mirroring `SupportSQLiteDatabase.execSQL(sql, args)`. */
private fun SQLiteConnection.execSQL(sql: String, args: Array<out Any?>) {
    prepare(sql).use { statement ->
        args.forEachIndexed { i, arg ->
            when (arg) {
                null -> statement.bindNull(i + 1)
                is String -> statement.bindText(i + 1, arg)
                is Long -> statement.bindLong(i + 1, arg)
                is Int -> statement.bindInt(i + 1, arg)
                is Double -> statement.bindDouble(i + 1, arg)
                is Float -> statement.bindFloat(i + 1, arg)
                is Boolean -> statement.bindBoolean(i + 1, arg)
                is ByteArray -> statement.bindBlob(i + 1, arg)
                else -> error("Unsupported bind argument: $arg")
            }
        }
        statement.step()
    }
}
