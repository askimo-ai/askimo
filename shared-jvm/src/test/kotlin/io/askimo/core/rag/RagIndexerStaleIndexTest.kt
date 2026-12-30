/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.rag

import dev.langchain4j.exception.ModelNotFoundException
import io.askimo.core.exception.EmbeddingModelNotConfiguredException
import io.askimo.core.exception.ExceptionHandler
import io.askimo.core.i18n.LocalizationManager
import io.askimo.core.rag.container.IndexingContainerType
import io.askimo.core.rag.state.IndexStatus
import io.askimo.test.extensions.AskimoTestHome
import org.junit.jupiter.api.Test
import org.mockito.kotlin.timeout
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@AskimoTestHome
internal class RagIndexerStaleIndexTest : RagIndexerFixture() {

    private fun marker(): Path = RagUtils.getProjectIndexDir(containerId).resolve("stale.marker")

    private fun dropMarker() {
        Files.writeString(marker(), "x")
    }

    @Test
    fun `a changed embedding dimension wipes the old index and indexes again`() {
        givenProject(folder("/a"))
        indexAndWait()
        val first = coordinator("/a")

        model.dimension = 8
        requestIndex()
        await("second completion") { completedEvents().size == 2 }

        assertEquals(listOf("startIndexing", "startWatching", "clearAll", "close"), first.calls.toList())
        assertEquals(2, folders.created.size)
        assertEquals(8, RagUtils.getStoredEmbeddingDimension(containerId))
        assertEquals(1, coordinator("/a").count("startIndexing"))
    }

    @Test
    fun `a changed embedding model wipes the old index even when the dimension is the same`() {
        givenProject(folder("/a"))
        indexAndWait()
        dropMarker()

        whenever(appContext.activeEmbeddingModelIdentity()).thenReturn("fake:model-b")
        requestIndex()
        await("second completion") { completedEvents().size == 2 }

        assertEquals(2, folders.created.size)
        assertFalse(Files.exists(marker()))
        assertEquals("fake:model-b", RagUtils.getStoredEmbeddingModelId(containerId))
    }

    @Test
    fun `an unknown current model identity does not trigger a wipe`() {
        givenProject(folder("/a"))
        indexAndWait()
        dropMarker()

        whenever(appContext.activeEmbeddingModelIdentity()).thenReturn(null)
        requestIndex()
        await("second completion") { completedEvents().size == 2 }

        assertEquals(1, folders.created.size)
        assertTrue(Files.exists(marker()))
    }

    @Test
    fun `an older index format wipes the old index`() {
        givenProject(folder("/a"))
        RagUtils.saveEmbeddingMetadata(containerId, 4, modelIdentity, indexFormatVersion = RagUtils.CURRENT_INDEX_FORMAT_VERSION - 1)
        dropMarker()

        requestIndex()
        await("completion") { completedEvents().isNotEmpty() }

        assertFalse(Files.exists(marker()))
        assertEquals(RagUtils.CURRENT_INDEX_FORMAT_VERSION, RagUtils.getStoredIndexFormatVersion(containerId))
    }

    @Test
    fun `an index recorded with the same dimension, model and format is kept`() {
        givenProject(folder("/a"))
        RagUtils.saveEmbeddingMetadata(containerId, 4, modelIdentity)
        dropMarker()

        requestIndex()
        await("completion") { completedEvents().isNotEmpty() }

        assertTrue(Files.exists(marker()))
    }

    @Test
    fun `an older index recorded without a model identity is judged on dimension alone`() {
        givenProject(folder("/a"))
        RagUtils.saveEmbeddingMetadata(containerId, 4, modelId = null)
        dropMarker()

        requestIndex()
        await("completion") { completedEvents().isNotEmpty() }

        assertTrue(Files.exists(marker()))
    }

