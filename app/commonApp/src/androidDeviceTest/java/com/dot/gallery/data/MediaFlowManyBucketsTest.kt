package com.dot.gallery.data

import android.content.Context
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.dot.gallery.core.presentation.components.util.hasMediaAccess
import com.dot.gallery.data.mediastore.queries.AlbumsFlow
import com.dot.gallery.data.mediastore.queries.MediaFlow
import com.dot.gallery.domain.model.UriMedia
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * A merged album can span hundreds of source buckets. Nested OR bucket filters overflowed the
 * SQLite parser from about 80 buckets on Android 16 and older (and the selection builder itself
 * at this size), so these flows must keep loading every member.
 */
@RunWith(AndroidJUnit4::class)
class MediaFlowManyBucketsTest {

    private lateinit var context: Context

    @Before
    fun setUp() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        context = instrumentation.targetContext
        instrumentation.uiAutomation.grantRuntimePermission(
            context.packageName, android.Manifest.permission.READ_MEDIA_IMAGES
        )
        instrumentation.uiAutomation.grantRuntimePermission(
            context.packageName, android.Manifest.permission.READ_MEDIA_VIDEO
        )
    }

    @Test
    fun manySourceBucketsStillLoad() = runBlocking {
        val ids = (1L..1_500L).toSet()
        for (skipBatching in listOf(true, false)) {
            withTimeout(30_000) {
                MediaFlow(
                    context.contentResolver,
                    buckedId = ids.first(),
                    skipBatching = skipBatching,
                    bucketIds = ids,
                ).flowData().first()
            }
        }
    }

    @Test
    fun manySourceBucketsReturnEveryMembersMedia() = runBlocking {
        assumeTrue("media permission required", context.hasMediaAccess())
        val albumIds = AlbumsFlow(context).flowData().first()
            .filter { it.count > 0 }
            .take(5)
            .map { it.id }
        assumeTrue("needs at least one album with media", albumIds.isNotEmpty())
        val all = (albumIds + (1L..1_500L)).toSet()

        val merged = withTimeout(30_000) {
            MediaFlow(
                context.contentResolver,
                buckedId = all.first(),
                skipBatching = true,
                bucketIds = all,
            ).flowData().first()
        }
        val expected = albumIds.flatMap { id ->
            MediaFlow(
                context.contentResolver,
                buckedId = id,
                skipBatching = true,
            ).flowData().first()
        }.mapTo(mutableSetOf(), UriMedia::id)

        assertEquals(expected, merged.mapTo(mutableSetOf(), UriMedia::id))
    }
}
