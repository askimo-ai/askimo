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
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableIntState
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import io.askimo.core.agent.domain.Workspace
import io.askimo.core.event.EventBus
import io.askimo.core.event.internal.OpenFileInEditorEvent
import io.askimo.core.i18n.LocalizationManager
import io.askimo.core.run.RunService
import io.askimo.core.vcs.WorkspaceVcsStatus
import io.askimo.core.vcs.WorkspaceVcsStatusProvider
import io.askimo.ui.agent.common.state.AgentWorkspaceDocumentSessions
import io.askimo.ui.agent.debug.view.breakpointsDialog
import io.askimo.ui.agent.git.model.gitBranchLogLabel
import io.askimo.ui.agent.git.model.gitShowCommand
import io.askimo.ui.agent.git.state.AgentGitRepoDialogRequest
import io.askimo.ui.agent.git.view.agentGitRepoDialog
import io.askimo.ui.agent.model.AgentMenuState
import io.askimo.ui.agent.navigation.state.CodeNavigationController
import io.askimo.ui.agent.navigation.view.definitionChooserPopup
import io.askimo.ui.agent.quickrun.state.QuickRunPanelState
import io.askimo.ui.agent.quickrun.view.quickRunControl
import io.askimo.ui.agent.run.model.AgentAttachmentContext
import io.askimo.ui.agent.run.state.AgentRunManager
import io.askimo.ui.agent.run.state.AgentRunViewModel
import io.askimo.ui.agent.run.view.agentRunPanel
import io.askimo.ui.agent.search.state.StoredWorkspaceSearchHistory
import io.askimo.ui.agent.search.state.WorkspaceSearchController
import io.askimo.ui.agent.state.EditorGitWriteDocuments
import io.askimo.ui.common.i18n.stringResource
import io.askimo.ui.common.preferences.ApplicationPreferences
import io.askimo.ui.common.theme.AppColors
import io.askimo.ui.common.theme.Spacing
import io.askimo.ui.common.theme.appShellHeaderHeight
import io.askimo.ui.common.ui.focusRequesterAutoFocus
import io.askimo.ui.common.ui.themedTooltip
import io.askimo.ui.common.window.AskimoWindowId
import io.askimo.ui.common.window.LocalAgentWindowLauncher
import io.askimo.ui.common.window.LocalAskimoWindowId
import io.askimo.ui.common.workspace.WorkspaceStateContext
import io.askimo.ui.common.workspace.WorkspaceStateStore
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.filterIsInstance
import java.io.File
import java.nio.file.Path

