/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.rag

import io.askimo.core.chat.domain.KnowledgeSourceConfig
import io.askimo.core.event.internal.IndexRemovalEvent
import io.askimo.core.event.internal.KnowledgeSourceRescanRequestedEvent
import io.askimo.core.event.internal.KnowledgeSourceWatchToggledEvent
import io.askimo.core.rag.container.IndexingContainerType
import io.askimo.core.rag.state.IndexStatus
import io.askimo.test.extensions.AskimoTestHome
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.jupiter.api.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.timeout
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever
import java.nio.file.Files
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertSame
import kotlin.test.assertTrue

@AskimoTestHome
internal class RagIndexerSourceActionsTest : RagIndexerFixture() {

    private fun remove(source: KnowledgeSourceConfig) = emit(IndexRemovalEvent(containerId, IndexingContainerType.PROJECT, source))

    private fun toggleWatch(path: String, watch: Boolean) = emit(
        KnowledgeSourceWatchToggledEvent(containerId, IndexingContainerType.PROJECT, folder(path), watch),
    )

    private fun rescan(path: String) = emit(KnowledgeSourceRescanRequestedEvent(containerId, IndexingContainerType.PROJECT, folder(path)))

    private fun notIndexedYet(path: String) = "$path hasn't finished indexing yet. Try rescanning again once indexing completes."

    @Test
    fun `removing a source clears only its coordinator`() {
        givenProject(folder("/a"), folder("/b"))
        indexAndWait()

        // Sources are matched by identifier, not by full equality.
        remove(folder("/a", watch = false))
        await("clear") { coordinator("/a").count("clearAll") == 1 }

        assertEquals(1, coordinator("/a").count("close"))
        assertEquals(0, coordinator("/b").count("clearAll"))
        assertEquals(0, coordinator("/b").count("close"))

        rescan("/a")
        await("error for the removed source") { errorEvents().isNotEmpty() }
        assertEquals(notIndexedYet("/a"), errorEvents().single().message)

        rescan("/b")
        await("rescan of the remaining source") { completedEvents().size == 2 }
        assertEquals(2, coordinator("/b").count("startIndexing"))
    }

    @Test
    fun `removing a source without a live coordinator cleans up through a throwaway coordinator`() {
        givenProject(folder("/a"))
        RagUtils.saveEmbeddingMetadata(containerId, 4, modelIdentity)

        remove(folder("/a"))
        await("throwaway coordinator") { folders.created.size == 1 }
        await("clear and close") { folders.created.single().count("close") == 1 }

        assertEquals(listOf("clearAll", "close"), folders.created.single().calls.toList())
        with(folders.requests.single()) {
            assertEquals(containerId, this.containerId)
            assertEquals(containerName, this.containerName)
            assertEquals(IndexingContainerType.PROJECT, containerType)
            assertSame(model, embeddingModel)
        }

        // The throwaway coordinator is never registered.
        rescan("/a")
        await("error") { errorEvents().isNotEmpty() }
        assertEquals(notIndexedYet("/a"), errorEvents().single().message)
    }

    @Test
    fun `the throwaway coordinator falls back to the container id when the container is unknown`() {
        RagUtils.saveEmbeddingMetadata(containerId, 4, modelIdentity)

        remove(folder("/a"))
        await("throwaway coordinator") { folders.requests.size == 1 }

        assertEquals(containerId, folders.requests.single().containerName)
    }

    @Test
    fun `a source that is not among the live coordinators is cleaned up from disk state`() {
        givenProject(folder("/a"))
        indexAndWait()

        remove(folder("/z"))
        await("throwaway coordinator") { folders.created.size == 2 }
        await("clear and close") { coordinator("/z").count("close") == 1 }

        assertEquals(listOf("clearAll", "close"), coordinator("/z").calls.toList())
        assertEquals(0, coordinator("/a").count("clearAll"))
    }

    @Test
    fun `the throwaway coordinator is closed even when clearing fails`() {
        givenProject(folder("/a"))
        RagUtils.saveEmbeddingMetadata(containerId, 4, modelIdentity)
        folders.configure = { it.clearFailure = IllegalStateException("locked") }

        remove(folder("/a"))
        await("close") { folders.created.singleOrNull()?.count("close") == 1 }
        settle()

        assertTrue(errorEvents().isEmpty())
    }

    @Test
    fun `removing a source of a container that was never indexed does nothing`() {
        givenProject(folder("/a"))

        remove(folder("/a"))
        settle()

        assertTrue(folders.created.isEmpty())
    }

