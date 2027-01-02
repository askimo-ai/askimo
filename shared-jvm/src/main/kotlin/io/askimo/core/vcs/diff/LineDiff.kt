/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.vcs.diff

import com.github.difflib.DiffUtils
import com.github.difflib.UnifiedDiffUtils
import com.github.difflib.algorithm.DiffAlgorithmListener
import com.github.difflib.patch.DeltaType
import com.github.difflib.patch.Patch

enum class LineChangeType {
    ADDED,
    MODIFIED,
    DELETED,
}

/**
 * A line change in the current text, using 0-based line numbers. [startLine] until [endLine]
 * (exclusive) are affected current lines. For [LineChangeType.DELETED] the range is empty and
 * [startLine] identifies the line after which deleted content used to be.
 */
data class LineChange(
    val type: LineChangeType,
    val startLine: Int,
    val endLine: Int,
)

/**
 * A [change] with the lines it replaced: [removedLines] were in the baseline where [change] is now
 * (empty for [LineChangeType.ADDED]).
 */
data class LineHunk(
    val change: LineChange,
    val removedLines: List<String>,
) {
    val addedCount: Int get() = change.endLine - change.startLine
}

/**
 * A unified patch and its line changes. When [isTruncated], [patch] was cut at the last full line
 * within the patch limits; [added] and [removed] always count the whole change.
 */
data class UnifiedLineDiff(
    val changes: List<LineChange>,
    val patch: String,
    val isTruncated: Boolean = false,
    val added: Int = 0,
    val removed: Int = 0,
)

/** A patch shown in part: [shownLines] patch lines, out of a change of [added] and [removed] lines. */
data class GitDiffTruncation(val shownLines: Int, val added: Int, val removed: Int)

/** The summary for a cut working-tree patch, or null when the whole patch is shown. */
fun UnifiedLineDiff.truncation(): GitDiffTruncation? = if (isTruncated) {
    GitDiffTruncation(shownLines = patch.count { it == '\n' }, added = added, removed = removed)
} else {
    null
}

/** Adapts java-diff-utils' Myers diff into the editor's simple gutter-marker model. */
object LineDiff {
    const val DEFAULT_MAX_LINES = 20_000
    const val DEFAULT_MAX_EDITS = 2_000
    const val DEFAULT_MAX_PATCH_CHARS = 200_000
    private const val UNIFIED_CONTEXT_LINES = 3

    /**
     * Changes that turn [baseline] into [current], or null when either input exceeds [maxLines]
     * or the change needs more than [maxEdits] edit steps.
     * CRLF and LF are treated identically; a terminal newline does not create an extra line.
     */
    fun compute(
        baseline: String,
        current: String,
        maxLines: Int = DEFAULT_MAX_LINES,
        maxEdits: Int = DEFAULT_MAX_EDITS,
    ): List<LineChange>? {
        val (patch, prefix) = trimmedPatch(baseline, current, maxLines, maxEdits) ?: return null
        return lineChanges(patch, prefix)
    }

    /**
     * Like [compute], with the baseline lines each change replaced, or null over the same limits.
     */
    fun computeHunks(
        baseline: String,
        current: String,
        maxLines: Int = DEFAULT_MAX_LINES,
        maxEdits: Int = DEFAULT_MAX_EDITS,
    ): List<LineHunk>? {
        val (patch, prefix) = trimmedPatch(baseline, current, maxLines, maxEdits) ?: return null
        return lineChanges(patch, prefix).zip(patch.deltas) { change, delta -> LineHunk(change, delta.source.lines.toList()) }
    }

    /** The patch of the lines between the common prefix and suffix, and the prefix's length. */
    private fun trimmedPatch(baseline: String, current: String, maxLines: Int, maxEdits: Int): Pair<Patch<String>, Int>? {
        val oldLines = splitLines(baseline)
        val newLines = splitLines(current)
        if (oldLines.size > maxLines || newLines.size > maxLines) return null

        var prefix = 0
        val commonLimit = minOf(oldLines.size, newLines.size)
        while (prefix < commonLimit && oldLines[prefix] == newLines[prefix]) prefix++
        var suffix = 0
        while (
            suffix < commonLimit - prefix &&
            oldLines[oldLines.lastIndex - suffix] == newLines[newLines.lastIndex - suffix]
        ) {
            suffix++
        }
        val oldMiddle = oldLines.subList(prefix, oldLines.size - suffix)
        val newMiddle = newLines.subList(prefix, newLines.size - suffix)
        val patch = try {
            DiffUtils.diff(oldMiddle, newMiddle, editLimitListener(maxEdits))
        } catch (_: DiffLimitExceeded) {
            return null
        }
        return patch to prefix
    }

