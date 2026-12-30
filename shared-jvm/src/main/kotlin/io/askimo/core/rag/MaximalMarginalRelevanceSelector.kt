/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.rag

import dev.langchain4j.model.embedding.EmbeddingModel
import dev.langchain4j.rag.content.Content
import dev.langchain4j.store.embedding.CosineSimilarity

/**
 * Selects a diverse top-[k] subset of [Content] candidates via Maximal Marginal Relevance,
 * so near-duplicate chunks from the same file (e.g. adjacent sliding-window chunks, or
 * adjacent code declarations after structure-aware chunking) don't crowd out distinct
 * information in the final context budget.
 *
 * Runs as the last step in [HybridContentRetriever], after reranking and before
 * the final result list is returned — it can only reorder/trim [candidates], never add to them.
 *
 * @param embeddingModel Model used to re-embed the query and candidates on the mixed-file slow path.
 * @param lambda Relevance-vs-diversity tradeoff in `[0, 1]`: 1.0 is pure relevance ranking
 *   (no diversity penalty), 0.0 is pure diversity (ignores relevance to the query entirely).
 */
class MaximalMarginalRelevanceSelector(
    private val embeddingModel: EmbeddingModel,
    private val lambda: Double = 0.7,
) {
    /**
     * Returns up to [k] of [candidates], picked greedily by `lambda * relevance - (1 - lambda)
     * * maxSimilarityToAlreadySelected` at each step.
     *
     * Fast path: if every candidate already comes from a distinct `file_path`, there's no
     * near-duplicate risk worth paying for — returns `candidates.take(k)` without ever calling
     * [embeddingModel], since [Content]/`TextSegment` don't carry their retrieval-time vector
     * forward in the current pipeline shape (re-embedding is the only option, so it's only paid
     * for on the mixed-file-origin slow path).
     */
    fun select(query: String, candidates: List<Content>, k: Int): List<Content> {
        if (candidates.size <= k) return candidates

        val filePaths = candidates.map { it.textSegment().metadata().getString("file_path") }
        if (filePaths.distinct().size == candidates.size) return candidates.take(k)

        val queryVec = embeddingModel.embed(query).content()
        val candidateVecs = embeddingModel.embedAll(candidates.map { it.textSegment() }).content()
        val relevance = candidateVecs.map { CosineSimilarity.between(it, queryVec) }

        val selected = mutableListOf<Int>()
        val remaining = candidates.indices.toMutableList()
        while (selected.size < k && remaining.isNotEmpty()) {
            val next = remaining.maxBy { i ->
                val maxSimToSelected = selected.maxOfOrNull { s -> CosineSimilarity.between(candidateVecs[i], candidateVecs[s]) } ?: 0.0
                lambda * relevance[i] - (1 - lambda) * maxSimToSelected
            }
            selected.add(next)
            remaining.remove(next)
        }
        return selected.map { candidates[it] }
    }
}
