/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.model

import androidx.compose.ui.text.TextRange
import io.askimo.core.search.workspace.TextEdit
import io.askimo.ui.agent.common.model.AgentRecordedEdit

internal data class EditorHistoryEntry(
    val text: String,
    val selection: TextRange,
)

internal data class EditorHistoryStep(
    val value: EditorHistoryEntry,
    val undoHistory: List<EditorHistoryEntry>,
    val redoHistory: List<EditorHistoryEntry>,
)

private fun EditorHistoryEntry.withValidSelection() = copy(
    selection = TextRange(
        selection.start.coerceIn(0, text.length),
        selection.end.coerceIn(0, text.length),
    ),
)

internal fun List<EditorHistoryEntry>.appendSnapshot(
    snapshot: EditorHistoryEntry,
    limit: Int,
    maxChars: Int,
): List<EditorHistoryEntry> {
    val retained = mutableListOf<EditorHistoryEntry>()
    var totalChars = 0
    for (entry in (this + snapshot).asReversed()) {
        if (retained.size == limit || totalChars + entry.text.length > maxChars) break
        retained += entry
        totalChars += entry.text.length
    }
    return retained.asReversed()
}

internal fun undoEditorHistory(
    current: EditorHistoryEntry,
    undoHistory: List<EditorHistoryEntry>,
    redoHistory: List<EditorHistoryEntry>,
    limit: Int,
    maxChars: Int,
): EditorHistoryStep? {
    val restored = undoHistory.lastOrNull() ?: return null
    return EditorHistoryStep(
        value = restored.withValidSelection(),
        undoHistory = undoHistory.dropLast(1),
        redoHistory = redoHistory.appendSnapshot(current, limit, maxChars),
    )
}

/**
 * Pushes one undo entry per recorded edit onto [undoHistory] and returns the new history and
 * [selection] moved through the edits, so text outside the replaced ranges keeps its selection.
 */
internal fun recordEditsInHistory(
    edits: List<AgentRecordedEdit>,
    selection: TextRange,
    undoHistory: List<EditorHistoryEntry>,
    limit: Int,
    maxChars: Int,
): Pair<List<EditorHistoryEntry>, TextRange> {
    var history = undoHistory
    var mapped = selection
    edits.forEach { edit ->
        history = history.appendSnapshot(EditorHistoryEntry(edit.before, mapped), limit, maxChars)
        mapped = TextRange(
            mapOffsetThroughEdits(mapped.start, edit.edits).coerceIn(0, edit.after.length),
            mapOffsetThroughEdits(mapped.end, edit.edits).coerceIn(0, edit.after.length),
        )
    }
    return history to mapped
}

/**
 * Where [offset] lands after [edits]: offsets before an edit stay, offsets after it shift by its
 * length change, and offsets inside it are kept within the new text.
 */
internal fun mapOffsetThroughEdits(offset: Int, edits: List<TextEdit>): Int {
    var delta = 0
    for (edit in edits.sortedBy { it.start }) {
        if (offset <= edit.start) break
        if (offset < edit.end) return edit.start + delta + minOf(offset - edit.start, edit.newText.length)
        delta += edit.newText.length - (edit.end - edit.start)
    }
    return offset + delta
}

internal fun redoEditorHistory(
    current: EditorHistoryEntry,
    undoHistory: List<EditorHistoryEntry>,
    redoHistory: List<EditorHistoryEntry>,
    limit: Int,
    maxChars: Int,
): EditorHistoryStep? {
    val restored = redoHistory.lastOrNull() ?: return null
    return EditorHistoryStep(
        value = restored.withValidSelection(),
        undoHistory = undoHistory.appendSnapshot(current, limit, maxChars),
        redoHistory = redoHistory.dropLast(1),
    )
}
