/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent

import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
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
    fun `undo and redo restore the selection around the edit`() {
        val beforeEdit = EditorHistoryEntry("val name = foo", TextRange(11, 14))
        val afterEdit = EditorHistoryEntry("val name = bar", TextRange(14))

        val undone = undoEditorHistory(
            current = afterEdit,
            undoHistory = listOf(beforeEdit),
            redoHistory = emptyList(),
            limit = 10,
            maxChars = 1_000,
        )

        assertEquals(TextFieldValue("val name = foo", TextRange(11, 14)), undone?.value)
        assertEquals(listOf(afterEdit), undone?.redoHistory)

        val redone = redoEditorHistory(
            current = beforeEdit,
            undoHistory = undone!!.undoHistory,
            redoHistory = undone.redoHistory,
            limit = 10,
            maxChars = 1_000,
        )

        assertEquals(TextFieldValue("val name = bar", TextRange(14)), redone?.value)
        assertEquals(listOf(beforeEdit), redone?.undoHistory)
    }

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
