/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.view

import androidx.compose.runtime.MutableIntState
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import io.askimo.core.agent.domain.AgentAttachment
import io.askimo.core.agent.domain.Workspace
import io.askimo.core.run.RunService
import io.askimo.ui.agent.common.model.AgentEditorRevealOrigin
import io.askimo.ui.agent.git.model.gitMenuRepo
import io.askimo.ui.agent.git.state.AgentGitRepoDialogController
import io.askimo.ui.agent.model.AgentEditorCursor
import io.askimo.ui.agent.model.AgentEditorSearchCommand
import io.askimo.ui.agent.model.AgentEditorSearchRequest
import io.askimo.ui.agent.model.AgentOpenRequest
import io.askimo.ui.agent.model.AgentShellCommand
import io.askimo.ui.agent.navigation.model.AgentEditorNavigationAction
import io.askimo.ui.agent.navigation.model.AgentEditorNavigationCommand
import io.askimo.ui.agent.navigation.model.AgentEditorNavigationTarget
import io.askimo.ui.agent.navigation.state.CodeNavigationController
import io.askimo.ui.agent.quickrun.state.QuickRunPanelState
import io.askimo.ui.agent.run.model.AgentEditorSelection
import io.askimo.ui.agent.run.model.toAgentAttachment
import io.askimo.ui.agent.search.state.WorkspaceSearchController
import io.askimo.ui.agent.state.gitMenuRequest
import io.askimo.ui.common.keymap.KeyMapManager
import java.io.File
import java.nio.file.Path

/** Select-tab shortcuts; each one's index is the tab position it selects. */
private val SELECT_AGENT_TAB_SHORTCUTS = listOf(
    KeyMapManager.AppShortcut.SELECT_AGENT_TAB_1,
    KeyMapManager.AppShortcut.SELECT_AGENT_TAB_2,
    KeyMapManager.AppShortcut.SELECT_AGENT_TAB_3,
    KeyMapManager.AppShortcut.SELECT_AGENT_TAB_4,
    KeyMapManager.AppShortcut.SELECT_AGENT_TAB_5,
    KeyMapManager.AppShortcut.SELECT_AGENT_TAB_6,
    KeyMapManager.AppShortcut.SELECT_AGENT_TAB_7,
    KeyMapManager.AppShortcut.SELECT_AGENT_TAB_8,
    KeyMapManager.AppShortcut.SELECT_AGENT_TAB_9,
)

/** What a key does to an open Ctrl+Tab switcher. */
internal enum class TabSwitcherKey { DISMISS, COMMIT }

/** What the agent view asks of its owner, which holds whether a workspace is open at all. */
internal class AgentHostActions(
    val selectWorkspace: (File) -> Unit,
    val openConversation: (String) -> Unit,
    val openWorkspaceFromPicker: () -> Unit,
    val showCloneDialog: () -> Unit,
) {
    /**
     * Runs the only menu commands that apply without a workspace. Others are dropped so they
     * don't run later against a workspace picked meanwhile.
     */
    fun runWithoutWorkspace(command: AgentShellCommand) {
        if (command == AgentShellCommand.OPEN_WORKSPACE) {
            openWorkspaceFromPicker()
        } else if (command == AgentShellCommand.CLONE_REPOSITORY) {
            showCloneDialog()
        }
    }
}

/**
 * The agent view's behavior for an open workspace: menu commands, shortcuts, agent attachments
 * and requests to the editor. It is remembered with the workspace's tabs and controllers; the
 * inputs that change between compositions are vars the view keeps current.
 */
