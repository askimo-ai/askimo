/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.view

import androidx.compose.ui.text.TextLayoutResult
import io.askimo.ui.agent.model.EditorFoldingTransformation

/**
 * The top and bottom of the 1-based [line] in the text layout, across every row it wraps over. [lineStarts] are the
 * offsets of the lines of the text, [textLength] its length. Null when the layout doesn't hold the line.
 */
internal fun executionLineSpan(
    layout: TextLayoutResult,
    folding: EditorFoldingTransformation,
    lineStarts: IntArray,
    textLength: Int,
    line: Int,
): Pair<Float, Float>? {
    val index = line - 1
    if (index !in lineStarts.indices) return null
    val displayedLength = layout.layoutInput.text.length
    val lastOriginalOffset = if (index + 1 < lineStarts.size) lineStarts[index + 1] - 1 else textLength
    val firstOffset = folding.offsetMapping.originalToTransformed(lineStarts[index]).coerceIn(0, displayedLength)
    val lastOffset = folding.offsetMapping.originalToTransformed(lastOriginalOffset).coerceIn(0, displayedLength)
    val firstRow = layout.getLineForOffset(firstOffset)
    val lastRow = layout.getLineForOffset(lastOffset).coerceAtLeast(firstRow)
    return layout.getLineTop(firstRow) to layout.getLineBottom(lastRow)
}
