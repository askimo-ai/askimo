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
import androidx.compose.ui.text.style.TextDecoration
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

class MarkdownHtmlInlineContentTest {
    private val linkColor = Color(0xFF0000FF)
    private val codeFont = FontFamily.Monospace

    private fun render(html: String, onLinkClick: ((String) -> Unit)? = null): AnnotatedString = buildHtmlInlineContent(html, linkColor, codeFont, onLinkClick)

    private fun AnnotatedString.stylesOver(fragment: String): List<SpanStyle> {
        val start = text.indexOf(fragment)
        check(start >= 0) { "'$fragment' not found in '$text'" }
        return spanStyles.filter { it.start <= start && it.end >= start + fragment.length }.map { it.item }
    }

    private fun AnnotatedString.linkAt(fragment: String): LinkAnnotation {
        val start = text.indexOf(fragment)
        check(start >= 0) { "'$fragment' not found in '$text'" }
        return getLinkAnnotations(start, start + fragment.length).single().item
    }

    @Test
    fun `text is kept and whitespace is collapsed`() {
        val result = render("a \n   b")

        assertEquals("a b", result.text)
        assertTrue(result.spanStyles.isEmpty())
    }

    @Test
    fun `br becomes a newline and img shows its alt text`() {
        assertEquals("a\nb", render("a<br>b").text)
        assertEquals("logo", render("""<img src="https://example.com/a.png" alt="logo">""").text)
    }

    @Test
    fun `strong and b are bold`() {
        listOf("strong", "b").forEach { tag ->
            val result = render("x <$tag>bold</$tag> y")

            assertEquals("x bold y", result.text)
            assertEquals(FontWeight.Bold, result.stylesOver("bold").single().fontWeight)
            assertTrue(result.stylesOver("x ").isEmpty())
        }
    }

    @Test
    fun `em and i are italic`() {
        listOf("em", "i").forEach { tag ->
            val result = render("<$tag>slanted</$tag>")

            assertEquals(FontStyle.Italic, result.stylesOver("slanted").single().fontStyle)
        }
    }

    @Test
    fun `code uses the code font`() {
        val result = render("<code>val x</code>")

        assertEquals(codeFont, result.stylesOver("val x").single().fontFamily)
    }

    @Test
    fun `unstyled containers only contribute their text`() {
        val result = render("<span>one <mark>two</mark></span>")

        assertEquals("one two", result.text)
        assertTrue(result.spanStyles.isEmpty())
    }

    @Test
    fun `styles nest inside each other`() {
        val result = render("<b>bold <i>both</i></b>")

        assertEquals("bold both", result.text)
        val styles = result.stylesOver("both")
        assertTrue(styles.any { it.fontWeight == FontWeight.Bold })
        assertTrue(styles.any { it.fontStyle == FontStyle.Italic })
        assertTrue(result.stylesOver("bold ").none { it.fontStyle == FontStyle.Italic })
    }

    @Test
    fun `active content is dropped`() {
        val result = render("a<script>alert(1)</script><style>p{}</style><iframe>f</iframe><object>o</object><embed>b")

        assertEquals("ab", result.text)
    }

    @Test
    fun `a safe link becomes a styled url annotation`() {
        val result = render("""go <a href="https://example.com/x">there</a> now""")

        assertEquals("go there now", result.text)
        val link = assertIs<LinkAnnotation.Url>(result.linkAt("there"))
        assertEquals("https://example.com/x", link.url)
        assertEquals(linkColor, link.styles?.style?.color)
        val style = result.stylesOver("there").single { it.color == linkColor }
        assertEquals(TextDecoration.Underline, style.textDecoration)
    }

    @Test
    fun `a link keeps the styling of its content`() {
        val result = render("""<a href="https://example.com"><b>strong</b> link</a>""")

        assertEquals("strong link", result.text)
        assertIs<LinkAnnotation.Url>(result.linkAt("strong"))
        assertTrue(result.stylesOver("strong").any { it.fontWeight == FontWeight.Bold })
        assertTrue(result.stylesOver("strong").any { it.color == linkColor })
    }

    @Test
    fun `mailto and file links are allowed`() {
        assertIs<LinkAnnotation.Url>(render("""<a href="mailto:a@b.c">mail</a>""").linkAt("mail"))
        assertIs<LinkAnnotation.Url>(render("""<a href="file:///tmp/a.md">file</a>""").linkAt("file"))
        assertIs<LinkAnnotation.Url>(render("""<a href="docs/a.md">relative</a>""").linkAt("relative"))
    }

    @Test
    fun `unsafe links keep their text without an annotation`() {
        listOf("javascript:alert(1)", "data:text/html,x", " JavaScript:alert(1)").forEach { href ->
            val result = render("""<a href="$href"><b>text</b></a>""")

            assertEquals("text", result.text)
            assertTrue(result.getLinkAnnotations(0, result.length).isEmpty(), href)
            assertEquals(FontWeight.Bold, result.stylesOver("text").single().fontWeight)
        }
    }

    @Test
    fun `file links are routed to the click handler when one is provided`() {
        val clicked = mutableListOf<String>()

        val result = render("""<a href="file:///tmp/notes.md">notes</a>""") { clicked += it }

        val link = assertIs<LinkAnnotation.Clickable>(result.linkAt("notes"))
        assertEquals("file:///tmp/notes.md", link.tag)
        assertEquals(linkColor, link.styles?.style?.color)
        link.linkInteractionListener?.onClick(link)
        assertEquals(listOf("file:///tmp/notes.md"), clicked)
        assertTrue(result.stylesOver("notes").any { it.color == linkColor })
    }

    @Test
    fun `local paths are routed to the handler only for local file handlers`() {
        val clicked = mutableListOf<String>()

        val intercepted = render("""<a href="docs/a.md">a</a>""", LocalFileLinkClickHandler { clicked += it })
        val plain = render("""<a href="docs/a.md">a</a>""") { clicked += it }

        assertIs<LinkAnnotation.Clickable>(intercepted.linkAt("a"))
        assertIs<LinkAnnotation.Url>(plain.linkAt("a"))
    }

    @Test
    fun `web links stay url annotations even with a click handler`() {
        val result = render("""<a href="https://example.com">web</a>""") {}

        assertIs<LinkAnnotation.Url>(result.linkAt("web"))
    }
}
