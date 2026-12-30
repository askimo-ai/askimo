/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.model

import androidx.compose.ui.text.TextLayoutResult

/** A horizontal underline from [left] to [right] at [y], in text layout coordinates. */
internal data class EditorUnderlineSegment(val left: Float, val right: Float, val y: Float)

/**
 * Underline segments for the displayed range [start, end) of [layout], one per visual line, so
 * a symbol split by soft wrapping is underlined on both lines. Each line sits [gap] below the
 * baseline, kept above the line bottom.
 */
internal fun editorUnderlineSegments(layout: TextLayoutResult, start: Int, end: Int, gap: Float): List<EditorUnderlineSegment> {
    val length = layout.layoutInput.text.length
    val from = start.coerceIn(0, length)
    val to = end.coerceIn(from, length)
    if (from == to) return emptyList()
    return (layout.getLineForOffset(from)..layout.getLineForOffset(to - 1)).mapNotNull { line ->
        val segmentStart = maxOf(from, layout.getLineStart(line))
        val segmentEnd = minOf(to, layout.getLineEnd(line))
        if (segmentStart >= segmentEnd) {
            null
        } else {
            val first = layout.getBoundingBox(segmentStart)
            val last = layout.getBoundingBox(segmentEnd - 1)
            val y = minOf(layout.getLineBaseline(line) + gap, layout.getLineBottom(line) - 1f)
            EditorUnderlineSegment(minOf(first.left, last.left), maxOf(first.right, last.right), y)
        }
    }
}
