/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.rag

import io.askimo.core.chat.domain.Project
import io.askimo.core.chat.domain.UrlKnowledgeSourceConfig
import io.askimo.core.chat.repository.ProjectRepository
import io.askimo.core.chat.repository.ResourceCollectionRepository
import io.askimo.core.event.Event
import io.askimo.core.event.EventBus
import io.askimo.core.event.user.IndexingCompletedEvent
import io.askimo.core.event.user.IndexingFailedEvent
import io.askimo.core.rag.container.IndexingContainerType
import io.askimo.core.rag.state.IndexProgress
import io.askimo.core.rag.state.IndexStatus
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.argumentCaptor
import org.mockito.kotlin.doThrow
import org.mockito.kotlin.eq
import org.mockito.kotlin.mock
import org.mockito.kotlin.never
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.test.assertEquals
import kotlin.test.assertNotSame
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

internal class IndexProgressTrackerTest {
    private val projects: ProjectRepository = mock()
    private val collections: ResourceCollectionRepository = mock()
    private val tracker = IndexProgressTracker(collections, ContainerResolver(projects, collections))

    private val project = IndexingContainerType.PROJECT
    private val collection = IndexingContainerType.RESOURCE_COLLECTION

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val observed = CopyOnWriteArrayList<Event>()

    @AfterEach
    fun cancelObserver() {
        scope.cancel()
    }

    private fun observeEvents() {
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            EventBus.internalEvents.collect { observed += it }
        }
    }

    private inline fun <reified T : Event> awaitEvent(crossinline matches: (T) -> Boolean): T {
        val deadline = System.currentTimeMillis() + 5_000
        while (System.currentTimeMillis() < deadline) {
            observed.filterIsInstance<T>().firstOrNull { matches(it) }?.let { return it }
            Thread.sleep(20)
        }
        throw AssertionError("No ${T::class.simpleName} was published")
    }

    private fun coordinator(path: String, progress: IndexProgress) = FakeCoordinator(UrlKnowledgeSourceConfig(path), "c", "C", project)
        .apply { setProgress(progress) }

    @Test
    fun `a container starts out not started and keeps one flow per container and type`() {
        assertEquals(IndexStatus.NOT_STARTED, tracker.flow("a", project).value.status)
        assertSame(tracker.flow("a", project), tracker.flow("a", project))
        assertNotSame(tracker.flow("a", project), tracker.flow("a", collection))
        assertNotSame(tracker.flow("a", project), tracker.flow("b", project))
    }

    @Test
    fun `an update is published on the flow`() {
        tracker.update("a", project, IndexProgress(status = IndexStatus.INDEXING, processedFiles = 2))

        assertEquals(IndexStatus.INDEXING, tracker.flow("a", project).value.status)
        assertEquals(2, tracker.flow("a", project).value.processedFiles)
    }

    @Test
    fun `a collection's status is persisted with its error but a project's is not`() {
        tracker.update("c1", collection, IndexProgress(status = IndexStatus.FAILED, error = "boom"))
        tracker.update("p1", project, IndexProgress(status = IndexStatus.FAILED, error = "boom"))

        verify(collections).updateIndexStatus("c1", IndexStatus.FAILED, "boom")
        verify(collections, never()).updateIndexStatus(eq("p1"), any(), any())
    }

    @Test
    fun `an update is still published when persisting it fails`() {
        whenever(collections.updateIndexStatus(any(), any(), any())).doThrow(IllegalStateException("db down"))

        tracker.update("c1", collection, IndexProgress(status = IndexStatus.READY))

        assertEquals(IndexStatus.READY, tracker.flow("c1", collection).value.status)
    }

    @Test
    fun `marking a container queued records what it waits for`() {
        tracker.markQueued("c1", collection, blockedByName = "Docs")

        val progress = tracker.flow("c1", collection).value
        assertEquals(IndexStatus.QUEUED, progress.status)
        assertEquals("Docs", progress.blockedByName)
        verify(collections).updateIndexStatus("c1", IndexStatus.QUEUED, null)
    }

    @Test
    fun `a failure is announced and stored`() {
        observeEvents()

        runBlocking { tracker.reportFailure("a", "Alpha", project, "no disk") }

        val event = awaitEvent<IndexingFailedEvent> { it.containerId == "a" }
        assertEquals("Alpha", event.containerName)
        assertEquals("no disk", event.errorMessage)
        assertEquals(IndexStatus.FAILED, tracker.flow("a", project).value.status)
        assertEquals("no disk", tracker.flow("a", project).value.error)
    }

    @Test
    fun `an already indexed container is reported as ready with its totals`() {
        // A unique id: other tests post IndexingCompletedEvents for "a" asynchronously on the shared EventBus, and a late
        // one would otherwise be picked up here.
        whenever(projects.getProject("ready-a")).thenReturn(Project(id = "ready-a", name = "Alpha", knowledgeSources = emptyList()))
        observeEvents()
        val ready = coordinator("/x", IndexProgress(status = IndexStatus.READY, processedFiles = 3, skippedFileNames = listOf("x.bin")))

        tracker.reportAlreadyIndexed("ready-a", project, listOf(ready))

        val progress = tracker.flow("ready-a", project).value
        assertEquals(IndexStatus.READY, progress.status)
        assertEquals(3, progress.processedFiles)
        assertEquals(3, progress.totalFiles)
        val event = awaitEvent<IndexingCompletedEvent> { it.containerId == "ready-a" }
        assertEquals("Alpha", event.containerName)
        assertEquals(3, event.filesIndexed)
        assertEquals(listOf("x.bin"), event.skippedFileNames)
    }

    @Test
    fun `an already indexed container is reported as watching when any source is watched`() {
        val ready = coordinator("/x", IndexProgress(status = IndexStatus.READY, processedFiles = 1))
        val watching = coordinator("/y", IndexProgress(status = IndexStatus.WATCHING, processedFiles = 2))

        tracker.reportAlreadyIndexed("a", project, listOf(ready, watching))

        assertEquals(IndexStatus.WATCHING, tracker.flow("a", project).value.status)
        assertEquals(3, tracker.flow("a", project).value.processedFiles)
    }

    @Test
    fun `an already indexed report names the container by id when it cannot be resolved`() {
        whenever(projects.getProject("gone")).thenReturn(null)
        whenever(projects.getProject("broken")).doThrow(IllegalStateException("db down"))
        observeEvents()
        val ready = coordinator("/x", IndexProgress(status = IndexStatus.READY))

        tracker.reportAlreadyIndexed("gone", project, listOf(ready))
        tracker.reportAlreadyIndexed("broken", project, listOf(ready))

        assertEquals("gone", awaitEvent<IndexingCompletedEvent> { it.containerId == "gone" }.containerName)
        assertEquals("broken", awaitEvent<IndexingCompletedEvent> { it.containerId == "broken" }.containerName)
    }

    @Test
    fun `interrupted collections are marked failed with a retry hint on startup`() {
        whenever(collections.markInterruptedIndexingAsFailed(any())).thenReturn(listOf("c1"))

        tracker.recoverInterruptedIndexingStatuses()

        val captured = argumentCaptor<String>()
        verify(collections).markInterruptedIndexingAsFailed(captured.capture())
        assertTrue(captured.firstValue.contains("reindex"))
    }

    @Test
    fun `startup recovery survives a failing repository`() {
        whenever(collections.markInterruptedIndexingAsFailed(any())).doThrow(IllegalStateException("db down"))

        tracker.recoverInterruptedIndexingStatuses()

        assertNull(tracker.flow("c1", collection).value.error)
    }
}
