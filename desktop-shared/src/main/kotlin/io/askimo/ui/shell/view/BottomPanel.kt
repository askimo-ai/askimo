/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.shell.view

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import io.askimo.ui.agent.quickrun.state.QuickRunPanelState
import io.askimo.ui.agent.quickrun.view.quickRunsView
import io.askimo.ui.shell.bottomPanelToolRail
import io.askimo.ui.terminal.PendingTerminalCommand
import io.askimo.ui.terminal.TerminalDirectoryRequest
import io.askimo.ui.terminal.TerminalPanelState
import io.askimo.ui.terminal.TerminalPanelTool
import io.askimo.ui.terminal.terminalPanel

/**
 * The bottom panel: the terminal and, when there is a [quickRunPanelState], the tool rail that
 * switches to Quick Runs. The shell composes the two features so neither imports the other.
 */
@Composable
fun bottomPanel(
    terminalState: TerminalPanelState,
    onClose: () -> Unit,
    pendingCommand: PendingTerminalCommand? = null,
    onPendingCommandConsumed: (String) -> Unit = {},
    openDirectoryRequest: TerminalDirectoryRequest? = null,
    quickRunPanelState: QuickRunPanelState? = null,
    modifier: Modifier = Modifier,
) {
    terminalPanel(
        state = terminalState,
        onClose = onClose,
        pendingCommand = pendingCommand,
        onPendingCommandConsumed = onPendingCommandConsumed,
        openDirectoryRequest = openDirectoryRequest,
        modifier = modifier,
        toolRail = quickRunPanelState?.let { quickRuns ->
            {
                bottomPanelToolRail(
                    quickRunPanelState = quickRuns,
                    selectedTool = terminalState.selectedTool,
                    onSelectTool = terminalState::selectTool,
                )
            }
        },
        toolContent = quickRunPanelState?.takeIf { terminalState.selectedTool == TerminalPanelTool.QUICK_RUNS }?.let { quickRuns ->
            { backgroundColor, foregroundColor, contentModifier ->
                quickRunsView(
                    state = quickRuns,
                    backgroundColor = backgroundColor,
                    foregroundColor = foregroundColor,
                    onClose = onClose,
                    modifier = contentModifier,
                )
            }
        },
    )
}
