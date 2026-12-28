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

    /** Opens the terminal with [code] pasted, or run when [canExecute] (code-block Run buttons). */
    fun runCode(code: String, canExecute: Boolean) {
        terminal.open()
        terminalDirectoryRequest = null
        pendingTerminalCommand = PendingTerminalCommand(code = code, canExecute = canExecute)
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
 * Agent window); the terminal persists per workspace only then. [hasQuickRuns] adds Quick Runs.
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
    val quickRuns = if (hasQuickRuns) rememberQuickRunPanelState(activeWorkspace) else null
    return remember(activeWorkspace, shell, terminal, quickRuns) {
        AgentHostState(start, activeWorkspace, shell, terminal, quickRuns)
    }
}
