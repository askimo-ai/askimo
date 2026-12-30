/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.debug.state

import io.askimo.core.debug.Breakpoint
import io.askimo.core.debug.BreakpointStatus
import io.askimo.core.debug.DebugAdapter
import io.askimo.core.debug.DebugFrame
import io.askimo.core.debug.DebugSession
import io.askimo.core.debug.DebugSourceResolver
import io.askimo.core.debug.DebugState
import io.askimo.core.debug.DebugVariable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.nio.file.Path
import java.util.concurrent.CopyOnWriteArrayList

/** A debug session the test drives: it records the commands the UI sends and shows whatever state it is given. */
internal class FakeDebugSession : DebugSession {
    private val mutableState = MutableStateFlow<DebugState>(DebugState.Connecting)
    private val mutableStatuses = MutableStateFlow<Map<Breakpoint, BreakpointStatus>>(emptyMap())

    override val state: StateFlow<DebugState> = mutableState.asStateFlow()
    override val breakpointStatus: StateFlow<Map<Breakpoint, BreakpointStatus>> = mutableStatuses.asStateFlow()

    val commands = CopyOnWriteArrayList<String>()
    val children = mutableMapOf<Long, List<DebugVariable>>()
    var isClosed = false
        private set

    fun show(state: DebugState) {
        mutableState.value = state
    }

    fun report(statuses: Map<Breakpoint, BreakpointStatus>) {
        mutableStatuses.value = statuses
    }

    override fun resume() {
        commands += "resume"
    }

    override fun stepOver() {
        commands += "stepOver"
    }

    override fun stepInto() {
        commands += "stepInto"
    }

    override fun stepOut() {
        commands += "stepOut"
    }

    override fun selectFrame(index: Int) {
        commands += "selectFrame:$index"
    }

    override suspend fun expand(variable: DebugVariable): List<DebugVariable> {
        commands += "expand:${variable.id}"
        return children[variable.id].orEmpty()
    }

    override fun close() {
        isClosed = true
        mutableState.value = DebugState.Ended(null)
    }
}

internal class FakeDebugAdapter : DebugAdapter {
    val sessions = CopyOnWriteArrayList<FakeDebugSession>()
    val ports = CopyOnWriteArrayList<Int>()

    override fun attach(port: Int, sources: DebugSourceResolver, breakpoints: StateFlow<List<Breakpoint>>): DebugSession {
        ports += port
        return FakeDebugSession().also(sessions::add)
    }
}

internal fun paused(
    file: Path?,
    line: Int,
    stop: Long = 1,
    selected: Int = 0,
    variables: List<DebugVariable> = emptyList(),
    hasVariableInfo: Boolean = true,
    frames: List<DebugFrame> = listOf(DebugFrame("main", "demo.App", file, line)),
) = DebugState.Paused(
    threadName = "main",
    frames = frames,
    selected = selected,
    variables = variables,
    hasVariableInfo = hasVariableInfo,
    stop = stop,
)
