/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.rag

import dev.langchain4j.rag.content.Content
import io.askimo.core.chat.domain.KnowledgeSourceConfig
import io.askimo.core.chat.domain.KnowledgeSourcePriority

/**
 * Maps retrieved [Content] back to the knowledge source it was indexed from and returns
 * the weight of that source's [KnowledgeSourceConfig.priority]. Path/URL matching is shared
 * with [KnowledgeSourceMinScoreResolver] via [SourcePathMatcher].
 *
 * @param shouldIgnoreCase Whether paths compare case-insensitively (true on Windows).
 * @param sources Supplies the container's current sources. It's read once per
 *   [snapshot] rather than captured at construction, so a priority change applies to
 *   the next query even though the session's retriever is cached.
 */
class KnowledgeSourcePriorityResolver(
    private val shouldIgnoreCase: Boolean = System.getProperty("os.name").orEmpty().startsWith("Windows", ignoreCase = true),
    private val sources: () -> List<KnowledgeSourceConfig>,
) {

    /** Returns a weight lookup for one query, built from the sources as they are now. */
    fun snapshot(): (Content) -> Double {
        val current = sources()
        if (current.all { it.priority == KnowledgeSourcePriority.NORMAL }) return { NORMAL }

        return SourcePathMatcher.resolve(
            sources = current,
            extract = { it.priority.weight },
            default = NORMAL,
            ignoreCase = shouldIgnoreCase,
        )
    }

    private companion object {
        val NORMAL = KnowledgeSourcePriority.NORMAL.weight
    }
}
