/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.common.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.BaselineShift
import androidx.compose.ui.text.style.TextDecoration
import io.askimo.ui.common.theme.AppTextStyles
import org.commonmark.node.BlockQuote
import org.commonmark.node.FencedCodeBlock
import org.commonmark.node.Paragraph
import org.commonmark.parser.Parser
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue
import org.commonmark.node.Text as MarkdownText

class MarkdownInlineContentTest {
    private val linkColor = Color(0xFF0000FF)
    private val codeBackground = Color(0xFFFFFF00)
    private val mathBackground = Color(0xFF00FF00)
    private val codeFont = FontFamily.Monospace

    private fun render(markdown: String, onLinkClick: ((String) -> Unit)? = null): AnnotatedString {
        val document = Parser.builder().build().parse(markdown)
        return buildInlineContent(document.firstChild, codeBackground, linkColor, codeFont, mathBackground, onLinkClick)
    }

    /** Renders [literal] as one text node, bypassing the markdown parser (which would strip `\(` and `\[` escapes). */
    private fun renderLiteral(literal: String): AnnotatedString {
        val paragraph = Paragraph().apply { appendChild(MarkdownText(literal)) }
        return buildInlineContent(paragraph, codeBackground, linkColor, codeFont, mathBackground)
    }

    private fun AnnotatedString.stylesOver(fragment: String): List<SpanStyle> {
        val start = text.indexOf(fragment)
        check(start >= 0) { "'$fragment' not found in '$text'" }
        return spanStyles.filter { it.start <= start && it.end >= start + fragment.length }.map { it.item }
    }

    private fun AnnotatedString.mathSpans(): List<AnnotatedString.Range<SpanStyle>> = spanStyles.filter { it.item.background == mathBackground }

    private fun AnnotatedString.linkAt(fragment: String): LinkAnnotation {
        val start = text.indexOf(fragment)
        check(start >= 0) { "'$fragment' not found in '$text'" }
        return getLinkAnnotations(start, start + fragment.length).single().item
    }

    @Test
    fun `plain text is passed through unchanged`() {
        val result = render("Hello world")

        assertEquals("Hello world", result.text)
        assertTrue(result.spanStyles.isEmpty())
    }

    @Test
    fun `strong text is bold and emphasis is italic`() {
        val result = render("a **bold** b *slanted* c")

        assertEquals("a bold b slanted c", result.text)
        assertEquals(FontWeight.Bold, result.stylesOver("bold").single().fontWeight)
        assertEquals(FontStyle.Italic, result.stylesOver("slanted").single().fontStyle)
        assertTrue(result.stylesOver("a ").isEmpty())
    }

    @Test
    fun `nested emphasis combines both styles`() {
        val result = render("**bold and *both***")

        val styles = result.stylesOver("both")
        assertTrue(styles.any { it.fontWeight == FontWeight.Bold })
        assertTrue(styles.any { it.fontStyle == FontStyle.Italic })
        assertTrue(result.stylesOver("bold and ").none { it.fontStyle == FontStyle.Italic })
    }

    @Test
    fun `inline code is padded and uses the code font and background`() {
        val result = render("run `ls -la` now")

        assertEquals("run  ls -la  now", result.text)
        val style = result.stylesOver(" ls -la ").single()
        assertEquals(codeFont, style.fontFamily)
        assertEquals(codeBackground, style.background)
    }

    @Test
    fun `fenced code in an inline context renders like inline code`() {
        val paragraph = Paragraph().apply {
            appendChild(FencedCodeBlock().apply { literal = "x = 1" })
        }

        val result = buildInlineContent(paragraph, codeBackground, linkColor, codeFont, mathBackground)

        assertEquals(" x = 1 ", result.text)
        assertEquals(codeFont, result.spanStyles.single().item.fontFamily)
    }

