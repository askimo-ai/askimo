/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.rag

import dev.langchain4j.rag.content.Content
import io.askimo.core.chat.domain.KnowledgeSourceConfig

/**
 * Maps retrieved [Content] back to the knowledge source it was indexed from and returns that
 * source's [KnowledgeSourceConfig.minScoreOverride], or `null` when the source has none (the
 * caller then falls back to the global `RagConfig.vectorSearchMinScore`). Path/URL matching is
 * shared with [KnowledgeSourcePriorityResolver] via [SourcePathMatcher].
 *
 * @param shouldIgnoreCase Whether paths compare case-insensitively (true on Windows).
 * @param sources Supplies the container's current sources, read once per [snapshot] so an
 *   override change applies to the next query even though the session's retriever is cached.
 */
class KnowledgeSourceMinScoreResolver(
    private val shouldIgnoreCase: Boolean = System.getProperty("os.name").orEmpty().startsWith("Windows", ignoreCase = true),
    private val sources: () -> List<KnowledgeSourceConfig>,
) {

    /** Returns a per-source min-score override lookup for one query, or `null` if no source
     *  configures one (letting the caller skip resolution entirely). */
    fun snapshot(): ((Content) -> Double?)? {
        val current = sources()
        if (current.none { it.minScoreOverride != null }) return null

        val resolve = SourcePathMatcher.resolve(
            sources = current,
            extract = { it.minScoreOverride },
            default = null,
            ignoreCase = shouldIgnoreCase,
        )
        return { content -> resolve(content) }
    }
}
