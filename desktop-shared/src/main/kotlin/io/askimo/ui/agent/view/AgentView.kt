/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.view

import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.askimo.core.agent.domain.AgentAttachment
import io.askimo.core.agent.domain.SkillDefinition
import io.askimo.core.agent.domain.Workspace
import io.askimo.core.agent.repository.SkillRepository
import io.askimo.core.event.EventBus
import io.askimo.core.event.internal.OpenFileInEditorEvent
import io.askimo.core.i18n.LocalizationManager
import io.askimo.core.navigation.CodeLocation
import io.askimo.core.search.workspace.SearchMatch
import io.askimo.core.vcs.WorkspaceVcsStatus
import io.askimo.ui.agent.common.model.AgentEditorRevealOrigin
import io.askimo.ui.agent.common.model.AgentEditorRevealRequest
import io.askimo.ui.agent.common.model.WorkspaceSearchFileResult
import io.askimo.ui.agent.common.state.AgentWorkspaceDocumentSessions
import io.askimo.ui.agent.common.state.AgentWorkspaceSaveResult
import io.askimo.ui.agent.common.view.AGENT_COLUMN_HEADER_HEIGHT
import io.askimo.ui.agent.git.model.AgentEditorChangesRequest
import io.askimo.ui.agent.git.model.gitBranchLogLabel
import io.askimo.ui.agent.git.model.gitShowCommand
import io.askimo.ui.agent.git.state.AgentGitRepoDialogController
import io.askimo.ui.agent.git.view.agentGitRepoDialog
import io.askimo.ui.agent.model.AgentEditorCursor
import io.askimo.ui.agent.model.AgentEditorSearchCommand
import io.askimo.ui.agent.model.AgentEditorSearchRequest
import io.askimo.ui.agent.model.AgentOpenRequest
import io.askimo.ui.agent.model.AgentShellCommand
import io.askimo.ui.agent.model.AgentShellCommandRequest
import io.askimo.ui.agent.model.AgentWorkspaceTabs
import io.askimo.ui.agent.model.workspaceFileFor
import io.askimo.ui.agent.navigation.model.AgentEditorNavigationAction
import io.askimo.ui.agent.navigation.model.AgentEditorNavigationCommand
import io.askimo.ui.agent.navigation.model.AgentEditorNavigationTarget
import io.askimo.ui.agent.navigation.state.CodeNavigationController
import io.askimo.ui.agent.navigation.view.definitionChooserPopup
import io.askimo.ui.agent.quickrun.state.QuickRunPanelState
import io.askimo.ui.agent.quickrun.view.quickRunControl
import io.askimo.ui.agent.run.model.AgentAttachmentContext
import io.askimo.ui.agent.run.model.AgentAttachmentSet
import io.askimo.ui.agent.run.model.toAgentAttachment
import io.askimo.ui.agent.run.state.AgentRunManager
import io.askimo.ui.agent.run.view.agentRunPanel
import io.askimo.ui.agent.search.state.WorkspaceSearchController
import io.askimo.ui.agent.state.AgentWorkspaceTabSessions
import io.askimo.ui.agent.state.AgentsViewModel
import io.askimo.ui.agent.state.EditorGitWriteDocuments
import io.askimo.ui.common.footer.provideFooterContent
import io.askimo.ui.common.i18n.stringResource
import io.askimo.ui.common.keymap.KeyMapManager
import io.askimo.ui.common.preferences.ApplicationPreferences
import io.askimo.ui.common.theme.AppColors
import io.askimo.ui.common.theme.AppComponents
import io.askimo.ui.common.theme.Spacing
import io.askimo.ui.common.theme.appShellHeaderHeight
import io.askimo.ui.common.ui.focusRequesterAutoFocus
import io.askimo.ui.common.ui.themedTooltip
import io.askimo.ui.util.Platform
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

private val MIN_WORKSPACE_PANEL_WIDTH = ApplicationPreferences.MIN_AGENT_WORKSPACE_PANEL_WIDTH.dp
private val MIN_CHAT_PANEL_WIDTH = ApplicationPreferences.MIN_AGENT_CHAT_PANEL_WIDTH.dp
private val MIN_EDITOR_WIDTH = 160.dp
private val COLLAPSED_PANEL_WIDTH = 56.dp
private val PANEL_RESIZE_HANDLE_WIDTH = 4.dp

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

private fun maxPanelWidth(totalWidth: Dp, otherPanelsWidth: Dp, minWidth: Dp): Dp = (totalWidth - otherPanelsWidth - MIN_EDITOR_WIDTH).coerceAtLeast(minWidth)

