/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.shell.menu

import androidx.compose.ui.input.key.nativeKeyCode
import io.askimo.ui.agent.model.AgentMenuState
import io.askimo.ui.agent.model.AgentShellCommand
import io.askimo.ui.agent.quickrun.state.QuickRunPanelState
import io.askimo.ui.common.keymap.KeyMapManager.AppShortcut
import java.awt.MenuShortcut

/**
 * A menu item built once and rendered by both the native AWT menu bar (macOS) and the Compose one (Windows/Linux).
 */
sealed interface MenuEntry {
    /** [isChecked] is null for a plain item; true or false renders a check mark slot. */
    class Action(
        val label: String,
        val shortcut: AppShortcut? = null,
        val isEnabled: Boolean = true,
        val isChecked: Boolean? = null,
        val onClick: () -> Unit,
    ) : MenuEntry

    class Submenu(
        val label: String,
        val entries: List<MenuEntry>,
        val isEnabled: Boolean = true,
    ) : MenuEntry

    data object Separator : MenuEntry
}

/**
 * Callbacks behind the Agent-only menu items of one window.
 *
 * @property onCommand sends a command to the window's Agent view.
 * @property onOpenWorkspace opens the workspace at the given path in the window's Agent view.
 * @property quickRuns acts on the window's Quick Runs; null where there are none (Team Edition), which hides the Run
 *   menu.
 */
class AgentMenuActions(
    val onCommand: (AgentShellCommand) -> Unit,
    val onOpenWorkspace: (String) -> Unit,
    val quickRuns: QuickRunMenuActions? = null,
)

/** Callbacks behind the Run menu. [onRun] takes a Quick Run id. */
class QuickRunMenuActions(
    val onRun: (String) -> Unit,
    val onStopAll: () -> Unit,
    val onAdd: () -> Unit,
)

/**
 * The Run menu's callbacks for one host's Quick Runs. Starting and adding go through the Agent view's header, which
 * holds the terminal colors and the Quick Run dialog.
 */
fun quickRunMenuActions(quickRuns: QuickRunPanelState): QuickRunMenuActions = QuickRunMenuActions(
    onRun = quickRuns::requestStart,
    onStopAll = { quickRuns.stopRunning() },
    onAdd = quickRuns::requestAddQuickRun,
)

/** File menu: Open Workspace…, Clone Git Repository…, Switch Workspace ▸, Close Tab, Reopen Closed Tab. */
internal fun agentFileMenuEntries(
    state: AgentMenuState,
    actions: AgentMenuActions,
    label: (String) -> String,
): List<MenuEntry> {
    val recentWorkspaces = state.recentWorkspaces.map { workspace ->
        MenuEntry.Action(workspace.name, isEnabled = !workspace.isMissing) { actions.onOpenWorkspace(workspace.path) }
    }
    val allWorkspaces = MenuEntry.Action(label("menu.all.workspaces"), isEnabled = state.hasWorkspace) {
        actions.onCommand(AgentShellCommand.SHOW_ALL_WORKSPACES)
    }
    val switchEntries = if (recentWorkspaces.isEmpty()) {
        listOf(allWorkspaces)
    } else {
        recentWorkspaces + MenuEntry.Separator + allWorkspaces
    }
    return listOf(
        MenuEntry.Action(label("menu.open.workspace")) { actions.onCommand(AgentShellCommand.OPEN_WORKSPACE) },
        MenuEntry.Action(label("menu.clone.repository")) { actions.onCommand(AgentShellCommand.CLONE_REPOSITORY) },
        MenuEntry.Submenu(label("menu.switch.workspace"), switchEntries),
        MenuEntry.Separator,
        MenuEntry.Action(label("menu.close.tab"), AppShortcut.CLOSE_AGENT_TAB, isEnabled = state.hasActiveTab) {
            actions.onCommand(AgentShellCommand.CLOSE_TAB)
        },
        MenuEntry.Action(label("menu.reopen.closed.tab"), AppShortcut.REOPEN_CLOSED_AGENT_TAB, isEnabled = state.hasClosedTab) {
            actions.onCommand(AgentShellCommand.REOPEN_CLOSED_TAB)
        },
    )
}

