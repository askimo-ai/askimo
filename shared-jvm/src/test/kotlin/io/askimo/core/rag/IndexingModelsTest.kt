/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.rag

import io.askimo.core.chat.domain.UrlKnowledgeSourceConfig
import io.askimo.core.rag.container.IndexingContainerType
import io.askimo.core.rag.state.IndexProgress
import io.askimo.core.rag.state.IndexStatus
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

internal class IndexingModelsTest {

    private val currentFormat = 3

    private fun stored(dimension: Int?, modelId: String?, formatVersion: Int = currentFormat) = StoredIndexInfo(dimension, modelId, formatVersion)

    private fun isStale(stored: StoredIndexInfo, dimension: Int, modelId: String?) = stored.isStaleFor(EmbeddingIdentity(dimension, modelId), currentFormat)

    @Test
    fun `an index with nothing recorded is never stale`() {
        assertFalse(isStale(stored(dimension = null, modelId = "a", formatVersion = 0), dimension = 8, modelId = "b"))
    }

    @Test
    fun `an identical index is not stale`() {
        assertFalse(isStale(stored(4, "a"), dimension = 4, modelId = "a"))
    }

    @Test
    fun `a different dimension is stale even when the model id is unknown`() {
        assertTrue(isStale(stored(4, null), dimension = 8, modelId = null))
        assertTrue(isStale(stored(4, "a"), dimension = 8, modelId = "a"))
    }

    @Test
    fun `a different model id with the same dimension is stale`() {
        assertTrue(isStale(stored(4, "a"), dimension = 4, modelId = "b"))
    }

    @Test
    fun `a model id only counts when both the stored and the current one are known`() {
        assertFalse(isStale(stored(4, null), dimension = 4, modelId = "b"))
        assertFalse(isStale(stored(4, "a"), dimension = 4, modelId = null))
    }

    @Test
    fun `an older index format is stale and the current or a newer one is not`() {
        assertTrue(isStale(stored(4, "a", formatVersion = currentFormat - 1), dimension = 4, modelId = "a"))
        assertFalse(isStale(stored(4, "a", formatVersion = currentFormat), dimension = 4, modelId = "a"))
        assertFalse(isStale(stored(4, "a", formatVersion = currentFormat + 1), dimension = 4, modelId = "a"))
    }

    @Test
    fun `the format version defaults to the one the app writes`() {
        val atCurrent = stored(4, "a", formatVersion = RagUtils.CURRENT_INDEX_FORMAT_VERSION)
        val older = stored(4, "a", formatVersion = RagUtils.CURRENT_INDEX_FORMAT_VERSION - 1)

        assertFalse(atCurrent.isStaleFor(EmbeddingIdentity(4, "a")))
        assertTrue(older.isStaleFor(EmbeddingIdentity(4, "a")))
    }

    @Test
    fun `totals add up files and skipped names across coordinators`() {
        val first = coordinator("/a", IndexProgress(status = IndexStatus.READY, processedFiles = 3, skippedFileNames = listOf("x.bin")))
        val second = coordinator("/b", IndexProgress(status = IndexStatus.READY, processedFiles = 4, skippedFileNames = listOf("y.bin", "z.bin")))

        val totals = IndexTotals.of(listOf(first, second))

        assertEquals(7, totals.processedFiles)
        assertEquals(listOf("x.bin", "y.bin", "z.bin"), totals.skippedFileNames)
    }

    @Test
    fun `totals of no coordinators are empty`() {
        val totals = IndexTotals.of(emptyList())

        assertEquals(0, totals.processedFiles)
        assertEquals(emptyList(), totals.skippedFileNames)
    }

    @Test
    fun `totals become a progress whose total equals the processed count`() {
        val progress = IndexTotals(processedFiles = 5, skippedFileNames = listOf("x.bin")).toProgress(IndexStatus.WATCHING)

        assertEquals(IndexStatus.WATCHING, progress.status)
        assertEquals(5, progress.processedFiles)
        assertEquals(5, progress.totalFiles)
        assertEquals(listOf("x.bin"), progress.skippedFileNames)
    }

    @Test
    fun `index durations are bucketed at five and thirty seconds`() {
        assertEquals("<5s", indexDurationBucket(0))
        assertEquals("<5s", indexDurationBucket(4_999))
        assertEquals("5-30s", indexDurationBucket(5_000))
        assertEquals("5-30s", indexDurationBucket(29_999))
        assertEquals(">30s", indexDurationBucket(30_000))
    }

    private fun coordinator(path: String, progress: IndexProgress) = FakeCoordinator(
        knowledgeSourceConfig = UrlKnowledgeSourceConfig(path),
        containerId = "c",
        containerName = "C",
        containerType = IndexingContainerType.PROJECT,
    ).apply { setProgress(progress) }
}
