/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.shell.view

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import io.askimo.ui.agent.view.agentsView
import io.askimo.ui.shell.state.AgentHostState

/**
 * The whole content of an Agent window: the Agent view, its bottom panel (terminal and Quick Runs) and
 * the app's [footer], drawn in Agent mode. The main window composes the same pieces in its own layout,
 * because its terminal panel spans every view.
 */
@Composable
fun agentWorkspaceHost(
    host: AgentHostState,
    footer: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    onNavigateToSkillsSettings: () -> Unit = {},
) {
    Column(modifier = modifier.fillMaxSize()) {
        Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
            agentsView(
                activeWorkspace = host.activeWorkspace,
                start = host.start,
                onNavigateToSkillsSettings = onNavigateToSkillsSettings,
                onOpenTerminal = host::openTerminal,
                onRunInTerminal = host::runInTerminal,
                externalNewConversationRequestKey = host.shell.newConversationRequestKey,
                consumeExternalNewConversationRequest = host.shell::consumeNewConversationRequest,
                externalCommandRequest = host.shell.commandRequest,
                consumeExternalCommandRequest = host.shell::consumeCommandRequest,
                externalOpenRequest = host.shell.openRequest,
                consumeExternalOpenRequest = host.shell::consumeOpenRequest,
                quickRunPanelState = host.quickRuns,
                breakpointStore = host.breakpoints,
                debugPanelState = host.debug,
                onShowQuickRuns = host.terminal::showQuickRuns,
                onMenuStateChange = host.shell::updateMenuState,
            )
        }
        if (host.terminal.isOpen) {
            bottomPanel(
                terminalState = host.terminal,
                onClose = host::closeTerminal,
                pendingCommand = host.pendingTerminalCommand,
                onPendingCommandConsumed = host::consumePendingTerminalCommand,
                openDirectoryRequest = host.terminalDirectoryRequest,
                quickRunPanelState = host.quickRuns,
                debugPanelState = host.debug,
                modifier = Modifier.fillMaxWidth(),
            )
        }
        footer()
    }
}
