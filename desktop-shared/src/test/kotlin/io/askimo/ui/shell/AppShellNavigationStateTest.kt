/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.shell

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class AppShellNavigationStateTest {
    @Test
    fun `Chat and Agent sidebars keep independent expansion state`() {
        val state = AppShellNavigationState()

        assertTrue(state.isSidebarExpanded(isAgentView = false))
        assertFalse(state.isSidebarExpanded(isAgentView = true))

        state.toggleSidebar(isAgentView = true)

        assertTrue(state.isSidebarExpanded(isAgentView = false))
        assertTrue(state.isSidebarExpanded(isAgentView = true))
    }

    @Test
    fun `entering Agents collapses only the Agent sidebar`() {
        val state = AppShellNavigationState()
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
}
