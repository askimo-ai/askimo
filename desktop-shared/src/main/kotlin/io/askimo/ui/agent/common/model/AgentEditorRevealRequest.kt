/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.common.model

import androidx.compose.ui.text.TextRange
import io.askimo.core.search.workspace.WorkspaceSearchOffsets

/**
 * Asks the editor for [path] to select a Find in Files match, a code navigation location, or a
 * line opened from a link or Go to Line. [line] is 1-based; the columns are 0-based UTF-16 offsets
 * within the line, without a leading BOM (see [WorkspaceSearchOffsets]). A link may set [endLine]
 * to select whole lines [line]..[endLine] instead (see [agentEditorLineRange]). [id] differs for
 * every click, so revealing the same match twice still navigates. [origin] tells which panel to
 * mark stale when the text moved.
 */
internal data class AgentEditorRevealRequest(
    val id: Long,
    val path: String,
    val line: Int,
    val startColumn: Int,
    val endColumn: Int,
    val matchedText: String,
    val origin: AgentEditorRevealOrigin = AgentEditorRevealOrigin.SEARCH,
    val endLine: Int? = null,
)

/**
 * Where an [AgentEditorRevealRequest] came from. A [LINK], [GO_TO_LINE] or [DEBUGGER] that misses marks
 * nothing stale. A [DEBUGGER] request puts the caret on the line a stopped program is on, without selecting text.
 */
internal enum class AgentEditorRevealOrigin { SEARCH, CODE_NAVIGATION, LINK, GO_TO_LINE, DEBUGGER }

/**
 * Whole lines [startLine]..[endLine] (1-based) of [text], selected backwards so the caret, which
 * the editor scrolls to, rests at the start of [startLine]. An [endLine] past the end of [text] is
 * clamped; null when [startLine] is not in [text].
 */
internal fun agentEditorLineRange(text: String, startLine: Int, endLine: Int): TextRange? {
    val lineStarts = lineStartOffsets(text)
    if (startLine !in 1..lineStarts.size) return null
    val lastLine = endLine.coerceIn(startLine, lineStarts.size)
    val start = lineStarts[startLine - 1] + WorkspaceSearchOffsets.bomShift(text, startLine)
    val lineEnd = if (lastLine < lineStarts.size) lineStarts[lastLine] - 1 else text.length
    val end = if (lineEnd > start && text[lineEnd - 1] == '\r') lineEnd - 1 else lineEnd
    return TextRange(end, start)
}

/**
 * The range of [text] to select for a search match, or null when the text there no longer
 * equals [matchedText] (the file changed after the search). [matchedText] may be a prefix of
 * the match when the match was too long to keep whole.
 */
internal fun agentEditorRevealRange(
    text: String,
    line: Int,
    startColumn: Int,
    endColumn: Int,
    matchedText: String,
): TextRange? {
    if (line < 1 || startColumn < 0 || endColumn < startColumn || matchedText.length > endColumn - startColumn) return null
    val lineStarts = lineStartOffsets(text)
    if (line > lineStarts.size) return null
    val lineStart = lineStarts[line - 1] + WorkspaceSearchOffsets.bomShift(text, line)
    val lineEnd = if (line < lineStarts.size) lineStarts[line] - 1 else text.length
    val start = lineStart + startColumn
    val end = lineStart + endColumn
    if (end > lineEnd || !text.regionMatches(start, matchedText, 0, matchedText.length)) return null
    return TextRange(start, end)
}
