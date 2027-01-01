/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.desktop

import io.askimo.ui.agent.model.AgentShellCommand
import io.askimo.ui.chat.ChatViewModel
import io.askimo.ui.common.keymap.KeyMapManager.AppShortcut
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.mockito.kotlin.mock
import org.mockito.kotlin.never
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever

class AppShortcutActionsTest {
    private val calls = mutableListOf<String>()
    private var isSearchInChatConsumed = true
    private var isStopConsumed = true

    private val actions = AppShortcutActions(
        onNewChat = { calls += "newChat" },
        onCreateProject = { calls += "createProject" },
        onSearchInChat = {
            calls += "searchInChat"
            isSearchInChatConsumed
        },
        onGlobalSearch = { calls += "globalSearch" },
        onAgentCommand = { command -> calls += "agent:$command" },
        onQuickOpenSession = { calls += "quickOpen" },
        onToggleChatHistory = { calls += "toggleHistory" },
        onOpenSettings = { calls += "settings" },
        onStopAiResponse = {
            calls += "stop"
            isStopConsumed
        },
        onQuit = { calls += "quit" },
        onToggleFullScreen = { calls += "fullScreen" },
        onNavigateToSessions = { calls += "sessions" },
        onNavigateToChat = { calls += "chat" },
        onNavigateToAgents = { calls += "agents" },
        onNavigateToProjects = { calls += "projects" },
        onShowKeyboardShortcuts = { calls += "keyboardShortcuts" },
    )

    private val expectedCalls = mapOf(
        AppShortcut.NEW_CHAT to "newChat",
        AppShortcut.CREATE_PROJECT to "createProject",
        AppShortcut.SEARCH_IN_CHAT to "searchInChat",
        AppShortcut.GLOBAL_SEARCH to "globalSearch",
        AppShortcut.FIND_IN_FILES to "agent:${AgentShellCommand.FIND_IN_FILES}",
        AppShortcut.REPLACE_IN_FILES to "agent:${AgentShellCommand.REPLACE_IN_FILES}",
        AppShortcut.QUICK_OPEN_SESSION to "quickOpen",
        AppShortcut.TOGGLE_CHAT_HISTORY to "toggleHistory",
        AppShortcut.OPEN_SETTINGS to "settings",
        AppShortcut.STOP_AI_RESPONSE to "stop",
        AppShortcut.QUIT_APPLICATION to "quit",
        AppShortcut.ENTER_FULLSCREEN to "fullScreen",
        AppShortcut.NAVIGATE_TO_SESSIONS to "sessions",
        AppShortcut.NAVIGATE_TO_CHAT to "chat",
        AppShortcut.NAVIGATE_TO_AGENTS to "agents",
        AppShortcut.NAVIGATE_TO_PROJECTS to "projects",
        AppShortcut.SHOW_KEYBOARD_SHORTCUTS to "keyboardShortcuts",
    )

    @Test
    fun `every app-level shortcut runs exactly its own action and is consumed`() {
        expectedCalls.forEach { (shortcut, expected) ->
            calls.clear()
            assertTrue(handleAppShortcut(shortcut, actions, areAgentsEnabled = true), "$shortcut should be consumed")
            assertEquals(listOf(expected), calls, "$shortcut action")
        }
    }

    @Test
    fun `view-owned shortcuts and unknown keys pass through untouched`() {
        (AppShortcut.entries - expectedCalls.keys).forEach { shortcut ->
            assertFalse(handleAppShortcut(shortcut, actions, areAgentsEnabled = true), "$shortcut should pass through")
        }
        assertFalse(handleAppShortcut(null, actions, areAgentsEnabled = true))
        assertEquals(emptyList<String>(), calls)
    }

    @Test
    fun `navigate to agents passes through when agents are disabled`() {
        assertFalse(handleAppShortcut(AppShortcut.NAVIGATE_TO_AGENTS, actions, areAgentsEnabled = false))
        assertEquals(emptyList<String>(), calls)
    }

    @Test
    fun `conditional shortcuts report the action's consumed flag`() {
        isSearchInChatConsumed = false
        isStopConsumed = false
        assertFalse(handleAppShortcut(AppShortcut.SEARCH_IN_CHAT, actions, areAgentsEnabled = true))
        assertFalse(handleAppShortcut(AppShortcut.STOP_AI_RESPONSE, actions, areAgentsEnabled = true))
    }

    @Test
    fun `chat search is consumed only in the chat view and enabled only once`() {
        val viewModel = mock<ChatViewModel>()
        assertFalse(enableChatSearch(isChatView = false, chatViewModel = viewModel))
        verify(viewModel, never()).enableSearchMode()

        whenever(viewModel.isSearchMode).thenReturn(false)
        assertTrue(enableChatSearch(isChatView = true, chatViewModel = viewModel))
        verify(viewModel).enableSearchMode()

        val searching = mock<ChatViewModel>()
        whenever(searching.isSearchMode).thenReturn(true)
        assertTrue(enableChatSearch(isChatView = true, chatViewModel = searching))
        verify(searching, never()).enableSearchMode()

        assertTrue(enableChatSearch(isChatView = true, chatViewModel = null))
    }

    @Test
    fun `stop response is consumed only while a response is streaming`() {
        assertFalse(stopChatResponse(null))

        val idle = mock<ChatViewModel>()
        whenever(idle.isLoading).thenReturn(false)
        assertFalse(stopChatResponse(idle))
        verify(idle, never()).cancelResponse()

        val streaming = mock<ChatViewModel>()
        whenever(streaming.isLoading).thenReturn(true)
        assertTrue(stopChatResponse(streaming))
        verify(streaming).cancelResponse()
    }
}
