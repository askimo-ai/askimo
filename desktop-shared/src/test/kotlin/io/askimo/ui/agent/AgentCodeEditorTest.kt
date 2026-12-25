/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.buildAnnotatedString
import io.askimo.core.language.CodeLanguage
import io.askimo.core.search.workspace.TextEdit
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

        assertEquals(EditorHistoryEntry("val name = foo", TextRange(11, 14)), undone?.value)
        assertEquals(listOf(afterEdit), undone?.redoHistory)

        val redone = redoEditorHistory(
            current = beforeEdit,
            undoHistory = undone!!.undoHistory,
            redoHistory = undone.redoHistory,
            limit = 10,
            maxChars = 1_000,
        )

        assertEquals(EditorHistoryEntry("val name = bar", TextRange(14)), redone?.value)
        assertEquals(listOf(beforeEdit), redone?.undoHistory)
    }

    @Test
    fun `highlighting supports documents larger than the previous cutoff`() = runBlocking {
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
    fun `highlighting skips documents above configured size`() = runBlocking {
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

    @Test
    fun `each replace made outside the editor is one undo step and the caret moves with the text`() {
        val original = "val needle = needle + 1"
        val replaced = "val pin = pin + 1"
        val edited = "val pin = pin + 2"
        val replace = AgentRecordedEdit(original, replaced, listOf(TextEdit(4, 10, "pin"), TextEdit(13, 19, "pin")))
        val second = AgentRecordedEdit(replaced, edited, listOf(TextEdit(16, 17, "2")))

        val (history, selection) = recordEditsInHistory(listOf(replace, second), TextRange(22), emptyList(), limit = 10, maxChars = 1_000)

        assertEquals(TextRange(16), selection)
        assertEquals(listOf(EditorHistoryEntry(original, TextRange(22)), EditorHistoryEntry(replaced, TextRange(16))), history)
        val undone = undoEditorHistory(EditorHistoryEntry(edited, selection), history, emptyList(), limit = 10, maxChars = 1_000)
        assertEquals(replaced, undone?.value?.text)
        val undoneTwice = undoEditorHistory(undone!!.value, undone.undoHistory, undone.redoHistory, limit = 10, maxChars = 1_000)
        assertEquals(EditorHistoryEntry(original, TextRange(22)), undoneTwice?.value)
    }

    @Test
    fun `an offset inside a replaced range stays within the replacement`() {
        val edits = listOf(TextEdit(4, 10, "pin"))

        assertEquals(4, mapOffsetThroughEdits(4, edits))
        assertEquals(6, mapOffsetThroughEdits(6, edits))
        assertEquals(7, mapOffsetThroughEdits(9, edits))
        assertEquals(7, mapOffsetThroughEdits(10, edits))
        assertEquals(11, mapOffsetThroughEdits(14, edits))
    }
}
