/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.model

import io.askimo.core.search.workspace.TextEdit

internal data class EditorSearchMatch(
    val start: Int,
    val end: Int,
)

internal data class EditorSearchResults(
    val matches: List<EditorSearchMatch>,
    val isCapped: Boolean,
)

internal fun findEditorSearchMatches(
    text: String,
    query: String,
    caseSensitive: Boolean = false,
    limit: Int,
): EditorSearchResults {
    if (query.isEmpty() || limit <= 0) return EditorSearchResults(emptyList(), isCapped = false)

    val matches = mutableListOf<EditorSearchMatch>()
    var index = 0
    while (index <= text.length - query.length) {
        if (text.regionMatches(index, query, 0, query.length, ignoreCase = !caseSensitive)) {
            if (matches.size == limit) return EditorSearchResults(matches, isCapped = true)
            matches += EditorSearchMatch(index, index + query.length)
            index += query.length
        } else {
            index++
        }
    }
    return EditorSearchResults(matches, isCapped = false)
}

/** Edits that replace every occurrence of [query] in [text], with no match limit. */
internal fun editorReplaceAllEdits(
    text: String,
    query: String,
    replacement: String,
    caseSensitive: Boolean,
): List<TextEdit> = findEditorSearchMatches(text, query, caseSensitive, limit = Int.MAX_VALUE)
    .matches
    .map { TextEdit(it.start, it.end, replacement) }
