/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.model

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import io.askimo.core.language.CodeLanguage
import io.askimo.ui.common.ui.CodeHighlighter
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class EditorHighlightTest {

    @Test
    fun `highlighting supports documents larger than the previous cutoff`() {
        val source = "fun main() {}\n" + "val value = 1\n".repeat(12_000)

        val highlighted = highlightEditorText(
            code = source,
            language = CodeLanguage.KOTLIN,
            theme = CodeHighlighter.darkTheme(),
            codeFontFamily = androidx.compose.ui.text.font.FontFamily.Monospace,
            maxBytes = 512 * 1024L,
        )

        assertNotNull(highlighted)
        assertEquals(source, highlighted?.text)
        assertTrue(highlighted?.spanStyles?.isNotEmpty() == true)
    }

    @Test
    fun `highlighting skips documents above configured size`() {
        val result = highlightEditorText(
            code = "fun main() {}",
            language = CodeLanguage.KOTLIN,
            theme = CodeHighlighter.darkTheme(),
            codeFontFamily = androidx.compose.ui.text.font.FontFamily.Monospace,
            maxBytes = 1L,
        )

        assertNull(result)
    }

    @Test
    fun `reanchored highlight extends the edited span and shifts later spans`() {
        val reanchored = reanchorEditorHighlight(sampleHighlight(), "val names = 1")

        assertEquals("val names = 1", reanchored.text)
        assertEquals(
            listOf(
                AnnotatedString.Range(keywordStyle, 0, 3),
                AnnotatedString.Range(identifierStyle, 4, 9),
                AnnotatedString.Range(numberStyle, 12, 13),
            ),
            reanchored.spanStyles,
        )
    }

    @Test
    fun `reanchored highlight shrinks on deletion and drops spans inside replaced text`() {
        val deleted = reanchorEditorHighlight(sampleHighlight(), "val na = 1")
        assertEquals(
            listOf(
                AnnotatedString.Range(keywordStyle, 0, 3),
                AnnotatedString.Range(identifierStyle, 4, 6),
                AnnotatedString.Range(numberStyle, 9, 10),
            ),
            deleted.spanStyles,
        )

        val replaced = reanchorEditorHighlight(sampleHighlight(), "val x = 1")
        assertEquals(
            listOf(
                AnnotatedString.Range(keywordStyle, 0, 3),
                AnnotatedString.Range(numberStyle, 8, 9),
            ),
            replaced.spanStyles,
        )
    }

    private val keywordStyle = SpanStyle(color = Color.Red)
    private val identifierStyle = SpanStyle(color = Color.Blue)
    private val numberStyle = SpanStyle(color = Color.Green)

    private fun sampleHighlight(): AnnotatedString = buildAnnotatedString {
        append("val name = 1")
        addStyle(keywordStyle, 0, 3)
        addStyle(identifierStyle, 4, 8)
        addStyle(numberStyle, 11, 12)
    }
}
