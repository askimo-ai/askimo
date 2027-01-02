/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.desktop.resourcecollection

import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.v2.runComposeUiTest
import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import io.askimo.core.chat.domain.UrlKnowledgeSourceConfig
import io.askimo.core.chat.service.ResourceCollectionService
import io.askimo.core.context.AppContext
import io.askimo.core.context.AppContextParams
import io.askimo.core.context.ExecutionMode
import io.askimo.core.db.DatabaseManager
import io.askimo.core.event.EventBus
import io.askimo.core.event.internal.IndexingRequestedEvent
import io.askimo.core.event.internal.ReIndexEvent
import io.askimo.core.event.user.IndexingStartedEvent
import io.askimo.core.i18n.LocalizationManager
import io.askimo.core.providers.ModelProvider
import io.askimo.core.providers.ProviderInstance
import io.askimo.core.providers.openai.OpenAiSettings
import io.askimo.core.rag.container.IndexingContainerType
import io.askimo.core.rag.state.IndexStatus
import io.askimo.test.extensions.AskimoTestHome
import io.askimo.ui.common.theme.FontSettings
import io.askimo.ui.common.theme.askimoTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestInstance
import org.koin.core.context.startKoin
import org.koin.core.context.stopKoin
import org.koin.dsl.module
import java.util.concurrent.CopyOnWriteArrayList

