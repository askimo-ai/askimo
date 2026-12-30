/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.debug.view

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.unit.dp
import io.askimo.ui.common.theme.AppColors

private val ARROW_WIDTH = 8.dp
private val ARROW_HEIGHT = 10.dp

/** The colors of the line a stopped program is on: [line] behind the text, and [arrow] in the gutter. */
internal class ExecutionLineColors(val line: Color, val arrow: Color)

@Composable
internal fun rememberExecutionLineColors(): ExecutionLineColors {
    val line = AppColors.executionLineColor()
    val arrow = AppColors.executionArrowColor()
    return remember(line, arrow) { ExecutionLineColors(line, arrow) }
}

/** Draws the arrow that marks the execution line, its left edge [left] pixels in and centered on [centerY]. */
internal fun DrawScope.drawExecutionArrow(left: Float, centerY: Float, color: Color) {
    val width = ARROW_WIDTH.toPx()
    val halfHeight = ARROW_HEIGHT.toPx() / 2
    val arrow = Path().apply {
        moveTo(left, centerY - halfHeight)
        lineTo(left + width, centerY)
        lineTo(left, centerY + halfHeight)
        close()
    }
    drawPath(arrow, color)
}

/** Fills the whole width of the rows between [top] and [bottom] with the execution line's background. */
internal fun DrawScope.drawExecutionLineBackground(top: Float, bottom: Float, color: Color) {
    drawRect(color = color, topLeft = Offset(0f, top), size = Size(size.width, bottom - top))
}
