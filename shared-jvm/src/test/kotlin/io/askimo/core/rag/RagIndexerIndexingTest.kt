/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.rag

import io.askimo.core.event.internal.KnowledgeSourceRescanRequestedEvent
import io.askimo.core.rag.container.IndexingContainerType
import io.askimo.core.rag.state.IndexProgress
import io.askimo.core.rag.state.IndexStatus
import io.askimo.test.extensions.AskimoTestHome
import kotlinx.coroutines.CompletableDeferred
import org.junit.jupiter.api.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.anyOrNull
import org.mockito.kotlin.eq
import org.mockito.kotlin.inOrder
import org.mockito.kotlin.never
import org.mockito.kotlin.timeout
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertSame
import kotlin.test.assertTrue

@AskimoTestHome
internal class RagIndexerIndexingTest : RagIndexerFixture() {

    @Test
    fun `first index creates a coordinator per source, indexes them and reports the totals`() {
        givenProject(folder("/a"), folder("/b"))
        folders.configure = {
            it.processedFiles = if (it.identifier == "/a") 2 else 5
            it.skippedFileNames = listOf("scan-${it.identifier.trim('/')}.pdf")
        }

        requestIndex()
        await("completion") { completedEvents().isNotEmpty() }

        assertEquals(listOf("started", "completed"), lifecycle())
        val completed = completedEvents().single()
        assertEquals(7, completed.filesIndexed)
        assertEquals(listOf("scan-a.pdf", "scan-b.pdf"), completed.skippedFileNames)
        assertEquals(containerName, completed.containerName)
        assertEquals(IndexingContainerType.PROJECT, completed.containerType)

        assertEquals(listOf("/a", "/b"), folders.requests.map { it.knowledgeSource.resourceIdentifier })
        folders.requests.forEach {
            assertEquals(containerId, it.containerId)
            assertEquals(containerName, it.containerName)
            assertEquals(IndexingContainerType.PROJECT, it.containerType)
            assertSame(model, it.embeddingModel)
            assertSame(appContext, it.appContext)
        }
        assertSame(folders.requests[0].embeddingStore, folders.requests[1].embeddingStore)

        assertEquals(1, coordinator("/a").count("startIndexing"))
        assertEquals(1, coordinator("/b").count("startIndexing"))

        val ready = progress()
        assertEquals(IndexStatus.READY, ready.status)
        assertEquals(7, ready.processedFiles)
        assertEquals(7, ready.totalFiles)
        assertEquals(listOf("scan-a.pdf", "scan-b.pdf"), ready.skippedFileNames)

        assertTrue(indexer.isContainerIndexed(containerId, IndexingContainerType.PROJECT))
    }

    @Test
    fun `a closed indexer ignores indexing requests and never reads the project`() {
        givenProject(folder("/a"))

        indexer.close()
        requestIndex()
        settle()

        assertTrue(lifecycle().isEmpty())
        verify(projectRepository, never()).getProject(any())
    }

    @Test
    fun `first index records the embedding dimension, model and index format`() {
        givenProject(folder("/a"))

        indexAndWait()

        assertEquals(4, RagUtils.getStoredEmbeddingDimension(containerId))
        assertEquals(modelIdentity, RagUtils.getStoredEmbeddingModelId(containerId))
        assertEquals(RagUtils.CURRENT_INDEX_FORMAT_VERSION, RagUtils.getStoredIndexFormatVersion(containerId))
    }

    @Test
    fun `progress is INDEXING while sources run`() {
        givenProject(folder("/a"))
        val gate = CompletableDeferred<Unit>()
        folders.configure = { it.gate = gate }

        requestIndex()
        await("indexing to start") { startedEvents().isNotEmpty() }
        await("coordinator to run") { folders.created.firstOrNull()?.count("startIndexing") == 1 }

        assertEquals(IndexStatus.INDEXING, progress().status)
        assertTrue(completedEvents().isEmpty())

        gate.complete(Unit)
        await("completion") { completedEvents().isNotEmpty() }
        assertEquals(IndexStatus.READY, progress().status)
    }

