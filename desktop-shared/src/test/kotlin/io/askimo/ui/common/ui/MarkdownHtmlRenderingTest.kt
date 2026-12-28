/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.common.ui

import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertHeightIsEqualTo
import androidx.compose.ui.test.assertWidthIsEqualTo
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import io.askimo.ui.common.theme.FontSettings
import io.askimo.ui.common.theme.askimoTheme
import org.commonmark.node.HtmlBlock
import org.commonmark.parser.Parser
import org.jsoup.nodes.Element
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.deleteIfExists
import kotlin.io.path.writeText
import kotlin.test.Test
import kotlin.test.assertEquals

@OptIn(ExperimentalTestApi::class)
class MarkdownHtmlRenderingTest {
    @Test
    fun `renders html images at their natural or declared size`() {
        val svgFile = Files.createTempFile("askimo-html-image", ".svg")
        svgFile.writeText(
            """<svg xmlns="http://www.w3.org/2000/svg" width="300" height="80"><rect width="300" height="80" fill="#3366ff"/></svg>""",
        )
        val source = svgFile.toUri().toString()
        val markdown = """
            <a href="https://example.com/contributors">
              <img src="$source" alt="Natural" />
            </a>

            <p><img src="$source" alt="Declared" width="150px"></p>
        """.trimIndent()

        try {
            runComposeUiTest {
                setContent {
                    CompositionLocalProvider(LocalDensity provides Density(2f)) {
                        askimoTheme(lightColorScheme(), FontSettings()) {
                            markdownText(markdown)
                        }
                    }
                }

                waitUntil(timeoutMillis = 10_000) {
                    listOf("Natural", "Declared").all { description ->
                        onNodeWithContentDescription(description).fetchSemanticsNode().size.height > 0
                    }
                }

                onNodeWithContentDescription("Natural").assertWidthIsEqualTo(300.dp).assertHeightIsEqualTo(80.dp)
                onNodeWithContentDescription("Declared").assertWidthIsEqualTo(150.dp).assertHeightIsEqualTo(40.dp)
            }
        } finally {
            svgFile.deleteIfExists()
        }
    }

    @Test
    fun `resolves relative picture sources against the markdown file and follows the theme`() {
        val directory = Files.createTempDirectory("askimo-readme")
        val public = Files.createDirectory(directory.resolve("public"))
        public.resolve("logo-light.svg").writeText(
            """<svg xmlns="http://www.w3.org/2000/svg" width="300" height="80"><rect width="300" height="80" fill="#3366ff"/></svg>""",
        )
        public.resolve("logo-dark.svg").writeText(
            """<svg xmlns="http://www.w3.org/2000/svg" width="200" height="50"><rect width="200" height="50" fill="#112233"/></svg>""",
        )
        val markdown = """
            <p align="center">
              <picture>
                <source media="(prefers-color-scheme: dark)" srcset="public/logo-dark.svg">
                <img alt="Logo" src="public/logo-light.svg">
              </picture>
            </p>
        """.trimIndent()

        try {
            listOf(lightColorScheme() to 300.dp, darkColorScheme() to 200.dp).forEach { (colorScheme, expectedWidth) ->
                runComposeUiTest {
                    setContent {
                        CompositionLocalProvider(LocalDensity provides Density(2f)) {
                            askimoTheme(colorScheme, FontSettings()) {
                                markdownText(markdown, baseDirectory = directory)
                            }
                        }
                    }

                    waitUntil(timeoutMillis = 10_000) {
                        onNodeWithContentDescription("Logo").fetchSemanticsNode().size.height > 0
                    }
                    onNodeWithContentDescription("Logo").assertWidthIsEqualTo(expectedWidth)
                }
            }
        } finally {
            public.resolve("logo-light.svg").deleteIfExists()
            public.resolve("logo-dark.svg").deleteIfExists()
            public.deleteIfExists()
            directory.deleteIfExists()
        }
    }

    @Test
    fun `resolves markdown image sources`() {
        val base = Path.of("/workspace/repo")

        assertEquals(
            base.resolve("public/logo light.svg").toUri().toString(),
            resolveMarkdownImageSource("public/logo%20light.svg?raw=true#top", base),
        )
        assertEquals(
            base.resolve("docs/img.png").toUri().toString(),
            resolveMarkdownImageSource("./guide/../docs/img.png", base),
        )
        assertEquals("https://example.com/a.svg", resolveMarkdownImageSource("https://example.com/a.svg", base))
        assertEquals("https://cdn.example.com/a.svg", resolveMarkdownImageSource("//cdn.example.com/a.svg", base))
        assertEquals(null, resolveMarkdownImageSource("public/logo.svg", null))
        assertEquals(null, resolveMarkdownImageSource("javascript:alert(1)", base))
    }

    @Test
    fun `parses centered badge markup with linked images`() {
        val markdown = """
            <p align="center">
              <a href="https://example.com/build">
                <img src="https://example.com/build.svg" alt="Build">
              </a>
              <a href="https://example.com/release">
                <img src="https://example.com/release.svg" alt="Release">
              </a>
            </p>
        """.trimIndent()
        val document = Parser.builder().build().parse(markdown)
        val htmlBlock = document.firstChild as HtmlBlock

        val paragraph = parseMarkdownHtml(htmlBlock.literal)
            .filterIsInstance<Element>()
            .single { it.tagName() == "p" }

        assertEquals("center", paragraph.attr("align"))
        assertEquals(
            listOf(
                "https://example.com/build.svg" to "https://example.com/build",
                "https://example.com/release.svg" to "https://example.com/release",
            ),
            paragraph.select("a").map { anchor ->
                anchor.selectFirst("img")!!.attr("src") to anchor.attr("href")
            },
        )
    }
}
