/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.desktop

import io.askimo.ui.agent.model.AgentShellCommand
import io.askimo.ui.chat.ChatViewModel
import io.askimo.ui.common.keymap.KeyMapManager.AppShortcut

/**
 * The main window's responses to app-level keyboard shortcuts. Callbacks returning `Boolean`
 * report whether they handled the shortcut; unhandled shortcuts reach the focused view.
 */
internal class AppShortcutActions(
    val onNewChat: () -> Unit,
    val onCreateProject: () -> Unit,
    val onSearchInChat: () -> Boolean,
    val onGlobalSearch: () -> Unit,
    val onAgentCommand: (AgentShellCommand) -> Unit,
    val onQuickOpenSession: () -> Unit,
    val onToggleChatHistory: () -> Unit,
    val onOpenSettings: () -> Unit,
    val onStopAiResponse: () -> Boolean,
    val onQuit: () -> Unit,
    val onToggleFullScreen: () -> Unit,
    val onNavigateToSessions: () -> Unit,
    val onNavigateToChat: () -> Unit,
    val onNavigateToAgents: () -> Unit,
    val onNavigateToProjects: () -> Unit,
    val onShowKeyboardShortcuts: () -> Unit,
)

/**
 * Runs the action bound to [shortcut] and returns whether the key event is consumed.
 * Shortcuts owned by focused views (editor, chat input, agent tabs) are never consumed here.
 */
internal fun handleAppShortcut(shortcut: AppShortcut?, actions: AppShortcutActions, areAgentsEnabled: Boolean): Boolean = when (shortcut) {
    AppShortcut.NEW_CHAT -> consumed(actions.onNewChat)

    AppShortcut.CREATE_PROJECT -> consumed(actions.onCreateProject)

    // Outside Chat, let focused views (e.g. the Agent editor) handle find.
    AppShortcut.SEARCH_IN_CHAT -> actions.onSearchInChat()

    AppShortcut.GLOBAL_SEARCH -> consumed(actions.onGlobalSearch)

    AppShortcut.FIND_IN_FILES -> consumed { actions.onAgentCommand(AgentShellCommand.FIND_IN_FILES) }

    AppShortcut.REPLACE_IN_FILES -> consumed { actions.onAgentCommand(AgentShellCommand.REPLACE_IN_FILES) }

    AppShortcut.QUICK_OPEN_SESSION -> consumed(actions.onQuickOpenSession)

    AppShortcut.TOGGLE_CHAT_HISTORY -> consumed(actions.onToggleChatHistory)

    AppShortcut.OPEN_SETTINGS -> consumed(actions.onOpenSettings)

    AppShortcut.STOP_AI_RESPONSE -> actions.onStopAiResponse()

    AppShortcut.QUIT_APPLICATION -> consumed(actions.onQuit)

    AppShortcut.ENTER_FULLSCREEN -> consumed(actions.onToggleFullScreen)

    AppShortcut.NAVIGATE_TO_SESSIONS -> consumed(actions.onNavigateToSessions)

    AppShortcut.NAVIGATE_TO_CHAT -> consumed(actions.onNavigateToChat)

    AppShortcut.NAVIGATE_TO_AGENTS -> areAgentsEnabled && consumed(actions.onNavigateToAgents)

    AppShortcut.NAVIGATE_TO_PROJECTS -> consumed(actions.onNavigateToProjects)

    AppShortcut.SHOW_KEYBOARD_SHORTCUTS -> consumed(actions.onShowKeyboardShortcuts)

    AppShortcut.REPLACE_IN_EDITOR,
    AppShortcut.GO_TO_DEFINITION,
    AppShortcut.FIND_USAGES,
    AppShortcut.FORMAT_DOCUMENT,
    AppShortcut.RUN_AT_CARET,
    AppShortcut.NAVIGATE_TO_BOOKMARKS,
    AppShortcut.NEW_TERMINAL,
    AppShortcut.EXPORT_BACKUP,
    AppShortcut.IMPORT_BACKUP,
    AppShortcut.CLOSE_SEARCH,
    AppShortcut.NEXT_SEARCH_RESULT,
    AppShortcut.PREVIOUS_SEARCH_RESULT,
    AppShortcut.ATTACH_FILE,
    AppShortcut.TOGGLE_VOICE_RECORDING,
    AppShortcut.SEND_MESSAGE,
    AppShortcut.NEW_LINE,
    AppShortcut.TOGGLE_LAST_RESPONSE_PLAYBACK,
    AppShortcut.FOCUS_MESSAGE_LIST,
    AppShortcut.NEXT_AGENT_TAB,
    AppShortcut.PREVIOUS_AGENT_TAB,
    AppShortcut.CLOSE_AGENT_TAB,
    AppShortcut.REOPEN_CLOSED_AGENT_TAB,
    AppShortcut.TOGGLE_MARKDOWN_PREVIEW,
    AppShortcut.SELECT_AGENT_TAB_1,
    AppShortcut.SELECT_AGENT_TAB_2,
    AppShortcut.SELECT_AGENT_TAB_3,
    AppShortcut.SELECT_AGENT_TAB_4,
    AppShortcut.SELECT_AGENT_TAB_5,
    AppShortcut.SELECT_AGENT_TAB_6,
    AppShortcut.SELECT_AGENT_TAB_7,
    AppShortcut.SELECT_AGENT_TAB_8,
    AppShortcut.SELECT_AGENT_TAB_9,
    AppShortcut.OPEN_AGENT_FILE,
    AppShortcut.REVEAL_OPEN_AGENT_FILE,
    AppShortcut.ADD_SELECTION_TO_AGENT,
    null,
    -> false
}

private inline fun consumed(action: () -> Unit): Boolean {
    action()
    return true
}

/** Opens in-chat search; consumed only in the Chat view, where search is available. */
internal fun enableChatSearch(isChatView: Boolean, chatViewModel: ChatViewModel?): Boolean {
    if (!isChatView) return false
    if (chatViewModel?.isSearchMode == false) {
        chatViewModel.enableSearchMode()
    }
    return true
}

/** Stops a streaming response; consumed only while one is in progress. */
internal fun stopChatResponse(chatViewModel: ChatViewModel?): Boolean {
    if (chatViewModel?.isLoading != true) return false
    chatViewModel.cancelResponse()
    return true
}
