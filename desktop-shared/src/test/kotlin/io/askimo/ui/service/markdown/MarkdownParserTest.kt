/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.service.markdown

import kotlin.test.Test
import kotlin.test.assertEquals

class MarkdownParserTest {
    @Test
    fun `parses block types`() {
        val blocks = MarkdownBlockParser.parse(
            """
            # Title
            ###### Tiny
            ---
            - a
              * nested
            1. first
            2) second
            > quoted
            plain

            | A | B |
            |---|---|
            | 1 | 2 |
            ```kotlin
            val x = 1
            ```
            """.trimIndent(),
        )

        assertEquals(
            listOf(
                MarkdownBlock.Heading(1, "Title"),
                MarkdownBlock.Heading(6, "Tiny"),
                MarkdownBlock.Rule,
                MarkdownBlock.Bullet("a", 0),
                MarkdownBlock.Bullet("nested", 1),
                MarkdownBlock.Numbered("1", "first", 0),
                MarkdownBlock.Numbered("2", "second", 0),
                MarkdownBlock.Quote("quoted"),
                MarkdownBlock.Paragraph("plain"),
                MarkdownBlock.Blank,
                MarkdownBlock.Table(listOf("A", "B"), listOf(listOf("1", "2"))),
                MarkdownBlock.Code("kotlin", "val x = 1"),
            ),
            blocks,
        )
    }

    @Test
    fun `keeps content of an unclosed code fence`() {
        assertEquals(
            listOf(MarkdownBlock.Code("", "a\nb")),
            MarkdownBlockParser.parse("```\na\nb"),
        )
    }

    @Test
    fun `bold text is not mistaken for a bullet or rule`() {
        assertEquals(
            listOf(MarkdownBlock.Paragraph("**bold** text")),
            MarkdownBlockParser.parse("**bold** text"),
        )
    }

    @Test
    fun `parses inline styles, math and escapes`() {
        val spans = MarkdownInlineParser.parse("""a **b _c_** `d` $\rightarrow$ \* \foo""")

        assertEquals(
            listOf(
                InlineSpan.Text("a "),
                InlineSpan.Bold(listOf(InlineSpan.Text("b "), InlineSpan.Italic(listOf(InlineSpan.Text("c"))))),
                InlineSpan.Text(" "),
                InlineSpan.Code("d"),
                InlineSpan.Text(" "),
                InlineSpan.Text("→"),
                InlineSpan.Text(" "),
                InlineSpan.Text("*"),
                InlineSpan.Text(" "),
                InlineSpan.Text("\\foo"),
            ),
            spans,
        )
    }
}
