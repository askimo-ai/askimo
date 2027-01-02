/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.common.ui

import androidx.compose.foundation.layout.width
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.ClipboardManager
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.UriHandler
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertHasNoClickAction
import androidx.compose.ui.test.click
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.askimo.core.executable.RunnableLanguage
import io.askimo.ui.common.theme.FontSettings
import io.askimo.ui.common.theme.LocalCodeFontFamily
import io.askimo.ui.common.theme.askimoTheme
import org.junit.jupiter.api.Assumptions.assumeTrue
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class MarkdownBlocksUiTest {
    private class RecordingClipboard : ClipboardManager {
        var copied: AnnotatedString? = null

        override fun setText(annotatedString: AnnotatedString) {
            copied = annotatedString
        }

        override fun getText(): AnnotatedString? = copied
    }

    private class RecordingUriHandler : UriHandler {
        val opened = mutableListOf<String>()

        override fun openUri(uri: String) {
            opened += uri
        }
    }

    private class Host {
        val clipboard = RecordingClipboard()
        val uriHandler = RecordingUriHandler()
        var codeFont: FontFamily? = null
    }

    private fun ComposeUiTest.render(
        markdown: String,
        host: Host = Host(),
        isStreaming: Boolean = false,
        onRunRequest: ((String, String) -> Unit)? = null,
        onLinkClick: ((String) -> Unit)? = null,
    ): Host {
        setContent {
            askimoTheme(lightColorScheme(), FontSettings()) {
                CompositionLocalProvider(
                    LocalClipboardManager provides host.clipboard,
                    LocalUriHandler provides host.uriHandler,
                ) {
                    host.codeFont = LocalCodeFontFamily.current
                    markdownText(markdown, isStreaming = isStreaming, onRunRequest = onRunRequest, onLinkClick = onLinkClick)
                }
            }
        }
        return host
    }

    private fun SemanticsNodeInteraction.textStyle(): TextStyle {
        val layouts = mutableListOf<TextLayoutResult>()
        fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult].action?.invoke(layouts)
        return layouts.first().layoutInput.style
    }

    private fun ComposeUiTest.hoverCodeBlock(fragment: String) {
        onNodeWithText(fragment, substring = true).performMouseInput { moveTo(center) }
    }

    @Test
    fun `a table lays its cells out in rows and columns`() = runComposeUiTest {
        render(
            """
            | Name | Role |
            |------|------|
            | Ada  | **Lead** |
            | Bob  | `dev` |
            """.trimIndent(),
        )

        val name = onNodeWithText("Name").getUnclippedBoundsInRoot()
        val role = onNodeWithText("Role").getUnclippedBoundsInRoot()
        val ada = onNodeWithText("Ada").getUnclippedBoundsInRoot()
        val lead = onNodeWithText("Lead").getUnclippedBoundsInRoot()
        val bob = onNodeWithText("Bob").getUnclippedBoundsInRoot()
        val dev = onNodeWithText("dev", substring = true).getUnclippedBoundsInRoot()

        assertEquals(name.top, role.top)
        assertEquals(ada.top, lead.top)
        assertEquals(bob.top, dev.top)
        assertTrue(name.top < ada.top && ada.top < bob.top)
        assertEquals(name.left, ada.left)
        assertEquals(name.left, bob.left)
        assertEquals(role.left, lead.left)
        assertEquals(role.left, dev.left)
        assertTrue(role.left > name.left)
    }

    @Test
    fun `source wrapped paragraph flows across the available width next to a table`() = runComposeUiTest {
        setContent {
            askimoTheme(lightColorScheme(), FontSettings()) {
                markdownText(
                    markdown = "A short source line\ncontinues here.\n\n| Name | Role |\n|------|------|\n| Ada | Lead |",
                    modifier = Modifier.width(800.dp),
                )
            }
        }

        val layouts = mutableListOf<TextLayoutResult>()
        assertTrue(
            onNodeWithText("A short source line continues here.")
                .fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult].action?.invoke(layouts) == true,
        )
        assertEquals(1, layouts.single().lineCount)
        onNodeWithText("Ada").assertExists()
    }

    @Test
    fun `table cells render inline formatting`() = runComposeUiTest {
        render(
            """
            | Col |
            |-----|
            | **strong** and *slanted* |
            """.trimIndent(),
        )

        onNodeWithText("strong and slanted").assertExists()
    }

    @Test
    fun `a table with only a header still renders`() = runComposeUiTest {
        render(
            """
            | Only | Header |
            |------|--------|
            """.trimIndent(),
        )

        onNodeWithText("Only").assertExists()
        onNodeWithText("Header").assertExists()
    }

    @Test
    fun `a code block shows its code and no actions until hovered`() = runComposeUiTest {
        render("```kotlin\nval answer = 42\n```")

        onNodeWithText("answer", substring = true).assertExists()
        onNodeWithContentDescription("Copy code").assertDoesNotExist()

        hoverCodeBlock("answer")

        onNodeWithContentDescription("Copy code").assertExists()
    }

    @Test
    fun `the copy button copies the trimmed code and shows a short confirmation`() = runComposeUiTest {
        val host = render("```kotlin\nval x = 1\nprintln(x)\n```")

        hoverCodeBlock("println")
        onNodeWithText("Copied!").assertDoesNotExist()
        onNodeWithContentDescription("Copy code").performMouseInput { click() }

        assertEquals("val x = 1\nprintln(x)", host.clipboard.copied?.text)
        onNodeWithText("Copied!").assertExists()

        mainClock.advanceTimeBy(2_100)

        onNodeWithText("Copied!").assertDoesNotExist()
    }

    @Test
    fun `the copy confirmation survives the pointer leaving and re-entering`() = runComposeUiTest {
        render("```kotlin\nval x = 1\nprintln(x)\n```")

        hoverCodeBlock("println")
        onNodeWithContentDescription("Copy code").performMouseInput { click() }
        onNodeWithText("println", substring = true).performMouseInput { moveTo(Offset(0f, 600f)) }

        onNodeWithContentDescription("Copy code").assertDoesNotExist()

        hoverCodeBlock("println")

        onNodeWithText("Copied!").assertExists()
    }

    @Test
    fun `languages that cannot run have no run button`() = runComposeUiTest {
        render("```kotlin\nval x = 1\n```")

        hoverCodeBlock("val x")

        onNodeWithContentDescription("Copy code").assertExists()
        onNodeWithContentDescription("Run script").assertDoesNotExist()
    }

    @Test
    fun `the run button reports the command and language of a runnable block`() = runComposeUiTest {
        assumeTrue(RunnableLanguage.resolve("bash") != null, "bash is not available")
        val requests = mutableListOf<Pair<String, String>>()
        render("```bash\necho hello\n```", onRunRequest = { code, language -> requests += code to language })

        hoverCodeBlock("echo")
        onNodeWithContentDescription("Run script").performMouseInput { click() }

        assertEquals(listOf("echo hello" to "bash"), requests)
    }

    @Test
    fun `a streaming code block shows its language and no actions`() = runComposeUiTest {
        render("```python\nprint('partial')", isStreaming = true)

        onNodeWithText("partial", substring = true).assertExists()
        onNodeWithText("python").assertExists()
        hoverCodeBlock("partial")
        onNodeWithContentDescription("Copy code").assertDoesNotExist()
    }

    @Test
    fun `a streaming code block without a language is labeled code`() = runComposeUiTest {
        render("```\nraw output", isStreaming = true)

        onNodeWithText("code").assertExists()
        onNodeWithText("raw output", substring = true).assertExists()
    }

    @Test
    fun `a diagram that is still streaming shows a placeholder instead of a chart`() = runComposeUiTest {
        render("```mermaid\ngraph TD\nA-->B\n```", isStreaming = true)

        onNodeWithText("Rendering diagram...").assertExists()
        onNodeWithContentDescription("Copy code").assertDoesNotExist()
    }

    @Test
    fun `html inline elements render with their styles`() = runComposeUiTest {
        val host = render("<p>plain <b>bold</b> <i>slant</i> <code>mono</code> <span>span</span> <mark>marked</mark></p>")

        val bold = onNodeWithText("bold", useUnmergedTree = true).textStyle()
        val slant = onNodeWithText("slant", useUnmergedTree = true).textStyle()
        val mono = onNodeWithText("mono", useUnmergedTree = true).textStyle()
        val span = onNodeWithText("span", useUnmergedTree = true).textStyle()
        val marked = onNodeWithText("marked", useUnmergedTree = true).textStyle()

        assertEquals(FontWeight.Bold, bold.fontWeight)
        assertEquals(FontStyle.Italic, slant.fontStyle)
        assertEquals(host.codeFont, mono.fontFamily)
        assertNotEquals(FontWeight.Bold, span.fontWeight)
        assertNotEquals(FontStyle.Italic, span.fontStyle)
        assertNotEquals(FontWeight.Bold, marked.fontWeight)
        onNodeWithText("plain", substring = true).assertExists()
    }

    @Test
    fun `strong and em tags are styled like b and i`() = runComposeUiTest {
        render("<p><strong>heavy</strong> <em>light</em></p>")

        assertEquals(FontWeight.Bold, onNodeWithText("heavy", useUnmergedTree = true).textStyle().fontWeight)
        assertEquals(FontStyle.Italic, onNodeWithText("light", useUnmergedTree = true).textStyle().fontStyle)
    }

    @Test
    fun `nested html elements each apply their own style`() = runComposeUiTest {
        render("<p><b>outer <i>inner</i></b> <mark>wrap <b>deep</b></mark></p>")

        assertEquals(FontWeight.Bold, onNodeWithText("outer", substring = true, useUnmergedTree = true).textStyle().fontWeight)
        assertEquals(FontStyle.Italic, onNodeWithText("inner", useUnmergedTree = true).textStyle().fontStyle)
        assertEquals(FontWeight.Bold, onNodeWithText("deep", useUnmergedTree = true).textStyle().fontWeight)
        onNodeWithText("wrap", substring = true).assertExists()
    }

    @Test
    fun `active html content is not rendered`() = runComposeUiTest {
        render("<p>safe<script>evil()</script><style>p{}</style><iframe>frame</iframe><object>obj</object><embed>emb</p>")

        onNodeWithText("safe", substring = true).assertExists()
        onNode(hasText("evil", substring = true)).assertDoesNotExist()
        onNode(hasText("frame", substring = true)).assertDoesNotExist()
        onNode(hasText("obj", substring = true)).assertDoesNotExist()
    }

    @Test
    fun `an html line break is rendered as a newline`() = runComposeUiTest {
        render("<p>one<br>two</p>")

        onNodeWithText("\n").assertExists()
        onNodeWithText("one", substring = true).assertExists()
        onNodeWithText("two", substring = true).assertExists()
    }

    @Test
    fun `a web link inside html opens through the uri handler`() = runComposeUiTest {
        val host = render("""<p><a href="https://example.com/x">site</a></p>""")

        onNodeWithText("site").performClick()

        assertEquals(listOf("https://example.com/x"), host.uriHandler.opened)
    }

    @Test
    fun `a link wrapping styled text is clickable`() = runComposeUiTest {
        val host = render("""<p><a href="https://example.com/s"><b>strong</b> link</a></p>""")

        onNodeWithText("strong").performClick()

        assertEquals(listOf("https://example.com/s"), host.uriHandler.opened)
        assertEquals(FontWeight.Bold, onNodeWithText("strong", useUnmergedTree = true).textStyle().fontWeight)
    }

    @Test
    fun `a top level html link is clickable`() = runComposeUiTest {
        val host = render("<a href=\"https://example.com/top\">\n  top\n</a>")

        onNodeWithText("top", substring = true).performClick()

        assertEquals(listOf("https://example.com/top"), host.uriHandler.opened)
    }

    @Test
    fun `file links inside html go to the click handler instead of the uri handler`() = runComposeUiTest {
        val clicked = mutableListOf<String>()
        val host = render("""<p><a href="file:///tmp/notes.md">notes</a></p>""", onLinkClick = { clicked += it })

        onNodeWithText("notes").performClick()

        assertEquals(listOf("file:///tmp/notes.md"), clicked)
        assertTrue(host.uriHandler.opened.isEmpty())
    }

    @Test
    fun `local paths inside html go to local file handlers only`() = runComposeUiTest {
        val clicked = mutableListOf<String>()
        val host = render("""<p><a href="docs/a.md">doc</a></p>""", onLinkClick = LocalFileLinkClickHandler { clicked += it })

        onNodeWithText("doc").performClick()

        assertEquals(listOf("docs/a.md"), clicked)
        assertTrue(host.uriHandler.opened.isEmpty())
    }

    @Test
    fun `a plain click handler leaves local paths to the uri handler`() = runComposeUiTest {
        val clicked = mutableListOf<String>()
        val host = render("""<p><a href="docs/a.md">doc</a></p>""", onLinkClick = { clicked += it })

        onNodeWithText("doc").performClick()

        assertTrue(clicked.isEmpty())
        assertEquals(listOf("docs/a.md"), host.uriHandler.opened)
    }

    @Test
    fun `unsafe html links are not clickable`() = runComposeUiTest {
        val host = render("""<p><a href="javascript:alert(1)">unsafe</a></p>""")

        onNodeWithText("unsafe").assertHasNoClickAction()
        onNodeWithText("unsafe").performClick()

        assertTrue(host.uriHandler.opened.isEmpty())
    }
}
