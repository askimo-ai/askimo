/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.debug.state

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import io.askimo.core.debug.DebugSession
import io.askimo.core.debug.DebugState
import io.askimo.core.debug.DebugVariable
import kotlinx.coroutines.flow.StateFlow

/** What the debug pane shows and drives for one debug run: its [session], and how the run ended. */
@Stable
class DebugRun internal constructor(
    val sessionId: String,
    private val session: DebugSession,
) {
    val state: StateFlow<DebugState> get() = session.state

    /** True once the program's process ended before the debugger ever connected, such as a build that failed. */
    var hasExitedEarly by mutableStateOf(false)
        internal set

    fun resume() {
        session.resume()
    }

    fun stepOver() {
        session.stepOver()
    }

    fun stepInto() {
        session.stepInto()
    }

    fun stepOut() {
        session.stepOut()
    }

    fun selectFrame(index: Int) {
        session.selectFrame(index)
    }

    suspend fun expand(variable: DebugVariable): List<DebugVariable> = session.expand(variable)

    internal fun close() {
        session.close()
    }
}