@Composable
fun agentsView(
    onNavigateToSkillsSettings: () -> Unit = {},
    onOpenTerminal: (File) -> Unit = {},
    onRunInTerminal: (directory: File, command: String, title: String) -> Unit = { _, _, _ -> },
    externalNewConversationRequestKey: Int = 0,
    consumeExternalNewConversationRequest: (Int) -> Boolean = { it > 0 },
    externalCommandRequest: AgentShellCommandRequest? = null,
    consumeExternalCommandRequest: (AgentShellCommandRequest) -> Boolean = { true },
    externalOpenRequest: AgentOpenRequest? = null,
    consumeExternalOpenRequest: (AgentOpenRequest) -> Boolean = { true },
    quickRunPanelState: QuickRunPanelState? = null,
    onShowQuickRuns: () -> Unit = {},
    onEditorFindAvailabilityChange: (Boolean) -> Unit = {},
) {
    val skillRepository = remember { SkillRepository() }
    val scope = rememberCoroutineScope()
    val viewModel = remember { AgentsViewModel(scope) }
    val repoDialog = remember { AgentGitRepoDialogController() }
    var skills by remember { mutableStateOf<List<SkillDefinition>>(emptyList()) }
    var areSkillsLoaded by remember { mutableStateOf(false) }
    LaunchedEffect(skillRepository) {
        skills = withContext(Dispatchers.IO) { skillRepository.getSkillsOnly() }
        areSkillsLoaded = true
    }
    val currentWorkspace = viewModel.workspace
    var isWorkspaceExpanded by remember {
        mutableStateOf(ApplicationPreferences.getAgentWorkspacePanelExpanded())
    }
    var isChatPanelExpanded by remember {
        mutableStateOf(ApplicationPreferences.getAgentChatPanelExpanded())
    }
    var workspacePanelWidth by remember {
        mutableStateOf(ApplicationPreferences.getAgentWorkspacePanelWidth().dp)
    }
    var chatPanelWidth by remember {
        mutableStateOf(ApplicationPreferences.getAgentChatPanelWidth().dp)
    }

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        // Side panels may grow until the editor hits its minimum; the workspace keeps priority on shrink.
        val chatReservedWidth = if (isChatPanelExpanded) MIN_CHAT_PANEL_WIDTH + PANEL_RESIZE_HANDLE_WIDTH else COLLAPSED_PANEL_WIDTH
        val visibleWorkspaceWidth = if (isWorkspaceExpanded) {
            workspacePanelWidth.coerceIn(MIN_WORKSPACE_PANEL_WIDTH, maxPanelWidth(maxWidth, chatReservedWidth, MIN_WORKSPACE_PANEL_WIDTH))
        } else {
            COLLAPSED_PANEL_WIDTH
        }
        val maxChatWidth = maxPanelWidth(maxWidth, visibleWorkspaceWidth + PANEL_RESIZE_HANDLE_WIDTH, MIN_CHAT_PANEL_WIDTH)
        val visibleChatWidth = if (isChatPanelExpanded) {
            chatPanelWidth.coerceIn(MIN_CHAT_PANEL_WIDTH, maxChatWidth)
        } else {
            COLLAPSED_PANEL_WIDTH
        }
        val chatOccupiedWidth = if (isChatPanelExpanded) visibleChatWidth + PANEL_RESIZE_HANDLE_WIDTH else COLLAPSED_PANEL_WIDTH
        val maxWorkspaceDragWidth = maxPanelWidth(maxWidth, chatOccupiedWidth, MIN_WORKSPACE_PANEL_WIDTH)

        if (currentWorkspace == null) {
            agentViewLoadingSkeleton(
                workspacePanelWidth = visibleWorkspaceWidth,
                chatPanelWidth = visibleChatWidth,
                isWorkspaceExpanded = isWorkspaceExpanded,
                isChatPanelExpanded = isChatPanelExpanded,
            )
        } else {
            val workDir = remember(currentWorkspace.path) { File(currentWorkspace.path) }
            val isGitStatusEnabled by WorkspaceVcsStatus.enabled.collectAsState()
            val vcs = remember(workDir, isGitStatusEnabled) { WorkspaceVcsStatus.create(workDir.toPath()) }
            DisposableEffect(vcs) {
                onDispose { vcs.close() }
            }
            val runViewModel = remember(currentWorkspace.id) {
                AgentRunManager.getOrCreateAgentRunViewModel(currentWorkspace, skills, areSkillsLoaded)
            }
            var previousWorkspacePath by remember { mutableStateOf(currentWorkspace.path) }
            LaunchedEffect(currentWorkspace.path) {
                repoDialog.onWorkspaceChanged(workDir.toPath())
                if (previousWorkspacePath != currentWorkspace.path) {
                    AgentWorkspaceDocumentSessions.removeCleanAtOrBelow(previousWorkspacePath)
                    previousWorkspacePath = currentWorkspace.path
                }
            }
            var tabs by remember(currentWorkspace.path) {
                mutableStateOf(AgentWorkspaceTabSessions.get(currentWorkspace.id, currentWorkspace.path))
            }
            LaunchedEffect(vcs, tabs.paths, tabs.activePath) {
                vcs.setOpenFiles(
                    paths = tabs.paths.map { File(it).toPath() },
                    active = tabs.activePath?.let { File(it).toPath() },
                )
            }
            fun updateTabs(updated: AgentWorkspaceTabs) {
                tabs = updated
                AgentWorkspaceTabSessions.set(currentWorkspace.id, currentWorkspace.path, updated)
            }
            var editorRevealRequest by remember(currentWorkspace.path) { mutableStateOf<AgentEditorRevealRequest?>(null) }
            var lastRevealRequestId by remember { mutableLongStateOf(0L) }
            var editorChangesRequest by remember(currentWorkspace.path) { mutableStateOf<AgentEditorChangesRequest?>(null) }
            var lastChangesRequestId by remember { mutableLongStateOf(0L) }
            LaunchedEffect(currentWorkspace.id, workDir) {
                EventBus.internalEvents
                    .filterIsInstance<OpenFileInEditorEvent>()
                    .collect { event ->
                        val workspaceFile = withContext(Dispatchers.IO) {
                            workspaceFileFor(workDir, event.filePath)
                        }
                        if (workspaceFile != null) {
                            val currentTabs = AgentWorkspaceTabSessions.get(currentWorkspace.id, currentWorkspace.path)
                            val openedTabs = currentTabs.open(workspaceFile)
                            updateTabs(openedTabs)
                            val path = openedTabs.activePath
                            val line = event.line
                            if (path != null && event.shouldShowChanges) {
                                editorChangesRequest = AgentEditorChangesRequest(id = ++lastChangesRequestId, path = path)
                            }
                            if (path != null && line != null) {
                                editorRevealRequest = AgentEditorRevealRequest(
                                    id = ++lastRevealRequestId,
                                    path = path,
                                    line = line,
                                    startColumn = 0,
                                    endColumn = 0,
                                    matchedText = "",
                                    origin = AgentEditorRevealOrigin.LINK,
                                    endLine = event.endLine,
                                )
                            }
                        } else {
                            Platform.openWithDefaultApp(File(event.filePath))
                        }
                    }
            }
            var newConversationRequestKey by remember(currentWorkspace.id, runViewModel) {
                mutableIntStateOf(runViewModel.lastHandledConversationRequestKey)
            }
            var editorCursor by remember { mutableStateOf<AgentEditorCursor?>(null) }
            var isTabSwitcherVisible by remember(currentWorkspace.path) { mutableStateOf(false) }
            var tabSwitcherPaths by remember(currentWorkspace.path) { mutableStateOf(emptyList<String>()) }
            var tabSwitcherIndex by remember(currentWorkspace.path) { mutableIntStateOf(0) }
            var isQuickFileOpenVisible by remember(currentWorkspace.path) { mutableStateOf(false) }
            var attachments by remember(currentWorkspace.path) { mutableStateOf(AgentAttachmentSet(workDir)) }
            var excludedActiveFilePath by remember(currentWorkspace.path) { mutableStateOf<String?>(null) }
            LaunchedEffect(tabs.activePath) {
                excludedActiveFilePath = null
            }
            var attachmentSearchRequestKey by remember(currentWorkspace.path) { mutableIntStateOf(0) }
            var focusAgentInputRequestKey by remember { mutableIntStateOf(0) }
            var revealOpenFileRequestKey by remember(currentWorkspace.path) { mutableIntStateOf(0) }
            val searchController = remember(currentWorkspace.path) { WorkspaceSearchController(workDir, scope) }
            DisposableEffect(searchController) {
                onDispose { searchController.dispose() }
            }
            val navigationController = remember(currentWorkspace.path) { CodeNavigationController(workDir, scope) }
            DisposableEffect(navigationController) {
                onDispose { navigationController.dispose() }
            }
            var editorNavigationCommand by remember(currentWorkspace.path) {
                mutableStateOf<AgentEditorNavigationCommand?>(null)
            }
            var lastEditorNavigationCommandId by remember { mutableLongStateOf(0L) }
            var editorSearchCommand by remember(currentWorkspace.path) { mutableStateOf<AgentEditorSearchCommand?>(null) }
            var lastEditorSearchCommandId by remember { mutableLongStateOf(0L) }
            LaunchedEffect(tabs.activePath) {
                if (editorRevealRequest?.path != tabs.activePath) editorRevealRequest = null
                if (editorChangesRequest?.path != tabs.activePath) editorChangesRequest = null
            }
            val agentViewFocusRequester = remember { FocusRequester() }
            var hasAgentViewFocus by remember { mutableStateOf(false) }

            fun setChatPanelExpanded(expanded: Boolean) {
                isChatPanelExpanded = expanded
                ApplicationPreferences.setAgentChatPanelExpanded(expanded)
            }

            /** Adds [patch], or replaces the one with its key, and focuses the input; false when the attachment limit is reached. */
            fun addPatchToAgent(patch: AgentAttachment): Boolean {
                if (attachments.isFull && attachments.items.none { it.key == patch.key }) return false
                attachments = attachments.addPatch(patch)
                setChatPanelExpanded(true)
                focusAgentInputRequestKey++
                return true
            }

            LaunchedEffect(externalNewConversationRequestKey) {
                if (consumeExternalNewConversationRequest(externalNewConversationRequestKey)) {
                    setChatPanelExpanded(true)
                    newConversationRequestKey++
                }
            }

            // Switch workspace first (this effect restarts with the new id), then open; a new
            // conversation must be requested after the switch because its key is per workspace.
            var openRequestSwitchedId by remember { mutableIntStateOf(0) }

            fun handleExternalOpenRequest(request: AgentOpenRequest) {
                val targetDir = request.workspacePath?.let { File(it).absoluteFile.normalize() }
                val isSwitchNeeded = targetDir != null && targetDir.path != File(currentWorkspace.path).absoluteFile.normalize().path
                if (isSwitchNeeded && openRequestSwitchedId != request.id) {
                    openRequestSwitchedId = request.id
                    if (targetDir.isDirectory) {
                        viewModel.selectWorkspace(targetDir)
                        return
                    }
                }
                if (!consumeExternalOpenRequest(request) || isSwitchNeeded) return
                when {
                    request.conversationId != null -> viewModel.openConversation(request.conversationId)

                    request.isNewConversation -> {
                        setChatPanelExpanded(true)
                        newConversationRequestKey++
                    }
                }
            }

            LaunchedEffect(externalOpenRequest, currentWorkspace.id) {
                if (externalOpenRequest != null) handleExternalOpenRequest(externalOpenRequest)
            }

            fun showQuickFileOpen() {
                isTabSwitcherVisible = false
                isQuickFileOpenVisible = true
            }

            fun expandWorkspacePanel() {
                if (!isWorkspaceExpanded) {
                    isWorkspaceExpanded = true
                    ApplicationPreferences.setAgentWorkspacePanelExpanded(true)
                }
            }

            LaunchedEffect(externalCommandRequest) {
                val request = externalCommandRequest
                if (request != null && consumeExternalCommandRequest(request)) {
                    when (request.command) {
                        AgentShellCommand.FIND,
                        AgentShellCommand.REPLACE,
                        -> editorSearchCommand = AgentEditorSearchCommand(
                            id = ++lastEditorSearchCommandId,
                            request = if (request.command == AgentShellCommand.REPLACE) {
                                AgentEditorSearchRequest.REPLACE
                            } else {
                                AgentEditorSearchRequest.FIND
                            },
                        )

                        AgentShellCommand.GO_TO_FILE -> showQuickFileOpen()

                        AgentShellCommand.GO_TO_DEFINITION,
                        AgentShellCommand.FIND_USAGES,
                        -> editorNavigationCommand = AgentEditorNavigationCommand(
                            id = ++lastEditorNavigationCommandId,
                            action = if (request.command == AgentShellCommand.GO_TO_DEFINITION) {
                                AgentEditorNavigationAction.GO_TO_DEFINITION
                            } else {
                                AgentEditorNavigationAction.FIND_USAGES
                            },
                        )

                        AgentShellCommand.FIND_IN_FILES,
                        AgentShellCommand.REPLACE_IN_FILES,
                        -> {
                            expandWorkspacePanel()
                            navigationController.hideUsages()
                            searchController.show(
                                prefill = editorCursor?.takeIf { it.path == tabs.activePath }?.selection?.text,
                                replace = request.command == AgentShellCommand.REPLACE_IN_FILES,
                            )
                        }
                    }
                }
            }

            fun openMatch(path: String, match: SearchMatch, origin: AgentEditorRevealOrigin) {
                val file = File(path).absoluteFile.normalize()
                updateTabs(tabs.open(file))
                editorRevealRequest = AgentEditorRevealRequest(
                    id = ++lastRevealRequestId,
                    path = file.path,
                    line = match.line,
                    startColumn = match.startColumn,
                    endColumn = match.endColumn,
                    matchedText = match.matchedText,
                    origin = origin,
                )
            }

            fun openSearchMatch(result: WorkspaceSearchFileResult, match: SearchMatch) {
                openMatch(result.path, match, AgentEditorRevealOrigin.SEARCH)
            }

            fun openUsage(result: WorkspaceSearchFileResult, match: SearchMatch) {
                openMatch(result.path, match, AgentEditorRevealOrigin.CODE_NAVIGATION)
            }

            fun openLocation(location: CodeLocation) {
                openMatch(location.file.toString(), location.match, AgentEditorRevealOrigin.CODE_NAVIGATION)
            }

            fun onEditorRevealHandled(id: Long, isRevealed: Boolean) {
                val request = editorRevealRequest?.takeIf { it.id == id } ?: return
                if (!isRevealed) {
                    when (request.origin) {
                        AgentEditorRevealOrigin.SEARCH -> searchController.markStale(request.path)
                        AgentEditorRevealOrigin.CODE_NAVIGATION -> navigationController.markStale(request.path)
                        AgentEditorRevealOrigin.LINK, AgentEditorRevealOrigin.GO_TO_LINE -> Unit
                    }
                }
                editorRevealRequest = null
            }

            fun goToEditorLine(line: Int) {
                val path = tabs.activePath ?: return
                editorRevealRequest = AgentEditorRevealRequest(
                    id = ++lastRevealRequestId,
                    path = path,
                    line = line,
                    startColumn = 0,
                    endColumn = 0,
                    matchedText = "",
                    origin = AgentEditorRevealOrigin.GO_TO_LINE,
                )
            }

            fun onEditorNavigate(action: AgentEditorNavigationAction, target: AgentEditorNavigationTarget) {
                when (action) {
                    AgentEditorNavigationAction.GO_TO_DEFINITION -> navigationController.goToDefinition(target, ::openLocation)
                    AgentEditorNavigationAction.FIND_USAGES -> navigationController.findUsages(target)
                }
            }

            // Any search that shows the Usages panel needs the workspace panel open to be seen.
            LaunchedEffect(navigationController.searchCount) {
                if (navigationController.searchCount > 0) expandWorkspacePanel()
            }

            LaunchedEffect(isQuickFileOpenVisible, isTabSwitcherVisible) {
                if (!isQuickFileOpenVisible && !isTabSwitcherVisible && !hasAgentViewFocus) {
                    runCatching { agentViewFocusRequester.requestFocus() }
                }
            }

            fun selectAgentTab(path: String) {
                scope.launch {
                    val activePath = AgentWorkspaceTabSessions.get(currentWorkspace.id, currentWorkspace.path).activePath
                    if (activePath == null ||
                        activePath == path ||
                        AgentWorkspaceDocumentSessions.get(activePath).saveNow() == AgentWorkspaceSaveResult.SAVED
                    ) {
                        updateTabs(AgentWorkspaceTabSessions.get(currentWorkspace.id, currentWorkspace.path).select(path))
                    }
                }
            }

            fun closeActiveAgentTab() {
                val path = tabs.activePath ?: return
                scope.launch {
                    if (AgentWorkspaceDocumentSessions.get(path).saveNow() == AgentWorkspaceSaveResult.SAVED) {
                        AgentWorkspaceDocumentSessions.remove(path)
                        updateTabs(AgentWorkspaceTabSessions.get(currentWorkspace.id, currentWorkspace.path).close(path))
                    }
                }
            }

            fun reopenClosedAgentTab() {
                if (tabs.closedPaths.isEmpty()) return
                scope.launch {
                    val activePath = AgentWorkspaceTabSessions.get(currentWorkspace.id, currentWorkspace.path).activePath
                    if (activePath == null || AgentWorkspaceDocumentSessions.get(activePath).saveNow() == AgentWorkspaceSaveResult.SAVED) {
                        updateTabs(AgentWorkspaceTabSessions.get(currentWorkspace.id, currentWorkspace.path).reopenLastClosed())
                    }
                }
            }

            fun revealActiveAgentFile() {
                if (tabs.activePath == null) return
                expandWorkspacePanel()
                revealOpenFileRequestKey++
            }

            fun replaceActiveAgentTab(file: File) {
                val workspaceFile = workspaceFileFor(workDir, file.path) ?: return
                scope.launch {
                    val currentTabs = AgentWorkspaceTabSessions.get(currentWorkspace.id, currentWorkspace.path)
                    val replacedPath = currentTabs.activePath
                    if (replacedPath == null ||
                        AgentWorkspaceDocumentSessions.get(replacedPath).saveNow() == AgentWorkspaceSaveResult.SAVED
                    ) {
                        val updatedTabs = currentTabs.replaceActive(workspaceFile)
                        if (replacedPath != null && replacedPath !in updatedTabs.paths) {
                            AgentWorkspaceDocumentSessions.remove(replacedPath)
                        }
                        updateTabs(updatedTabs)
                    }
                }
            }

            agentFooterContent(
                workspaceRoot = workDir,
                activePath = tabs.activePath,
                cursor = editorCursor,
                onOpenFile = ::replaceActiveAgentTab,
                onRevealFile = ::revealActiveAgentFile,
                onGoToLine = ::goToEditorLine,
            )

            fun moveTabSwitcher(direction: Int): Boolean {
                if (!isTabSwitcherVisible) {
                    val recentPaths = tabs.recentFirstPaths()
                    if (recentPaths.size < 2) return false
                    tabSwitcherPaths = recentPaths
                    val currentIndex = recentPaths.indexOf(tabs.activePath).coerceAtLeast(0)
                    tabSwitcherIndex = (currentIndex + direction + recentPaths.size) % recentPaths.size
                    isTabSwitcherVisible = true
                } else if (tabSwitcherPaths.isNotEmpty()) {
                    tabSwitcherIndex = (tabSwitcherIndex + direction + tabSwitcherPaths.size) % tabSwitcherPaths.size
                }
                return isTabSwitcherVisible
            }

            fun commitTabSwitcher() {
                val selectedPath = tabSwitcherPaths.getOrNull(tabSwitcherIndex)
                isTabSwitcherVisible = false
                if (selectedPath != null) selectAgentTab(selectedPath)
            }

            fun handleAgentTabShortcut(event: KeyEvent): Boolean {
                val shortcut = KeyMapManager.handleKeyEvent(event)
                val selectedTabIndex = SELECT_AGENT_TAB_SHORTCUTS.indexOf(shortcut)
                when {
                    shortcut == KeyMapManager.AppShortcut.OPEN_AGENT_FILE -> {
                        showQuickFileOpen()
                        return true
                    }

                    shortcut == KeyMapManager.AppShortcut.REVEAL_OPEN_AGENT_FILE -> {
                        if (tabs.activePath == null) return false
                        revealActiveAgentFile()
                        return true
                    }

                    shortcut == KeyMapManager.AppShortcut.NEXT_AGENT_TAB -> return moveTabSwitcher(1)

                    shortcut == KeyMapManager.AppShortcut.PREVIOUS_AGENT_TAB -> return moveTabSwitcher(-1)

                    shortcut == KeyMapManager.AppShortcut.CLOSE_AGENT_TAB -> {
                        closeActiveAgentTab()
                        return true
                    }

                    shortcut == KeyMapManager.AppShortcut.REOPEN_CLOSED_AGENT_TAB -> {
                        reopenClosedAgentTab()
                        return true
                    }

                    selectedTabIndex >= 0 -> {
                        tabs.paths.getOrNull(selectedTabIndex)?.let(::selectAgentTab)
                        return true
                    }
                }

                if (isTabSwitcherVisible) {
                    if (event.type == KeyEventType.KeyDown && event.key == Key.Escape) {
                        isTabSwitcherVisible = false
                        return true
                    }
                    if (event.type == KeyEventType.KeyDown && event.key == Key.Enter) {
                        commitTabSwitcher()
                        return true
                    }
                    if (event.type == KeyEventType.KeyUp && !event.isCtrlPressed) {
                        commitTabSwitcher()
                        return true
                    }
                }
                return false
            }

            LaunchedEffect(viewModel.historyRefreshKey) {
                if (viewModel.historyRefreshKey > 0) {
                    isWorkspaceExpanded = true
                    ApplicationPreferences.setAgentWorkspacePanelExpanded(true)
                }
            }
            LaunchedEffect(viewModel.pendingHistoryRecord) {
                if (viewModel.pendingHistoryRecord != null) setChatPanelExpanded(true)
            }

            val agentViewBorderColor = AppColors.codeBlockBorderColor()
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .onPreviewKeyEvent(::handleAgentTabShortcut)
                    // Agent shortcuts only fire while focus is inside this view. Reclaim focus on any
                    // press when nothing inside holds it (e.g. after clicking the file tree or after
                    // the focused editor was disposed), without stealing it from focused children.
                    .pointerInput(Unit) {
                        awaitEachGesture {
                            awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                            if (!hasAgentViewFocus) runCatching { agentViewFocusRequester.requestFocus() }
                        }
                    }
                    .onFocusChanged { hasAgentViewFocus = it.hasFocus }
                    .focusRequesterAutoFocus(agentViewFocusRequester)
                    .focusable()
                    .drawWithContent {
                        drawContent()
                        val strokeWidth = 1.dp.toPx()
                        drawLine(
                            color = agentViewBorderColor,
                            start = Offset(strokeWidth / 2, 0f),
                            end = Offset(strokeWidth / 2, size.height),
                            strokeWidth = strokeWidth,
                        )
                    },
            ) {
                Column(modifier = Modifier.fillMaxSize()) {
                    agentsPageHeader(
                        currentWorkspace = currentWorkspace,
                        onSelectWorkspace = viewModel::selectWorkspace,
                        onNavigateToSkillsSettings = onNavigateToSkillsSettings,
                        quickRunPanelState = quickRunPanelState,
                        onShowQuickRuns = onShowQuickRuns,
                    )
                    HorizontalDivider(color = AppColors.codeBlockBorderColor())

                    Row(modifier = Modifier.weight(1f).fillMaxWidth()) {
                        agenticWorkspacePanel(
                            workDir = workDir,
                            vcs = vcs,
                            workDirRefreshKey = viewModel.historyRefreshKey,
                            panelWidth = visibleWorkspaceWidth,
                            isExpanded = isWorkspaceExpanded,
                            activePath = tabs.activePath,
                            revealOpenFileRequestKey = revealOpenFileRequestKey,
                            onRevealOpenFile = ::revealActiveAgentFile,
                            onExpandedChange = { expanded ->
                                isWorkspaceExpanded = expanded
                                ApplicationPreferences.setAgentWorkspacePanelExpanded(expanded)
                            },
                            onPanelWidthChange = { delta ->
                                workspacePanelWidth = (workspacePanelWidth.coerceAtMost(maxWorkspaceDragWidth) + delta)
                                    .coerceIn(MIN_WORKSPACE_PANEL_WIDTH, maxWorkspaceDragWidth)
                            },
                            onPanelWidthChangeEnd = {
                                ApplicationPreferences.setAgentWorkspacePanelWidth(workspacePanelWidth.value.toInt())
                            },
                            onOpenFile = { updateTabs(tabs.open(it)) },
                            onOpenTerminal = onOpenTerminal,
                            onQuickOpenFile = { isQuickFileOpenVisible = true },
                            onFileRenamed = { oldFile, newFile ->
                                scope.launch {
                                    AgentWorkspaceDocumentSessions.rename(oldFile.path, newFile.path)
                                    updateTabs(tabs.rename(oldFile.path, newFile))
                                }
                            },
                            onFileDeleted = { file ->
                                AgentWorkspaceDocumentSessions.removeAtOrBelow(file.path)
                                updateTabs(tabs.closeAtOrBelow(file.path))
                            },
                            searchController = searchController,
                            onOpenSearchMatch = ::openSearchMatch,
                            onFindInFolder = { folder ->
                                expandWorkspacePanel()
                                navigationController.hideUsages()
                                searchController.findInFolder(folder)
                            },
                            navigationController = navigationController,
                            onOpenUsage = ::openUsage,
                            onOpenGitRepository = { request -> repoDialog.open(request, workDir.toPath()) },
                            onShowGitBranchLog = { repoRoot ->
                                repoDialog.showBranchLog(
                                    repoRoot = repoRoot,
                                    workspaceRoot = workDir.toPath(),
                                    repository = vcs.repository,
                                    savedBase = ApplicationPreferences.getGitBaseRef(repoRoot),
                                    scope = scope,
                                ) { command, summary ->
                                    val title = LocalizationManager.getString("agents.workspace.gitRepo.terminal.branchLog", gitBranchLogLabel(summary))
                                    onRunInTerminal(repoRoot.toFile(), command, title)
                                }
                            },
                        )

                        Box(
                            modifier = Modifier.weight(1f).fillMaxHeight(),
                        ) {
                            agentWorkspaceEditor(
                                workDir = workDir,
                                vcs = vcs,
                                tabs = tabs,
                                onSelectTab = { updateTabs(tabs.select(it)) },
                                onCloseTab = { updateTabs(tabs.close(it)) },
                                onCloseOthers = { updateTabs(tabs.closeOthers(it)) },
                                onCloseToLeft = { updateTabs(tabs.closeToLeft(it)) },
                                onCloseToRight = { updateTabs(tabs.closeToRight(it)) },
                                onCloseAll = { updateTabs(tabs.closeAll()) },
                                onCursorChange = { editorCursor = it },
                                revealRequest = editorRevealRequest,
                                onRevealHandled = ::onEditorRevealHandled,
                                changesRequest = editorChangesRequest,
                                onChangesRequestHandled = { id ->
                                    if (editorChangesRequest?.id == id) editorChangesRequest = null
                                },
                                onAddSelectionToAgent = { selection ->
                                    toAgentAttachment(workDir, File(selection.path))?.let { file ->
                                        attachments = attachments.addSelection(selection.toAttachment(file))
                                        setChatPanelExpanded(true)
                                        focusAgentInputRequestKey++
                                    }
                                },
                                onAddFileToAgent = { file ->
                                    if ((!attachments.isFull || attachments.contains(file)) && toAgentAttachment(workDir, file) != null) {
                                        attachments = attachments.addAll(listOf(file))
                                        if (excludedActiveFilePath == file.path) excludedActiveFilePath = null
                                        setChatPanelExpanded(true)
                                        focusAgentInputRequestKey++
                                    }
                                },
                                onAddPatchToAgent = ::addPatchToAgent,
                                canAddPatchToAgent = { relativePath ->
                                    val patchKey = AgentAttachment.patch(relativePath, "").key
                                    !attachments.isFull || attachments.items.any { it.key == patchKey }
                                },
                                canAddFileToAgent = !attachments.isFull ||
                                    tabs.activePath?.let { attachments.contains(File(it)) } == true,
                                onOpenTerminal = onOpenTerminal,
                                onRunInTerminal = onRunInTerminal,
                                searchCommand = editorSearchCommand,
                                onSearchCommandHandled = { id ->
                                    if (editorSearchCommand?.id == id) editorSearchCommand = null
                                },
                                onFindAvailabilityChange = onEditorFindAvailabilityChange,
                                navigationCommand = editorNavigationCommand,
                                onNavigationCommandHandled = { id ->
                                    if (editorNavigationCommand?.id == id) editorNavigationCommand = null
                                },
                                onNavigate = ::onEditorNavigate,
                                onPreviewDefinition = navigationController::previewDefinition,
                            )
                            navigationController.chooser?.let { chooser ->
                                definitionChooserPopup(
                                    chooser = chooser,
                                    root = navigationController.root,
                                    onSelect = { location ->
                                        navigationController.dismissChooser()
                                        openLocation(location)
                                    },
                                    onDismiss = navigationController::dismissChooser,
                                )
                            }
                        }
                        agentRunPanel(
                            isExpanded = isChatPanelExpanded,
                            panelWidth = visibleChatWidth,
                            skills = skills,
                            skillsLoaded = areSkillsLoaded,
                            workspace = currentWorkspace,
                            viewModel = runViewModel,
                            preloadRecord = viewModel.pendingHistoryRecord,
                            onPreloadConsumed = { viewModel.consumePendingHistoryRecord() },
                            runHistory = viewModel.runHistory,
                            onSelectHistoryRecord = { record ->
                                setChatPanelExpanded(true)
                                viewModel.selectHistoryRecord(record)
                            },
                            onDeleteHistoryRecord = { viewModel.deleteHistoryRecord(it) },
                            onTogglePinHistoryRecord = { viewModel.togglePinHistoryRecord(it) },
                            newConversationRequestKey = newConversationRequestKey,
                            onNewConversation = { newConversationRequestKey++ },
                            attachmentContext = AgentAttachmentContext(
                                attachments = attachments,
                                openFilePaths = tabs.recentFirstPaths(),
                                activeFilePath = tabs.activePath,
                                isActiveFileSelected = tabs.activePath != null && tabs.activePath != excludedActiveFilePath,
                                activeSelection = editorCursor?.selection,
                                focusInputRequestKey = focusAgentInputRequestKey,
                                onAttachmentsChange = { attachments = it },
                                onActiveFileToggle = {
                                    excludedActiveFilePath =
                                        if (excludedActiveFilePath == tabs.activePath) null else tabs.activePath
                                },
                                onResetActiveFileSelection = { excludedActiveFilePath = null },
                                searchRequestKey = attachmentSearchRequestKey,
                                onSearchFiles = {
                                    isTabSwitcherVisible = false
                                    isQuickFileOpenVisible = false
                                    attachmentSearchRequestKey++
                                },
                                onRequestInputFocus = { focusAgentInputRequestKey++ },
                            ),
                            onExpandedChange = ::setChatPanelExpanded,
                            onPanelWidthChange = { delta ->
                                chatPanelWidth = (chatPanelWidth.coerceAtMost(maxChatWidth) - delta)
                                    .coerceIn(MIN_CHAT_PANEL_WIDTH, maxChatWidth)
                            },
                            onPanelWidthChangeEnd = {
                                ApplicationPreferences.setAgentChatPanelWidth(chatPanelWidth.value.toInt())
                            },
                            onNavigateToSkillsSettings = onNavigateToSkillsSettings,
                        )
                    }
                }
                if (isTabSwitcherVisible) {
                    agentTabSwitcher(
                        paths = tabSwitcherPaths,
                        selectedPath = tabSwitcherPaths.getOrNull(tabSwitcherIndex),
                        workDir = workDir,
                        onSelect = { path ->
                            isTabSwitcherVisible = false
                            selectAgentTab(path)
                        },
                        modifier = Modifier.align(Alignment.Center),
                    )
                }
                if (isQuickFileOpenVisible) {
                    agentQuickFileOpenDialog(
                        workDir = workDir,
                        recentPaths = tabs.recentFirstPaths(),
                        onDismiss = { isQuickFileOpenVisible = false },
                        onOpenFile = { file ->
                            isQuickFileOpenVisible = false
                            updateTabs(tabs.open(file))
                        },
                        modifier = Modifier.align(Alignment.Center),
                    )
                }
                repoDialog.visibleRequest(workDir.toPath())?.let { request ->
                    agentGitRepoDialog(
                        request = request,
                        workspaceRoot = workDir.toPath(),
                        vcs = vcs,
                        documents = EditorGitWriteDocuments,
                        isAgentRunning = runViewModel.isRunning,
                        onOpenTerminal = { repoRoot ->
                            repoDialog.close()
                            onOpenTerminal(repoRoot.toFile())
                        },
                        onOpenCommitInTerminal = { repoRoot, commit ->
                            repoDialog.close()
                            onRunInTerminal(
                                repoRoot.toFile(),
                                gitShowCommand(commit.id),
                                LocalizationManager.getString("agents.workspace.gitRepo.terminal.commit", commit.id.take(8)),
                            )
                        },
                        onRunInTerminal = { repoRoot, command, title ->
                            repoDialog.close()
                            onRunInTerminal(repoRoot.toFile(), command, title)
                        },
                        onOpenFile = { path, line ->
                            repoDialog.close()
                            EventBus.post(OpenFileInEditorEvent(path.toString(), line))
                        },
                        onAddToAgent = { patch -> addPatchToAgent(patch).also { isAdded -> if (isAdded) repoDialog.close() } },
                        onDismiss = repoDialog::close,
                        onWorkingTreeChanged = { repoRoot ->
                            // Open documents were saved and re-checked; tabs whose files the write removed close.
                            val current = AgentWorkspaceTabSessions.get(currentWorkspace.id, currentWorkspace.path)
                            val missing = current.missingAtOrBelow(repoRoot.toString())
                            if (missing.isNotEmpty()) {
                                missing.forEach(AgentWorkspaceDocumentSessions::remove)
                                updateTabs(missing.fold(current) { updated, path -> updated.close(path) })
                            }
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun agentViewLoadingSkeleton(
    workspacePanelWidth: Dp,
    chatPanelWidth: Dp,
    isWorkspaceExpanded: Boolean,
    isChatPanelExpanded: Boolean,
) {
    val borderColor = AppColors.codeBlockBorderColor()
    provideFooterContent(
        start = { agentSkeletonLine(Modifier.width(72.dp).height(10.dp)) },
        center = {
            Row(horizontalArrangement = Arrangement.spacedBy(Spacing.small)) {
                agentSkeletonLine(Modifier.width(84.dp).height(10.dp))
                agentSkeletonLine(Modifier.width(52.dp).height(10.dp))
            }
        },
    )
    Box(
        modifier = Modifier
            .fillMaxSize()
            .drawWithContent {
                drawContent()
                val strokeWidth = 1.dp.toPx()
                drawLine(
                    color = borderColor,
                    start = Offset(strokeWidth / 2, 0f),
                    end = Offset(strokeWidth / 2, size.height),
                    strokeWidth = strokeWidth,
                )
            },
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(appShellHeaderHeight())
                    .background(AppColors.sidebarHeaderColor())
                    .padding(horizontal = Spacing.large),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                agentSkeletonLine(Modifier.width(220.dp).height(20.dp))
            }
            HorizontalDivider(color = borderColor)
            Row(modifier = Modifier.weight(1f).fillMaxWidth()) {
                agentWorkspacePanelSkeleton(workspacePanelWidth, isWorkspaceExpanded)
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .background(AppColors.contentSurfaceColor()),
                ) {
                    agentEditorSkeleton()
                }
                agentRunPanelSkeleton(chatPanelWidth, isChatPanelExpanded)
            }
        }
    }
}

@Composable
private fun agentWorkspacePanelSkeleton(width: Dp, isExpanded: Boolean) {
    Box(
        modifier = Modifier
            .width(width)
            .fillMaxHeight()
            .background(AppColors.sidebarSurfaceColor()),
    ) {
        Row(modifier = Modifier.fillMaxSize()) {
            if (isExpanded) {
                Column(modifier = Modifier.weight(1f).fillMaxHeight()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(AGENT_COLUMN_HEADER_HEIGHT)
                            .padding(horizontal = Spacing.small),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        agentSkeletonLine(Modifier.width(96.dp).height(12.dp))
                    }
                    HorizontalDivider(color = AppColors.codeBlockBorderColor())
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                            .padding(Spacing.small),
                        verticalArrangement = Arrangement.spacedBy(Spacing.medium),
                    ) {
                        repeat(10) {
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(Spacing.small),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                agentSkeletonLine(Modifier.size(14.dp))
                                agentSkeletonLine(Modifier.weight(1f).height(10.dp))
                            }
                        }
                    }
                }
            } else {
                Box(
                    modifier = Modifier.weight(1f).fillMaxHeight().padding(top = Spacing.large),
                    contentAlignment = Alignment.TopCenter,
                ) {
                    agentSkeletonLine(Modifier.size(20.dp))
                }
            }
            Box(
                modifier = Modifier
                    .width(4.dp)
                    .fillMaxHeight()
                    .background(MaterialTheme.colorScheme.outlineVariant),
            )
        }
    }
}