    @Test
    fun `collection progress is persisted but project progress is not`() {
        givenCollection(folder("/a"))
        requestIndex(type = IndexingContainerType.RESOURCE_COLLECTION)
        await("completion") { completedEvents().isNotEmpty() }

        val order = inOrder(collectionRepository)
        order.verify(collectionRepository, timeout(2_000)).updateIndexStatus(eq(containerId), eq(IndexStatus.INDEXING), anyOrNull())
        order.verify(collectionRepository, timeout(2_000)).updateIndexStatus(eq(containerId), eq(IndexStatus.READY), anyOrNull())

        givenProject(folder("/a"), id = otherContainerId, name = otherContainerName)
        requestIndex(id = otherContainerId)
        await("project completion") { completedEvents(otherContainerId).isNotEmpty() }
        verify(collectionRepository, never()).updateIndexStatus(eq(otherContainerId), any(), anyOrNull())
    }

    @Test
    fun `collection failure is persisted with its error`() {
        givenCollection(folder("/a"))
        folders.configure = {
            it.succeeds = false
            it.error = "disk full"
        }

        requestIndex(type = IndexingContainerType.RESOURCE_COLLECTION)

        verify(collectionRepository, timeout(5_000)).updateIndexStatus(containerId, IndexStatus.FAILED, "disk full")
    }

    @Test
    fun `watching starts on every coordinator with the indexer scope when requested`() {
        givenProject(folder("/a"), url("https://example.com"))

        indexAndWait(watch = true)

        assertEquals(1, coordinator("/a").count("startWatching"))
        assertEquals(1, coordinator("https://example.com", urls).count("startWatching"))
        assertSame(indexerScope, coordinator("/a").watchScope)
    }

    @Test
    fun `watching does not start when not requested`() {
        givenProject(folder("/a"), url("https://example.com"))

        indexAndWait(watch = false)

        assertEquals(0, coordinator("/a").count("startWatching"))
        assertEquals(0, coordinator("https://example.com", urls).count("startWatching"))
    }

    @Test
    fun `a folder that opted out of watching is not watched even when watching is requested`() {
        givenProject(folder("/watched", watch = true), folder("/quiet", watch = false))

        indexAndWait(watch = true)

        assertEquals(1, coordinator("/watched").count("startWatching"))
        assertEquals(0, coordinator("/quiet").count("startWatching"))
    }

    @Test
    fun `a watcher that fails to start does not fail the index`() {
        givenProject(folder("/a"), folder("/b"))
        folders.configure = { if (it.identifier == "/a") it.watchFailure = IllegalStateException("no inotify") }

        indexAndWait()

        assertEquals(IndexStatus.READY, progress().status)
        assertTrue(failedEvents().isEmpty())
        assertEquals(1, coordinator("/b").count("startWatching"))
    }

    @Test
    fun `failing sources fail the index with their joined errors and without watching`() {
        givenProject(folder("/a"), folder("/b"))
        folders.configure = {
            it.succeeds = false
            it.error = "error in ${it.identifier}"
        }

        requestIndex()
        await("failure") { failedEvents().isNotEmpty() }

        assertEquals(listOf("started", "failed"), lifecycle())
        assertEquals("error in /a; error in /b", failedEvents().single().errorMessage)
        assertEquals(containerName, failedEvents().single().containerName)
        assertEquals(1, coordinator("/b").count("startIndexing"))
        assertEquals(0, coordinator("/a").count("startWatching"))
        with(progress()) {
            assertEquals(IndexStatus.FAILED, status)
            assertEquals("error in /a; error in /b", error)
        }
        assertFalse(indexer.isContainerIndexed(containerId, IndexingContainerType.PROJECT))
    }

    @Test
    fun `a source that is already complete when created is not started again and counts as indexed`() {
        givenProject(folder("/a"), folder("/b"))
        folders.configure = {
            if (it.identifier == "/a") it.setProgress(IndexProgress(status = IndexStatus.READY, processedFiles = 6))
        }

        requestIndex()
        await("completion") { completedEvents().isNotEmpty() }

        assertEquals(0, coordinator("/a").count("startIndexing"))
        assertEquals(1, coordinator("/b").count("startIndexing"))
        assertEquals(6, completedEvents().single().filesIndexed)
        assertTrue(failedEvents().isEmpty())
    }

