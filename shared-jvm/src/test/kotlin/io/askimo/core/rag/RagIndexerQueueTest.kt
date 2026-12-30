/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.rag

import io.askimo.core.event.internal.ContainerDeletedEvent
import io.askimo.core.event.internal.ReIndexEvent
import io.askimo.core.exception.EmbeddingModelNotConfiguredException
import io.askimo.core.rag.container.IndexingContainerType
import io.askimo.core.rag.state.IndexStatus
import io.askimo.core.util.AskimoHome
import io.askimo.test.extensions.AskimoTestHome
import kotlinx.coroutines.CompletableDeferred
import org.junit.jupiter.api.Test
import org.mockito.kotlin.whenever
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@AskimoTestHome
internal class RagIndexerQueueTest : RagIndexerFixture() {

    private fun containerDir(): Path = AskimoHome.projectsDir().resolve(containerId)

    private fun reIndex(id: String = containerId) = emit(ReIndexEvent(id, IndexingContainerType.PROJECT, "test"))

    /** Gates the first coordinator created for [containerId] so the container stays "active". */
    private fun holdFirstIndexOfContainer(): CompletableDeferred<Unit> {
        val gate = CompletableDeferred<Unit>()
        folders.configure = { if (it.containerId == containerId && folders.created.none { c -> c.containerId == containerId }) it.gate = gate }
        return gate
    }

    @Test
    fun `a second container waits in the queue until the first finishes`() {
        givenProject(folder("/a"))
        givenProject(folder("/x"), id = otherContainerId, name = otherContainerName)
        val gate = holdFirstIndexOfContainer()

        requestIndex()
        await("first container to start") { startedEvents().isNotEmpty() }
        requestIndex(id = otherContainerId)
        await("second container to be queued") { progress(id = otherContainerId).status == IndexStatus.QUEUED }

        assertEquals(containerName, progress(id = otherContainerId).blockedByName)
        assertTrue(folders.created.none { it.containerId == otherContainerId })
        assertTrue(startedEvents(otherContainerId).isEmpty())

        gate.complete(Unit)
        await("second container to complete") { completedEvents(otherContainerId).isNotEmpty() }

        assertEquals(1, completedEvents().size)
        assertEquals(IndexStatus.READY, progress(id = otherContainerId).status)
        assertEquals(listOf("queued", "started", "completed"), lifecycle(otherContainerId))
        // The queued notice carries the name the indexer holds while the container is running.
        assertEquals(otherContainerName, queuedEvents(otherContainerId).single().blockedByContainerName)
    }

    @Test
    fun `a container that is not blocked is never reported as queued`() {
        givenProject(folder("/a"))

        indexAndWait()

        assertTrue(queuedEvents().isEmpty())
    }

    @Test
    fun `re-indexing wipes the old index and indexes again with watching`() {
        givenProject(folder("/a"), folder("/b", watch = false))
        indexAndWait(watch = false)
        val first = coordinator("/a")
        val marker = RagUtils.getProjectIndexDir(containerId).resolve("old.marker")
        Files.writeString(marker, "x")

        reIndex()
        await("re-index to complete") { completedEvents().size == 2 }

        assertTrue(first.calls.containsAll(listOf("clearAll", "close")))
        assertFalse(Files.exists(marker))
        assertEquals(4, folders.created.size)
        assertEquals(1, coordinator("/a").count("startWatching"))
        assertEquals(0, coordinator("/b").count("startWatching"))
        assertEquals(IndexStatus.READY, progress().status)
        assertEquals(modelIdentity, RagUtils.getStoredEmbeddingModelId(containerId))
    }

    @Test
    fun `re-indexing the running container cancels it and starts over`() {
        givenProject(folder("/a"))
        val gate = holdFirstIndexOfContainer()
        requestIndex()
        await("first run to start") { folders.created.firstOrNull()?.count("startIndexing") == 1 }

        reIndex()
        await("second run to complete") { completedEvents().isNotEmpty() }

        assertTrue(folders.created.first().calls.contains("cancelled"))
        assertEquals(2, folders.created.size)
        assertEquals(1, completedEvents().size)
        assertEquals(IndexStatus.READY, progress().status)
        gate.complete(Unit)
    }

    @Test
    fun `re-indexing a container that is already waiting in the queue is ignored`() {
        givenProject(folder("/a"))
        givenProject(folder("/x"), id = otherContainerId, name = otherContainerName)
        val gate = holdFirstIndexOfContainer()
        requestIndex()
        await("first container to start") { startedEvents().isNotEmpty() }

        reIndex(otherContainerId)
        await("second container to be queued") { progress(id = otherContainerId).status == IndexStatus.QUEUED }
        reIndex(otherContainerId)
        settle()
        gate.complete(Unit)
        await("second container to complete") { completedEvents(otherContainerId).isNotEmpty() }
        settle()

        assertEquals(1, folders.created.count { it.containerId == otherContainerId })
        assertEquals(1, completedEvents(otherContainerId).size)
    }

    @Test
    fun `a container can be re-indexed again after its queued re-index ran`() {
        givenProject(folder("/a"))

        reIndex()
        await("first re-index") { completedEvents().size == 1 }
        reIndex()
        await("second re-index") { completedEvents().size == 2 }

        assertEquals(2, folders.created.size)
    }

    @Test
    fun `re-indexing an unknown container does nothing`() {
        reIndex()
        settle()

        assertTrue(lifecycle().isEmpty())
        assertTrue(errorEvents().isEmpty())
        assertTrue(folders.created.isEmpty())
    }

