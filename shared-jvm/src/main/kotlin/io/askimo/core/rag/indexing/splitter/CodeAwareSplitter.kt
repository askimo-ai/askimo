/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.rag.indexing.splitter

import dev.langchain4j.data.document.Document
import dev.langchain4j.data.document.splitter.DocumentSplitters
import io.askimo.core.rag.indexing.TextProcessor.ChunkWithLineNumbers

/** Below this size, a declaration is coalesced with its neighbor rather than its own chunk. */
private const val MIN_DECLARATION_CHARS = 200

/**
 * Splits source code at declaration boundaries (top-level classes/functions/methods) instead
 * of a blind character window, so a chunk never slices a function in half.
 *
 * Two strategies, chosen by [isIndentationBased]:
 * - Brace-matching (default — Kotlin/Java/TS/JS/Go/C/C++/C#/Rust/PHP/Scala/Swift/Ruby): a
 *   lightweight line-scan that tracks `{`/`}` depth, ignoring braces inside string/char
 *   literals and comments via [CommentStringMasker]. This is intentionally NOT a full parser —
 *   just enough to find top-level (`depth 0 -> 1 -> 0`) declaration boundaries.
 * - Indentation-based (Python, see [ChunkSourceTypeResolver.INDENTATION_BASED_EXT]): a
 *   top-level `def`/`class`/`async def` line starts a declaration that runs until the next
 *   sibling-or-lower-indent top-level line.
 *
 * Each declaration's leading contiguous comment/annotation/signature lines are captured with
 * it (see [extendBackward]), small declarations are coalesced with their neighbor up to the
 * chunk budget, and any declaration still too large for one chunk falls back to LC4J's
 * recursive splitter, exactly as [MarkdownAwareSplitter] does for oversized sections.
 */
