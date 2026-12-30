/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.rag

import dev.langchain4j.rag.content.Content
import io.askimo.core.chat.domain.KnowledgeSourceConfig
import io.askimo.core.chat.domain.UrlKnowledgeSourceConfig
import java.nio.file.Paths

/**
 * Shared "which knowledge source did this [Content] come from" matching logic, used by both
 * [KnowledgeSourcePriorityResolver] (ranking) and [KnowledgeSourceMinScoreResolver] (filtering)
 * so the longest-prefix-match/URL-match rules can never drift between the two.
 *
 * Chunks carry no source id, but every local chunk has an absolute `file_path` and every URL
 * chunk has its `url`, so the owning source can be found at query time: the longest matching
 * folder prefix (on a path boundary), an exact file path, or an exact URL. Live web results and
 * anything unmatched get [default].
 */
object SourcePathMatcher {

    private val shouldIgnoreCaseByDefault = System.getProperty("os.name").orEmpty().startsWith("Windows", ignoreCase = true)

    /**
     * Builds a per-query lookup from [sources] to a value of type [T], extracted from each
     * source via [extract]. Returns [default] for content that matches no source.
     */
    fun <T> resolve(
        sources: List<KnowledgeSourceConfig>,
        extract: (KnowledgeSourceConfig) -> T,
        default: T,
        ignoreCase: Boolean = shouldIgnoreCaseByDefault,
    ): (Content) -> T {
        val urlValues = sources.filterIsInstance<UrlKnowledgeSourceConfig>()
            .associate { it.resourceIdentifier.trim() to extract(it) }
        // Longest first, so a nested folder wins over its parent.
        val pathValues = sources.filterNot { it is UrlKnowledgeSourceConfig }
            .map { normalizePath(it.resourceIdentifier) to extract(it) }
            .sortedByDescending { it.first.length }

        return { content ->
            val metadata = content.textSegment().metadata()
            val url = metadata.getString("url")
            val filePath = metadata.getString("file_path")
            when {
                url != null && url.trim() in urlValues -> urlValues.getValue(url.trim())
                filePath != null -> valueForPath(normalize(filePath), pathValues, ignoreCase) ?: default
                else -> default
            }
        }
    }

    private fun <T> valueForPath(path: String, pathValues: List<Pair<String, T>>, ignoreCase: Boolean): T? = pathValues.firstOrNull { (root, _) ->
        path.equals(root, ignoreCase) || path.startsWith("$root/", ignoreCase)
    }?.second

    /** Mirrors how indexing derives `file_path`: absolute, with forward slashes. */
    private fun normalizePath(resourceIdentifier: String): String = normalize(
        runCatching { Paths.get(resourceIdentifier).toAbsolutePath().toString() }.getOrDefault(resourceIdentifier),
    )

    private fun normalize(path: String): String = path.replace('\\', '/').trimEnd('/')
}
