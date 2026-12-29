/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.debug.model

/**
 * Where the breakpoints on the 1-based [lines] of a file are after its text changed from [oldText] to [newText], so
 * that each stays on its statement while lines are added or removed above it.
 *
 * The change is the span between the texts' common start and common end. Inserting lines above a line moves it down,
 * and so does a line break typed at the start of a line, which pushes that line's code down. A breakpoint stays on
 * the line it is on when the edit keeps the start of that line. One whose line was deleted, or merged into another
 * line by an edit that cut into it, is dropped.
 */
fun shiftBreakpointLines(lines: Set<Int>, oldText: String, newText: String): Set<Int> {
    if (lines.isEmpty() || oldText == newText) return lines
    val change = TextChange.between(oldText, newText)
    val lineCount = newText.count { it == '\n' } + 1
    return buildSet {
        for (line in lines) {
            val moved = change.moved(line - 1)?.plus(1)
            if (moved != null && moved <= lineCount) add(moved)
        }
    }
}

/** The span `[start, oldEnd)` of the old text that `[start, newEnd)` of the new text replaced. */
private class TextChange(
    private val firstLine: Int,
    private val lastLine: Int,
    private val isAtLineStart: Boolean,
    private val isAtLineEnd: Boolean,
    private val insertedBreaks: Int,
) {
    private val removedBreaks = lastLine - firstLine

    /** The new 0-based index of the old line [index], or null when its code is gone. */
    fun moved(index: Int): Int? {
        val afterRemoval = afterRemoval(index) ?: return null
        return afterInsertion(afterRemoval)
    }

    /** Removing the old span: lines wholly inside it are gone, and the last line joins the first. */
    private fun afterRemoval(index: Int): Int? = when {
        removedBreaks == 0 || index < firstLine -> index
        index > lastLine -> index - removedBreaks
        index == lastLine -> if (isAtLineEnd) index - removedBreaks else null
        index == firstLine -> if (isAtLineStart) null else index
        else -> null
    }

    /** Inserting the new span at the start: lines below move down; the first only when the span starts a line. */
    private fun afterInsertion(index: Int): Int = when {
        insertedBreaks == 0 || index < firstLine -> index
        index == firstLine && !isAtLineStart -> index
        else -> index + insertedBreaks
    }

    companion object {
        fun between(oldText: String, newText: String): TextChange {
            var start = 0
            val shorter = minOf(oldText.length, newText.length)
            while (start < shorter && oldText[start] == newText[start]) start++
            var oldEnd = oldText.length
            var newEnd = newText.length
            while (oldEnd > start && newEnd > start && oldText[oldEnd - 1] == newText[newEnd - 1]) {
                oldEnd--
                newEnd--
            }
            val firstLine = oldText.breaksIn(0, start)
            return TextChange(
                firstLine = firstLine,
                lastLine = firstLine + oldText.breaksIn(start, oldEnd),
                isAtLineStart = start == 0 || oldText[start - 1] == '\n',
                isAtLineEnd = oldEnd == 0 || oldText[oldEnd - 1] == '\n',
                insertedBreaks = newText.breaksIn(start, newEnd),
            )
        }

        private fun String.breaksIn(from: Int, to: Int): Int {
            var count = 0
            for (index in from until to) if (this[index] == '\n') count++
            return count
        }
    }
}
