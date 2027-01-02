/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.format.model

import io.askimo.core.language.CodeLanguage
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class JsonFormatterTest {
    private fun format(text: String): FormatResult = formatDocument(text, CodeLanguage.JSON)

    private fun formatted(text: String): String {
        val result = format(text)
        check(result is FormatResult.Formatted) { "Expected Formatted but was $result" }
        return result.text
    }

    @Test
    fun `pretty-prints minified JSON with two spaces`() {
        assertEquals(
            """
            {
              "name": "askimo",
              "tags": [
                "a",
                1.5e3,
                true,
                null
              ],
              "empty": {},
              "none": []
            }
            """.trimIndent(),
            formatted("""{"name":"askimo","tags":["a",1.5e3,true,null],"empty":{},"none":[]}"""),
        )
    }

    @Test
    fun `keeps the indent unit the file already uses`() {
        val text = "{\n    \"a\": [1,\n        2],\n    \"b\": {\"c\": 3}\n}\n"

        assertEquals("{\n    \"a\": [\n        1,\n        2\n    ],\n    \"b\": {\n        \"c\": 3\n    }\n}\n", formatted(text))
    }

    @Test
    fun `uses tabs when the file is indented with tabs`() {
        assertEquals("{\n\t\"a\": [\n\t\t1\n\t]\n}", formatted("{\n\t\"a\": [1]\n}"))
    }

    @Test
    fun `keeps tokens exactly as written`() {
        val text = """{"s":"tab\t \u00e9 \"q\"","n":-0.5E+10}"""

        assertEquals("{\n  \"s\": \"tab\\t \\u00e9 \\\"q\\\"\",\n  \"n\": -0.5E+10\n}", formatted(text))
    }

    @Test
    fun `keeps comments and trailing commas`() {
        val text = """
            {
            // compiler options
            "strict": true, // always
            /* paths
               block */
            "paths": [ "a", ],
            }
        """.trimIndent()

        assertEquals(
            """
            {
              // compiler options
              "strict": true, // always
              /* paths
                 block */
              "paths": [
                "a",
              ],
            }
            """.trimIndent(),
            formatted(text),
        )
    }

    @Test
    fun `keeps one blank line between members but none after an opener or before a closer`() {
        val text = "{\n\n\"a\": 1,\n\n\n\"b\": 2\n\n}"

        assertEquals("{\n  \"a\": 1,\n\n  \"b\": 2\n}", formatted(text))
    }

    @Test
    fun `ends with a line break only when the input did`() {
        assertEquals("[\n  1\n]", formatted("[1]"))
        assertEquals("[\n  1\n]\n", formatted("[1]\n\n"))
    }

    @Test
    fun `keeps a byte order mark`() {
        assertEquals("\uFEFF[\n  1\n]", formatted("\uFEFF[1]"))
    }

    @Test
    fun `leaves formatted JSON and text without a value unchanged`() {
        assertEquals(FormatResult.Unchanged, format("{\n  \"a\": [\n    1\n  ]\n}\n"))
        assertEquals(FormatResult.Unchanged, format(""))
        assertEquals(FormatResult.Unchanged, format("  // only a comment\n"))
    }

    @Test
    fun `formats a scalar root`() {
        assertEquals(FormatResult.Unchanged, format("42"))
        assertEquals("\"a\"", formatted("  \"a\"  "))
    }

    @Test
    fun `reports where the JSON is invalid`() {
        assertEquals(FormatResult.Problem(2, 8, 9, FormatProblemKind.UNEXPECTED, "}"), format("{\n  \"a\": }"))
        assertEquals(FormatResult.Problem(1, 8, 7, FormatProblemKind.UNEXPECTED_END, null), format("{\"a\": 1"))
        assertEquals(FormatResult.Problem(1, 2, 1, FormatProblemKind.UNCLOSED_STRING, null), format("[\"abc\n]"))
        assertEquals(FormatResult.Problem(1, 2, 1, FormatProblemKind.UNCLOSED_COMMENT, null), format("[/* 1 ]"))
        assertEquals(FormatResult.Problem(1, 2, 1, FormatProblemKind.INVALID_NUMBER, "01"), format("[01]"))
        assertEquals(FormatResult.Problem(1, 2, 1, FormatProblemKind.INVALID_NUMBER, "NaN"), format("[NaN]"))
        assertEquals(FormatResult.Problem(1, 4, 3, FormatProblemKind.INVALID_ESCAPE, "\\x"), format("[\"a\\x\"]"))
        assertEquals(FormatResult.Problem(1, 2, 1, FormatProblemKind.UNEXPECTED, "'a'"), format("['a']"))
        assertEquals(FormatResult.Problem(1, 2, 1, FormatProblemKind.UNEXPECTED, "a"), format("{a: 1}"))
        assertEquals(FormatResult.Problem(1, 6, 5, FormatProblemKind.UNEXPECTED, "]"), format("[1, ]]"))
        assertEquals(FormatResult.Problem(1, 3, 2, FormatProblemKind.UNEXPECTED, "}"), format("[1}"))
        assertEquals(FormatResult.Problem(1, 5, 4, FormatProblemKind.UNEXPECTED, "2"), format("[1] 2"))
    }

    @Test
    fun `validates nested containers across comments and trailing commas`() {
        assertEquals(
            "[ /*a*/\n  {\n    \"x\": [\n      1,\n    ],\n  }, /*b*/\n]",
            formatted("""[/*a*/{"x":[1,],},/*b*/]"""),
        )
        assertEquals(FormatResult.Problem(1, 6, 5, FormatProblemKind.UNEXPECTED, "1"), format("""{"a" 1}"""))
        assertEquals(FormatResult.Problem(1, 9, 8, FormatProblemKind.UNEXPECTED, "}"), format("""{"a":[1,}]}"""))
        assertEquals(FormatResult.Problem(1, 8, 7, FormatProblemKind.UNEXPECTED, "]"), format("""{"a":1,]}"""))
        assertEquals(FormatResult.Problem(1, 6, 5, FormatProblemKind.UNEXPECTED_END, null), format("[1,  "))
    }

    @Test
    fun `truncates long unexpected text`() {
        val result = format("[abcdefghijklmnopqrstuvwxyz]")

        assertEquals("abcdefghijklmnopqrst…", (result as FormatResult.Problem).detail)
    }
}