/** The agent view with [workspace] open: files panel, editor and agent panel, with their dialogs. */
@Composable
internal fun agentWorkspaceContent(workspace: Workspace, context: AgentViewContext, widths: AgentPanelWidths) {
    val hostWindowId = LocalAskimoWindowId.current
    DisposableEffect(workspace.id) {
        AgentRunManager.markOpen(workspace.id)
        onDispose { AgentRunManager.markClosed(workspace.id) }
    }
    val workDir = remember(workspace.path) { File(workspace.path) }
    val isGitStatusEnabled by WorkspaceVcsStatus.enabled.collectAsState()
    val vcs = remember(workDir, isGitStatusEnabled) { WorkspaceVcsStatus.create(workDir.toPath()) }
    DisposableEffect(vcs) {
        onDispose { vcs.close() }
    }
    // Listed again when the Repository dialog opens, so its picker is current.
    val gitRepoRoots = rememberWorkspaceGitRepoRoots(vcs.repository, refreshKey = context.repoDialog.request)
    val runViewModel = remember(workspace.id) {
        AgentRunManager.getOrCreateAgentRunViewModel(workspace, context.skills, context.areSkillsLoaded)
    }
    LaunchedEffect(runViewModel, context.skills, context.areSkillsLoaded) {
        if (context.areSkillsLoaded) runViewModel.updateSkills(context.skills)
    }
    var previousWorkspacePath by remember { mutableStateOf(workspace.path) }
    LaunchedEffect(workspace.path) {
        context.repoDialog.onWorkspaceChanged(workDir.toPath())
        if (previousWorkspacePath != workspace.path) {
            AgentWorkspaceDocumentSessions.removeCleanAtOrBelow(previousWorkspacePath)
            previousWorkspacePath = workspace.path
        }
    }
    val view = rememberAgentWorkspaceViewState(workspace, workDir)
    LaunchedEffect(vcs, view.tabs.paths, view.tabs.activePath) {
        vcs.setOpenFiles(
            paths = view.tabs.paths.map { File(it).toPath() },
            active = view.tabs.activePath?.let { File(it).toPath() },
        )
    }
    val host = remember { AgentEditorHostState() }
    val tabs = remember(workspace.id, workspace.path) {
        AgentWorkspaceTabsController(workspace, workDir, view, host, context.panels, context.scope)
    }
    LaunchedEffect(workspace.id, workDir) {
        EventBus.internalEvents
            .filterIsInstance<OpenFileInEditorEvent>()
            .filter { hostWindowId.owns(it.windowId) }
            .collect { tabs.openLinkedFile(it) }
    }
    val newConversationRequestKey = remember(workspace.id, runViewModel) {
        mutableIntStateOf(runViewModel.lastHandledConversationRequestKey)
    }
    val searchController = remember(workspace.id, workspace.path) {
        WorkspaceSearchController(
            workDir,
            context.scope,
            history = StoredWorkspaceSearchHistory(WorkspaceStateContext(workspace), WorkspaceStateStore.shared),
        )
    }
    DisposableEffect(searchController) {
        onDispose { searchController.dispose() }
    }
    val navigationController = remember(workspace.path) { CodeNavigationController(workDir, context.scope) }
    DisposableEffect(navigationController) {
        onDispose { navigationController.dispose() }
    }
    LaunchedEffect(view.tabs.activePath) {
        tabs.onActiveTabChanged()
    }
    val areBreakpointsReady by remember(context.breakpointStore) {
        context.breakpointStore?.isReady ?: MutableStateFlow(false)
    }.collectAsState()
    val controller = remember(tabs, searchController, navigationController, newConversationRequestKey) {
        AgentViewController(tabs, searchController, navigationController, context.repoDialog, newConversationRequestKey, context.hostActions)
    }
    SideEffect {
        controller.hostActions = context.hostActions
        controller.gitRepoRoots = gitRepoRoots
        controller.quickRunPanelState = context.quickRunPanelState
        controller.areBreakpointsReady = areBreakpointsReady
    }
    publishMenuState(
        AgentMenuState(
            hasWorkspace = true,
            recentWorkspaces = context.recentMenuWorkspaces,
            hasActiveTab = view.tabs.activePath != null,
            hasClosedTab = view.tabs.closedPaths.isNotEmpty(),
            canSwitchTab = view.tabs.recentFirstPaths().size >= 2,
            isEditorFindAvailable = host.isEditorFindAvailable,
            hasEditorSelection = controller.activeSelection != null,
            canFormatDocument = host.isEditorFormatAvailable,
            canToggleMarkdownPreview = host.canToggleMarkdownPreview,
            isFilesPanelVisible = context.panels.isWorkspaceExpanded,
            isAgentPanelVisible = context.panels.isChatPanelExpanded,
            hasGitRepository = gitRepoRoots.isNotEmpty(),
            runTargetLabel = controller.activeCursor?.runTarget?.let { stringResource("menu.run.target", it.displayName) },
            debugTargetLabel = controller.activeCursor?.runTarget
                ?.takeIf { RunService.shared.supportsDebug(it.language) }
                ?.let { stringResource("menu.debug.target", it.displayName) },
            canViewBreakpoints = areBreakpointsReady,
            quickRuns = context.quickRunMenu,
        ),
        context.onMenuStateChange,
    )
    agentWorkspaceEffects(controller, context)
    agentWorkspaceLayout(controller, context, widths, vcs, runViewModel, gitRepoRoots, newConversationRequestKey)
}