    @Test
    fun `a link becomes a styled url annotation`() {
        val result = render("see [the docs](https://example.com/docs) here")

        assertEquals("see the docs here", result.text)
        val link = assertIs<LinkAnnotation.Url>(result.linkAt("the docs"))
        assertEquals("https://example.com/docs", link.url)
        assertEquals(linkColor, link.styles?.style?.color)
        val style = result.stylesOver("the docs").single { it.color == linkColor }
        assertEquals(TextDecoration.Underline, style.textDecoration)
    }

    @Test
    fun `a link keeps the styling of its label`() {
        val result = render("[`code`](https://example.com)")

        assertEquals(" code ", result.text)
        assertIs<LinkAnnotation.Url>(result.linkAt("code"))
        val styles = result.stylesOver(" code ")
        assertTrue(styles.any { it.fontFamily == codeFont && it.background == codeBackground })
        assertTrue(styles.any { it.color == linkColor && it.textDecoration == TextDecoration.Underline })
    }

    @Test
    fun `a link without a label shows its destination`() {
        val result = render("[](https://example.com/empty)")

        assertEquals("https://example.com/empty", result.text)
        assertIs<LinkAnnotation.Url>(result.linkAt("example"))
    }

    @Test
    fun `file links are routed to the click handler when one is provided`() {
        val clicked = mutableListOf<String>()

        val result = render("[notes](file:///tmp/notes.md)") { clicked += it }

        val link = assertIs<LinkAnnotation.Clickable>(result.linkAt("notes"))
        assertEquals("file:///tmp/notes.md", link.tag)
        link.linkInteractionListener?.onClick(link)
        assertEquals(listOf("file:///tmp/notes.md"), clicked)
    }

    @Test
    fun `local paths are routed to the handler only for local file handlers`() {
        val clicked = mutableListOf<String>()
        val localHandler = LocalFileLinkClickHandler { clicked += it }

        val intercepted = render("[a](docs/a.md)", localHandler)
        val plain = render("[a](docs/a.md)") { clicked += it }

        assertIs<LinkAnnotation.Clickable>(intercepted.linkAt("a"))
        assertIs<LinkAnnotation.Url>(plain.linkAt("a"))
    }

    @Test
    fun `web links stay url annotations even with a click handler`() {
        val result = render("[web](https://example.com)") {}

        assertIs<LinkAnnotation.Url>(result.linkAt("web"))
    }

    @Test
    fun `an inline image becomes a link showing its alt text`() {
        val result = render("before ![diagram](https://example.com/d.png) after")

        assertEquals("before diagram after", result.text)
        val link = assertIs<LinkAnnotation.Url>(result.linkAt("diagram"))
        assertEquals("https://example.com/d.png", link.url)
        assertEquals(linkColor, link.styles?.style?.color)
    }

    @Test
    fun `an inline image without alt text shows its destination`() {
        val result = render("x ![](https://example.com/d.png)")

        assertEquals("x https://example.com/d.png", result.text)
    }

    @Test
    fun `soft line breaks become spaces`() {
        assertEquals("a b", render("a\nb").text)
    }

    @Test
    fun `hard line breaks remain newlines`() {
        assertEquals("a\nb", render("a  \nb").text)
        assertEquals("a\nb", render("a\\\nb").text)
    }

    @Test
    fun `inline html is rendered through the html inline pipeline`() {
        val result = render("line<br>break")

        assertEquals("line\nbreak", result.text)
    }

    @Test
    fun `unknown inline containers render their children`() {
        val paragraph = Paragraph().apply {
            appendChild(BlockQuote().apply { appendChild(Paragraph().apply { appendChild(MarkdownText("nested")) }) })
        }

        val result = buildInlineContent(paragraph, codeBackground, linkColor, codeFont, mathBackground)

        assertEquals("nested", result.text)
    }

    @Test
    fun `a nested paragraph renders its children`() {
        val outer = Paragraph().apply { appendChild(Paragraph().apply { appendChild(MarkdownText("inner")) }) }

        assertEquals("inner", buildInlineContent(outer, codeBackground, linkColor, codeFont, mathBackground).text)
    }

