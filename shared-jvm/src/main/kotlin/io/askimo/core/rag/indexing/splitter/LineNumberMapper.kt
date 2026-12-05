/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.rag.indexing.splitter

import io.askimo.core.rag.indexing.TextProcessor.ChunkWithLineNumbers

/**
 * Recovers start/end line numbers for a list of split-segment texts by locating each one
 * back within [fullText] via a cumulative `indexOf` scan.
 *
 * LangChain4j's `DocumentSplitters.recursive(...)` only attaches an `"index"` metadata key
 * (segment position) to the `TextSegment`s it returns, not the original character offset —
 * so this is the only way to recover line numbers from its output.
 */
internal object LineNumberMapper {

    /**
     * @param segmentTexts Segment texts in original order, e.g. from `DocumentSplitter.split(...)`.
     * @param fullText The exact text that was fed to the splitter (so offsets line up).
     * @param baseLine The 1-based line number of [fullText]'s first line within the original file.
     * @param sectionPath Carried onto every resulting chunk unchanged.
     */
    fun map(
        segmentTexts: List<String>,
        fullText: String,
        baseLine: Int,
        sectionPath: String?,
    ): List<ChunkWithLineNumbers> {
        if (segmentTexts.isEmpty()) return emptyList()

        // 0-based line index -> char offset of that line's first character.
        val lineStartOffsets = mutableListOf(0)
        fullText.forEachIndexed { i, c -> if (c == '\n') lineStartOffsets.add(i + 1) }

        fun lineNumberForOffset(offset: Int): Int {
            var lo = 0
            var hi = lineStartOffsets.size - 1
            while (lo < hi) {
                val mid = (lo + hi + 1) / 2
                if (lineStartOffsets[mid] <= offset) lo = mid else hi = mid - 1
            }
            return baseLine + lo
        }

        var searchFrom = 0
        val result = mutableListOf<ChunkWithLineNumbers>()
        for (segmentText in segmentTexts) {
            if (segmentText.isBlank()) continue

            val found = fullText.indexOf(segmentText, searchFrom)
            val startOffset = if (found >= 0) found else fullText.indexOf(segmentText).coerceAtLeast(0)
            val endOffset = (startOffset + segmentText.length - 1)
                .coerceIn(startOffset, (fullText.length - 1).coerceAtLeast(startOffset))

            result += ChunkWithLineNumbers(
                text = segmentText,
                startLine = lineNumberForOffset(startOffset),
                endLine = lineNumberForOffset(endOffset),
                sectionPath = sectionPath,
            )

            if (found >= 0) searchFrom = found + segmentText.length
        }
        return result
    }
}