@Composable
private fun agentEditorSkeleton() {
    Column(modifier = Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(AGENT_COLUMN_HEADER_HEIGHT)
                .background(AppColors.contentSurfaceColor())
                .padding(horizontal = Spacing.medium),
            horizontalArrangement = Arrangement.spacedBy(Spacing.medium),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            agentSkeletonLine(Modifier.width(84.dp).height(12.dp))
            agentSkeletonLine(Modifier.width(68.dp).height(12.dp))
        }
        HorizontalDivider(color = AppColors.codeBlockBorderColor())
        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .padding(Spacing.large),
            verticalArrangement = Arrangement.spacedBy(Spacing.large),
        ) {
            agentSkeletonLine(Modifier.fillMaxWidth(0.52f).height(14.dp))
            agentSkeletonLine(Modifier.fillMaxWidth(0.78f).height(12.dp))
            agentSkeletonLine(Modifier.fillMaxWidth(0.63f).height(12.dp))
            Spacer(modifier = Modifier.height(Spacing.small))
            agentSkeletonLine(Modifier.fillMaxWidth(0.42f).height(14.dp))
            agentSkeletonLine(Modifier.fillMaxWidth(0.72f).height(12.dp))
        }
    }
}

@Composable
private fun agentRunPanelSkeleton(width: Dp, isExpanded: Boolean) {
    Row(modifier = Modifier.fillMaxHeight()) {
        if (isExpanded) {
            Box(
                modifier = Modifier
                    .width(4.dp)
                    .fillMaxHeight()
                    .background(MaterialTheme.colorScheme.outlineVariant),
            )
        }
        Box(
            modifier = Modifier
                .width(width)
                .fillMaxHeight()
                .background(AppColors.contentSurfaceColor()),
        ) {
            if (isExpanded) {
                Column(modifier = Modifier.fillMaxSize()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(AGENT_COLUMN_HEADER_HEIGHT)
                            .background(AppColors.contentSurfaceColor())
                            .padding(horizontal = Spacing.small),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        agentSkeletonLine(Modifier.width(88.dp).height(12.dp))
                    }
                    HorizontalDivider(color = AppColors.codeBlockBorderColor())
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                            .padding(Spacing.medium),
                        verticalArrangement = Arrangement.spacedBy(Spacing.large),
                    ) {
                        agentSkeletonLine(Modifier.fillMaxWidth(0.72f).height(40.dp))
                        agentSkeletonLine(Modifier.fillMaxWidth(0.58f).height(40.dp))
                        Spacer(modifier = Modifier.weight(1f))
                        agentSkeletonLine(Modifier.fillMaxWidth().height(38.dp))
                    }
                }
            } else {
                Box(
                    modifier = Modifier.fillMaxSize().padding(top = Spacing.large),
                    contentAlignment = Alignment.TopCenter,
                ) {
                    agentSkeletonLine(Modifier.size(20.dp))
                }
            }
        }
    }
}