    @Test
    fun `a source that is already indexing when created is not started twice and counts as indexed`() {
        givenProject(folder("/a"))
        folders.configure = { it.setProgress(IndexProgress(status = IndexStatus.INDEXING)) }

        requestIndex()
        await("completion") { completedEvents().isNotEmpty() }

        assertEquals(0, coordinator("/a").count("startIndexing"))
        assertEquals(listOf("started", "completed"), lifecycle())
    }

    @Test
    fun `a failure without any error text is reported as Unknown error`() {
        givenProject(folder("/a"))
        folders.configure = { it.succeeds = false }

        requestIndex()
        await("failure") { failedEvents().isNotEmpty() }

        assertEquals("Unknown error", failedEvents().single().errorMessage)
        assertEquals("Unknown error", progress().error)
    }

    @Test
    fun `a source that throws counts as failed and the remaining sources still run`() {
        givenProject(folder("/a"), folder("/b"))
        folders.configure = { if (it.identifier == "/a") it.failure = IllegalStateException("kaboom") }

        requestIndex()
        await("failure") { failedEvents().isNotEmpty() }

        assertEquals(1, coordinator("/b").count("startIndexing"))
        assertTrue(completedEvents().isEmpty())
        assertEquals(IndexStatus.FAILED, progress().status)
        assertEquals(0, coordinator("/b").count("startWatching"))
    }

    @Test
    fun `a provider failure fails the index with its message and registers nothing`() {
        givenProject(folder("/a"), folder("/b"))
        folders.createFailure = { if (it.resourceIdentifier == "/b") IllegalStateException("cannot read /b") else null }

        requestIndex()
        await("failure") { failedEvents().isNotEmpty() }

        assertEquals(listOf("failed"), lifecycle())
        assertEquals("cannot read /b", failedEvents().single().errorMessage)
        with(progress()) {
            assertEquals(IndexStatus.FAILED, status)
            assertEquals("cannot read /b", error)
        }
        assertFalse(indexer.isContainerIndexed(containerId, IndexingContainerType.PROJECT))

        // Nothing was registered, so a rescan finds no coordinator for /a.
        emit(KnowledgeSourceRescanRequestedEvent(containerId, IndexingContainerType.PROJECT, folder("/a")))
        await("rescan error") { errorEvents().isNotEmpty() }
        assertEquals("/a hasn't finished indexing yet. Try rescanning again once indexing completes.", errorEvents().single().message)
    }

    @Test
    fun `a provider failure without a message uses a default`() {
        givenProject(folder("/a"))
        folders.createFailure = { RuntimeException() }

        requestIndex()
        await("failure") { failedEvents().isNotEmpty() }

        assertEquals("Failed to create indexing coordinators", failedEvents().single().errorMessage)
    }

    @Test
    fun `requesting an index of an indexed container reports it without re-indexing`() {
        givenProject(folder("/a"))
        folders.configure = { it.processedFiles = 3 }
        indexAndWait(watch = true)

        requestIndex(watch = true)
        await("second completion") { completedEvents().size == 2 }

        assertEquals(1, folders.created.size)
        assertEquals(1, coordinator("/a").count("startIndexing"))
        assertEquals(3, completedEvents().last().filesIndexed)
        with(progress()) {
            assertEquals(IndexStatus.WATCHING, status)
            assertEquals(3, processedFiles)
            assertEquals(3, totalFiles)
        }
    }

    @Test
    fun `an indexed container that is not being watched is reported as READY`() {
        givenProject(folder("/a"))
        folders.configure = {
            it.processedFiles = 3
            it.skippedFileNames = listOf("scan.pdf")
        }
        indexAndWait(watch = false)

        requestIndex(watch = false)
        await("second completion") { completedEvents().size == 2 }

        assertEquals(1, folders.created.size)
        assertEquals(IndexStatus.READY, progress().status)
        assertEquals(listOf("scan.pdf"), completedEvents().last().skippedFileNames)
        assertEquals(containerName, completedEvents().last().containerName)
    }