    @Test
    fun `a stale index is wiped even when other containers' data is left alone`() {
        givenProject(folder("/a"))
        RagUtils.saveEmbeddingMetadata(containerId, 8, modelIdentity)
        dropMarker()
        val other = RagUtils.getProjectIndexDir(otherContainerId).resolve("keep.marker")
        Files.writeString(other, "x")

        requestIndex()
        await("completion") { completedEvents().isNotEmpty() }

        assertFalse(Files.exists(marker()))
        assertTrue(Files.exists(other))
    }

    @Test
    fun `leftover files without recorded metadata are not wiped`() {
        givenProject(folder("/a"))
        dropMarker()

        requestIndex()
        await("completion") { completedEvents().isNotEmpty() }

        assertTrue(Files.exists(marker()))
    }

    @Test
    fun `a stale index reindexes instead of reporting the container as already indexed`() {
        givenProject(folder("/a"))
        indexAndWait()
        assertTrue(indexer.isContainerIndexed(containerId, IndexingContainerType.PROJECT))

        model.dimension = 6
        requestIndex()
        await("second completion") { completedEvents().size == 2 }

        assertEquals(2, folders.created.size)
        assertEquals(IndexStatus.READY, progress().status)
    }

    @Test
    fun `no embedding model configured skips indexing quietly`() {
        givenProject(folder("/a"))
        whenever(appContext.getEmbeddingModel()).thenThrow(EmbeddingModelNotConfiguredException("Ollama"))

        requestIndex()
        verify(appContext, timeout(2_000)).getEmbeddingModel()
        settle()

        assertTrue(lifecycle().isEmpty())
        assertTrue(errorEvents().isEmpty())
        assertTrue(folders.created.isEmpty())
        assertEquals(IndexStatus.NOT_STARTED, progress().status)
    }

    @Test
    fun `an embedding model that cannot be created fails the index with an error event`() {
        givenProject(folder("/a"))
        val failure = IllegalStateException("provider offline")
        whenever(appContext.getEmbeddingModel()).thenThrow(failure)

        requestIndex()
        await("failure") { failedEvents().isNotEmpty() }
        await("error event") { errorEvents().isNotEmpty() }

        val expected = ExceptionHandler.handle(failure, contextId = containerId)
        with(errorEvents().single()) {
            assertEquals(LocalizationManager.getString("error.indexing.failed.title"), title)
            assertEquals(expected, message)
        }
        with(failedEvents().single()) {
            assertEquals(containerId, containerName)
            assertEquals(IndexingContainerType.PROJECT, containerType)
            assertEquals(expected, errorMessage)
        }
        with(progress()) {
            assertEquals(IndexStatus.FAILED, status)
            assertEquals(expected, error)
        }
        assertTrue(folders.created.isEmpty())
    }

    @Test
    fun `an embedding model that does not answer a ping fails the index`() {
        givenProject(folder("/a"))
        model.failure = IllegalStateException("connection refused")

        requestIndex()
        await("failure") { failedEvents().isNotEmpty() }

        assertEquals(ExceptionHandler.handle(IllegalStateException("connection refused"), contextId = containerId), failedEvents().single().errorMessage)
        assertTrue(folders.created.isEmpty())
    }

    @Test
    fun `a model not found message is reported as a missing model`() {
        givenProject(folder("/a"))
        model.failure = IllegalStateException("Model Not Found: nomic-embed")

        requestIndex()
        await("failure") { failedEvents().isNotEmpty() }

        val missing = ModelNotFoundException(
            "Embedding model not found: Model Not Found: nomic-embed",
            IllegalStateException("Model Not Found: nomic-embed"),
        )
        assertEquals(ExceptionHandler.handle(missing, contextId = containerId), failedEvents().single().errorMessage)
    }

    @Test
    fun `a model reported missing by the model type is reported as a missing model`() {
        givenProject(folder("/a"))
        val missing = ModelNotFoundException("nomic-embed is not installed")
        model.failure = missing

        requestIndex()
        await("failure") { failedEvents().isNotEmpty() }

        val expected = ExceptionHandler.handle(
            ModelNotFoundException("Embedding model not found: nomic-embed is not installed", missing),
            contextId = containerId,
        )
        assertEquals(expected, failedEvents().single().errorMessage)
    }
}
