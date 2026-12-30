/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.model

import androidx.compose.ui.text.TextRange
import io.askimo.core.search.workspace.TextEdit
import io.askimo.ui.agent.common.model.AgentRecordedEdit
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class EditorHistoryTest {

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