    @Test
    fun `a container whose coordinator is still indexing ignores a repeated request`() {
        givenProject(folder("/a"))
        folders.configure = { it.failure = IllegalStateException("interrupted") }
        requestIndex()
        await("failure") { failedEvents().isNotEmpty() }

        requestIndex()
        settle()

        assertEquals(1, folders.created.size)
        assertEquals(1, failedEvents().size)
        assertTrue(completedEvents().isEmpty())
    }

    @Test
    fun `a container with one finished and one stuck source ignores a repeated request`() {
        givenProject(folder("/a"), folder("/b"))
        folders.configure = { if (it.identifier == "/b") it.failure = IllegalStateException("interrupted") }
        requestIndex()
        await("failure") { failedEvents().isNotEmpty() }

        requestIndex()
        settle()

        assertEquals(2, folders.created.size)
        assertEquals(1, failedEvents().size)
        assertTrue(completedEvents().isEmpty())
    }

    @Test
    fun `a failed container is indexed again on the next request`() {
        givenProject(folder("/a"))
        folders.configure = { it.succeeds = false }
        requestIndex()
        await("failure") { failedEvents().isNotEmpty() }

        folders.configure = {}
        requestIndex()
        await("completion") { completedEvents().isNotEmpty() }

        assertEquals(2, folders.created.size)
        assertEquals(IndexStatus.READY, progress().status)
    }

    @Test
    fun `explicit sources are indexed and appended without disturbing existing ones`() {
        givenProject(folder("/a"))
        folders.configure = { it.processedFiles = if (it.identifier == "/a") 2 else 5 }
        indexAndWait()

        requestIndex(sources = listOf(folder("/b")), watch = false)
        await("second completion") { completedEvents().size == 2 }

        assertEquals(listOf("/a", "/b"), folders.requests.map { it.knowledgeSource.resourceIdentifier })
        assertEquals(5, completedEvents().last().filesIndexed)
        assertEquals(1, coordinator("/a").count("startIndexing"))
        assertEquals(0, coordinator("/b").count("startWatching"))

        // Both the old and the appended coordinators stay registered.
        emit(KnowledgeSourceRescanRequestedEvent(containerId, IndexingContainerType.PROJECT, folder("/a")))
        emit(KnowledgeSourceRescanRequestedEvent(containerId, IndexingContainerType.PROJECT, folder("/b")))
        await("rescans") { completedEvents().size == 4 }
        assertEquals(2, coordinator("/a").count("startIndexing"))
        assertEquals(2, coordinator("/b").count("startIndexing"))
        assertTrue(errorEvents().isEmpty())
    }

    @Test
    fun `explicit sources are written to the store the container already has open`() {
        givenProject(folder("/a"))
        indexAndWait()

        requestIndex(sources = listOf(folder("/b")))
        await("second completion") { completedEvents().size == 2 }

        assertSame(folders.requests[0].embeddingStore, folders.requests[1].embeddingStore)
    }

    @Test
    fun `explicit sources are indexed even when the container is already fully indexed`() {
        givenProject(folder("/a"))
        indexAndWait()

        requestIndex(sources = listOf(folder("/a")))
        await("second completion") { completedEvents().size == 2 }

        assertEquals(2, folders.created.size)
    }

    @Test
    fun `an unknown container produces no events`() {
        requestIndex()
        settle()

        assertTrue(lifecycle().isEmpty())
        assertTrue(folders.created.isEmpty())
        assertEquals(IndexStatus.NOT_STARTED, progress().status)
    }

    @Test
    fun `a container that cannot be loaded produces no events`() {
        whenever(projectRepository.getProject(containerId)).thenThrow(IllegalStateException("db locked"))

        requestIndex()
        settle()

        assertTrue(lifecycle().isEmpty())
        assertTrue(errorEvents().isEmpty())
        assertEquals(IndexStatus.NOT_STARTED, progress().status)
    }
}
