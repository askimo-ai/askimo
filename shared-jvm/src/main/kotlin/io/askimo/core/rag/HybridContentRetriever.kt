/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.rag

import dev.langchain4j.rag.content.Content
import dev.langchain4j.rag.content.ContentMetadata
import dev.langchain4j.rag.content.retriever.ContentRetriever
import dev.langchain4j.rag.query.Query
import io.askimo.core.config.AppConfig
import io.askimo.core.logging.logger
import kotlinx.coroutines.runBlocking

/**
 * Hybrid content retriever that combines multiple retrieval strategies.
 * Uses Reciprocal Rank Fusion (RRF) to merge results from:
 * - Vector similarity search (semantic)
 * - Keyword search (BM25/Lucene)
 * - Live web search (optional, enabled per-session via the UI chip)
 *
 * RRF Formula: score(doc) = Σ 1 / (k + rank_i)
 * where k=60 (standard constant) and rank_i is the rank from retriever i
 *
 * The fused score is then multiplied by the priority of the knowledge source the content
 * came from (see [KnowledgeSourcePriorityResolver]), so users can favour some reference
 * materials over others. With every source at the default priority the ranking is
 * unchanged.
 *
 * This approach gives better results than pure vector search by:
 * - Catching exact keyword matches
 * - Leveraging semantic understanding
 * - Being robust to individual retriever failures
 *
 * @param vectorRetriever The vector-based semantic search retriever
 * @param keywordRetriever The keyword-based (BM25/Lucene) retriever
 * @param maxResults Maximum number of final results to return after fusion
 * @param k RRF constant for rank fusion (configured via AppConfig.rag.rankFusionConstant)
 * @param webRetriever Optional live web search retriever (null = disabled)
 * @param priorityResolver Resolves each result's source priority (null = all default)
 * @param documentSummaryRetriever Optional Tier-1 document-summary retriever. When present, its
 *   hits are used two ways: (1) chunks whose `file_path` matches a
 *   returned summary get [documentSummaryBoostFactor] folded into their fused score — a boost,
 *   never a filter, so documents outside the Tier-1 top-M can still surface via a direct chunk
 *   match; (2) if [shouldInjectDocumentSummaries] is true, the top summaries are also appended to the
 *   final result list as extra `Content` (tagged `source_type = "document_summary"`).
 * @param documentSummaryBoostFactor Multiplier applied to a chunk's priority when its document
 *   is a Tier-1 candidate (1.0 = no boost).
 * @param shouldInjectDocumentSummaries Whether to also surface raw Tier-1 summaries as extra context.
 * @param minScoreResolver Resolves each result's per-source min-score override, or `null` for a
 *   source with none, in which case [globalMinScore] applies. Only
 *   ever filters the vector-search leg — [relevanceScoreOf] returns `null` for keyword/web
 *   results (no comparable 0-1 score), so they're never score-filtered, only priority-ranked.
 * @param globalMinScore Default relevance cutoff used when [minScoreResolver] is null or
 *   resolves to null for a given result (mirrors `RagConfig.vectorSearchMinScore`). Note the
 *   vector-leg retriever passed in as [vectorRetriever] must NOT already apply the strictest
 *   per-source cutoff itself — it should use the *loosest* configured threshold (or none) so
 *   a source configured to be more lenient than the global default still reaches this filter.
 * @param reranker Reorders the fused/prioritized candidate list by actual relevance to the
 *   query text before the final `.take(maxResults)` truncation. Defaults
 *   to [NoOpReranker] (pass-through) — reranking is opt-in via `AppConfig.rag.reranker`.
 * @param mmrSelector MMR-based diversity selector, applied as the very
 *   last step, after reranking. `null` disables diversity selection entirely (e.g. no
 *   `EmbeddingModel` available, mirroring how [documentSummaryRetriever] degrades), in which
 *   case the reranked list is simply truncated to [maxResults].
 */
