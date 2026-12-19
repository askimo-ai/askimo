/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent

import io.askimo.ui.common.ui.CodeHighlighter
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class AgentCodeEditorTest {

    @Test
    fun `highlighting supports documents larger than the previous cutoff`() = runBlocking {
        val source = "fun main() {}\n" + "val value = 1\n".repeat(12_000)

        val highlighted = highlightEditorText(
            code = source,
            language = "kt",
            theme = CodeHighlighter.darkTheme(),
            codeFontFamily = androidx.compose.ui.text.font.FontFamily.Monospace,
            maxBytes = 512 * 1024L,
        )

        assertNotNull(highlighted)
        assertEquals(source, highlighted?.text)
        assertTrue(highlighted?.spanStyles?.isNotEmpty() == true)
    }

    @Test
    fun `highlighting skips documents above configured size`() = runBlocking {
        val result = highlightEditorText(
            code = "fun main() {}",
            language = "kt",
            theme = CodeHighlighter.darkTheme(),
            codeFontFamily = androidx.compose.ui.text.font.FontFamily.Monospace,
            maxBytes = 1L,
        )

        assertNull(result)
    }

    @Test
    fun `line starts include empty and trailing lines`() {
        assertArrayEquals(intArrayOf(0), lineStartOffsets(""))
        assertArrayEquals(intArrayOf(0, 4), lineStartOffsets("one\n"))
        assertArrayEquals(intArrayOf(0, 4, 8), lineStartOffsets("one\ntwo\n"))
    }

    @Test
    fun `logical line lookup handles offsets between line starts`() {
        val starts = lineStartOffsets("one\ntwo\nthree")

        assertEquals(0, logicalLineAt(starts, 0))
        assertEquals(0, logicalLineAt(starts, 3))
        assertEquals(1, logicalLineAt(starts, 4))
        assertEquals(1, logicalLineAt(starts, 7))
        assertEquals(2, logicalLineAt(starts, 8))
    }

    @Test
    fun `search finds non-overlapping matches without case sensitivity by default`() {
        val results = findEditorSearchMatches("Askimo askimo ASKIMO", "askimo", limit = 1_000)

        assertEquals(
            listOf(
                EditorSearchMatch(0, 6),
                EditorSearchMatch(7, 13),
                EditorSearchMatch(14, 20),
            ),
            results.matches,
        )
        assertEquals(false, results.isCapped)
    }

    @Test
    fun `search can match case-sensitively and reports capped results`() {
        val caseSensitive = findEditorSearchMatches("Aa aa AA", "Aa", caseSensitive = true, limit = 1_000)
        assertEquals(listOf(EditorSearchMatch(0, 2)), caseSensitive.matches)

        val capped = findEditorSearchMatches("x x x x", "x", limit = 2)
        assertEquals(listOf(EditorSearchMatch(0, 1), EditorSearchMatch(2, 3)), capped.matches)
        assertEquals(true, capped.isCapped)
    }
}