/** The whole Edit menu, which exists only in Agent mode. */
internal fun agentEditMenuEntries(
    state: AgentMenuState,
    actions: AgentMenuActions,
    label: (String) -> String,
): List<MenuEntry> {
    fun action(key: String, shortcut: AppShortcut, command: AgentShellCommand, isEnabled: Boolean) = MenuEntry.Action(label(key), shortcut, isEnabled) { actions.onCommand(command) }

    // Find, Replace, Go to Definition and Find Usages act on the text editor, so they need it showing.
    // Format Document also needs a formatter for the file.
    val isEditorFindAvailable = state.isEditorFindAvailable
    return listOf(
        action("menu.find", AppShortcut.SEARCH_IN_CHAT, AgentShellCommand.FIND, isEditorFindAvailable),
        action("menu.replace", AppShortcut.REPLACE_IN_EDITOR, AgentShellCommand.REPLACE, isEditorFindAvailable),
        MenuEntry.Separator,
        action("menu.find.in.files", AppShortcut.FIND_IN_FILES, AgentShellCommand.FIND_IN_FILES, state.hasWorkspace),
        action("menu.replace.in.files", AppShortcut.REPLACE_IN_FILES, AgentShellCommand.REPLACE_IN_FILES, state.hasWorkspace),
        MenuEntry.Separator,
        action("menu.go.to.file", AppShortcut.OPEN_AGENT_FILE, AgentShellCommand.GO_TO_FILE, state.hasWorkspace),
        action("menu.go.to.definition", AppShortcut.GO_TO_DEFINITION, AgentShellCommand.GO_TO_DEFINITION, isEditorFindAvailable),
        action("menu.find.usages", AppShortcut.FIND_USAGES, AgentShellCommand.FIND_USAGES, isEditorFindAvailable),
        MenuEntry.Separator,
        action("menu.format.document", AppShortcut.FORMAT_DOCUMENT, AgentShellCommand.FORMAT_DOCUMENT, state.canFormatDocument),
        MenuEntry.Separator,
        action(
            "menu.add.selection.to.agent",
            AppShortcut.ADD_SELECTION_TO_AGENT,
            AgentShellCommand.ADD_SELECTION_TO_AGENT,
            state.hasEditorSelection,
        ),
    )
}

/** View menu items for the Agent view's panels and tabs, shown after Appearance. */
internal fun agentViewMenuEntries(
    state: AgentMenuState,
    actions: AgentMenuActions,
    label: (String) -> String,
): List<MenuEntry> = listOf(
    MenuEntry.Action(label("menu.view.files.panel"), isEnabled = state.hasWorkspace, isChecked = state.isFilesPanelVisible) {
        actions.onCommand(AgentShellCommand.TOGGLE_FILES_PANEL)
    },
    MenuEntry.Action(label("menu.view.agent.panel"), isEnabled = state.hasWorkspace, isChecked = state.isAgentPanelVisible) {
        actions.onCommand(AgentShellCommand.TOGGLE_AGENT_PANEL)
    },
    MenuEntry.Action(
        label("menu.view.toggle.markdown.preview"),
        AppShortcut.TOGGLE_MARKDOWN_PREVIEW,
        isEnabled = state.canToggleMarkdownPreview,
    ) { actions.onCommand(AgentShellCommand.TOGGLE_MARKDOWN_PREVIEW) },
    MenuEntry.Action(label("menu.view.reveal.active.file"), AppShortcut.REVEAL_OPEN_AGENT_FILE, isEnabled = state.hasActiveTab) {
        actions.onCommand(AgentShellCommand.REVEAL_ACTIVE_FILE)
    },
    MenuEntry.Action(label("menu.view.next.tab"), AppShortcut.NEXT_AGENT_TAB, isEnabled = state.canSwitchTab) {
        actions.onCommand(AgentShellCommand.NEXT_TAB)
    },
    MenuEntry.Action(label("menu.view.previous.tab"), AppShortcut.PREVIOUS_AGENT_TAB, isEnabled = state.canSwitchTab) {
        actions.onCommand(AgentShellCommand.PREVIOUS_TAB)
    },
)

/**
 * The whole Git menu, which exists only in Agent mode. Each item opens the Repository dialog on the workspace's default
 * repository, so all are disabled when the workspace has none.
 */