    /**
     * Builds a unified patch and its line changes, or null when either input exceeds [maxLines]
     * or the change needs more than [maxEdits] edit steps. A patch longer than [maxPatchLines] or
     * [maxPatchChars] is cut at the last full line that fits and marked truncated. File names are
     * display labels, not paths used to access files.
     */
    fun computeUnified(
        baseline: String,
        current: String,
        oldFileName: String,
        newFileName: String = oldFileName,
        maxLines: Int = DEFAULT_MAX_LINES,
        maxPatchChars: Int = DEFAULT_MAX_PATCH_CHARS,
        maxPatchLines: Int = Int.MAX_VALUE,
        maxEdits: Int = DEFAULT_MAX_EDITS,
    ): UnifiedLineDiff? {
        val oldLines = splitLines(baseline)
        val newLines = splitLines(current)
        if (oldLines.size > maxLines || newLines.size > maxLines) return null
        if (oldLines == newLines) return UnifiedLineDiff(emptyList(), "")

        val patch = try {
            DiffUtils.diff(oldLines, newLines, editLimitListener(maxEdits))
        } catch (_: DiffLimitExceeded) {
            return null
        }
        val unifiedLines = UnifiedDiffUtils.generateUnifiedDiff(
            oldFileName.lineSafe(),
            newFileName.lineSafe(),
            oldLines,
            patch,
            UNIFIED_CONTEXT_LINES,
        )
        val (unifiedPatch, truncated) = joinWithinLimits(unifiedLines, maxPatchLines, maxPatchChars)

        return UnifiedLineDiff(
            changes = lineChanges(patch),
            patch = unifiedPatch,
            isTruncated = truncated,
            added = patch.deltas.sumOf { it.target.lines.size },
            removed = patch.deltas.sumOf { it.source.lines.size },
        )
    }

    /**
     * [text] with [hunk] undone: its current lines replaced by the lines it removed. [hunk] must come from a diff
     * against [text]. Keeps [text]'s line ending (CRLF when it has one) and whether it ends with a newline.
     */
    fun undoHunk(text: String, hunk: LineHunk): String {
        val eol = if (text.contains("\r\n")) "\r\n" else "\n"
        val lineCount = splitLines(text).size
        val starts = lineStarts(text)
        fun offsetOf(line: Int) = if (line < lineCount) starts[line] else text.length
        var start = offsetOf(hunk.change.startLine)
        val end = offsetOf(hunk.change.endLine)
        val removed = hunk.removedLines
        var replacement = removed.joinToString("") { it + eol }
        // The last line has no newline: what now ends the text must not gain one, and must not leave one behind.
        if (end == text.length && text.isNotEmpty() && !text.endsWith('\n')) {
            when {
                start == text.length -> replacement = eol + removed.joinToString(eol)
                removed.isEmpty() -> start = withoutNewlineBefore(text, start)
                else -> replacement = replacement.removeSuffix(eol)
            }
        }
        return text.substring(0, start) + replacement + text.substring(end)
    }

    private fun lineStarts(text: String): IntArray {
        val starts = mutableListOf(0)
        text.forEachIndexed { index, char -> if (char == '\n') starts += index + 1 }
        return starts.toIntArray()
    }

    private fun withoutNewlineBefore(text: String, offset: Int): Int = when {
        offset >= 2 && text[offset - 1] == '\n' && text[offset - 2] == '\r' -> offset - 2
        offset >= 1 && text[offset - 1] == '\n' -> offset - 1
        else -> offset
    }

    /** Every existing line in [text] is added when there is no committed version. */
    fun allAdded(text: String): List<LineChange> {
        val count = splitLines(text).size
        return if (count == 0) emptyList() else listOf(LineChange(LineChangeType.ADDED, 0, count))
    }

    internal fun splitLines(text: String): List<String> {
        if (text.isEmpty()) return emptyList()
        val lines = text.split('\n').map { it.removeSuffix("\r") }
        return if (text.endsWith('\n')) lines.dropLast(1) else lines
    }

    private fun editLimitListener(maxEdits: Int) = object : DiffAlgorithmListener {
        override fun diffStart() = Unit

        override fun diffStep(steps: Int, totalSteps: Int) {
            if (steps > maxEdits) throw DiffLimitExceeded()
        }

        override fun diffEnd() = Unit
    }

    /** Joins [lines] with a newline after each, keeping only the full lines that fit both limits. */
    private fun joinWithinLimits(lines: List<String>, maxLines: Int, maxChars: Int): Pair<String, Boolean> {
        val builder = StringBuilder()
        lines.forEachIndexed { index, line ->
            if (index >= maxLines || builder.length + line.length + 1 > maxChars) {
                return builder.toString() to true
            }
            builder.append(line).append('\n')
        }
        return builder.toString() to false
    }

    private fun lineChanges(
        patch: Patch<String>,
        lineOffset: Int = 0,
    ): List<LineChange> = patch.deltas.map { delta ->
        val start = lineOffset + delta.target.position
        val end = start + delta.target.lines.size
        val type = when (delta.type) {
            DeltaType.INSERT -> LineChangeType.ADDED
            DeltaType.CHANGE -> LineChangeType.MODIFIED
            DeltaType.DELETE -> LineChangeType.DELETED
            DeltaType.EQUAL -> error("DiffUtils does not include equal deltas")
            null -> error("DiffUtils returned a delta without a type")
        }
        LineChange(type, start, end)
    }

    private fun String.lineSafe(): String = replace('\n', '_').replace('\r', '_')

    private class DiffLimitExceeded : RuntimeException(null, null, false, false)
}
