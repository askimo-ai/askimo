/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.state

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import io.askimo.ui.agent.model.AgentMenuState
import io.askimo.ui.agent.model.AgentOpenRequest
import io.askimo.ui.agent.model.AgentShellCommand
import io.askimo.ui.agent.model.AgentShellCommandRequest

/** Requests from a window's shell (menus, shortcuts, Discover) to the Agent view of one host. */
@Stable
class AgentShellState {
    var newConversationRequestKey by mutableIntStateOf(0)
        private set
    private var lastHandledConversationRequestKey = 0

    fun requestNewConversation() {
        newConversationRequestKey++
    }

    fun consumeNewConversationRequest(requestKey: Int): Boolean {
        if (requestKey <= lastHandledConversationRequestKey) return false
        lastHandledConversationRequestKey = requestKey
        return true
    }

    var commandRequest by mutableStateOf<AgentShellCommandRequest?>(null)
        private set
    private var lastHandledCommandRequestId = 0

    fun requestCommand(command: AgentShellCommand) {
        commandRequest = AgentShellCommandRequest(id = (commandRequest?.id ?: 0) + 1, command = command)
    }

    fun consumeCommandRequest(request: AgentShellCommandRequest): Boolean {
        if (request.id <= lastHandledCommandRequestId) return false
        lastHandledCommandRequestId = request.id
        return true
    }

    /** Pending request to open a conversation or workspace in the Agent view; cleared once handled. */
    var openRequest by mutableStateOf<AgentOpenRequest?>(null)
        private set
    private var lastOpenRequestId = 0
    private var lastHandledOpenRequestId = 0

    /** Asks the Agent view to open [conversationId], or a new conversation, in [workspacePath] (null = current workspace). */
    fun requestOpen(workspacePath: String?, conversationId: String? = null, newConversation: Boolean = false) {
        openRequest = AgentOpenRequest(
            id = ++lastOpenRequestId,
            workspacePath = workspacePath,
            conversationId = conversationId,
            isNewConversation = newConversation,
        )
    }

    /** Marks [request] handled and clears it; returns false when it was already handled. */
    fun consumeOpenRequest(request: AgentOpenRequest): Boolean {
        if (request.id <= lastHandledOpenRequestId) return false
        lastHandledOpenRequestId = request.id
        if (openRequest?.id == request.id) openRequest = null
        return true
    }

    /** What the Agent view offers right now; enables and checks the window's Agent menu items. */
    var menuState by mutableStateOf(AgentMenuState())
        private set

    fun updateMenuState(state: AgentMenuState) {
        menuState = state
    }
}
