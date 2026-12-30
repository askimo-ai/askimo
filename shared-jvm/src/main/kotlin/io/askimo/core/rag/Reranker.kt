/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.rag

import dev.langchain4j.rag.content.Content

/**
 * Reorders RRF-fused candidates by actual relevance to the query text (`rag.md` Section 6).
 *
 * RRF fusion only looks at rank position across source lists, never at the candidate's real
 * semantic relevance — two candidates tied in rank across sources can have very different true
 * relevance. A [Reranker] runs as the last step before [HybridContentRetriever] truncates to
 * `maxResults`, so it can only reorder the fused list, never add to or remove from it.
 */
interface Reranker {
    /** Returns [candidates] reordered by relevance to [query] — same elements, no additions or
     *  removals (implementations that can't produce a full/valid ordering must fail open by
     *  returning [candidates] unchanged rather than dropping any). */
    suspend fun rerank(query: String, candidates: List<Content>): List<Content>
}