/** Runs the requests the window and the debugger send, and keeps the panels and focus in step with them. */
@Composable
private fun agentWorkspaceEffects(controller: AgentViewController, context: AgentViewContext) {
    val view = controller.view
    val tabs = controller.tabs
    val viewModel = context.viewModel
    LaunchedEffect(context.externalNewConversationRequestKey) {
        if (context.consumeExternalNewConversationRequest(context.externalNewConversationRequestKey)) {
            controller.startNewConversation()
        }
    }
    // Restarts with the new id after a switch, so a request for another workspace is opened there.
    val externalOpenRequest = context.externalOpenRequest
    LaunchedEffect(externalOpenRequest, controller.workspace.id) {
        externalOpenRequest?.let { controller.handleExternalOpenRequest(it, context.consumeExternalOpenRequest) }
    }
    // Each stop, and each frame the user picks, shows its line; the revision tells two stops on one line apart.
    val executionPoint by remember(context.debugPanelState) {
        context.debugPanelState?.executionPoint ?: MutableStateFlow(null)
    }.collectAsState()
    LaunchedEffect(executionPoint?.revision) {
        executionPoint?.let(tabs::openExecutionPoint)
    }
    // Any search that shows the Usages panel needs the workspace panel open to be seen.
    LaunchedEffect(controller.navigationController.searchCount) {
        if (controller.navigationController.searchCount > 0) controller.panels.expandWorkspace()
    }
    LaunchedEffect(view.isQuickFileOpenVisible, view.tabSwitcher.isVisible) {
        if (!controller.isFilePickerVisible) controller.host.reclaimFocus()
    }
    agentFooterContent(
        workspaceRoot = controller.workDir,
        activePath = view.tabs.activePath,
        cursor = controller.host.editorCursor,
        onOpenFile = tabs::replaceActiveTab,
        onRevealFile = { tabs.revealActiveFile() },
        onGoToLine = tabs::goToLine,
    )
    val commandRequest = context.externalCommandRequest
    LaunchedEffect(commandRequest) {
        if (commandRequest != null && context.consumeExternalCommandRequest(commandRequest)) {
            controller.runShellCommand(commandRequest.command)
        }
    }
    LaunchedEffect(viewModel.historyRefreshKey) {
        if (viewModel.historyRefreshKey > 0) controller.panels.updateWorkspaceExpanded(true)
    }
    LaunchedEffect(viewModel.pendingHistoryRecord) {
        if (viewModel.pendingHistoryRecord != null) controller.panels.updateChatPanelExpanded(true)
    }
}

@Composable
private fun agentWorkspaceLayout(
    controller: AgentViewController,
    context: AgentViewContext,
    widths: AgentPanelWidths,
    vcs: WorkspaceVcsStatusProvider,
    runViewModel: AgentRunViewModel,
    gitRepoRoots: List<Path>,
    newConversationRequestKey: MutableIntState,
) {
    val host = controller.host
    Box(
        modifier = Modifier
            .fillMaxSize()
            .onPreviewKeyEvent(controller::onPreviewKey)
            // Reclaim focus on any press when nothing inside holds it (e.g. after clicking the file tree),
            // so the agent shortcuts keep working.
            .pointerInput(Unit) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                    host.reclaimFocus()
                }
            }
            .onFocusChanged { host.hasAgentViewFocus = it.hasFocus }
            .focusRequesterAutoFocus(host.focusRequester)
            .focusable(),
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            agentWorkspaceHeader(controller, context)
            HorizontalDivider(color = AppColors.codeBlockBorderColor())
            Row(modifier = Modifier.weight(1f).fillMaxWidth()) {
                agentWorkspaceFilesPanel(controller, context, widths, vcs)
                agentWorkspaceEditorPane(controller, context, vcs, runViewModel, Modifier.weight(1f).fillMaxHeight())
                agentWorkspaceRunPanel(controller, context, widths, runViewModel, newConversationRequestKey)
            }
        }
        agentWorkspaceOverlays(controller, context, vcs, runViewModel, gitRepoRoots)
    }
}

@Composable
private fun agentWorkspaceHeader(controller: AgentViewController, context: AgentViewContext) {
    val hostWindowId = LocalAskimoWindowId.current
    val windowLauncher = LocalAgentWindowLauncher.current
    val workspace = controller.workspace
    agentsPageHeader(
        currentWorkspace = workspace,
        onSelectWorkspace = context.viewModel::selectWorkspace,
        showAllWorkspacesRequestKey = controller.host.showAllWorkspacesRequestKey,
        onWorkspacesChanged = context.onWorkspacesChanged,
        quickRunPanelState = context.quickRunPanelState,
        onShowQuickRuns = context.onShowQuickRuns,
        // Only the main window's inline host moves its workspace out; Agent windows keep theirs.
        onOpenInNewWindow = windowLauncher
            ?.takeIf { hostWindowId == AskimoWindowId.Main }
            ?.let { launcher ->
                {
                    launcher.openInNewWindow(workspace)
                    context.viewModel.clearWorkspace()
                }
            },
    )
}

