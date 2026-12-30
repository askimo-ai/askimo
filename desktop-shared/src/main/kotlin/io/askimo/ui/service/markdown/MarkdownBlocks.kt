/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.service.markdown

/** A block-level element of a markdown document, shared by the PDF and Word exporters. */
internal sealed interface MarkdownBlock {
    data class Heading(val level: Int, val text: String) : MarkdownBlock

    data object Rule : MarkdownBlock

    data class Bullet(val text: String, val level: Int) : MarkdownBlock

    data class Numbered(val number: String, val text: String, val level: Int) : MarkdownBlock

    data class Quote(val text: String) : MarkdownBlock

    data class Code(val language: String, val content: String) : MarkdownBlock

    data class Table(val header: List<String>, val rows: List<List<String>>) : MarkdownBlock

    data object Blank : MarkdownBlock

    data class Paragraph(val text: String) : MarkdownBlock
}

/** Line-based markdown block parser. Inline syntax is left untouched; see [MarkdownInlineParser]. */
internal object MarkdownBlockParser {
    private val headingRegex = Regex("^(#{1,6}) (.*)$")
    private val ruleRegex = Regex("^\\s{0,3}([-*_])(\\s*\\1){2,}\\s*$")
    private val bulletRegex = Regex("^(\\s*)[-*+] (.*)$")
    private val numberedRegex = Regex("^(\\s*)(\\d+)[.)] (.*)$")
    private val quoteRegex = Regex("^\\s*>\\s?(.*)$")
    private val separatorCharsRegex = Regex("[|:\\-\\s]+")

    fun parse(markdown: String): List<MarkdownBlock> {
        val lines = markdown.lines()
        val blocks = mutableListOf<MarkdownBlock>()
        var i = 0
        while (i < lines.size) {
            val line = lines[i]

            if (line.trimStart().startsWith("```")) {
                val language = line.trimStart().removePrefix("```").trim()
                val content = StringBuilder()
                i++
                while (i < lines.size && !lines[i].trimStart().startsWith("```")) {
                    content.appendLine(lines[i])
                    i++
                }
                blocks.add(MarkdownBlock.Code(language, content.toString().trimEnd()))
                i++ // skip the closing fence (or step past the end when it is missing)
                continue
            }

            if (isTableRow(line) && i + 1 < lines.size && isSeparatorRow(lines[i + 1])) {
                val tableLines = mutableListOf<String>()
                var j = i
                while (j < lines.size && isTableRow(lines[j])) {
                    tableLines.add(lines[j])
                    j++
                }
                blocks.add(
                    MarkdownBlock.Table(
                        header = parseTableRow(tableLines[0]),
                        rows = tableLines.drop(2).map { parseTableRow(it) },
                    ),
                )
                i = j
                continue
            }

            blocks.add(parseLine(line))
            i++
        }
        return blocks
    }

    private fun parseLine(line: String): MarkdownBlock {
        headingRegex.matchEntire(line)?.let {
            return MarkdownBlock.Heading(it.groupValues[1].length, it.groupValues[2])
        }
        if (ruleRegex.matches(line)) return MarkdownBlock.Rule
        bulletRegex.matchEntire(line)?.let {
            return MarkdownBlock.Bullet(it.groupValues[2], indentLevel(it.groupValues[1]))
        }
        numberedRegex.matchEntire(line)?.let {
            return MarkdownBlock.Numbered(it.groupValues[2], it.groupValues[3], indentLevel(it.groupValues[1]))
        }
        quoteRegex.matchEntire(line)?.let { return MarkdownBlock.Quote(it.groupValues[1]) }
        if (line.isBlank()) return MarkdownBlock.Blank
        return MarkdownBlock.Paragraph(line)
    }

    private fun indentLevel(leadingWhitespace: String): Int = leadingWhitespace.replace("\t", "    ").length / 2

    private fun isTableRow(line: String) = line.trim().let { it.startsWith("|") && it.length > 1 }

    private fun isSeparatorRow(line: String): Boolean {
        val t = line.trim()
        return t.startsWith("|") && t.matches(separatorCharsRegex) && t.contains('-')
    }

    private fun parseTableRow(line: String) = line.trim().removePrefix("|").removeSuffix("|").split("|").map { it.trim() }
}
