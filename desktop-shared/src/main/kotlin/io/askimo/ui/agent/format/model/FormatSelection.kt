/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.format.model

import androidx.compose.ui.text.TextRange

/**
 * Moves [selection] from [before] to [after], two texts that differ only in whitespace, so it stays next to the
 * same characters. A caret inside the indentation keeps its column, up to the new indentation's end.
 */
internal fun mapSelectionThroughWhitespaceChange(before: String, after: String, selection: TextRange): TextRange {
    val start = mapOffsetThroughWhitespaceChange(before, after, selection.start)
    val end = if (selection.end == selection.start) start else mapOffsetThroughWhitespaceChange(before, after, selection.end)
    return TextRange(start, end)
}

internal fun mapOffsetThroughWhitespaceChange(before: String, after: String, offset: Int): Int {
    val target = offset.coerceIn(0, before.length)
    var characters = 0
    var gapStart = 0
    for (index in 0 until target) {
        if (!before[index].isWhitespace()) {
            characters++
            gapStart = index + 1
        }
    }
    val gap = before.substring(gapStart, target)
    val lineBreaks = gap.count { it == '\n' }
    val column = gap.length - (gap.lastIndexOf('\n') + 1)

    var afterGapStart = 0
    var seen = 0
    while (seen < characters && afterGapStart < after.length) {
        if (!after[afterGapStart].isWhitespace()) seen++
        afterGapStart++
    }
    var afterGapEnd = afterGapStart
    while (afterGapEnd < after.length && after[afterGapEnd].isWhitespace()) afterGapEnd++
    val afterLineBreaks = (afterGapStart until afterGapEnd).filter { after[it] == '\n' }
    val lineStart = when {
        lineBreaks == 0 -> afterGapStart
        afterLineBreaks.isEmpty() -> afterGapEnd
        else -> afterLineBreaks[minOf(lineBreaks, afterLineBreaks.size) - 1] + 1
    }
    val lineEnd = afterLineBreaks.firstOrNull { it >= lineStart } ?: afterGapEnd
    return minOf(lineStart + column, lineEnd)
}
