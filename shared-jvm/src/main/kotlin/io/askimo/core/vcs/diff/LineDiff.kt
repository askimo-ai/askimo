/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.vcs.diff

import com.github.difflib.DiffUtils
import com.github.difflib.algorithm.DiffAlgorithmListener
import com.github.difflib.patch.DeltaType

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

/** Adapts java-diff-utils' Myers diff into the editor's simple gutter-marker model. */
object LineDiff {
    const val DEFAULT_MAX_LINES = 20_000
    const val DEFAULT_MAX_EDITS = 2_000

    /**
     * Changes that turn [baseline] into [current], or null when either input exceeds [maxLines].
     * CRLF and LF are treated identically; a terminal newline does not create an extra line.
     */
    fun compute(
        baseline: String,
        current: String,
        maxLines: Int = DEFAULT_MAX_LINES,
    ): List<LineChange>? {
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
        if (prefix == oldLines.size && prefix == newLines.size) return emptyList()

        val oldMiddle = oldLines.subList(prefix, oldLines.size - suffix)
        val newMiddle = newLines.subList(prefix, newLines.size - suffix)
        val patch = try {
            DiffUtils.diff(
                oldMiddle,
                newMiddle,
                object : DiffAlgorithmListener {
                    override fun diffStart() = Unit

                    override fun diffStep(steps: Int, totalSteps: Int) {
                        if (steps > DEFAULT_MAX_EDITS) throw DiffLimitExceeded()
                    }

                    override fun diffEnd() = Unit
                },
            )
        } catch (_: DiffLimitExceeded) {
            return null
        }

        return patch.deltas.map { delta ->
            val start = prefix + delta.target.position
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

    private class DiffLimitExceeded : RuntimeException(null, null, false, false)
}