internal class AgentViewController(
    val tabs: AgentWorkspaceTabsController,
    val searchController: WorkspaceSearchController,
    val navigationController: CodeNavigationController,
    val repoDialog: AgentGitRepoDialogController,
    private val newConversationRequestKey: MutableIntState,
    var hostActions: AgentHostActions,
    var gitRepoRoots: List<Path> = emptyList(),
    var quickRunPanelState: QuickRunPanelState? = null,
    var areBreakpointsReady: Boolean = false,
) {
    val workspace: Workspace get() = tabs.workspace
    val view: AgentWorkspaceViewState get() = tabs.view
    val host: AgentEditorHostState get() = tabs.host
    val panels: AgentPanelLayout get() = tabs.panels
    val workDir: File get() = tabs.workDir
    val activeCursor: AgentEditorCursor? get() = host.editorCursor?.takeIf { it.path == view.tabs.activePath }
    val activeSelection: AgentEditorSelection? get() = activeCursor?.selection
    val isActiveFileSelected: Boolean get() = view.tabs.activePath != null && view.tabs.activePath != view.excludedActiveFilePath
    val canAddActiveFileToAgent: Boolean
        get() = !view.attachments.isFull || view.tabs.activePath?.let { view.attachments.contains(File(it)) } == true

    /** Whether Go to File or the Ctrl+Tab switcher is open; while one is, it holds focus. */
    val isFilePickerVisible: Boolean get() = view.isQuickFileOpenVisible || view.tabSwitcher.isVisible

    private fun focusAgentInput() {
        panels.updateChatPanelExpanded(true)
        host.focusAgentInputRequestKey++
    }

    /** Adds [patch], or replaces the one with its key, and focuses the input; false when the attachment limit is reached. */
    fun addPatchToAgent(patch: AgentAttachment): Boolean {
        if (!canAddPatchWithKey(patch.key)) return false
        view.attachments = view.attachments.addPatch(patch)
        focusAgentInput()
        return true
    }

    fun canAddPatchToAgent(relativePath: String): Boolean = canAddPatchWithKey(AgentAttachment.patch(relativePath, "").key)

    private fun canAddPatchWithKey(key: String): Boolean = !view.attachments.isFull || view.attachments.items.any { it.key == key }

    fun addSelectionToAgent(selection: AgentEditorSelection) {
        toAgentAttachment(workDir, File(selection.path))?.let { file ->
            view.attachments = view.attachments.addSelection(selection.toAttachment(file))
            focusAgentInput()
        }
    }

    fun addFileToAgent(file: File) {
        val attachments = view.attachments
        if ((attachments.isFull && !attachments.contains(file)) || toAgentAttachment(workDir, file) == null) return
        view.attachments = attachments.addAll(listOf(file))
        if (view.excludedActiveFilePath == file.path) view.excludedActiveFilePath = null
        focusAgentInput()
    }

    /** Leaves the active file out of the agent's context, or puts it back. */
    fun toggleActiveFileSelection() {
        val activePath = view.tabs.activePath
        view.excludedActiveFilePath = if (view.excludedActiveFilePath == activePath) null else activePath
    }

    /** Opens the agent input's file search, closing the editor's file pickers. */
    fun searchAttachmentFiles() {
        tabs.dismissTabSwitcher()
        view.isQuickFileOpenVisible = false
        view.attachmentSearchRequestKey++
    }

    fun showQuickFileOpen() {
        tabs.dismissTabSwitcher()
        view.isQuickFileOpenVisible = true
    }

    fun startNewConversation() {
        panels.updateChatPanelExpanded(true)
        newConversationRequestKey.intValue++
    }

    fun onEditorNavigate(action: AgentEditorNavigationAction, target: AgentEditorNavigationTarget) {
        when (action) {
            AgentEditorNavigationAction.GO_TO_DEFINITION -> navigationController.goToDefinition(target, tabs::openLocation)
            AgentEditorNavigationAction.FIND_USAGES -> navigationController.findUsages(target)
        }
    }

    /** A search or usage the editor couldn't find any more marks its file's results stale. */
    fun onRevealHandled(id: Long, isRevealed: Boolean) {
        val request = view.editorRevealRequest?.takeIf { it.id == id } ?: return
        if (!isRevealed) {
            when (request.origin) {
                AgentEditorRevealOrigin.SEARCH -> searchController.markStale(request.path)
                AgentEditorRevealOrigin.CODE_NAVIGATION -> navigationController.markStale(request.path)
                AgentEditorRevealOrigin.LINK, AgentEditorRevealOrigin.GO_TO_LINE, AgentEditorRevealOrigin.DEBUGGER -> Unit
            }
        }
        view.editorRevealRequest = null
    }

    fun onSearchCommandHandled(id: Long) {
        if (view.editorSearchCommand?.id == id) view.editorSearchCommand = null
    }

    fun onNavigationCommandHandled(id: Long) {
        if (view.editorNavigationCommand?.id == id) view.editorNavigationCommand = null
    }

    fun onFormatRequestHandled(id: Long) {
        if (host.editorFormatRequest == id) host.editorFormatRequest = null
    }

    fun onMarkdownPreviewToggleHandled(id: Long) {
        if (host.markdownPreviewToggleRequest == id) host.markdownPreviewToggleRequest = null
    }

    /** Opens the Search panel on the whole workspace, prefilled with the editor's selection. */
    private fun findInFiles(replace: Boolean) {
        panels.expandWorkspace()
        navigationController.hideUsages()
        searchController.show(prefill = activeSelection?.text, replace = replace)
    }

    fun findInFolder(folder: File) {
        panels.expandWorkspace()
        navigationController.hideUsages()
        searchController.findInFolder(folder)
    }

    /** Runs a command from the window's menu bar, calling the same functions as the shortcuts. */
    fun runShellCommand(command: AgentShellCommand) {
        when (command) {
            AgentShellCommand.FIND -> requestEditorSearch(AgentEditorSearchRequest.FIND)

            AgentShellCommand.REPLACE -> requestEditorSearch(AgentEditorSearchRequest.REPLACE)

            AgentShellCommand.GO_TO_FILE -> showQuickFileOpen()

            AgentShellCommand.GO_TO_DEFINITION -> requestEditorNavigation(AgentEditorNavigationAction.GO_TO_DEFINITION)

            AgentShellCommand.FIND_USAGES -> requestEditorNavigation(AgentEditorNavigationAction.FIND_USAGES)

            AgentShellCommand.FORMAT_DOCUMENT -> host.editorFormatRequest = ++host.lastFormatRequestId

            AgentShellCommand.RUN_AT_CARET -> runAtCaret(isDebug = false)

            AgentShellCommand.DEBUG_AT_CARET -> runAtCaret(isDebug = true)

            AgentShellCommand.VIEW_BREAKPOINTS -> if (areBreakpointsReady) view.isBreakpointsDialogVisible = true

            AgentShellCommand.FIND_IN_FILES -> findInFiles(replace = false)

            AgentShellCommand.REPLACE_IN_FILES -> findInFiles(replace = true)

            AgentShellCommand.OPEN_WORKSPACE -> hostActions.openWorkspaceFromPicker()

            AgentShellCommand.CLONE_REPOSITORY -> hostActions.showCloneDialog()

            AgentShellCommand.SHOW_ALL_WORKSPACES -> host.showAllWorkspacesRequestKey++

            AgentShellCommand.CLOSE_TAB -> tabs.closeActiveTab()

            AgentShellCommand.REOPEN_CLOSED_TAB -> tabs.reopenClosedTab()

            AgentShellCommand.NEXT_TAB -> tabs.switchTab(1)

            AgentShellCommand.PREVIOUS_TAB -> tabs.switchTab(-1)

            AgentShellCommand.REVEAL_ACTIVE_FILE -> tabs.revealActiveFile()

            AgentShellCommand.TOGGLE_FILES_PANEL -> panels.updateWorkspaceExpanded(!panels.isWorkspaceExpanded)

            AgentShellCommand.TOGGLE_AGENT_PANEL -> panels.updateChatPanelExpanded(!panels.isChatPanelExpanded)

            AgentShellCommand.TOGGLE_MARKDOWN_PREVIEW -> host.markdownPreviewToggleRequest = ++host.lastMarkdownPreviewToggleRequestId

            AgentShellCommand.ADD_SELECTION_TO_AGENT -> activeSelection?.let(::addSelectionToAgent)

            AgentShellCommand.GIT_REPOSITORY,
            AgentShellCommand.GIT_COMPARE,
            AgentShellCommand.GIT_UNCOMMITTED,
            AgentShellCommand.GIT_HISTORY,
            AgentShellCommand.GIT_FETCH,
            AgentShellCommand.GIT_PULL,
            AgentShellCommand.GIT_PUSH,
            AgentShellCommand.GIT_SWITCH_BRANCH,
            AgentShellCommand.GIT_STASH,
            AgentShellCommand.GIT_COMMIT,
            -> openGitMenu(command)
        }
    }

    private fun requestEditorSearch(request: AgentEditorSearchRequest) {
        view.editorSearchCommand = AgentEditorSearchCommand(id = ++host.lastSearchCommandId, request = request)
    }

    private fun requestEditorNavigation(action: AgentEditorNavigationAction) {
        view.editorNavigationCommand = AgentEditorNavigationCommand(id = ++host.lastNavigationCommandId, action = action)
    }

    /** Runs or debugs the target at the editor caret as a Quick Run; nothing happens where there is none. */
    private fun runAtCaret(isDebug: Boolean) {
        val cursor = activeCursor ?: return
        val runTarget = cursor.runTarget ?: return
        val quickRuns = quickRunPanelState ?: return
        when {
            !isDebug -> quickRuns.requestRunTarget(File(cursor.path), cursor.offset)
            RunService.shared.supportsDebug(runTarget.language) -> quickRuns.requestDebugTarget(File(cursor.path), cursor.offset)
        }
    }

    /** Opens the Repository dialog for a Git menu item, on the active file's repository or the one opened last. */
    private fun openGitMenu(command: AgentShellCommand) {
        val workspaceRoot = workDir.toPath()
        val activeFile = view.tabs.activePath?.let { File(it).toPath() }
        val repoRoot = gitMenuRepo(gitRepoRoots, activeFile, repoDialog.lastOpenedRepo(workspaceRoot)) ?: return
        gitMenuRequest(command, repoRoot)?.let { request -> repoDialog.open(request, workspaceRoot) }
    }

    /** Tab shortcuts first, then the keys an open Ctrl+Tab switcher handles. */
    fun onPreviewKey(event: KeyEvent): Boolean {
        val switcherKey = when {
            event.type == KeyEventType.KeyDown && event.key == Key.Escape -> TabSwitcherKey.DISMISS
            event.type == KeyEventType.KeyDown && event.key == Key.Enter -> TabSwitcherKey.COMMIT
            event.type == KeyEventType.KeyUp && !event.isCtrlPressed -> TabSwitcherKey.COMMIT
            else -> null
        }
        return handleTabShortcut(KeyMapManager.handleKeyEvent(event), switcherKey)
    }

    /** Runs [shortcut], or [switcherKey] while the Ctrl+Tab switcher is open, and returns whether the key was used. */
    fun handleTabShortcut(shortcut: KeyMapManager.AppShortcut?, switcherKey: TabSwitcherKey?): Boolean {
        val selectedTabIndex = SELECT_AGENT_TAB_SHORTCUTS.indexOf(shortcut)
        return when {
            shortcut == KeyMapManager.AppShortcut.OPEN_AGENT_FILE -> {
                showQuickFileOpen()
                true
            }

            shortcut == KeyMapManager.AppShortcut.REVEAL_OPEN_AGENT_FILE -> tabs.revealActiveFile()

            shortcut == KeyMapManager.AppShortcut.NEXT_AGENT_TAB -> tabs.moveTabSwitcher(1)

            shortcut == KeyMapManager.AppShortcut.PREVIOUS_AGENT_TAB -> tabs.moveTabSwitcher(-1)

            shortcut == KeyMapManager.AppShortcut.CLOSE_AGENT_TAB -> {
                tabs.closeActiveTab()
                true
            }

            shortcut == KeyMapManager.AppShortcut.REOPEN_CLOSED_AGENT_TAB -> {
                tabs.reopenClosedTab()
                true
            }

            selectedTabIndex >= 0 -> {
                view.tabs.paths.getOrNull(selectedTabIndex)?.let(tabs::selectTab)
                true
            }

            !view.tabSwitcher.isVisible || switcherKey == null -> false

            switcherKey == TabSwitcherKey.DISMISS -> {
                tabs.dismissTabSwitcher()
                true
            }

            else -> {
                tabs.commitTabSwitcher()
                true
            }
        }
    }

    /**
     * Opens what [request] asks for. A request for another workspace switches to it first, once;
     * this view is then recomposed for the new workspace, which consumes the request and opens the
     * conversation, since a new conversation's key is per workspace.
     */
    fun handleExternalOpenRequest(request: AgentOpenRequest, consume: (AgentOpenRequest) -> Boolean) {
        val targetDir = request.workspacePath?.let { File(it).absoluteFile.normalize() }
        val isSwitchNeeded = targetDir != null && targetDir.path != File(workspace.path).absoluteFile.normalize().path
        if (isSwitchNeeded && host.openRequestSwitchedId != request.id) {
            host.openRequestSwitchedId = request.id
            if (targetDir.isDirectory) {
                hostActions.selectWorkspace(targetDir)
                return
            }
        }
        if (!consume(request) || isSwitchNeeded) return
        when {
            request.conversationId != null -> hostActions.openConversation(request.conversationId)
            request.isNewConversation -> startNewConversation()
        }
    }
}
