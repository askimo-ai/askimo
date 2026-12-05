/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.rag.indexing.splitter

import dev.langchain4j.data.document.Document
import dev.langchain4j.data.document.splitter.DocumentSplitters
import io.askimo.core.rag.indexing.TextProcessor.ChunkWithLineNumbers

private val HEADING_REGEX = Regex("""^(#{1,6})\s+(.*)$""")

/**
 * Splits Markdown text at heading boundaries first, so a chunk never straddles two unrelated
 * sections, then recursively splits any section too large for a single chunk.
 *
 * Each chunk is tagged with a breadcrumb [ChunkWithLineNumbers.sectionPath] (e.g.
 * `"Installation > Prerequisites"`) built from the heading hierarchy it was extracted from,
 * reused by contextual chunk prefixing.
 */
class MarkdownAwareSplitter(
    private val maxCharsPerChunk: Int,
    private val chunkOverlap: Int,
) {

    private data class Section(
        val headingPath: String?,
        val startLine: Int, // 1-based, inclusive
        val lines: List<String>,
    )

    fun split(text: String): List<ChunkWithLineNumbers> {
        if (text.isBlank()) return emptyList()
        return splitIntoSections(text.lines()).flatMap(::chunkSection)
    }

    /**
     * Groups lines into sections, each starting at a heading line and running until the next
     * heading of equal-or-higher level (i.e. equal-or-lower heading number). Content before the
     * first heading becomes a preamble section with a `null` heading path.
     */
    private fun splitIntoSections(lines: List<String>): List<Section> {
        data class StackEntry(val level: Int, val title: String)

        val headingStack = mutableListOf<StackEntry>()
        val sections = mutableListOf<Section>()
        var currentLines = mutableListOf<String>()
        var currentStartLine = 1
        var currentPath: String? = null

        fun flush() {
            if (currentLines.any { it.isNotBlank() }) {
                sections += Section(currentPath, currentStartLine, currentLines.toList())
            }
            currentLines = mutableListOf()
        }

        lines.forEachIndexed { idx, line ->
            val lineNumber = idx + 1
            val match = HEADING_REGEX.find(line)
            if (match != null) {
                flush()
                val level = match.groupValues[1].length
                val title = match.groupValues[2].trim()
                while (headingStack.isNotEmpty() && headingStack.last().level >= level) {
                    headingStack.removeAt(headingStack.lastIndex)
                }
                headingStack.add(StackEntry(level, title))
                currentPath = headingStack.joinToString(" > ") { it.title }
                currentStartLine = lineNumber
            }
            currentLines.add(line)
        }
        flush()

        return sections
    }

    private fun chunkSection(section: Section): List<ChunkWithLineNumbers> {
        val sectionText = section.lines.joinToString("\n")
        if (sectionText.isBlank()) return emptyList()

        if (sectionText.length <= maxCharsPerChunk) {
            return listOf(
                ChunkWithLineNumbers(
                    text = sectionText,
                    startLine = section.startLine,
                    endLine = section.startLine + section.lines.size - 1,
                    sectionPath = section.headingPath,
                ),
            )
        }

        // Oversized section: delegate to LC4J's recursive splitter (paragraph -> line ->
        // sentence -> word fallback chain) instead of hand-rolling that cascade. Overlap is
        // naturally scoped to THIS section only, since we invoke the splitter per-section.
        val segments = DocumentSplitters.recursive(maxCharsPerChunk, chunkOverlap)
            .split(Document.from(sectionText))
            .map { it.text() }

        return LineNumberMapper.map(segments, sectionText, section.startLine, section.headingPath)
    }
}
