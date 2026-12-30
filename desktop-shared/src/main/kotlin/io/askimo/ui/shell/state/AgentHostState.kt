/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.shell.state

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import io.askimo.ui.agent.debug.state.BreakpointStore
import io.askimo.ui.agent.debug.state.DebugPanelState
import io.askimo.ui.agent.debug.state.rememberBreakpointStore
import io.askimo.ui.agent.debug.state.rememberDebugPanelState
import io.askimo.ui.agent.quickrun.state.QuickRunPanelState
import io.askimo.ui.agent.quickrun.state.rememberQuickRunPanelState
import io.askimo.ui.agent.state.AgentHostStart
import io.askimo.ui.agent.state.AgentShellState
import io.askimo.ui.common.workspace.ActiveWorkspace
import io.askimo.ui.common.workspace.rememberActiveWorkspace
import io.askimo.ui.terminal.PendingTerminalCommand
import io.askimo.ui.terminal.TerminalDirectoryRequest
import io.askimo.ui.terminal.TerminalPanelState
import io.askimo.ui.terminal.rememberTerminalPanelState
import java.io.File

/**
 * One Agent host: the main window's Agent view or an Agent window. Each host has its own workspace,
 * shell requests, terminal panel and Quick Runs; runs and workspace state stay process-wide.
 */
@Stable
class AgentHostState internal constructor(
    val start: AgentHostStart,
    val activeWorkspace: ActiveWorkspace,
    val shell: AgentShellState,
    val terminal: TerminalPanelState,
    val quickRuns: QuickRunPanelState?,
    /** The breakpoints of the workspace; null where Quick Runs, which debugging runs in, are off. */
    val breakpoints: BreakpointStore? = null,
    /** The debug runs of [quickRuns]; null where there are no Quick Runs. */
    val debug: DebugPanelState? = null,
) {
    /** A command waiting to be pasted into, or run in, the terminal. */
    var pendingTerminalCommand by mutableStateOf<PendingTerminalCommand?>(null)
        private set

    /** A request to open a terminal tab in a directory, honored only while the Agent view is shown. */
    var terminalDirectoryRequest by mutableStateOf<TerminalDirectoryRequest?>(null)
        private set

    fun openTerminal(directory: File) {
        terminalDirectoryRequest = TerminalDirectoryRequest(directory)
        terminal.open()
    }

    fun runInTerminal(directory: File, command: String, title: String) {
        terminalDirectoryRequest = TerminalDirectoryRequest(directory = directory, initialCommand = command, title = title)
        terminal.open()
    }

    /**
     * Opens the terminal with [code] pasted, or run when [canExecute] (code-block Run buttons). With a
     * [terminalTitle], the code goes to a new tab of that name instead of the selected one.
     */
    fun runCode(code: String, canExecute: Boolean, terminalTitle: String? = null) {
        terminal.open()
        terminalDirectoryRequest = null
        pendingTerminalCommand = PendingTerminalCommand(code = code, canExecute = canExecute, title = terminalTitle)
    }

    fun consumePendingTerminalCommand(requestId: String) {
        if (pendingTerminalCommand?.id == requestId) pendingTerminalCommand = null
    }

    fun clearTerminalDirectoryRequest() {
        terminalDirectoryRequest = null
    }

    fun closeTerminal() {
        terminal.close()
        terminalDirectoryRequest = null
    }
}

/**
 * Remembers an Agent host. [workspaceViewActive] is whether its Agent view is shown (always true in an
 * Agent window); the terminal persists per workspace only then. [hasQuickRuns] adds Quick Runs and, with them, the
 * breakpoints and debug runs that debugging needs.
 */
@Composable
fun rememberAgentHostState(
    workspaceViewActive: Boolean,
    start: AgentHostStart = AgentHostStart.LastUsed,
    shell: AgentShellState = remember { AgentShellState() },
    hasQuickRuns: Boolean = true,
): AgentHostState {
    val activeWorkspace = rememberActiveWorkspace()
    val terminal = rememberTerminalPanelState(workspaceViewActive, activeWorkspace)
    val breakpoints = if (hasQuickRuns) rememberBreakpointStore(activeWorkspace) else null
    val debug = breakpoints?.let { rememberDebugPanelState(it) }
    val debugListener = remember(debug) { debug?.let(::DebugRunListener) }
    val quickRuns = if (hasQuickRuns) rememberQuickRunPanelState(activeWorkspace, debugListener) else null
    return remember(activeWorkspace, shell, terminal, quickRuns, breakpoints, debug) {
        AgentHostState(start, activeWorkspace, shell, terminal, quickRuns, breakpoints, debug)
    }
}