@Composable
private fun agentWorkspaceFilesPanel(
    controller: AgentViewController,
    context: AgentViewContext,
    widths: AgentPanelWidths,
    vcs: WorkspaceVcsStatusProvider,
) {
    val tabs = controller.tabs
    val panels = controller.panels
    val workDir = controller.workDir
    val repoDialog = controller.repoDialog
    agenticWorkspacePanel(
        workDir = workDir,
        vcs = vcs,
        workDirRefreshKey = context.viewModel.historyRefreshKey,
        panelWidth = widths.workspace,
        isExpanded = panels.isWorkspaceExpanded,
        activePath = controller.view.tabs.activePath,
        revealOpenFileRequestKey = controller.view.revealOpenFileRequestKey,
        onRevealOpenFile = { tabs.revealActiveFile() },
        onExpandedChange = panels::updateWorkspaceExpanded,
        onPanelWidthChange = { delta -> panels.resizeWorkspace(delta, widths.maxWorkspaceDrag) },
        onPanelWidthChangeEnd = panels::saveWorkspaceWidth,
        onOpenFile = tabs::open,
        onOpenTerminal = context.onOpenTerminal,
        onQuickOpenFile = { controller.view.isQuickFileOpenVisible = true },
        onFileRenamed = tabs::renameFile,
        onFileDeleted = tabs::deleteFile,
        searchController = controller.searchController,
        onOpenSearchMatch = tabs::openSearchMatch,
        onFindInFolder = controller::findInFolder,
        navigationController = controller.navigationController,
        onOpenUsage = tabs::openUsage,
        onOpenGitRepository = { request -> repoDialog.open(request, workDir.toPath()) },
        onShowGitBranchLog = { repoRoot ->
            repoDialog.showBranchLog(
                repoRoot = repoRoot,
                workspaceRoot = workDir.toPath(),
                repository = vcs.repository,
                savedBase = ApplicationPreferences.getGitBaseRef(repoRoot),
                scope = context.scope,
            ) { command, summary ->
                val title = LocalizationManager.getString("agents.workspace.gitRepo.terminal.branchLog", gitBranchLogLabel(summary))
                context.onRunInTerminal(repoRoot.toFile(), command, title)
            }
        },
        onRunTarget = context.quickRunPanelState?.let { quickRuns -> { file -> quickRuns.requestRunTarget(file, null) } },
        onDebugTarget = context.quickRunPanelState?.let { quickRuns -> { file -> quickRuns.requestDebugTarget(file, null) } },
    )
}

@Composable
private fun agentWorkspaceEditorPane(
    controller: AgentViewController,
    context: AgentViewContext,
    vcs: WorkspaceVcsStatusProvider,
    runViewModel: AgentRunViewModel,
    modifier: Modifier,
) {
    val tabs = controller.tabs
    val view = controller.view
    val host = controller.host
    val navigationController = controller.navigationController
    Box(modifier = modifier) {
        agentWorkspaceEditor(
            workDir = controller.workDir,
            vcs = vcs,
            tabs = view.tabs,
            onSelectTab = { tabs.update(view.tabs.select(it)) },
            onCloseTab = { tabs.update(view.tabs.close(it)) },
            onCloseOthers = { tabs.update(view.tabs.closeOthers(it)) },
            onCloseToLeft = { tabs.update(view.tabs.closeToLeft(it)) },
            onCloseToRight = { tabs.update(view.tabs.closeToRight(it)) },
            onCloseAll = { tabs.update(view.tabs.closeAll()) },
            onCursorChange = { host.editorCursor = it },
            revealRequest = view.editorRevealRequest,
            onRevealHandled = controller::onRevealHandled,
            changesRequest = view.editorChangesRequest,
            onChangesRequestHandled = tabs::onChangesRequestHandled,
            onAddSelectionToAgent = controller::addSelectionToAgent,
            onAddFileToAgent = controller::addFileToAgent,
            onAddPatchToAgent = controller::addPatchToAgent,
            canAddPatchToAgent = controller::canAddPatchToAgent,
            canAddFileToAgent = controller.canAddActiveFileToAgent,
            onOpenTerminal = context.onOpenTerminal,
            onRunInTerminal = context.onRunInTerminal,
            searchCommand = view.editorSearchCommand,
            onSearchCommandHandled = controller::onSearchCommandHandled,
            onFindAvailabilityChange = { host.isEditorFindAvailable = it },
            markdownPreviewToggleRequest = host.markdownPreviewToggleRequest,
            onMarkdownPreviewToggleHandled = controller::onMarkdownPreviewToggleHandled,
            onMarkdownPreviewAvailabilityChange = { host.canToggleMarkdownPreview = it },
            navigationCommand = view.editorNavigationCommand,
            onNavigationCommandHandled = controller::onNavigationCommandHandled,
            formatRequest = host.editorFormatRequest,
            onFormatRequestHandled = controller::onFormatRequestHandled,
            onFormatAvailabilityChange = { host.isEditorFormatAvailable = it },
            onNavigate = controller::onEditorNavigate,
            onPreviewDefinition = navigationController::previewDefinition,
            onRunTarget = context.quickRunPanelState?.let { quickRuns -> quickRuns::requestRunTarget },
            onDebugTarget = context.quickRunPanelState?.let { quickRuns -> quickRuns::requestDebugTarget },
            breakpointStore = context.breakpointStore,
            executionPoint = context.debugPanelState?.executionPoint,
            agentChanges = runViewModel.changeReview,
            onShowAgentChangeDiff = { path -> view.agentChangeDiffPath = path },
        )
        navigationController.chooser?.let { chooser ->
            definitionChooserPopup(
                chooser = chooser,
                root = navigationController.root,
                onSelect = { location ->
                    navigationController.dismissChooser()
                    tabs.openLocation(location)
                },
                onDismiss = navigationController::dismissChooser,
            )
        }
    }
}

