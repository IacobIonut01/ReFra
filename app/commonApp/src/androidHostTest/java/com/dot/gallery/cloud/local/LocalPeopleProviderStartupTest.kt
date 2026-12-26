package com.dot.gallery.cloud.local

import android.content.ContextWrapper
import com.dot.gallery.cloud.core.LOCAL_PEOPLE_CONFIG_ID
import com.dot.gallery.cloud.core.ProviderRegistry
import com.dot.gallery.core.ml.ModelManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

/** The provider is created and registered in Application.onCreate on the main thread, before any UI. */
class LocalPeopleProviderStartupTest {

    private val resolved = mutableListOf<String>()

    private fun <T> tracked(name: String): Lazy<T> = lazy {
        resolved += name
        throw AssertionError("$name resolved while creating or registering the provider")
    }

    @Test
    fun createAndRegister_resolvesNoDatabaseBackedDependency() {
        val registry = ProviderRegistry()

        val provider = LocalPeopleProvider(
            personDao = tracked("PersonDao"),
            faceDao = tracked("DetectedFaceDao"),
            cloudMediaDao = tracked("CloudMediaDao"),
            mediaRepository = tracked("MediaRepository"),
            modelManager = ModelManager(ContextWrapper(null)),
            database = tracked("InternalDatabase"),
        )
        registry.register(LOCAL_PEOPLE_CONFIG_ID, provider)

        assertEquals(emptyList<String>(), resolved)
        assertSame(provider, registry.getByConfigId(LOCAL_PEOPLE_CONFIG_ID))
    }
}
