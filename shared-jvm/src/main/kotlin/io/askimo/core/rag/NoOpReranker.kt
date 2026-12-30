/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.rag

import dev.langchain4j.rag.content.Content

/** Default [Reranker] — reranking is opt-in (`rag.md` Section 6), so this is a pass-through. */
class NoOpReranker : Reranker {
    override suspend fun rerank(query: String, candidates: List<Content>): List<Content> = candidates
}