internal fun agentGitMenuEntries(
    state: AgentMenuState,
    actions: AgentMenuActions,
    label: (String) -> String,
): List<MenuEntry> {
    fun action(key: String, command: AgentShellCommand) = MenuEntry.Action(label("agents.workspace.git.menu.$key"), isEnabled = state.hasGitRepository) {
        actions.onCommand(command)
    }

    return listOf(
        action("repository", AgentShellCommand.GIT_REPOSITORY),
        action("compareWithBase", AgentShellCommand.GIT_COMPARE),
        action("uncommitted", AgentShellCommand.GIT_UNCOMMITTED),
        action("repoHistory", AgentShellCommand.GIT_HISTORY),
        MenuEntry.Separator,
        action("fetch", AgentShellCommand.GIT_FETCH),
        action("pull", AgentShellCommand.GIT_PULL),
        action("push", AgentShellCommand.GIT_PUSH),
        MenuEntry.Separator,
        action("switchBranch", AgentShellCommand.GIT_SWITCH_BRANCH),
        action("stash", AgentShellCommand.GIT_STASH),
        action("commit", AgentShellCommand.GIT_COMMIT),
    )
}

/**
 * The whole Run menu, which exists only where there are Quick Runs: Run at Caret for the target at the editor caret (or
 * a disabled Run Current File), Debug at Caret under it and View Breakpoints, then one item per Quick Run, most
 * recently run first and marked ● while running, then Stop All and Add. Everything but View Breakpoints waits until the
 * workspace's Quick Runs have loaded; View Breakpoints waits for its breakpoints.
 */
internal fun agentRunMenuEntries(
    state: AgentMenuState,
    actions: AgentMenuActions,
    quickRunActions: QuickRunMenuActions,
    label: (String) -> String,
): List<MenuEntry> {
    val quickRuns = state.quickRuns
    val runAtCaret = MenuEntry.Action(
        label = state.runTargetLabel ?: label("menu.run.current.file"),
        shortcut = AppShortcut.RUN_AT_CARET,
        isEnabled = quickRuns.isReady && state.runTargetLabel != null,
    ) { actions.onCommand(AgentShellCommand.RUN_AT_CARET) }
    val debugAtCaret = MenuEntry.Action(
        label = state.debugTargetLabel ?: label("menu.debug.current.file"),
        isEnabled = quickRuns.isReady && state.debugTargetLabel != null,
    ) { actions.onCommand(AgentShellCommand.DEBUG_AT_CARET) }
    val viewBreakpoints = MenuEntry.Action(label("menu.breakpoints.view"), isEnabled = state.canViewBreakpoints) {
        actions.onCommand(AgentShellCommand.VIEW_BREAKPOINTS)
    }
    val items = quickRuns.items.map { item ->
        val name = if (item.isRunning) "$RUNNING_MARK ${item.name}" else item.name
        MenuEntry.Action(name, isEnabled = quickRuns.isReady) { quickRunActions.onRun(item.id) }
    }.ifEmpty {
        listOf(MenuEntry.Action(label("menu.run.empty"), isEnabled = false) {})
    }
    return listOf(runAtCaret, debugAtCaret, viewBreakpoints, MenuEntry.Separator) + items + listOf(
        MenuEntry.Separator,
        MenuEntry.Action(label("menu.run.stop.all"), isEnabled = quickRuns.isReady && quickRuns.hasRunning) {
            quickRunActions.onStopAll()
        },
        MenuEntry.Action(label("menu.run.add"), isEnabled = quickRuns.isReady) { quickRunActions.onAdd() },
    )
}

private const val RUNNING_MARK = "●"

/**
 * The native menu accelerator for this shortcut. AWT menu shortcuts always include the menu modifier (⌘ on macOS)
 * and can add only Shift, so shortcuts with Alt or Ctrl, or without the primary modifier, get none.
 */
internal fun AppShortcut.awtMenuShortcut(): MenuShortcut? = if (isPrimaryModifierRequired && !isAltRequired && !isCtrlRequired) {
    MenuShortcut(platformKey.nativeKeyCode, isShiftRequired)
} else {
    null
}