@Composable
private fun agentSkeletonLine(modifier: Modifier) {
    Box(
        modifier = modifier.background(
            color = AppColors.skeletonPlaceholderColor(),
            shape = RoundedCornerShape(4.dp),
        ),
    )
}

@Composable
private fun agentsPageHeader(
    currentWorkspace: Workspace,
    onSelectWorkspace: (File) -> Unit,
    onNavigateToSkillsSettings: () -> Unit,
    quickRunPanelState: QuickRunPanelState?,
    onShowQuickRuns: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(appShellHeaderHeight())
            .background(AppColors.sidebarHeaderColor())
            .padding(horizontal = Spacing.large),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Spacing.small),
    ) {
        agentWorkspaceSwitcher(
            currentWorkspace = currentWorkspace,
            onSelectWorkspace = onSelectWorkspace,
            modifier = Modifier.weight(1f),
        )
        if (quickRunPanelState != null) {
            quickRunControl(
                state = quickRunPanelState,
                onShowQuickRuns = onShowQuickRuns,
            )
        }
        var isSettingsMenuExpanded by remember { mutableStateOf(false) }
        Box {
            themedTooltip(text = stringResource("settings.title")) {
                IconButton(
                    onClick = { isSettingsMenuExpanded = true },
                    modifier = Modifier.size(36.dp).pointerHoverIcon(PointerIcon.Hand),
                ) {
                    Icon(
                        Icons.Default.Settings,
                        contentDescription = stringResource("settings.title"),
                        tint = AppColors.sidebarHeaderContentColor(),
                    )
                }
            }
            AppComponents.dropdownMenu(
                expanded = isSettingsMenuExpanded,
                onDismissRequest = { isSettingsMenuExpanded = false },
            ) {
                AppComponents.menuItem(
                    text = { Text(stringResource("agents.view.manage")) },
                    onClick = {
                        isSettingsMenuExpanded = false
                        onNavigateToSkillsSettings()
                    },
                    colors = AppColors.menuItemColors(),
                )
            }
        }
    }
}
