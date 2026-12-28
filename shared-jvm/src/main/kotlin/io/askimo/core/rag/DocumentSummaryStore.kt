/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.rag

import dev.langchain4j.community.store.embedding.jvector.JVectorEmbeddingStore
import dev.langchain4j.data.document.Metadata
import dev.langchain4j.data.segment.TextSegment
import dev.langchain4j.model.embedding.EmbeddingModel
import dev.langchain4j.store.embedding.EmbeddingStore
import io.askimo.core.logging.logger
import io.askimo.core.rag.state.DocumentSummaryRepository
import java.nio.file.Path
import java.security.MessageDigest

/**
 * Tier 1 of a two-tier hybrid retrieval design: one short LLM-written summary per document,
 * embedded into its own small JVector store so a query can first be routed to candidate
 * *documents* before Tier 2's existing per-chunk search runs. Deliberately a thin, separate
 * store rather than a filtered view over the chunk store — keeping ~1 vector/document instead
 * of per-chunk keeps it fast enough to always query first.
 */
class DocumentSummaryStore(
    private val containerId: String,
    private val embeddingStore: EmbeddingStore<TextSegment>,
    private val repository: DocumentSummaryRepository = DocumentSummaryRepository(),
) {
    private val log = logger<DocumentSummaryStore>()

    /** The underlying embedding store, for building a [dev.langchain4j.rag.content.retriever.ContentRetriever] over it. */
    fun asEmbeddingStore(): EmbeddingStore<TextSegment> = embeddingStore

    /**
     * Index (or re-index) [summaryText] for [filePath]. A no-op if the last indexed summary for
     * this file already matches [contentHash] — re-indexing an unchanged file (e.g. a touch with
     * no content change) should not re-embed or cost another vector-store write.
     */
    fun upsert(
        embeddingModel: EmbeddingModel,
        filePath: Path,
        fileName: String,
        summaryText: String,
        contentHash: String,
    ) {
        val normalizedPath = filePath.toAbsolutePath().toString().replace('\\', '/')
        val existing = repository.getSummary(containerId, normalizedPath)
        if (existing?.contentHash == contentHash) {
            log.trace("Document summary for {} unchanged (hash match) — skipping re-embed", fileName)
            return
        }

        if (existing != null) {
            runCatching { embeddingStore.removeAll(listOf(existing.summaryEmbeddingId)) }
                .onFailure { log.warn("Failed to remove stale document summary for {}: {}", fileName, it.message) }
        }

        val segment = TextSegment.from(
            summaryText,
            Metadata(
                mapOf(
                    "file_path" to normalizedPath,
                    "file_name" to fileName,
                    "source_type" to "document_summary",
                    "content_hash" to contentHash,
                ),
            ),
        )
        val embedding = embeddingModel.embed(segment).content()
        val id = embeddingStore.add(embedding, segment)
        repository.saveSummary(containerId, normalizedPath, id, contentHash)
    }

    /** Removes the tracked summary for [filePath], if any (e.g. the file was deleted). */
    fun remove(filePath: Path) {
        val normalizedPath = filePath.toAbsolutePath().toString().replace('\\', '/')
        val existing = repository.getSummary(containerId, normalizedPath) ?: return
        runCatching { embeddingStore.removeAll(listOf(existing.summaryEmbeddingId)) }
            .onFailure { log.warn("Failed to remove summary embedding for $normalizedPath", it) }
        repository.removeSummary(containerId, normalizedPath)
    }

    /** Removes every tracked summary whose file path starts with [dirPrefix] (e.g. a whole
     *  knowledge source being cleared). Mirrors [io.askimo.core.rag.indexing.HybridIndexer.removeDirectoryFromIndex]. */
    fun removeDirectory(dirPrefix: Path) {
        val normalizedPrefix = dirPrefix.toAbsolutePath().toString().replace('\\', '/')
        val summaries = repository.getSummariesUnderPrefix(containerId, normalizedPrefix)
        if (summaries.isEmpty()) return
        runCatching { embeddingStore.removeAll(summaries.map { it.summaryEmbeddingId }) }
            .onFailure { log.warn("Failed to remove summary embeddings under $normalizedPrefix", it) }
        repository.removeByPrefix(containerId, normalizedPrefix)
    }

    companion object {
        /** Stable content hash used to detect unchanged documents (same algorithm as file-hash change detection). */
        fun hashOf(text: String): String = MessageDigest.getInstance("SHA-256")
            .digest(text.toByteArray())
            .toHexString()
    }
}

/** Factory helpers mirroring [RagUtils]'s Tier-2 JVector store construction for Tier 1. */
object DocumentSummaryStoreFactory {
    fun create(containerId: String, dimension: Int, persistencePath: Path): DocumentSummaryStore {
        val store = JVectorEmbeddingStore.builder()
            .dimension(dimension)
            .persistencePath(persistencePath.toString())
            .build()
        return DocumentSummaryStore(containerId, store)
    }
}
