/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.debug.state

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.unit.IntOffset
import io.askimo.core.debug.Breakpoint
import java.io.File

/** A message about a click in the gutter, shown next to the pointer until it is dismissed. */
enum class BreakpointNotice {
    /** The workspace has the most breakpoints it keeps. */
    LIMIT_REACHED,
}

/**
 * What one editor's gutter shows besides the breakpoints: the line under the pointer, and a notice about a click.
 * Lines here are 1-based, like [BreakpointStore]'s.
 */
@Stable
class BreakpointGutterState internal constructor(
    private val store: BreakpointStore,
    private val file: File,
) {
    /** The line the pointer is over in the gutter's number column, or null. */
    var hoveredLine by mutableStateOf<Int?>(null)
        private set

    /** Where the pointer is, in the gutter's pixels, for placing a tooltip. */
    var pointer by mutableStateOf(IntOffset.Zero)
        private set

    var notice by mutableStateOf<BreakpointNotice?>(null)
        private set

    fun hover(line: Int?, position: IntOffset) {
        hoveredLine = line
        pointer = position
    }

    /** Toggles the breakpoint on [line]; a click that can't add one says why through [notice]. */
    fun toggle(line: Int, position: IntOffset = pointer) {
        notice = null
        when (store.toggle(file, line)) {
            BreakpointToggle.LIMIT_REACHED -> {
                pointer = position
                notice = BreakpointNotice.LIMIT_REACHED
            }

            BreakpointToggle.ADDED, BreakpointToggle.REMOVED, BreakpointToggle.UNAVAILABLE -> Unit
        }
    }

    /** Turns the breakpoint on [line] on or off; does nothing when the line has none. */
    fun setEnabled(line: Int, isEnabled: Boolean) {
        store.setEnabled(listOf(Breakpoint(file.toPath().toAbsolutePath().normalize(), line)), isEnabled)
    }

    fun dismissNotice() {
        notice = null
    }
}

/** The gutter state of the editor of [file], or null where [store] is null. */
@Composable
fun rememberBreakpointGutterState(store: BreakpointStore?, file: File): BreakpointGutterState? = remember(store, file) {
    store?.let { BreakpointGutterState(it, file) }
}