    @Test
    fun `removing a source without an available embedding model leaves the disk state alone`() {
        givenProject(folder("/a"))
        RagUtils.saveEmbeddingMetadata(containerId, 4, modelIdentity)
        whenever(appContext.getEmbeddingModel()).thenThrow(IllegalStateException("provider offline"))

        remove(folder("/a"))
        verify(appContext, timeout(2_000)).getEmbeddingModel()
        settle()

        assertTrue(folders.created.isEmpty())
        assertTrue(errorEvents().isEmpty())
    }

    @Test
    fun `turning watching on starts it on the indexer scope`() {
        givenProject(folder("/a"), folder("/b"))
        indexAndWait(watch = false)

        toggleWatch("/a", watch = true)
        await("watching") { coordinator("/a").count("startWatching") == 1 }

        assertSame(indexerScope, coordinator("/a").watchScope)
        assertEquals(0, coordinator("/b").count("startWatching"))
        assertEquals(0, coordinator("/a").count("stopWatching"))
        assertTrue(errorEvents().isEmpty())
    }

    @Test
    fun `turning watching off stops it`() {
        givenProject(folder("/a"), folder("/b"))
        indexAndWait(watch = true)

        toggleWatch("/a", watch = false)
        await("stopped") { coordinator("/a").count("stopWatching") == 1 }

        assertEquals(1, coordinator("/a").count("startWatching"))
        assertEquals(0, coordinator("/b").count("stopWatching"))
    }

    @Test
    fun `a watcher that cannot start is reported`() {
        givenProject(folder("/a"))
        indexAndWait(watch = false)
        coordinator("/a").watchFailure = IllegalStateException("no inotify")

        toggleWatch("/a", watch = true)
        await("error") { errorEvents().isNotEmpty() }

        with(errorEvents().single()) {
            assertEquals("Failed to watch knowledge source for changes", title)
            assertEquals("no inotify", message)
        }
    }

    @Test
    fun `a watcher that cannot start without a message is reported as Unknown error`() {
        givenProject(folder("/a"))
        indexAndWait(watch = false)
        coordinator("/a").watchFailure = IllegalStateException(" ")

        toggleWatch("/a", watch = true)
        await("error") { errorEvents().isNotEmpty() }

        assertEquals("Unknown error", errorEvents().single().message)
    }

    @Test
    fun `toggling watching for an unknown source or container does nothing`() {
        givenProject(folder("/a"))
        toggleWatch("/a", watch = true)
        settle()

        indexAndWait(watch = false)
        toggleWatch("/nope", watch = true)
        settle()

        assertEquals(0, coordinator("/a").count("startWatching"))
        assertEquals(0, coordinator("/a").count("stopWatching"))
        assertTrue(errorEvents().isEmpty())
    }

    @Test
    fun `rescanning a source reports its totals`() {
        givenProject(folder("/a"), folder("/b"))
        indexAndWait()
        coordinator("/a").processedFiles = 9
        coordinator("/a").skippedFileNames = listOf("scan.pdf")

        rescan("/a")
        await("rescan completion") { completedEvents().size == 2 }

        assertEquals(2, coordinator("/a").count("startIndexing"))
        assertEquals(1, coordinator("/b").count("startIndexing"))
        with(completedEvents().last()) {
            assertEquals(9, filesIndexed)
            assertEquals(listOf("scan.pdf"), skippedFileNames)
            assertEquals(containerName, this.containerName)
            assertEquals(IndexingContainerType.PROJECT, containerType)
        }
        assertTrue(errorEvents().isEmpty())
    }

    @Test
    fun `a rescan completion for a container that cannot be resolved has an empty name`() {
        givenProject(folder("/a"))
        indexAndWait()
        whenever(projectRepository.getProject(containerId)).thenReturn(null)

        rescan("/a")
        await("rescan completion") { completedEvents().size == 2 }

        assertEquals("", completedEvents().last().containerName)
    }

    @Test
    fun `a rescan that does not complete is reported`() {
        givenProject(folder("/a"))
        indexAndWait()
        coordinator("/a").succeeds = false

        rescan("/a")
        await("error") { errorEvents().isNotEmpty() }

        with(errorEvents().single()) {
            assertEquals("Failed to rescan knowledge source", title)
            assertEquals("Rescan of /a did not complete successfully.", message)
        }
        assertEquals(1, completedEvents().size)
    }