@AskimoTestHome
@OptIn(ExperimentalTestApi::class)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class ResourceCollectionViewsUiTest {
    private lateinit var scope: CoroutineScope
    private val calls = CopyOnWriteArrayList<String>()
    private lateinit var service: ResourceCollectionService
    private lateinit var detailViewModel: ResourceCollectionDetailViewModel

    @BeforeAll
    fun setUpDatabase() {
        DatabaseManager.reset()
        DatabaseManager.initializeWithDriver(JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY))
    }

    @BeforeEach
    fun setUp() {
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        calls.clear()
        val repository = DatabaseManager.getInstance().getResourceCollectionRepository()
        repository.getAllCollections().forEach { repository.deleteCollection(it.id) }
        AppContext.reset()
        AppContext.initialize(ExecutionMode.STATELESS_MODE, AppContextParams())
        service = ResourceCollectionService()
        startKoin {
            modules(
                module {
                    single { service }
                    factory { (_: CoroutineScope, id: String) ->
                        ResourceCollectionDetailViewModel(scope, id, service).also { detailViewModel = it }
                    }
                },
            )
        }
    }

    @AfterEach
    fun tearDown() {
        runBlocking { scope.coroutineContext[Job]?.cancelAndJoin() }
        stopKoin()
        AppContext.reset()
    }

    @AfterAll
    fun closeDatabase() {
        DatabaseManager.reset()
    }

    private fun text(key: String, vararg args: Any) = LocalizationManager.getString(key, *args)
    private fun ComposeUiTest.exists(value: String) = onAllNodesWithText(value).fetchSemanticsNodes().isNotEmpty()

    @Test
    fun `list search clear pagination and selection retain their behavior`() = runComposeUiTest {
        repeat(12) { service.createCollection("Collection $it") }
        val viewModel = ResourceCollectionsViewModel(scope, service)
        setContent {
            askimoTheme(lightColorScheme(), FontSettings()) {
                resourceCollectionsView(viewModel, onSelectCollection = { calls += it })
            }
        }
        waitUntil(timeoutMillis = 10_000) { viewModel.pagedCollections != null && !viewModel.isLoading }
        onNodeWithContentDescription(text("table.page.next")).performScrollTo().performClick()
        waitUntil(timeoutMillis = 10_000) { viewModel.pagedCollections?.currentPage == 2 && !viewModel.isLoading }
        val secondPage = viewModel.pagedCollections!!.items
        assertEquals(2, secondPage.size)
        onNodeWithText(secondPage.first().name).performClick()
        assertEquals(listOf(secondPage.first().id), calls)

        onNodeWithText(text("resourcecollections.search.placeholder")).performScrollTo().performTextInput("not-present")
        waitUntil(timeoutMillis = 10_000) { exists(text("resourcecollections.search.empty", "not-present")) }
        onNodeWithContentDescription("Clear search").performClick()
        waitUntil(timeoutMillis = 10_000) { viewModel.searchQuery.isEmpty() && viewModel.pagedCollections?.items?.size == 10 }
    }

    @Test
    fun `detail source selection and delete confirmation retain their behavior`() = runComposeUiTest {
        val source = UrlKnowledgeSourceConfig("https://example.test/docs")
        val collection = service.createCollection("Handbook", knowledgeSources = listOf(source))
        val reindexing = CopyOnWriteArrayList<ReIndexEvent>()
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            EventBus.internalEvents.filterIsInstance<ReIndexEvent>().collect { reindexing += it }
        }
        setContent {
            askimoTheme(lightColorScheme(), FontSettings()) {
                resourceCollectionView(collection.id, onBack = { calls += "back" }, onNavigateToAiProviderSettings = { calls += "settings" })
            }
        }
        waitUntil(timeoutMillis = 10_000) { exists("Handbook") }
        onNodeWithText(text("projects.sources.count", 1)).performClick()
        waitUntil(timeoutMillis = 10_000) { exists(source.resourceIdentifier) }
        onNodeWithText(source.resourceIdentifier).performClick()
        onNodeWithContentDescription(text("action.close")).assertExists().performClick()
        onNodeWithContentDescription(text("resourcecollection.menu.tooltip")).performClick()
        onNodeWithText(text("resourcecollection.reindex")).performClick()
        assertEquals(emptyList<ReIndexEvent>(), reindexing)
        onNodeWithText(text("resourcecollections.rag.embedding.switch.provider")).performClick()
        assertEquals(listOf("settings"), calls)
        onNodeWithContentDescription(text("resourcecollection.menu.tooltip")).performClick()
        onNodeWithText(text("action.delete")).performClick()
        onNodeWithText(text("resourcecollection.delete.confirm.cancel")).performClick()
        assertNotNull(service.getCollection(collection.id))
        assertEquals(listOf("settings"), calls)
        onNodeWithContentDescription(text("action.back")).performClick()
        assertEquals(listOf("settings", "back"), calls)
    }

    @Test
    fun `detail indexes on load and confirms reindex only while indexing`() = runComposeUiTest {
        val provider = ProviderInstance("test", "Test", ModelProvider.OPENAI, OpenAiSettings(embeddingModel = "embedding"))
        AppContext.reset()
        AppContext.initialize(ExecutionMode.STATELESS_MODE, AppContextParams(currentInstanceId = provider.id, providerInstances = mutableListOf(provider)))
        val collection = service.createCollection("Handbook")
        val indexing = CopyOnWriteArrayList<IndexingRequestedEvent>()
        val reindexing = CopyOnWriteArrayList<ReIndexEvent>()
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            EventBus.internalEvents.filterIsInstance<IndexingRequestedEvent>().collect { indexing += it }
        }
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            EventBus.internalEvents.filterIsInstance<ReIndexEvent>().collect { reindexing += it }
        }
        setContent {
            askimoTheme(lightColorScheme(), FontSettings()) {
                resourceCollectionView(collection.id, onBack = {})
            }
        }
        waitUntil(timeoutMillis = 10_000) { exists("Handbook") && indexing.any { it.containerId == collection.id } }
        onNodeWithContentDescription(text("resourcecollection.menu.tooltip")).performClick()
        onNodeWithText(text("resourcecollection.reindex")).performClick()
        waitUntil(timeoutMillis = 10_000) { reindexing.size == 1 }
        assertEquals(collection.id, reindexing.single().containerId)

        EventBus.post(IndexingStartedEvent(collection.id, collection.name, IndexingContainerType.RESOURCE_COLLECTION))
        waitUntil(timeoutMillis = 10_000) { detailViewModel.indexProgress.status == IndexStatus.INDEXING }
        onNodeWithContentDescription(text("resourcecollection.menu.tooltip")).performClick()
        onNodeWithText(text("resourcecollection.reindex")).performClick()
        onNodeWithText(text("panel.reindex.confirm.cancel")).performClick()
        assertEquals(1, reindexing.size)
        onNodeWithContentDescription(text("resourcecollection.menu.tooltip")).performClick()
        onNodeWithText(text("resourcecollection.reindex")).performClick()
        onNodeWithText(text("panel.reindex.confirm.button")).performClick()
        waitUntil(timeoutMillis = 10_000) { reindexing.size == 2 }
        assertEquals("Manual re-index confirmed by user from collection menu", reindexing.last().reason)
    }
}
