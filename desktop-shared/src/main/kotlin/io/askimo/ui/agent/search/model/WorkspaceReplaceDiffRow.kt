/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.search.model

import io.askimo.core.search.workspace.PlannedEdit
import io.askimo.core.search.workspace.WorkspaceSearchOffsets

/** One row of the side-by-side replace diff. */
internal sealed interface WorkspaceReplaceDiffRow {
    /** A line before and after Replace; [changes] are the replaced ranges in each, empty for context lines. */
    data class Line(
        val line: Int,
        val before: String,
        val after: String,
        val beforeChanges: List<IntRange>,
        val afterChanges: List<IntRange>,
    ) : WorkspaceReplaceDiffRow

    /** Unchanged lines left out between two changed regions. */
    data class Gap(val lineCount: Int) : WorkspaceReplaceDiffRow
}

/**
 * Side-by-side rows for [planned] edits of [text]: each changed line before and after, with
 * [contextLines] unchanged lines around changes and a [WorkspaceReplaceDiffRow.Gap] for the rest.
 * Edits never span lines, so lines before and after line up one to one.
 */
internal fun diffRows(text: String, planned: List<PlannedEdit>, contextLines: Int): List<WorkspaceReplaceDiffRow> {
    val lineStarts = mutableListOf(0)
    text.forEachIndexed { index, c -> if (c == '\n') lineStarts += index + 1 }
    // Like search, a final line break doesn't start another line.
    val lineCount = if (text.endsWith('\n')) lineStarts.size - 1 else lineStarts.size

    val editsByLine = planned.groupBy { it.line }
    val shown = sortedSetOf<Int>()
    editsByLine.keys.forEach { line ->
        shown.addAll(maxOf(1, line - contextLines)..minOf(lineCount, line + contextLines))
    }
    val rows = mutableListOf<WorkspaceReplaceDiffRow>()
    var previous = 0
    for (line in shown) {
        if (line > previous + 1) rows += WorkspaceReplaceDiffRow.Gap(line - previous - 1)
        previous = line
        val before = replaceDiffLineText(text, lineStarts, line)
        val edits = editsByLine[line].orEmpty()
        rows += if (edits.isEmpty()) {
            WorkspaceReplaceDiffRow.Line(line, before, before, emptyList(), emptyList())
        } else {
            changedLineRow(line, before, edits)
        }
    }
    if (shown.isNotEmpty() && previous < lineCount) rows += WorkspaceReplaceDiffRow.Gap(lineCount - previous)
    return rows
}

/** Columns, like search's, don't count a leading BOM on line 1. */
private fun replaceDiffLineText(text: String, lineStarts: List<Int>, line: Int): String {
    val start = lineStarts[line - 1] + if (line == 1) WorkspaceSearchOffsets.leadingBomLength(text) else 0
    var end = if (line < lineStarts.size) lineStarts[line] - 1 else text.length
    if (end > start && text[end - 1] == '\r') end--
    return text.substring(start, end).displayable()
}

/** The row for [line] with [edits] applied to its displayable text [before]. */
private fun changedLineRow(line: Int, before: String, edits: List<PlannedEdit>): WorkspaceReplaceDiffRow.Line {
    val after = StringBuilder()
    val beforeChanges = mutableListOf<IntRange>()
    val afterChanges = mutableListOf<IntRange>()
    var cursor = 0
    edits.forEach { edit ->
        val start = edit.startColumn
        val end = edit.endColumn
        after.append(before, cursor, start)
        val replacement = edit.edit.newText.displayable()
        afterChanges += after.length until after.length + replacement.length
        after.append(replacement)
        beforeChanges += start until end
        cursor = end
    }
    after.append(before, cursor, before.length)
    return WorkspaceReplaceDiffRow.Line(line, before, after.toString(), beforeChanges, afterChanges)
}

/** One character per character, so ranges stay valid: tabs and BOMs become spaces, line breaks become ⏎. */
private fun String.displayable(): String = buildString(length) {
    this@displayable.forEach { c ->
        append(
            when (c) {
                '\t', '\uFEFF' -> ' '
                '\n', '\r' -> '⏎'
                else -> c
            },
        )
    }
}
