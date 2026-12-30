/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.rag

import dev.langchain4j.data.segment.TextSegment
import dev.langchain4j.model.embedding.EmbeddingModel
import dev.langchain4j.store.embedding.EmbeddingStore
import io.askimo.core.chat.domain.KnowledgeSourceConfig
import io.askimo.core.rag.container.IndexingContainer
import io.askimo.core.rag.indexing.IndexingCoordinator
import io.askimo.core.rag.state.IndexProgress
import io.askimo.core.rag.state.IndexStatus

/**
 * What a [ContainerIndexer] needs to index one container.
 *
 * @property container The container being indexed.
 * @property knowledgeSources The sources to index; one coordinator is created per source.
 * @property embeddingStore Store that receives the embedded segments for [container].
 * @property embeddingModel Model used to embed the indexed content.
 * @property embeddingModelId The provider-model identity snapshot captured by the caller at the
 *   same time as [embeddingModel]. Passed in rather than re-read from the app context, since
 *   indexing can run long after that snapshot was taken (tasks wait in the FIFO queue) and the
 *   user may have switched providers in the meantime; persisting the wrong identity would make
 *   future mismatch checks silently serve stale, incompatible vectors.
 * @property shouldWatchForChanges When true, starts watching the sources for changes after a successful
 *   index (local folder sources still honor their own `watchForChanges` setting).
 * @property shouldAppendCoordinators When true, merges the new coordinators with existing ones (used
 *   when adding a knowledge source to an already-indexed container). When false, replaces the
 *   container's coordinator list entirely.
 */
internal data class IndexRequest(
    val container: IndexingContainer,
    val knowledgeSources: List<KnowledgeSourceConfig>,
    val embeddingStore: EmbeddingStore<TextSegment>,
    val embeddingModel: EmbeddingModel,
    val embeddingModelId: String?,
    val shouldWatchForChanges: Boolean,
    val shouldAppendCoordinators: Boolean = false,
)

/** Files indexed and skipped across a set of coordinators. */
internal data class IndexTotals(
    val processedFiles: Int,
    val skippedFileNames: List<String>,
) {
    fun toProgress(status: IndexStatus) = IndexProgress(
        status = status,
        processedFiles = processedFiles,
        totalFiles = processedFiles,
        skippedFileNames = skippedFileNames,
    )

    companion object {
        fun of(coordinators: List<IndexingCoordinator<*>>) = IndexTotals(
            processedFiles = coordinators.sumOf { it.progress.value.processedFiles },
            skippedFileNames = coordinators.flatMap { it.progress.value.skippedFileNames },
        )
    }
}

/** The embedding model an index is about to be built with. */
internal data class EmbeddingIdentity(
    val dimension: Int,
    val modelId: String?,
)

/** What `index.meta` recorded about the embedding model and format an index was built with. */
internal data class StoredIndexInfo(
    val dimension: Int?,
    val modelId: String?,
    val formatVersion: Int,
) {
    /**
     * Whether the stored index can no longer be used with [current] and must be rebuilt.
     * Three signals are checked:
     * - dimension: catches any model with a different output vector size;
     * - model identity: catches a different model with the same dimension, which a
     *   dimension-only check would miss and silently reuse incompatible stale vectors. It only
     *   applies when both the stored and the current value are known, since older indexes have
     *   no stored model id and fall back to the dimension check alone;
     * - index format: chunking or analyzer changes make old vectors/terms no longer comparable
     *   to new ones even though the embedding model itself hasn't changed.
     *
     * An index without a stored dimension has nothing recorded to go stale against.
     */
    fun isStaleFor(current: EmbeddingIdentity, currentFormatVersion: Int = RagUtils.CURRENT_INDEX_FORMAT_VERSION): Boolean {
        if (dimension == null) return false

        val isDimensionChanged = dimension != current.dimension
        val isModelChanged = modelId != null && current.modelId != null && modelId != current.modelId
        val isFormatOutdated = formatVersion < currentFormatVersion
        return isDimensionChanged || isModelChanged || isFormatOutdated
    }

    companion object {
        fun read(containerId: String) = StoredIndexInfo(
            dimension = RagUtils.getStoredEmbeddingDimension(containerId),
            modelId = RagUtils.getStoredEmbeddingModelId(containerId),
            formatVersion = RagUtils.getStoredIndexFormatVersion(containerId),
        )
    }
}
