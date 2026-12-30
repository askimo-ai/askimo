/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.model

/**
 * Commands that the app shell (menu bar and global shortcuts) sends to the Agent workspace.
 *
 * A shortcut press reaches the shell once: a Compose key handler that returns true consumes the
 * AWT event, and only an unconsumed event (e.g. focus in the Swing terminal) falls through to the
 * AWT menu accelerator. On macOS the native NSMenu ignores key equivalents while an AWT window is
 * key, leaving dispatch to Java.
 */
enum class AgentShellCommand {
    /** Find in the file open in the editor. */
    FIND,

    /** Replace in the file open in the editor. */
    REPLACE,
    FIND_IN_FILES,
    REPLACE_IN_FILES,
    GO_TO_FILE,

    /** Go to the declaration of the symbol at the editor caret. */
    GO_TO_DEFINITION,

    /** List the usages of the symbol at the editor caret. */
    FIND_USAGES,

    /** Format the document open in the editor. */
    FORMAT_DOCUMENT,

    /** Run the target at the editor caret as a temporary Quick Run. */
    RUN_AT_CARET,

    /** Run the target at the editor caret with a debugger attached. */
    DEBUG_AT_CARET,

    /** Open the dialog that lists the workspace's breakpoints, to turn them on or off or remove them. */
    VIEW_BREAKPOINTS,

    /** Pick a folder and open it as this host's workspace. */
    OPEN_WORKSPACE,

    /** Clone a Git repository and open the new folder as this host's workspace. */
    CLONE_REPOSITORY,

    /** Show every workspace in the switcher's gallery. */
    SHOW_ALL_WORKSPACES,
    CLOSE_TAB,
    REOPEN_CLOSED_TAB,

    /** Select the next tab in recently used order, as a quick press of Ctrl+Tab does. */
    NEXT_TAB,
    PREVIOUS_TAB,
    REVEAL_ACTIVE_FILE,
    TOGGLE_FILES_PANEL,
    TOGGLE_AGENT_PANEL,

    /** Switch the active editor between its modes, e.g. Markdown source and preview. */
    TOGGLE_MARKDOWN_PREVIEW,

    /** Attach the editor's selection to the agent input. */
    ADD_SELECTION_TO_AGENT,

    /** The Git menu's items: each opens the Repository dialog on the menu's repository, on a view or with an action. */
    GIT_REPOSITORY,
    GIT_COMPARE,
    GIT_UNCOMMITTED,
    GIT_HISTORY,
    GIT_FETCH,
    GIT_PULL,
    GIT_PUSH,
    GIT_SWITCH_BRANCH,
    GIT_STASH,
    GIT_COMMIT,
}

/** [id] increases with every request, so a repeated command is delivered again. */
data class AgentShellCommandRequest(
    val id: Int,
    val command: AgentShellCommand,
)