@Composable
private fun agentWorkspaceRunPanel(
    controller: AgentViewController,
    context: AgentViewContext,
    widths: AgentPanelWidths,
    runViewModel: AgentRunViewModel,
    newConversationRequestKey: MutableIntState,
) {
    val view = controller.view
    val host = controller.host
    val panels = controller.panels
    val viewModel = context.viewModel
    agentRunPanel(
        isExpanded = panels.isChatPanelExpanded,
        isChatMaximized = panels.isChatMaximized,
        panelWidth = widths.chat,
        skills = context.skills,
        skillsLoaded = context.areSkillsLoaded,
        workspace = controller.workspace,
        viewModel = runViewModel,
        preloadRecord = viewModel.pendingHistoryRecord,
        onPreloadConsumed = { viewModel.consumePendingHistoryRecord() },
        runHistory = viewModel.runHistory,
        onSelectHistoryRecord = { record ->
            panels.updateChatPanelExpanded(true)
            viewModel.selectHistoryRecord(record)
        },
        onDeleteHistoryRecord = { viewModel.deleteHistoryRecord(it) },
        onTogglePinHistoryRecord = { viewModel.togglePinHistoryRecord(it) },
        onRefreshHistory = { viewModel.refreshHistory() },
        newConversationRequestKey = newConversationRequestKey.intValue,
        onNewConversation = { newConversationRequestKey.intValue++ },
        attachmentContext = AgentAttachmentContext(
            attachments = view.attachments,
            openFilePaths = view.tabs.recentFirstPaths(),
            activeFilePath = view.tabs.activePath,
            isActiveFileSelected = controller.isActiveFileSelected,
            activeSelection = host.editorCursor?.selection,
            focusInputRequestKey = host.focusAgentInputRequestKey,
            onAttachmentsChange = { view.attachments = it },
            onActiveFileToggle = controller::toggleActiveFileSelection,
            onResetActiveFileSelection = { view.excludedActiveFilePath = null },
            searchRequestKey = view.attachmentSearchRequestKey,
            onSearchFiles = controller::searchAttachmentFiles,
            onRequestInputFocus = { host.focusAgentInputRequestKey++ },
        ),
        onExpandedChange = panels::updateChatPanelExpanded,
        onToggleChatMaximized = panels::toggleChatMaximized,
        onPanelWidthChange = { delta -> panels.resizeChat(delta, widths.maxChatDrag) },
        onPanelWidthChangeEnd = panels::saveChatWidth,
        onNavigateToSkillsSettings = context.onNavigateToSkillsSettings,
        onShowAgentChangeDiff = { path -> view.agentChangeDiffPath = path },
    )
}

