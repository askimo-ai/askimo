/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.rag

import dev.langchain4j.community.store.embedding.jvector.JVectorEmbeddingStore
import dev.langchain4j.data.segment.TextSegment
import dev.langchain4j.model.embedding.EmbeddingModel
import dev.langchain4j.rag.content.retriever.ContentRetriever
import dev.langchain4j.rag.content.retriever.EmbeddingStoreContentRetriever
import dev.langchain4j.store.embedding.EmbeddingStore
import io.askimo.core.config.AppConfig
import io.askimo.core.config.RerankerMode
import io.askimo.core.logging.logger
import io.askimo.core.providers.ChatClient
import io.askimo.core.util.AskimoHome
import io.askimo.tools.web.WebSearchDispatcher
import java.nio.file.Path
import java.util.Properties

/**
 * Utility functions for RAG (Retrieval-Augmented Generation) module.
 */
object RagUtils {
    private val log = logger<RagUtils>()

    /**
     * Get the index directory path for a project.
     * Creates the directory if it doesn't exist.
     *
     * @param projectId The project ID
     * @param createIfNotExists Whether to create the directory if it doesn't exist (default: true)
     * @return Path to the project's index directory
     */
    fun getProjectIndexDir(projectId: String, createIfNotExists: Boolean = true): Path {
        val indexDir = AskimoHome.projectsDir().resolve(projectId).resolve("index")

        if (createIfNotExists) {
            indexDir.toFile().mkdirs()
        }

        return indexDir
    }

    fun getProjectJVectorIndexDir(projectId: String): Path = getProjectIndexDir(projectId, true).resolve("jvector")

    fun getProjectLuceneIndexDir(projectId: String): Path = getProjectIndexDir(projectId, true).resolve("lucene")

    /** Tier 1's own JVector store lives in a separate directory from Tier 2's chunk store so the
     *  two (differently-sized) indexes never collide on disk. */
    fun getProjectDocumentSummaryIndexDir(projectId: String): Path = getProjectIndexDir(projectId, true).resolve("jvector-summaries")

    fun getDocumentSummaryStore(projectId: String, embeddingModel: EmbeddingModel): DocumentSummaryStore = DocumentSummaryStoreFactory.create(
        projectId,
        getDimensionForModel(embeddingModel),
        getProjectDocumentSummaryIndexDir(projectId),
    )

    /**
     * Get embedding dimension for the model by testing it with a sample text.
     * Falls back to 384 (common dimension for many models) if detection fails.
     *
     * @param embeddingModel The embedding model to test
     * @return The dimension of the embedding vectors
     */
    fun getDimensionForModel(embeddingModel: EmbeddingModel): Int = try {
        val testSegment = TextSegment.from("test")
        val embedding = embeddingModel.embed(testSegment).content()
        embedding.vector().size
    } catch (e: Exception) {
        log.warn("Failed to detect embedding dimension, using default 384", e)
        384
    }

    fun getEmbeddingStore(projectId: String, embeddingModel: EmbeddingModel): EmbeddingStore<TextSegment> = getEmbeddingStoreWithDimension(projectId, getDimensionForModel(embeddingModel))

    fun getEmbeddingStoreWithDimension(projectId: String, dimension: Int): EmbeddingStore<TextSegment> {
        val jVectorIndexDir = getProjectJVectorIndexDir(projectId)

        return JVectorEmbeddingStore.builder()
            .dimension(dimension)
            .persistencePath(jVectorIndexDir.toString())
            .build()
    }

    /**
     * Read the stored embedding dimension from index.meta for the given project.
     * Returns null if the file does not exist or cannot be read.
     */
    fun getStoredEmbeddingDimension(projectId: String): Int? {
        val metaFile = getProjectIndexDir(projectId, createIfNotExists = false)
            .resolve("index.meta").toFile()
        if (!metaFile.exists()) return null
        return try {
            val props = Properties()
            metaFile.inputStream().use { props.load(it) }
            props.getProperty("embeddingDimension")?.toIntOrNull()
        } catch (e: Exception) {
            log.warn("Failed to read index.meta for project {}", projectId, e)
            null
        }
    }

    /**
     * Read the stored embedding model identity (e.g. `"OPENAI:text-embedding-3-small"`) from
     * index.meta for the given project. Returns null if the file/property does not exist,
     * which is the case for indexes created before this field was introduced.
     *
     * This detects model changes that a dimension-only comparison would miss — e.g. switching
     * between two different models (or providers) that happen to share the same output
     * dimension, which would otherwise silently reuse stale, semantically-incompatible vectors.
     * See [io.askimo.core.context.AppContext.activeEmbeddingModelIdentity].
     */
    fun getStoredEmbeddingModelId(projectId: String): String? {
        val metaFile = getProjectIndexDir(projectId, createIfNotExists = false)
            .resolve("index.meta").toFile()
        if (!metaFile.exists()) return null
        return try {
            val props = Properties()
            metaFile.inputStream().use { props.load(it) }
            props.getProperty("embeddingModelId")
        } catch (e: Exception) {
            log.warn("Failed to read embeddingModelId from index.meta for project {}", projectId, e)
            null
        }
    }

