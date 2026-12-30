/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.core.debug

import kotlinx.coroutines.flow.StateFlow

/** What the UI drives while a program is attached to a debugger. Commands return at once; [state] reports the result. */
interface DebugSession {
    val state: StateFlow<DebugState>

    /** How each requested breakpoint stands. A breakpoint that was never requested has no entry. */
    val breakpointStatus: StateFlow<Map<Breakpoint, BreakpointStatus>>

    /** The commands below do nothing unless the state is [DebugState.Paused]. */
    fun resume()

    fun stepOver()

    fun stepInto()

    fun stepOut()

    /** Shows the variables of the frame at [index] of the current stop. */
    fun selectFrame(index: Int)

    /** The children of [variable] (fields or array elements). Empty once the program has moved on from its stop. */
    suspend fun expand(variable: DebugVariable): List<DebugVariable>

    /** Disconnects. A program that is waiting or stopped continues; the session never ends the process. */
    fun close()
}