    @Test
    fun `re-indexing a container that cannot be loaded does nothing`() {
        whenever(projectRepository.getProject(containerId)).thenThrow(IllegalStateException("db locked"))

        reIndex()
        settle()

        assertTrue(lifecycle().isEmpty())
        assertTrue(errorEvents().isEmpty())
    }

    @Test
    fun `re-indexing without an embedding model configured is skipped quietly`() {
        givenProject(folder("/a"))
        whenever(appContext.getEmbeddingModel()).thenThrow(EmbeddingModelNotConfiguredException("Ollama"))

        reIndex()
        settle()

        assertTrue(lifecycle().isEmpty())
        assertTrue(errorEvents().isEmpty())
        assertEquals(IndexStatus.NOT_STARTED, progress().status)
    }

    @Test
    fun `a re-index failure is reported with the error message`() {
        givenProject(folder("/a"))
        whenever(appContext.getEmbeddingModel()).thenThrow(IllegalStateException("provider offline"))

        reIndex()
        await("failure") { failedEvents().isNotEmpty() }
        await("error event") { errorEvents().isNotEmpty() }

        with(errorEvents().single()) {
            assertEquals("Failed to index knowledge source for container", title)
            assertEquals("provider offline", message)
        }
        with(failedEvents().single()) {
            assertEquals(containerId, containerName)
            assertEquals("provider offline", errorMessage)
        }
        assertEquals(IndexStatus.FAILED, progress().status)
        assertEquals("provider offline", progress().error)
    }

    @Test
    fun `a re-index failure without a message is reported as Unknown error`() {
        givenProject(folder("/a"))
        whenever(appContext.getEmbeddingModel()).thenThrow(RuntimeException())

        reIndex()
        await("failure") { failedEvents().isNotEmpty() }

        assertEquals("Unknown error", failedEvents().single().errorMessage)
        assertEquals("Unknown error", errorEvents().single().message)
    }

    @Test
    fun `a re-index with an unreachable model reports the missing model`() {
        givenProject(folder("/a"))
        model.failure = IllegalStateException("model not found: nomic")

        reIndex()
        await("failure") { failedEvents().isNotEmpty() }

        assertEquals("Embedding model not found: model not found: nomic", failedEvents().single().errorMessage)
    }

    @Test
    fun `a missing model is recognized whatever the case of its message`() {
        givenProject(folder("/a"))
        model.failure = IllegalStateException("Model Not Found: nomic")

        reIndex()
        await("failure") { failedEvents().isNotEmpty() }

        assertEquals("Embedding model not found: Model Not Found: nomic", failedEvents().single().errorMessage)
    }

    @Test
    fun `re-indexing keeps the container folder`() {
        givenProject(folder("/a"))
        indexAndWait()
        val keep = containerDir().resolve("notes.txt")
        Files.writeString(keep, "keep me")

        reIndex()
        await("re-index") { completedEvents().size == 2 }

        assertTrue(Files.exists(keep))
    }

    @Test
    fun `a repeated request for the running container does not queue it behind itself`() {
        givenProject(folder("/a"))
        val gate = holdFirstIndexOfContainer()
        requestIndex()
        await("run to start") { startedEvents().isNotEmpty() }

        requestIndex()
        settle()

        assertEquals(IndexStatus.INDEXING, progress().status)
        assertTrue(queuedEvents().isEmpty())
        gate.complete(Unit)
        await("completion") { completedEvents().isNotEmpty() }
    }

    @Test
    fun `deleting a container clears its coordinators, folder and progress`() {
        givenProject(folder("/a"))
        indexAndWait()
        val coordinator = coordinator("/a")
        assertTrue(Files.exists(containerDir()))

        emit(ContainerDeletedEvent(containerId, IndexingContainerType.PROJECT))
        await("folder deletion") { !Files.exists(containerDir()) }
        await("progress reset") { progress().status == IndexStatus.NOT_STARTED }

        assertTrue(coordinator.calls.containsAll(listOf("clearAll", "close")))
        assertEquals(0, progress().processedFiles)
        assertFalse(indexer.isContainerIndexed(containerId, IndexingContainerType.PROJECT))
    }

    @Test
    fun `deleting the running container cancels its indexing`() {
        givenProject(folder("/a"))
        holdFirstIndexOfContainer()
        requestIndex()
        await("run to start") { folders.created.firstOrNull()?.count("startIndexing") == 1 }

        emit(ContainerDeletedEvent(containerId, IndexingContainerType.PROJECT))
        await("folder deletion") { !Files.exists(containerDir()) }
        await("progress reset") { progress().status == IndexStatus.NOT_STARTED }

        val coordinator = folders.created.single()
        assertTrue(coordinator.calls.contains("cancelled"))
        assertTrue(coordinator.calls.containsAll(listOf("clearAll", "close")))
        assertTrue(completedEvents().isEmpty())
        assertTrue(failedEvents().isEmpty())
    }

    @Test
    fun `deleting one container leaves another alone`() {
        givenProject(folder("/a"))
        indexAndWait()
        val otherDir = AskimoHome.projectsDir().resolve(otherContainerId)
        Files.createDirectories(otherDir)

        emit(ContainerDeletedEvent(otherContainerId, IndexingContainerType.PROJECT))
        await("other folder deletion") { !Files.exists(otherDir) }

        assertTrue(Files.exists(containerDir()))
        assertEquals(IndexStatus.READY, progress().status)
        assertTrue(coordinator("/a").calls.none { it == "clearAll" })
    }
}