    /**
     * The current chunk/index on-disk format. Bump this whenever a change to chunking,
     * analyzer tokenization, or any other indexing-time transform makes previously-indexed
     * vectors/terms no longer comparable to freshly-indexed ones (e.g. structure-aware
     * chunking, the code-aware Lucene analyzer) — see `rag.md` Cross-Cutting Concern C1.
     *
     * Version history:
     * - 1 (implicit): original char-sliding-window chunking, [StandardAnalyzer].
     * - 2: structure-aware chunking (Markdown/code-aware splitters) + code-aware Lucene analyzer.
     * - 3: heuristic contextual chunk-embedding prefix (`rag.md` Section 2), on by default —
     *   changes every chunk's embedded vector even though stored/cited text is unchanged, so
     *   despite Tier 1 (document summaries) itself being additive and not requiring a bump,
     *   this prefix does.
     */
    const val CURRENT_INDEX_FORMAT_VERSION = 3

    /**
     * Read the stored index format version from index.meta for the given project. Returns
     * `1` (the implicit original format) if the file/property does not exist, which is the
     * case for indexes created before this field was introduced.
     */
    fun getStoredIndexFormatVersion(projectId: String): Int {
        val metaFile = getProjectIndexDir(projectId, createIfNotExists = false)
            .resolve("index.meta").toFile()
        if (!metaFile.exists()) return 1
        return try {
            val props = Properties()
            metaFile.inputStream().use { props.load(it) }
            props.getProperty("indexFormatVersion")?.toIntOrNull() ?: 1
        } catch (e: Exception) {
            log.warn("Failed to read indexFormatVersion from index.meta for project {}", projectId, e)
            1
        }
    }

    /**
     * Persist the current embedding dimension, model identity, and index format version to
     * index.meta for the given project. The model identity is optional (omitted when
     * unavailable, e.g. no active instance) for backward compatibility with the
     * dimension-only mismatch check.
     */
    fun saveEmbeddingMetadata(
        projectId: String,
        dimension: Int,
        modelId: String?,
        indexFormatVersion: Int = CURRENT_INDEX_FORMAT_VERSION,
    ) {
        val metaFile = getProjectIndexDir(projectId, createIfNotExists = true)
            .resolve("index.meta").toFile()
        try {
            val props = Properties()
            props.setProperty("embeddingDimension", dimension.toString())
            modelId?.let { props.setProperty("embeddingModelId", it) }
            props.setProperty("indexFormatVersion", indexFormatVersion.toString())
            metaFile.outputStream().use { props.store(it, "Askimo RAG index metadata") }
        } catch (e: Exception) {
            log.warn("Failed to write index.meta for project {}", projectId, e)
        }
    }

    fun enrichContentRetrieverWithLucene(
        classifierChatClient: ChatClient,
        projectId: String,
        retriever: ContentRetriever,
        knowledgeSourcePaths: List<String> = emptyList(),
        useWebSearch: Boolean = false,
        priorityResolver: KnowledgeSourcePriorityResolver? = null,
        embeddingModel: EmbeddingModel? = null,
        minScoreResolver: KnowledgeSourceMinScoreResolver? = null,
    ): ContentRetriever {
        val ragConfig = AppConfig.rag

        val webRetriever: ContentRetriever? = if (useWebSearch && AppConfig.webSearch.isEnabled) {
            val backend = WebSearchDispatcher.activeBackend(AppConfig.webSearch)
            log.debug("Web search enabled for RAG pipeline using backend: {}", backend.name)
            WebSearchContentRetriever(backend, maxResults = 3)
        } else {
            null
        }

        // Tier 1 (document summary index) — optional, needs embeddingModel to build its own
        // small JVector store. Absent for server-managed collections / callers that don't pass
        // one; HybridContentRetriever treats a null retriever as "feature disabled".
        val documentSummaryRetriever: ContentRetriever? = if (ragConfig.isDocumentSummaryIndexEnabled && embeddingModel != null) {
            try {
                val store = getDocumentSummaryStore(projectId, embeddingModel)
                EmbeddingStoreContentRetriever.builder()
                    .embeddingStore(store.asEmbeddingStore())
                    .embeddingModel(embeddingModel)
                    .maxResults(ragConfig.documentSummaryTopM)
                    .build()
            } catch (e: Exception) {
                log.warn("Failed to build Tier-1 document summary retriever for project {}: {}", projectId, e.message)
                null
            }
        } else {
            null
        }

        val reranker: Reranker = when (ragConfig.reranker) {
            RerankerMode.NONE -> NoOpReranker()
            RerankerMode.LLM -> LLMReranker(classifierChatClient)
        }

        // MMR diversity selection (`rag.md` Section 7) needs an EmbeddingModel to re-embed
        // candidates on its slow path — absent for callers that don't pass one (e.g.
        // server-managed collections), in which case HybridContentRetriever degrades to plain
        // truncation, same as the Tier-1 document-summary retriever above.
        val mmrSelector = embeddingModel?.let { MaximalMarginalRelevanceSelector(it, ragConfig.mmrLambda) }

        return RAGContentProcessor(
            HybridContentRetriever(
                vectorRetriever = retriever,
                keywordRetriever = LuceneKeywordRetriever(projectId),
                maxResults = ragConfig.hybridMaxResults,
                k = ragConfig.rankFusionConstant,
                webRetriever = webRetriever,
                priorityResolver = priorityResolver,
                documentSummaryRetriever = documentSummaryRetriever,
                documentSummaryBoostFactor = ragConfig.documentSummaryBoostFactor,
                shouldInjectDocumentSummaries = ragConfig.shouldInjectDocumentSummaries,
                minScoreResolver = minScoreResolver,
                globalMinScore = ragConfig.vectorSearchMinScore,
                reranker = reranker,
                mmrSelector = mmrSelector,
            ),
            classifierChatClient,
            knowledgeSourcePaths,
        )
    }
}