    @Test
    fun `display math in escaped brackets is rendered as styled math`() {
        val result = renderLiteral("Energy \\[ E = mc^2 \\] done")

        assertEquals("Energy  E = mc2  done", result.text)
        val math = result.mathSpans().single()
        assertEquals(" E = mc2 ", result.text.substring(math.start, math.end))
        assertEquals(AppTextStyles.mathFontFamily, math.item.fontFamily)
        assertEquals(FontStyle.Italic, math.item.fontStyle)
    }

    @Test
    fun `superscripts and subscripts in math are shifted and shrunk`() {
        val result = renderLiteral("\\[ x^2 + y_n \\]")

        assertEquals(" x2 + yn ", result.text)
        val superscript = result.spanStyles.single { it.item.baselineShift == BaselineShift(0.5f) }
        val subscript = result.spanStyles.single { it.item.baselineShift == BaselineShift(-0.3f) }
        assertEquals("2", result.text.substring(superscript.start, superscript.end))
        assertEquals("n", result.text.substring(subscript.start, subscript.end))
    }

    @Test
    fun `greek commands in math are replaced by their symbols`() {
        val result = renderLiteral("\\[ \\alpha + \\pi \\]")

        assertEquals(" α + π ", result.text)
    }

    @Test
    fun `bare brackets with math content are treated as display math`() {
        val result = renderLiteral("see [ a + b ] here")

        assertEquals("see  a + b  here", result.text)
        assertEquals(1, result.mathSpans().size)
    }

    @Test
    fun `brackets without math content stay literal`() {
        assertEquals("see [123] here", renderLiteral("see [123] here").text)
        assertEquals("see [] here", renderLiteral("see [] here").text)
    }

    @Test
    fun `an unclosed bracket stays literal`() {
        assertEquals("a [ b + c", renderLiteral("a [ b + c").text)
        assertEquals("a \\[ b + c", renderLiteral("a \\[ b + c").text)
    }

    @Test
    fun `parenthesized math is rendered as styled math`() {
        val result = renderLiteral("inline \\(a+b\\) end")

        assertEquals("inline  a+b  end", result.text)
        assertEquals(1, result.mathSpans().size)
    }

    @Test
    fun `parenthesized text without math content or without a closing mark stays literal`() {
        assertEquals("x \\(123\\) y", renderLiteral("x \\(123\\) y").text)
        assertEquals("x \\(a+b y", renderLiteral("x \\(a+b y").text)
    }

    @Test
    fun `dollar math is rendered for single and double delimiters`() {
        val single = renderLiteral("cost \$x+y\$ ok")
        val double = renderLiteral("\$\$a=b\$\$")

        assertEquals("cost  x+y  ok", single.text)
        assertEquals(1, single.mathSpans().size)
        assertEquals(" a=b ", double.text)
        assertEquals(1, double.mathSpans().size)
    }

    @Test
    fun `math nested inside another math range is not rendered twice`() {
        val result = renderLiteral("\\[ a \\(b\\) c \\]")

        assertEquals(1, result.mathSpans().size)
        assertEquals(" a \\(b\\) c ", result.text)
    }

    @Test
    fun `dollar math inside a bracket range is not rendered twice`() {
        val result = renderLiteral("[ a \$b\$ c ]")

        assertEquals(1, result.mathSpans().size)
    }

    @Test
    fun `several math expressions keep the text between them in order`() {
        val result = renderLiteral("first \\(a+b\\), then \$c+d\$ and \\[ e+f \\] last")

        assertEquals("first  a+b , then  c+d  and  e+f  last", result.text)
        assertContentEquals(
            listOf(" a+b ", " c+d ", " e+f "),
            result.mathSpans().sortedBy { it.start }.map { result.text.substring(it.start, it.end) },
        )
    }
}