    @Test
    fun `a rescan that throws is reported with its message`() {
        givenProject(folder("/a"))
        indexAndWait()
        coordinator("/a").failure = IllegalStateException("kaboom")

        rescan("/a")
        await("error") { errorEvents().isNotEmpty() }

        with(errorEvents().single()) {
            assertEquals("Failed to rescan knowledge source", title)
            assertEquals("kaboom", message)
        }
    }

    @Test
    fun `a rescan that throws without a message is reported as Unknown error`() {
        givenProject(folder("/a"))
        indexAndWait()
        coordinator("/a").failure = RuntimeException()

        rescan("/a")
        await("error") { errorEvents().isNotEmpty() }

        assertEquals("Unknown error", errorEvents().single().message)
    }

    @Test
    fun `rescanning a source that is not indexed yet asks the user to try later`() {
        givenProject(folder("/a"))
        indexAndWait()

        rescan("/other")
        await("error for a missing source") { errorEvents().size == 1 }
        assertEquals("Failed to rescan knowledge source", errorEvents().single().title)
        assertEquals(notIndexedYet("/other"), errorEvents().single().message)
    }

    @Test
    fun `rescanning in a container that has not been indexed asks the user to try later`() {
        rescan("/a")
        await("error") { errorEvents().isNotEmpty() }

        assertEquals("Failed to rescan knowledge source", errorEvents().single().title)
        assertEquals(notIndexedYet("/a"), errorEvents().single().message)
    }

    @Test
    fun `interrupted collection indexing is marked failed on startup`() {
        verify(collectionRepository).markInterruptedIndexingAsFailed(
            "Indexing was interrupted before it could finish (app was closed or crashed). Click reindex to retry.",
        )
    }

    @Test
    fun `a failure while recovering interrupted indexing does not stop the indexer`() {
        indexerScope.cancel()
        whenever(collectionRepository.markInterruptedIndexingAsFailed(any())).thenThrow(IllegalStateException("db locked"))
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            indexer = RagIndexer(appContext, projectRepository, collectionRepository, scope)
            settle()
            givenProject(folder("/a"))

            requestIndex()
            await("completion") { completedEvents().isNotEmpty() }
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `progress flows start empty and are kept per container and type`() {
        val project = indexer.getProgressFlow(containerId, IndexingContainerType.PROJECT)

        assertEquals(IndexStatus.NOT_STARTED, progress().status)
        assertSame(project, indexer.getProgressFlow(containerId, IndexingContainerType.PROJECT))

        givenCollection(folder("/a"))
        requestIndex(type = IndexingContainerType.RESOURCE_COLLECTION)
        await("completion") { completedEvents().isNotEmpty() }

        assertEquals(IndexStatus.READY, progress(IndexingContainerType.RESOURCE_COLLECTION).status)
        assertEquals(IndexStatus.NOT_STARTED, progress(IndexingContainerType.PROJECT).status)
        assertEquals(IndexStatus.NOT_STARTED, progress(id = otherContainerId).status)
    }

    @Test
    fun `a container with no index and no files on disk is not indexed`() {
        assertFalse(indexer.isContainerIndexed(containerId, IndexingContainerType.PROJECT))
    }

    @Test
    fun `an index left on disk by a previous session counts as indexed`() {
        val luceneDir = RagUtils.getProjectLuceneIndexDir(containerId)
        Files.createDirectories(luceneDir)
        Files.writeString(luceneDir.resolve("write.lock"), "")
        assertFalse(indexer.isContainerIndexed(containerId, IndexingContainerType.PROJECT))

        Files.writeString(luceneDir.resolve("segments_1"), "")

        assertTrue(indexer.isContainerIndexed(containerId, IndexingContainerType.PROJECT))
    }

    @Test
    fun `a failed index with segment files on disk still counts as indexed`() {
        givenProject(folder("/a"))
        folders.configure = { it.succeeds = false }
        requestIndex()
        await("failure") { failedEvents().isNotEmpty() }
        assertFalse(indexer.isContainerIndexed(containerId, IndexingContainerType.PROJECT))

        val luceneDir = RagUtils.getProjectLuceneIndexDir(containerId)
        Files.createDirectories(luceneDir)
        Files.writeString(luceneDir.resolve("segments_2"), "")

        assertTrue(indexer.isContainerIndexed(containerId, IndexingContainerType.PROJECT))
    }
}
