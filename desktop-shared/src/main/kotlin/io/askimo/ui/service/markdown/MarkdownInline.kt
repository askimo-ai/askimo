/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.service.markdown

import io.askimo.ui.common.math.LatexMathSymbols

/** An inline run of markdown text. [Text] values are already LaTeX-decoded and unescaped. */
internal sealed interface InlineSpan {
    data class Text(val text: String) : InlineSpan

    data class Bold(val children: List<InlineSpan>) : InlineSpan

    data class Italic(val children: List<InlineSpan>) : InlineSpan

    data class Code(val text: String) : InlineSpan
}

/**
 * Parses inline markdown (bold, italic, code, LaTeX math and backslash escapes) into [InlineSpan]s.
 */
internal object MarkdownInlineParser {
    private val regex = Regex(
        """\*\*(.+?)\*\*|__(.+?)__|""" +
            """\*(?!\*)(.+?)(?<!\*)\*|_(?!_)(.+?)(?<!_)_|""" +
            """`(.+?)`|\$\$(.+?)\$\$|\$([^\$\n]+?)\$|\\\((.+?)\\\)|\\[A-Za-z]+|\\.""",
        setOf(RegexOption.DOT_MATCHES_ALL),
    )

    fun parse(text: String): List<InlineSpan> {
        val spans = mutableListOf<InlineSpan>()

        fun addText(value: String) {
            if (value.isNotEmpty()) spans.add(InlineSpan.Text(LatexMathSymbols.decode(value)))
        }

        var last = 0
        for (match in regex.findAll(text)) {
            if (match.range.first > last) addText(text.substring(last, match.range.first))

            val groups = match.groupValues
            val math = match.groups[6]?.value ?: match.groups[7]?.value ?: match.groups[8]?.value
            when {
                groups[1].isNotEmpty() -> spans.add(InlineSpan.Bold(parse(groups[1])))

                groups[2].isNotEmpty() -> spans.add(InlineSpan.Bold(parse(groups[2])))

                groups[3].isNotEmpty() -> spans.add(InlineSpan.Italic(parse(groups[3])))

                groups[4].isNotEmpty() -> spans.add(InlineSpan.Italic(parse(groups[4])))

                groups[5].isNotEmpty() -> spans.add(InlineSpan.Code(groups[5]))

                math != null -> addText(math)

                match.value.length == 2 && !match.value[1].isLetter() ->
                    spans.add(InlineSpan.Text(match.value.substring(1)))

                else -> addText(match.value)
            }
            last = match.range.last + 1
        }
        if (last < text.length) addText(text.substring(last))
        return spans
    }
}