/** The Ctrl+Tab switcher, Go to File, the breakpoints list and the Repository dialog, over the view. */
@Composable
private fun BoxScope.agentWorkspaceOverlays(
    controller: AgentViewController,
    context: AgentViewContext,
    vcs: WorkspaceVcsStatusProvider,
    runViewModel: AgentRunViewModel,
    gitRepoRoots: List<Path>,
) {
    val view = controller.view
    val tabs = controller.tabs
    val workDir = controller.workDir
    val breakpointStore = context.breakpointStore
    if (view.tabSwitcher.isVisible) {
        agentTabSwitcher(
            paths = view.tabSwitcher.paths,
            selectedPath = view.tabSwitcher.selectedPath,
            workDir = workDir,
            onSelect = { path ->
                tabs.dismissTabSwitcher()
                tabs.selectTab(path)
            },
            modifier = Modifier.align(Alignment.Center),
        )
    }
    if (view.isQuickFileOpenVisible) {
        agentQuickFileOpenDialog(
            workDir = workDir,
            recentPaths = view.tabs.recentFirstPaths(),
            onDismiss = { view.isQuickFileOpenVisible = false },
            onOpenFile = { file ->
                view.isQuickFileOpenVisible = false
                tabs.open(file)
            },
            modifier = Modifier.align(Alignment.Center),
        )
    }
    if (view.isBreakpointsDialogVisible && breakpointStore != null) {
        breakpointsDialog(
            store = breakpointStore,
            workspaceRoot = workDir.toPath(),
            onOpen = { breakpoint ->
                view.isBreakpointsDialogVisible = false
                tabs.openBreakpoint(breakpoint)
            },
            onDismiss = { view.isBreakpointsDialogVisible = false },
        )
    }
    controller.repoDialog.visibleRequest(workDir.toPath())?.let { request ->
        agentWorkspaceGitRepoDialog(request, controller, context, vcs, runViewModel, gitRepoRoots)
    }
    view.agentChangeDiffPath?.let { path ->
        agentChangeDiffDialog(review = runViewModel.changeReview, path = path, onDismiss = { view.agentChangeDiffPath = null })
    }
}

@Composable
private fun agentWorkspaceGitRepoDialog(
    request: AgentGitRepoDialogRequest,
    controller: AgentViewController,
    context: AgentViewContext,
    vcs: WorkspaceVcsStatusProvider,
    runViewModel: AgentRunViewModel,
    gitRepoRoots: List<Path>,
) {
    val windowId = LocalAskimoWindowId.current.value
    val repoDialog = controller.repoDialog
    val workspaceRoot = controller.workDir.toPath()
    agentGitRepoDialog(
        request = request,
        workspaceRoot = workspaceRoot,
        vcs = vcs,
        repoRoots = gitRepoRoots,
        onSelectRepo = { picked -> repoDialog.open(picked, workspaceRoot) },
        documents = EditorGitWriteDocuments,
        isAgentRunning = runViewModel.isRunning,
        onOpenTerminal = { repoRoot ->
            repoDialog.close()
            context.onOpenTerminal(repoRoot.toFile())
        },
        onOpenCommitInTerminal = { repoRoot, commit ->
            repoDialog.close()
            context.onRunInTerminal(
                repoRoot.toFile(),
                gitShowCommand(commit.id),
                LocalizationManager.getString("agents.workspace.gitRepo.terminal.commit", commit.id.take(8)),
            )
        },
        onRunInTerminal = { repoRoot, command, title ->
            repoDialog.close()
            context.onRunInTerminal(repoRoot.toFile(), command, title)
        },
        onOpenFile = { path, line ->
            repoDialog.close()
            EventBus.post(OpenFileInEditorEvent(path.toString(), line, windowId = windowId))
        },
        onAddToAgent = { patch -> controller.addPatchToAgent(patch).also { isAdded -> if (isAdded) repoDialog.close() } },
        onDismiss = repoDialog::close,
        // Open documents were saved and re-checked; tabs whose files the write removed close.
        onWorkingTreeChanged = controller.tabs::closeMissingFiles,
    )
}

@Composable
private fun agentsPageHeader(
    currentWorkspace: Workspace,
    onSelectWorkspace: (File) -> Unit,
    showAllWorkspacesRequestKey: Int,
    onWorkspacesChanged: () -> Unit,
    quickRunPanelState: QuickRunPanelState?,
    onShowQuickRuns: () -> Unit,
    onOpenInNewWindow: (() -> Unit)?,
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
            showAllRequestKey = showAllWorkspacesRequestKey,
            onWorkspacesChanged = onWorkspacesChanged,
        )
        if (quickRunPanelState != null) {
            quickRunControl(
                state = quickRunPanelState,
                onShowQuickRuns = onShowQuickRuns,
            )
        }
        if (onOpenInNewWindow != null) {
            val label = stringResource("agents.view.new.window")
            themedTooltip(text = label) {
                IconButton(
                    onClick = onOpenInNewWindow,
                    modifier = Modifier.size(36.dp).pointerHoverIcon(PointerIcon.Hand),
                ) {
                    Icon(
                        Icons.AutoMirrored.Filled.OpenInNew,
                        contentDescription = label,
                        tint = AppColors.sidebarHeaderContentColor(),
                    )
                }
            }
        }
    }
}