class HybridContentRetriever(
    private val vectorRetriever: ContentRetriever,
    private val keywordRetriever: ContentRetriever,
    private val maxResults: Int,
    private val k: Int,
    private val webRetriever: ContentRetriever? = null,
    private val priorityResolver: KnowledgeSourcePriorityResolver? = null,
    private val documentSummaryRetriever: ContentRetriever? = null,
    private val documentSummaryBoostFactor: Double = 1.0,
    private val shouldInjectDocumentSummaries: Boolean = false,
    private val minScoreResolver: KnowledgeSourceMinScoreResolver? = null,
    private val globalMinScore: Double? = null,
    private val reranker: Reranker = NoOpReranker(),
    private val mmrSelector: MaximalMarginalRelevanceSelector? = null,
) : ContentRetriever {

    private val log = logger<HybridContentRetriever>()

    companion object {
        /** Cap on raw Tier-1 summaries appended as extra context — these are whole-document
         *  overviews, so even 1-2 add meaningful prompt bulk. */
        private const val MAX_INJECTED_SUMMARIES = 2

        /**
         * Reads the relevance score `EmbeddingStoreContentRetriever` attaches natively to every
         * `Content` it returns. Returns `null` for keyword/BM25 and
         * web results, which carry no [ContentMetadata.SCORE] entry — a BM25 score isn't on a
         * comparable 0-1 scale with cosine similarity, so it's never compared against a
         * min-score threshold.
         */
        fun relevanceScoreOf(content: Content): Double? = content.metadata()[ContentMetadata.SCORE] as? Double
    }

    /** Runs [retriever] against [query], logging and swallowing any failure as an empty result
     *  (keeps one failed leg/variant from sinking the whole fused retrieval). */
    private fun safeRetrieve(retriever: ContentRetriever, query: Query, label: String): List<Content> = try {
        retriever.retrieve(query)
    } catch (e: Exception) {
        log.warn("$label retrieval failed: ${e.message ?: e.javaClass.simpleName}")
        emptyList()
    }

    /** Top Tier-1 candidates for a query, or empty if the feature is disabled/fails. Reused for
     *  both the chunk-priority boost and (optionally) raw-summary injection below. */
    private fun documentSummaryResults(query: Query): List<Content> = documentSummaryRetriever?.let {
        safeRetrieve(it, query, "Document summary")
    }.orEmpty()

    /**
     * Applies the per-source (or global) min-score cutoff to [results] — a no-op unless a
     * [ContentMetadata.SCORE] is present (keyword/web results, with no comparable 0-1 score,
     * always pass through unfiltered).
     */
    private fun applyMinScore(results: List<Content>, resolveMinScore: ((Content) -> Double?)?): List<Content> {
        if (resolveMinScore == null && globalMinScore == null) return results
        return results.filter { content ->
            val score = relevanceScoreOf(content)
            if (score == null) {
                true
            } else {
                val threshold = resolveMinScore?.invoke(content) ?: globalMinScore
                threshold == null || score >= threshold
            }
        }
    }

    override fun retrieve(query: Query): List<Content> = retrieveMulti(listOf(query))

    /**
     * Fuses results for one or more query [queries] (query rewriting &
     * expansion). [queries] is `[originalQuery]` for a plain [retrieve] call, or
     * `[originalQuery] + variants` when [RAGContentProcessor] expands the query via the intent
     * classifier's PARAPHRASE/DOC_STYLE rewrites.
     *
     * - Keyword (BM25/Lucene) and web legs are only ever queried with `queries.first()` (the
     *   original query) — expansions mainly help semantic/vector recall, and re-running
     *   BM25/web search per variant multiplies cost for comparatively little gain. A DOC_STYLE
     *   rewrite in particular would be a poor BM25 query, since it deliberately drops the user's
     *   literal wording.
     * - The vector leg and the Tier-1 document-summary leg are queried once per variant; results
     *   are concatenated before fusion/dedup — duplicate segments across variants are naturally
     *   merged by [reciprocalRankFusion]'s key-based dedup on segment text.
     */
    fun retrieveMulti(queries: List<Query>): List<Content> {
        require(queries.isNotEmpty()) { "retrieveMulti requires at least one query" }
        val primary = queries.first()
        log.debug("Hybrid retrieval for query: ${primary.text()}" + if (queries.size > 1) " (+${queries.size - 1} expansion variant(s))" else "")

        val rawVectorResults = queries.flatMap { safeRetrieve(vectorRetriever, it, "Vector") }
            // Multiple query variants can easily surface the same chunk — dedup by segment text
            // before anything downstream. For 2+ sources this is otherwise handled naturally by
            // reciprocalRankFusion's key-based dedup, but the "only one source has results"
            // shortcuts below return a single leg's results as-is, so a single-leg (vector-only)
            // result list must already be duplicate-free, which a single (unexpanded) query
            // always was but multiple variants of the same query are not.
            .distinctBy { it.textSegment().text() }
        val keywordResults = safeRetrieve(keywordRetriever, primary, "Keyword")
        val webResults = webRetriever?.let { safeRetrieve(it, primary, "Web") }.orEmpty()

        // Per-source (or global) min-score cutoff — applied here rather than upstream in
        // vectorRetriever itself so a source configured more leniently than the global default
        // still gets a chance to pass (see HybridContentRetriever's class doc).
        val vectorResults = applyMinScore(rawVectorResults, minScoreResolver?.snapshot())

        log.debug("Vector retrieval: ${vectorResults.size} results (${rawVectorResults.size} before min-score filter)")
        log.debug("Keyword retrieval: ${keywordResults.size} results")
        log.debug("Web retrieval: ${webResults.size} results")

        // If all retrievers fail, return empty
        if (vectorResults.isEmpty() && keywordResults.isEmpty() && webResults.isEmpty()) {
            log.warn("All retrievers returned no results")
            return emptyList()
        }

        // Tier-1 summaries are also queried once per variant, then deduped by segment text —
        // multiple variants can easily surface the same document's summary.
        val summaryResults = queries.flatMap { documentSummaryResults(it) }
            .distinctBy { it.textSegment().text() }
        val boostedFilePaths = summaryResults.mapNotNullTo(mutableSetOf()) { it.textSegment().metadata().getString("file_path") }

        val basePriorityOf: (Content) -> Double = priorityResolver?.snapshot() ?: { 1.0 }
        val priorityOf: (Content) -> Double = if (boostedFilePaths.isEmpty()) {
            basePriorityOf
        } else {
            { content ->
                val boost = if (content.textSegment().metadata().getString("file_path") in boostedFilePaths) documentSummaryBoostFactor else 1.0
                basePriorityOf(content) * boost
            }
        }

        val ranked = when {
            // If only one source has results, return it directly
            vectorResults.isEmpty() && keywordResults.isEmpty() -> {
                log.debug("Using only web results (local retrievers returned nothing)")
                prioritize(webResults, priorityOf)
            }

            vectorResults.isEmpty() && webResults.isEmpty() -> {
                log.debug("Using only keyword results (vector/web retrieval failed)")
                prioritize(keywordResults, priorityOf)
            }

            keywordResults.isEmpty() && webResults.isEmpty() -> {
                log.debug("Using only vector results (keyword/web retrieval failed)")
                prioritize(vectorResults, priorityOf)
            }

            else -> {
                // Merge using Reciprocal Rank Fusion across all available sources
                val merged = reciprocalRankFusion(vectorResults, keywordResults, webResults, priorityOf)
                log.debug(
                    "Hybrid retrieval merged ${vectorResults.size} vector + ${keywordResults.size} keyword" +
                        (if (webResults.isNotEmpty()) " + ${webResults.size} web" else "") +
                        " → ${merged.size} results",
                )
                merged
            }
        }

        // Reranking runs last, before truncation, so it sees the full fused
        // candidate set rather than just the top `maxResults` — a no-op with the default
        // NoOpReranker. Blocking wait is required: ContentRetriever.retrieve is synchronous.
        val rerankedResults = runBlocking { reranker.rerank(primary.text(), ranked) }

        // MMR diversity selection runs after reranking, as the very last
        // step — trims the reranked list down to `maxResults` while preferring a diverse set of
        // chunks over near-duplicates from the same file. `mmrSelector == null` (no embedding
        // model available) or the feature flag being off both degrade to plain truncation.
        val chunkResults = if (mmrSelector != null && AppConfig.rag.isDiversitySelectionEnabled) {
            mmrSelector.select(primary.text(), rerankedResults, maxResults)
        } else {
            rerankedResults.take(maxResults)
        }

        if (!shouldInjectDocumentSummaries || summaryResults.isEmpty()) return chunkResults

        // Append the top couple of raw Tier-1 summaries as extra context, deduplicated against
        // anything already surfaced as a chunk (e.g. a very short file whose single chunk IS
        // effectively its summary).
        val existingTexts = chunkResults.mapTo(mutableSetOf()) { it.textSegment().text() }
        val extraSummaries = summaryResults
            .filter { it.textSegment().text() !in existingTexts }
            .take(MAX_INJECTED_SUMMARIES)

        return if (extraSummaries.isEmpty()) chunkResults else chunkResults + extraSummaries
    }

    /**
     * Reciprocal Rank Fusion (RRF) algorithm.
     * Combines ranked lists by assigning scores based on rank position.
     *
     * For each document:
     *   RRF_score = Σ 1 / (k + rank_in_list_i)
     *
     * Documents are then sorted by RRF score multiplied by their source priority
     * (higher is better).
     */
    private fun reciprocalRankFusion(
        vectorResults: List<Content>,
        keywordResults: List<Content>,
        webResults: List<Content> = emptyList(),
        priorityOf: (Content) -> Double = { 1.0 },
    ): List<Content> {
        // Map content to unique key for deduplication
        // Using text segment content as key (assumes same content = same document)
        val contentMap = mutableMapOf<String, Content>()
        val scoreMap = mutableMapOf<String, Double>()

        fun processResults(results: List<Content>) {
            results.forEachIndexed { index, content ->
                val key = content.textSegment().text()
                val rank = index + 1
                val score = 1.0 / (k + rank)
                if (key !in contentMap) contentMap[key] = content
                scoreMap[key] = scoreMap.getOrDefault(key, 0.0) + score
            }
        }

        processResults(vectorResults)
        processResults(keywordResults)
        processResults(webResults)

        // Sort by priority-weighted RRF score (descending)
        val sortedKeys = scoreMap.entries
            .sortedByDescending { it.value * priorityOf(contentMap.getValue(it.key)) }
            .map { it.key }

        val totalInput = vectorResults.size + keywordResults.size + webResults.size
        log.debug("RRF fusion: ${contentMap.size} unique documents from $totalInput total results")

        return sortedKeys.mapNotNull { contentMap[it] }
    }

    /**
     * Applies source priority to a single retriever's list, using the same
     * `priority / (k + rank)` score as [reciprocalRankFusion]. A stable sort, so a list
     * whose results all share one priority keeps its original order.
     */
    private fun prioritize(results: List<Content>, priorityOf: (Content) -> Double): List<Content> = results
        .withIndex()
        .sortedByDescending { (index, content) -> priorityOf(content) / (k + index + 1) }
        .map { it.value }
}
