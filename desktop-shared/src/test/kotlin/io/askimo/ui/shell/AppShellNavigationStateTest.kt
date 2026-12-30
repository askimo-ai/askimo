/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.shell

import io.askimo.ui.agent.model.AgentShellCommand
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AppShellNavigationStateTest {
    @Test
    fun `Chat and Agent sidebars keep independent expansion state`() {
        val state = AppShellNavigationState()

        assertFalse(state.isSidebarExpanded(isAgentView = false))
        assertFalse(state.isSidebarExpanded(isAgentView = true))

        state.toggleSidebar(isAgentView = true)

        assertFalse(state.isSidebarExpanded(isAgentView = false))
        assertTrue(state.isSidebarExpanded(isAgentView = true))
    }

    @Test
    fun `the Chat sidebar starts as remembered and every Chat toggle is saved, Agent toggles are not`() {
        val saved = mutableListOf<Boolean>()
        val state = AppShellNavigationState(isChatSidebarInitiallyExpanded = true, onChatSidebarToggled = { saved += it })
        assertTrue(state.isSidebarExpanded(isAgentView = false))

        state.toggleSidebar(isAgentView = false)
        state.toggleSidebar(isAgentView = true)
        state.toggleSidebar(isAgentView = false)

        assertEquals(listOf(false, true), saved)
    }

    @Test
    fun `entering Agents collapses only the Agent sidebar`() {
        val state = AppShellNavigationState(isChatSidebarInitiallyExpanded = true)
        state.toggleSidebar(isAgentView = true)

        state.collapseAgentSidebar()

        assertFalse(state.isSidebarExpanded(isAgentView = true))
        assertTrue(state.isSidebarExpanded(isAgentView = false))
    }

    @Test
    fun `new Agent conversation requests increment independently`() {
        val state = AppShellNavigationState()

        state.requestNewAgentConversation()
        state.requestNewAgentConversation()

        assertEquals(2, state.agentNewConversationRequestKey)
        assertTrue(state.consumeNewAgentConversationRequest(2))
        assertFalse(state.consumeNewAgentConversationRequest(2))
    }

    @Test
    fun `Agent command requests are consumed once and repeated commands are delivered again`() {
        val state = AppShellNavigationState()

        state.requestAgentCommand(AgentShellCommand.GO_TO_FILE)
        val first = assertNotNull(state.agentCommandRequest)
        assertTrue(state.consumeAgentCommandRequest(first))
        // Agent view remounting with the same request must not run it again.
        assertFalse(state.consumeAgentCommandRequest(first))

        state.requestAgentCommand(AgentShellCommand.GO_TO_FILE)
        val second = assertNotNull(state.agentCommandRequest)
        assertEquals(AgentShellCommand.GO_TO_FILE, second.command)
        assertTrue(state.consumeAgentCommandRequest(second))
    }

    @Test
    fun `Agent open requests are consumed once and cleared`() {
        val state = AppShellNavigationState()

        state.requestAgentOpen(workspacePath = "/ws", conversationId = "conv-1")
        val first = assertNotNull(state.agentOpenRequest)
        assertEquals("conv-1", first.conversationId)
        assertTrue(state.consumeAgentOpenRequest(first))
        assertNull(state.agentOpenRequest)
        assertFalse(state.consumeAgentOpenRequest(first))

        state.requestAgentOpen(workspacePath = null, newConversation = true)
        val second = assertNotNull(state.agentOpenRequest)
        assertTrue(second.isNewConversation)
        assertTrue(state.consumeAgentOpenRequest(second))
    }
}