class CodeAwareSplitter(
    private val maxCharsPerChunk: Int,
    private val chunkOverlap: Int,
) {

    private data class Block(val startLine: Int, val endLine: Int, val name: String?, val isGap: Boolean)

    fun split(text: String, isIndentationBased: Boolean = false): List<ChunkWithLineNumbers> {
        if (text.isBlank()) return emptyList()
        val lines = text.lines()

        val declarationSpans = if (isIndentationBased) {
            findIndentationDeclarations(lines)
        } else {
            extendBackward(findBraceDeclarations(lines), lines)
        }

        val blocks = (
            declarationSpans.map { Block(it.first, it.last, declarationName(lines, it), isGap = false) } +
                gaps(declarationSpans, lines.size).map { Block(it.first, it.last, null, isGap = true) }
            ).sortedBy { it.startLine }

        return coalesce(blocks, lines).flatMap { chunkBlock(it, lines) }
    }

    // ───────────────────────── brace-matching (curly-brace languages) ─────────────────────────

    /** A per-line string/comment masker so brace counting ignores braces inside them. */
    private class CommentStringMasker {
        private var isInBlockComment = false

        fun mask(line: String): String {
            val sb = StringBuilder(line.length)
            var i = 0
            var isInString = false
            var isInChar = false
            while (i < line.length) {
                val c = line[i]
                // Number of characters consumed at position i.
                i += when {
                    isInBlockComment -> {
                        if (c == '*' && i + 1 < line.length && line[i + 1] == '/') {
                            isInBlockComment = false
                            sb.append("  ")
                            2
                        } else {
                            sb.append(' ')
                            1
                        }
                    }

                    isInString -> {
                        if (c == '\\' && i + 1 < line.length) {
                            sb.append("  ")
                            2
                        } else {
                            if (c == '"') isInString = false
                            sb.append(' ')
                            1
                        }
                    }

                    isInChar -> {
                        if (c == '\\' && i + 1 < line.length) {
                            sb.append("  ")
                            2
                        } else {
                            if (c == '\'') isInChar = false
                            sb.append(' ')
                            1
                        }
                    }

                    c == '/' && i + 1 < line.length && line[i + 1] == '/' -> {
                        repeat(line.length - i) { sb.append(' ') }
                        line.length - i
                    }

                    c == '/' && i + 1 < line.length && line[i + 1] == '*' -> {
                        isInBlockComment = true
                        sb.append("  ")
                        2
                    }

                    c == '"' -> {
                        isInString = true
                        sb.append(' ')
                        1
                    }

                    c == '\'' -> {
                        isInChar = true
                        sb.append(' ')
                        1
                    }

                    else -> {
                        sb.append(c)
                        1
                    }
                }
            }
            return sb.toString()
        }
    }

    /** Finds top-level (`depth 0 -> 1 -> 0`) brace blocks, 1-based inclusive line ranges. */
    private fun findBraceDeclarations(lines: List<String>): List<IntRange> {
        val masker = CommentStringMasker()
        var depth = 0
        var openLine: Int? = null
        val spans = mutableListOf<IntRange>()

        lines.forEachIndexed { idx, raw ->
            val lineNumber = idx + 1
            val masked = masker.mask(raw)
            val opens = masked.count { it == '{' }
            val closes = masked.count { it == '}' }
            val before = depth
            depth = (depth + opens - closes).coerceAtLeast(0)

            if (before == 0 && depth > 0 && openLine == null) {
                openLine = lineNumber
            } else if (before > 0 && depth == 0 && openLine != null) {
                spans += openLine..lineNumber
                openLine = null
            }
        }
        return spans
    }

    /**
     * Extends each span's start upward to include its contiguous preceding non-blank lines
     * (KDoc/Javadoc comments, annotations/decorators, and multi-line signatures that sit above
     * the opening brace), stopping at a blank line or a previous declaration's end.
     */
    private fun extendBackward(spans: List<IntRange>, lines: List<String>): List<IntRange> {
        var consumedUpTo = 0
        val extended = mutableListOf<IntRange>()
        for (span in spans) {
            var start = span.first
            while (start - 1 > consumedUpTo && lines[start - 2].isNotBlank()) {
                start--
            }
            extended += start..span.last
            consumedUpTo = span.last
        }
        return extended
    }

    // ───────────────────────── indentation-based (Python) ─────────────────────────

    /** Finds top-level (column-0) `def`/`class`/`async def` blocks, 1-based inclusive. */
    private fun findIndentationDeclarations(lines: List<String>): List<IntRange> {
        val spans = mutableListOf<IntRange>()
        var i = 0
        while (i < lines.size) {
            val trimmed = lines[i].trimStart()
            val isTopLevel = lines[i].isNotEmpty() && !lines[i][0].isWhitespace()
            if (isTopLevel && (trimmed.startsWith("def ") || trimmed.startsWith("class ") || trimmed.startsWith("async def "))) {
                val start = i + 1
                var j = i + 1
                while (j < lines.size) {
                    val line = lines[j]
                    if (line.isNotBlank() && line[0] != ' ' && line[0] != '\t') break
                    j++
                }
                spans += start..j // j (1-based) = last line still belonging to this declaration
                i = j
            } else {
                i++
            }
        }
        return spans
    }

    // ───────────────────────── shared: naming, gaps, coalescing, final chunking ─────────────────

    private fun declarationName(lines: List<String>, span: IntRange): String? {
        val header = (span.first..span.last).joinToString(" ") { lines[it - 1] }
        Regex("""\b(?:class|interface|object|enum class|trait|struct)\s+([A-Za-z_][A-Za-z0-9_]*)""")
            .find(header)?.let { return it.groupValues[1] }
        Regex("""\b(?:fun|def|function|void|async def)\s+([A-Za-z_][A-Za-z0-9_]*)\s*[(<]""")
            .find(header)?.let { return it.groupValues[1] }
        return Regex("""([A-Za-z_][A-Za-z0-9_]*)\s*\(""").find(header)?.run { groupValues[1] }
    }

    /** Line ranges NOT covered by any declaration span — plain code between/around declarations. */
    private fun gaps(spans: List<IntRange>, totalLines: Int): List<IntRange> {
        val gaps = mutableListOf<IntRange>()
        var cursor = 1
        for (span in spans.sortedBy { it.first }) {
            if (span.first > cursor) gaps += cursor until span.first
            cursor = span.last + 1
        }
        if (cursor <= totalLines) gaps += cursor..totalLines
        return gaps
    }

    /** Merges a block smaller than [MIN_DECLARATION_CHARS] into its next neighbor, budget permitting. */
    private fun coalesce(blocks: List<Block>, lines: List<String>): List<Block> {
        if (blocks.isEmpty()) return blocks
        fun textOf(b: Block) = (b.startLine..b.endLine).joinToString("\n") { lines[it - 1] }

        val result = mutableListOf<Block>()
        var acc = blocks.first()
        for (next in blocks.drop(1)) {
            val accText = textOf(acc)
            val mergedText = (acc.startLine..next.endLine).joinToString("\n") { lines[it - 1] }
            acc = if (accText.length < MIN_DECLARATION_CHARS && mergedText.length <= maxCharsPerChunk) {
                Block(acc.startLine, next.endLine, acc.name ?: next.name, acc.isGap && next.isGap)
            } else {
                result += acc
                next
            }
        }
        result += acc
        return result
    }

    private fun chunkBlock(block: Block, lines: List<String>): List<ChunkWithLineNumbers> {
        val text = (block.startLine..block.endLine).joinToString("\n") { lines[it - 1] }
        if (text.isBlank()) return emptyList()

        if (text.length <= maxCharsPerChunk) {
            return listOf(ChunkWithLineNumbers(text, block.startLine, block.endLine, block.name))
        }

        // Oversized declaration: same recursive fallback as MarkdownAwareSplitter.
        val segments = DocumentSplitters.recursive(maxCharsPerChunk, chunkOverlap)
            .split(Document.from(text))
            .map { it.text() }

        return LineNumberMapper.map(segments, text, block.startLine, block.name)
    }
}
