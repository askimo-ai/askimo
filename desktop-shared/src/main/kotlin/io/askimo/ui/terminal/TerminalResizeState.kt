/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.terminal

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * The drag in progress on the terminal panel's resize handle. While dragging, the panel shows
 * [displayHeight] and the saved height stays untouched until [end] returns the final one.
 */
@Stable
internal class TerminalResizeState {
    private var accumulatedDragY by mutableFloatStateOf(0f)
    private var isDragging by mutableStateOf(false)

    fun displayHeight(panelHeight: Dp, density: Density): Dp = if (isDragging) {
        (panelHeight - with(density) { accumulatedDragY.toDp() })
            .coerceIn(MIN_TERMINAL_PANEL_HEIGHT_DP.dp, MAX_TERMINAL_PANEL_HEIGHT_DP.dp)
    } else {
        panelHeight
    }

    fun start() {
        isDragging = true
        accumulatedDragY = 0f
    }

    /** Adds [deltaY] pixels; upward drags are negative and make the panel taller. */
    fun drag(deltaY: Float) {
        accumulatedDragY += deltaY
    }

    /** Finishes the drag and returns the height to save, or null when the handle did not move. */
    fun end(panelHeight: Dp, density: Density): Dp? {
        val newHeight = accumulatedDragY.takeIf { it != 0f }?.let { panelHeight - with(density) { it.toDp() } }
        cancel()
        return newHeight
    }

    fun cancel() {
        isDragging = false
        accumulatedDragY = 0f
    }
}
