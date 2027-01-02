/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.common.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import io.askimo.core.language.CodeLanguage
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class CodeHighlighterTest {

    @Test
    fun `syntax highlighting preserves source text for editor caret mapping`() {
        val samples = mapOf(
            "kotlin" to "fun main() { val message = \"hello\" // comment\n}",
            "python" to "def greet(name):\n    return f\"hello {name}\"",
            "typescript" to "const value: number = 42;",
            "json" to """{"name":"Askimo","enabled":true}""",
            "xml" to """<item name="value">text</item>""",
            "yaml" to "a: 1\r\nb: [x, 'y'] # c",
            "properties" to "a.b=c\r\n# note\r\nd: e \\\r\n  f",
            "batch" to "@echo off\r\nset X=%~dp0",
        )

        samples.forEach { (language, source) ->
            assertEquals(source, CodeHighlighter.highlight(source, language, CodeHighlighter.darkTheme()).text)
        }
    }

    @Test
    fun `yaml highlights keys, scalars, comments, and block scalars`() {
        val theme = CodeHighlighter.darkTheme()
        val source = """
            server:
              port: 8080 # local only
              enabled: true
              title: "a # b"
              banner: |
                note: plain text
            items:
              - name: api
        """.trimIndent()
        val result = CodeHighlighter.highlight(source, "yml", theme)

        assertEquals(source, result.text)
        assertEquals(theme.function, result.colorAt("server"))
        assertEquals(theme.number, result.colorAt("8080"))
        assertEquals(theme.comment, result.colorAt("# local"))
        assertEquals(theme.keyword, result.colorAt("true"))
        assertEquals(theme.string, result.colorAt("\"a # b\""))
        assertEquals(theme.string, result.colorAt("note: plain"))
        assertEquals(theme.function, result.colorAt("name"))
        assertEquals(theme.string, result.colorAt("api"))
    }

    @Test
    fun `properties highlights keys, values, comments, placeholders, and continuations`() {
        val theme = CodeHighlighter.darkTheme()
        val source = listOf(
            "# database",
            "db.url = jdbc:postgresql://\${DB_HOST}/app",
            "greeting: hello \\",
            "    world",
            "! legacy comment",
        ).joinToString("\n")
        val result = CodeHighlighter.highlight(source, "properties", theme)

        assertEquals(source, result.text)
        assertEquals(theme.comment, result.colorAt("# database"))
        assertEquals(theme.function, result.colorAt("db.url"))
        assertEquals(theme.string, result.colorAt("jdbc"))
        assertEquals(theme.type, result.colorAt("\${DB_HOST}"))
        assertEquals(theme.function, result.colorAt("greeting"))
        assertEquals(theme.string, result.colorAt("world"))
        assertEquals(theme.comment, result.colorAt("! legacy"))
    }

    @Test
    fun `batch highlights comments, labels, keywords, variables, and strings`() {
        val theme = CodeHighlighter.darkTheme()
        val source = listOf(
            "@echo off",
            "REM build script",
            ":: another comment",
            ":build",
            "set NAME=\"Askimo App\"",
            "if exist %~dp0dist goto :done",
            "for %%f in (*.txt) do echo !COUNT! %%~nxf",
        ).joinToString("\r\n")
        val result = CodeHighlighter.highlight(source, "bat", theme)

        assertEquals(source, result.text)
        assertEquals(theme.keyword, result.colorAt("echo"))
        assertEquals(theme.comment, result.colorAt("REM build"))
        assertEquals(theme.comment, result.colorAt(":: another"))
        assertEquals(theme.function, result.colorAt(":build"))
        assertEquals(theme.string, result.colorAt("\"Askimo App\""))
        assertEquals(theme.type, result.colorAt("%~dp0"))
        assertEquals(theme.function, result.colorAt(":done"))
        assertEquals(theme.type, result.colorAt("%%f"))
        assertEquals(theme.type, result.colorAt("!COUNT!"))
        assertEquals(theme.type, result.colorAt("%%~nxf"))
    }

    @Test
    fun `file extensions, file names, and aliases share the registry's highlighting`() {
        val theme = CodeHighlighter.darkTheme()

        assertEquals(theme.keyword, CodeHighlighter.highlight("class Widget {};", "h", theme).colorAt("class"))
        assertEquals(theme.keyword, CodeHighlighter.highlight("<svg width=\"1\"/>", "svg", theme).colorAt("<svg"))
        assertEquals(theme.keyword, CodeHighlighter.highlight("def build\nend", "Rakefile", theme).colorAt("def"))
        assertEquals(
            theme.keyword,
            CodeHighlighter.highlight("val x = 1", CodeLanguage.KOTLIN, theme).colorAt("val"),
        )
        assertEquals(null, CodeHighlighter.highlight("plain words", "unknown", theme).colorAt("plain"))
    }

    @Test
    fun `block comments follow the language's comment syntax`() {
        val theme = CodeHighlighter.darkTheme()

        assertEquals(theme.comment, CodeHighlighter.highlight("/* note\nfun x */", "kotlin", theme).colorAt("fun"))
        assertEquals(theme.keyword, CodeHighlighter.highlight("/*\nif true", "python", theme).colorAt("if"))
    }

    @Test
    fun `keyword highlighting preserves block and line comment boundaries and line endings`() {
        val theme = CodeHighlighter.darkTheme()
        val source = "/* first\r\ninside block\r\nend */\r\nval x = 42 // trailing\r\nval y = 1\r\n"
        val result = CodeHighlighter.highlight(source, "kotlin", theme)

        assertEquals(source, result.text)
        assertEquals(theme.comment, result.colorAt("inside block"))
        assertEquals(theme.comment, result.colorAt("end */"))
        assertEquals(theme.keyword, result.colorAt("val x"))
        assertEquals(theme.number, result.colorAt("42"))
        assertEquals(theme.comment, result.colorAt("// trailing"))
        assertEquals(theme.keyword, result.colorAt("val y"))
    }

    @Test
    fun `keyword highlighting keeps existing simple comment delimiter rules`() {
        val theme = CodeHighlighter.darkTheme()
        val source = "val url = \"https://example\"\n/* ends */ code\nval stillComment = 1\n*/\nval normal = 2"
        val result = CodeHighlighter.highlight(source, "kotlin", theme)

        assertEquals(source, result.text)
        assertEquals(theme.comment, result.colorAt("//example"))
        assertEquals(theme.comment, result.colorAt("val stillComment"))
        assertEquals(theme.keyword, result.colorAt("val normal"))
    }

    private fun AnnotatedString.colorAt(fragment: String): Color? {
        val index = text.indexOf(fragment)
        assertTrue(index >= 0, "Missing fragment: $fragment")
        return spanStyles
            .lastOrNull { index >= it.start && index < it.end && it.item.color != Color.Unspecified }
            ?.item
            ?.color
    }
}
