/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.rag

import io.askimo.core.chat.domain.KnowledgeSourceConfig
import io.askimo.core.chat.domain.LocalFoldersKnowledgeSourceConfig
import io.askimo.core.chat.domain.Project
import io.askimo.core.chat.domain.ResourceCollection
import io.askimo.core.chat.domain.UrlKnowledgeSourceConfig
import io.askimo.core.chat.repository.ProjectRepository
import io.askimo.core.chat.repository.ResourceCollectionRepository
import io.askimo.core.context.AppContext
import io.askimo.core.event.Event
import io.askimo.core.event.EventBus
import io.askimo.core.event.error.AppErrorEvent
import io.askimo.core.event.internal.IndexingRequestedEvent
import io.askimo.core.event.user.IndexingCompletedEvent
import io.askimo.core.event.user.IndexingFailedEvent
import io.askimo.core.event.user.IndexingQueuedEvent
import io.askimo.core.event.user.IndexingStartedEvent
import io.askimo.core.rag.container.IndexingContainerType
import io.askimo.core.rag.indexing.IndexingCoordinatorProviderRegistry
import io.askimo.core.rag.state.IndexProgress
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.fail
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList

/**
 * Drives a real [RagIndexer] through the [EventBus], the same way the app does, with fake
 * coordinators standing in for the per-source indexers and a mocked [AppContext].
 *
 * Subclasses must be annotated with `@AskimoTestHome` so index files land in a temp directory.
 */
internal abstract class RagIndexerFixture {
    protected val projectRepository: ProjectRepository = mock()
    protected val collectionRepository: ResourceCollectionRepository = mock()
    protected val appContext: AppContext = mock()
    protected val model = FakeEmbeddingModel()
    protected val folders = FakeCoordinatorProvider(LocalFoldersKnowledgeSourceConfig::class.java)
    protected val urls = FakeCoordinatorProvider(UrlKnowledgeSourceConfig::class.java)

    protected val containerId = "rag-${UUID.randomUUID()}"
    protected val containerName = "Docs"
    protected val otherContainerId = "rag-${UUID.randomUUID()}"
    protected val otherContainerName = "Other"
    protected val modelIdentity = "fake:model-a"

    protected val indexerScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val observerScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val observed = CopyOnWriteArrayList<Event>()

    protected lateinit var indexer: RagIndexer

    @BeforeEach
    fun startIndexer() {
        // Touch the registry first so its lazy built-in registration can't overwrite the fakes.
        IndexingCoordinatorProviderRegistry.getAllProviders()
        IndexingCoordinatorProviderRegistry.registerProvider(folders)
        IndexingCoordinatorProviderRegistry.registerProvider(urls)

        whenever(appContext.getEmbeddingModel()).thenReturn(model)
        whenever(appContext.activeEmbeddingModelIdentity()).thenReturn(modelIdentity)

        observerScope.launch(start = CoroutineStart.UNDISPATCHED) {
            EventBus.internalEvents.collect { observed += it }
        }
        observerScope.launch(start = CoroutineStart.UNDISPATCHED) {
            EventBus.userEvents.collect { observed += it }
        }
        observerScope.launch(start = CoroutineStart.UNDISPATCHED) {
            EventBus.errorEvents.collect { observed += it }
        }

        indexer = RagIndexer(appContext, projectRepository, collectionRepository, indexerScope)
        // The indexer subscribes to the EventBus asynchronously on Dispatchers.IO.
        settle()
    }

    @AfterEach
    fun stopIndexer() {
        indexerScope.cancel()
        observerScope.cancel()
        IndexingCoordinatorProviderRegistry.clear()
    }

    protected fun folder(path: String, watch: Boolean = true) = LocalFoldersKnowledgeSourceConfig(path, shouldWatchForChanges = watch)

    protected fun url(address: String) = UrlKnowledgeSourceConfig(address)

    protected fun givenProject(
        vararg sources: KnowledgeSourceConfig,
        id: String = containerId,
        name: String = containerName,
    ) {
        whenever(projectRepository.getProject(id)).thenReturn(Project(id = id, name = name, knowledgeSources = sources.toList()))
    }

    protected fun givenCollection(vararg sources: KnowledgeSourceConfig) {
        whenever(collectionRepository.getCollection(containerId))
            .thenReturn(ResourceCollection(id = containerId, name = containerName, knowledgeSources = sources.toList()))
    }

    protected fun emit(event: Event) {
        runBlocking { EventBus.emit(event) }
    }

    protected fun requestIndex(
        type: IndexingContainerType = IndexingContainerType.PROJECT,
        watch: Boolean = true,
        sources: List<KnowledgeSourceConfig>? = null,
        id: String = containerId,
    ) {
        emit(IndexingRequestedEvent(id, type, watch, sources))
    }

    protected fun progress(
        type: IndexingContainerType = IndexingContainerType.PROJECT,
        id: String = containerId,
    ): IndexProgress = runBlocking { indexer.getProgressFlow(id, type).first() }

    protected fun startedEvents(id: String = containerId) = observed.filterIsInstance<IndexingStartedEvent>().filter { it.containerId == id }

    protected fun completedEvents(id: String = containerId) = observed.filterIsInstance<IndexingCompletedEvent>().filter { it.containerId == id }

    protected fun failedEvents(id: String = containerId) = observed.filterIsInstance<IndexingFailedEvent>().filter { it.containerId == id }

    protected fun queuedEvents(id: String = containerId) = observed.filterIsInstance<IndexingQueuedEvent>().filter { it.containerId == id }

    protected fun errorEvents() = observed.filterIsInstance<AppErrorEvent>()

    /** The indexing lifecycle events published for [id], in the order they were observed. */
    protected fun lifecycle(id: String = containerId): List<String> = observed.mapNotNull {
        when {
            it is IndexingQueuedEvent && it.containerId == id -> "queued"
            it is IndexingStartedEvent && it.containerId == id -> "started"
            it is IndexingCompletedEvent && it.containerId == id -> "completed"
            it is IndexingFailedEvent && it.containerId == id -> "failed"
            else -> null
        }
    }

    protected fun coordinator(path: String, provider: FakeCoordinatorProvider = folders): FakeCoordinator = provider.created.last { it.identifier == path }

    protected fun await(what: String, timeoutMs: Long = 5_000, condition: () -> Boolean) {
        val deadline = System.nanoTime() + timeoutMs * 1_000_000
        while (!condition()) {
            if (System.nanoTime() > deadline) fail("Timed out waiting for $what")
            Thread.sleep(20)
        }
    }

    /** Gives the indexer time to (not) react — used before asserting that nothing happened. */
    protected fun settle(millis: Long = 400) = Thread.sleep(millis)

    /** Requests an index of [containerId] and waits for it to complete. */
    protected fun indexAndWait(
        type: IndexingContainerType = IndexingContainerType.PROJECT,
        watch: Boolean = true,
    ) {
        val before = completedEvents().size
        requestIndex(type = type, watch = watch)
        await("indexing to complete") { completedEvents().size > before }
    }
}
