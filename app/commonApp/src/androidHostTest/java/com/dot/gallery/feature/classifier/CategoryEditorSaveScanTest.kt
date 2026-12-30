/*
 * SPDX-FileCopyrightText: 2023-2026 IacobIacob01
 * SPDX-License-Identifier: Apache-2.0
 */

package com.dot.gallery.feature.classifier

import android.content.ContextWrapper
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import com.dot.gallery.app.presentation.util.MockedMediaDistributor
import com.dot.gallery.data.dao.SmartScanScheduleResult
import com.dot.gallery.data.repository.MediaRepository
import com.dot.gallery.domain.model.Category
import com.dot.gallery.domain.model.MediaState
import com.dot.gallery.domain.model.UriMedia
import com.dot.gallery.feature.classifier.ui.search.SearchHelper
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import java.lang.reflect.Proxy
import java.util.Collections

/**
 * A category the user creates or edits is sorted in a user-visible scan. An automatic scan waits for the
 * charger and hides its progress, so the saved description or sensitivity seemed to do nothing (#1290).
 */
@OptIn(ExperimentalCoroutinesApi::class)
class CategoryEditorSaveScanTest {
    private val store = ViewModelStore()
    private val scans = Collections.synchronizedList(mutableListOf<String>())
    private val saved = Category(id = 7, name = "Dogs", searchTerms = "dog", threshold = 0.4f)

    @Before
    fun setMain() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @After
    fun tearDown() {
        store.clear()
        Dispatchers.resetMain()
    }

    @Test
    fun aNewDescriptionIsSortedInAUserVisibleScan() = runBlocking {
        val editor = editing()
        editor.updateSearchTerms("puppy on the grass")
        save(editor)
        assertEquals(listOf("smartScanManual"), scans)
    }

    @Test
    fun aNewSensitivityIsSortedInAUserVisibleScan() = runBlocking {
        val editor = editing()
        editor.updateThreshold(0.6f)
        save(editor)
        assertEquals(listOf("smartScanManual"), scans)
    }

    @Test
    fun aNewCategoryIsSortedInAUserVisibleScan() = runBlocking {
        val editor = editor()
        editor.updateCategoryName("Sunsets")
        editor.updateSearchTerms("sunset over the sea")
        save(editor)
        assertEquals(listOf("smartScanManual"), scans)
    }

    private suspend fun editing(): CategoryEditorViewModel = editor().also { editor ->
        editor.loadCategory(saved.id)
        // The threshold is the last field loadCategory fills in.
        withTimeout(TIMEOUT) { editor.threshold.first { it == saved.threshold } }
    }

    private suspend fun save(editor: CategoryEditorViewModel) {
        val done = CompletableDeferred<Unit>()
        editor.saveCategory { done.complete(Unit) }
        withTimeout(TIMEOUT) { done.await() }
    }

    private fun editor(): CategoryEditorViewModel {
        val repository = stub<MediaRepository> { name ->
            when (name) {
                "getSetting" -> flowOf("d MMM yyyy")
                "getCategoryAsync" -> saved
                "createCategory" -> 8L
                "updateCategory", "clearCategoryExclusions" -> Unit
                else -> null
            }
        }
        val runtime = stub<ClassifierRuntime> { name ->
            if (name.startsWith("smartScan")) scans += name
            SmartScanScheduleResult(runId = "run", created = true, workId = null)
        }
        val searchHelper = stub<SearchHelper> { name -> if (name == "isAvailable") false else null }
        val distributor = object : MockedMediaDistributor() {
            override val timelineMediaFlow: StateFlow<MediaState<UriMedia>> =
                MutableStateFlow(MediaState<UriMedia>(isLoading = false))
        }
        val factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T =
                CategoryEditorViewModel(repository, searchHelper, runtime, distributor, ContextWrapper(null)) as T
        }
        return ViewModelProvider(store, factory)[CategoryEditorViewModel::class.java]
    }

    private inline fun <reified T : Any> stub(crossinline answer: (String) -> Any?): T =
        Proxy.newProxyInstance(T::class.java.classLoader, arrayOf(T::class.java)) { _, method, _ ->
            answer(method.name) ?: error("Unexpected ${T::class.simpleName}.${method.name}")
        } as T

    private companion object {
        const val TIMEOUT = 5_000L
    }
}
