/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.view

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.InsertDriveFile
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.SaveableStateHolder
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.unit.dp
import io.askimo.core.agent.domain.AgentAttachment
import io.askimo.core.language.CodeLanguage
import io.askimo.core.vcs.NoOpWorkspaceVcsStatusProvider
import io.askimo.core.vcs.VcsFileStatus
import io.askimo.core.vcs.VcsRepoInfo
import io.askimo.core.vcs.VcsStatusSnapshot
import io.askimo.core.vcs.WorkspaceVcsStatusProvider
import io.askimo.ui.agent.common.model.AgentEditorRevealRequest
import io.askimo.ui.agent.common.state.AgentWorkspaceDocumentSessions
import io.askimo.ui.agent.debug.model.ExecutionPoint
import io.askimo.ui.agent.debug.state.BreakpointStore
import io.askimo.ui.agent.git.model.AgentEditorChangesRequest
import io.askimo.ui.agent.git.model.agentGitChangesOutcome
import io.askimo.ui.agent.git.state.AgentGitDialogRequest
import io.askimo.ui.agent.git.state.agentEditorChangesRequestEffect
import io.askimo.ui.agent.git.state.rememberGitBlame
import io.askimo.ui.agent.git.state.rememberGitFileDiff
import io.askimo.ui.agent.git.view.agentGitDialog
import io.askimo.ui.agent.git.view.agentGitRevertConfirmationDialog
import io.askimo.ui.agent.model.AgentEditorCursor
import io.askimo.ui.agent.model.AgentEditorSearchCommand
import io.askimo.ui.agent.model.AgentWorkspaceTabs
import io.askimo.ui.agent.model.agentEditorDisplayPath
import io.askimo.ui.agent.navigation.model.AgentEditorNavigationAction
import io.askimo.ui.agent.navigation.model.AgentEditorNavigationCommand
import io.askimo.ui.agent.navigation.model.AgentEditorNavigationTarget
import io.askimo.ui.agent.navigation.model.DefinitionPreview
import io.askimo.ui.agent.run.model.AgentEditorSelection
import io.askimo.ui.agent.run.model.AgentInlineDiff
import io.askimo.ui.agent.run.state.AgentChangeReview
import io.askimo.ui.common.i18n.stringResource
import io.askimo.ui.common.keymap.KeyMapManager
import io.askimo.ui.common.keymap.KeyMapManager.AppShortcut
import io.askimo.ui.common.theme.AppColors
import io.askimo.ui.common.theme.AppTextStyles
import io.askimo.ui.common.theme.Spacing
import kotlinx.coroutines.flow.StateFlow
import java.io.File

@Composable
internal fun agentWorkspaceEditor(
    workDir: File,
    vcs: WorkspaceVcsStatusProvider,
    tabs: AgentWorkspaceTabs,
    onSelectTab: (String) -> Unit,
    onCloseTab: (String) -> Unit,
    onCloseOthers: (String) -> Unit,
    onCloseToLeft: (String) -> Unit,
    onCloseToRight: (String) -> Unit,
    onCloseAll: () -> Unit,
    onCursorChange: (AgentEditorCursor?) -> Unit = {},
    revealRequest: AgentEditorRevealRequest? = null,
    onRevealHandled: (Long, Boolean) -> Unit = { _, _ -> },
    changesRequest: AgentEditorChangesRequest? = null,
    onChangesRequestHandled: (Long) -> Unit = {},
    onAddSelectionToAgent: ((AgentEditorSelection) -> Unit)? = null,
    onAddFileToAgent: ((File) -> Unit)? = null,
    onAddPatchToAgent: ((AgentAttachment) -> Boolean)? = null,
    canAddPatchToAgent: (String) -> Boolean = { true },
    canAddFileToAgent: Boolean = true,
    onOpenTerminal: ((File) -> Unit)? = null,
    onRunInTerminal: (directory: File, command: String, title: String) -> Unit = { _, _, _ -> },
    searchCommand: AgentEditorSearchCommand? = null,
    onSearchCommandHandled: (Long) -> Unit = {},
    onFindAvailabilityChange: (Boolean) -> Unit = {},
    markdownPreviewToggleRequest: Long? = null,
    onMarkdownPreviewToggleHandled: (Long) -> Unit = {},
    onMarkdownPreviewAvailabilityChange: (Boolean) -> Unit = {},
    navigationCommand: AgentEditorNavigationCommand? = null,
    onNavigationCommandHandled: (Long) -> Unit = {},
    formatRequest: Long? = null,
    onFormatRequestHandled: (Long) -> Unit = {},
    onFormatAvailabilityChange: (Boolean) -> Unit = {},
    onNavigate: ((AgentEditorNavigationAction, AgentEditorNavigationTarget) -> Unit)? = null,
    onPreviewDefinition: (suspend (AgentEditorNavigationTarget) -> DefinitionPreview)? = null,
    onRunTarget: ((File, Int?) -> Unit)? = null,
    onDebugTarget: ((File, Int?) -> Unit)? = null,
    breakpointStore: BreakpointStore? = null,
    executionPoint: StateFlow<ExecutionPoint?>? = null,
    agentChanges: AgentChangeReview? = null,
    onShowAgentChangeDiff: (String) -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val vcsSnapshot by vcs.snapshot.collectAsState()
    val stateHolder = rememberSaveableStateHolder()
    val listState = rememberLazyListState()
    val state = rememberAgentWorkspaceEditorState(stateHolder, tabs.paths)
    val activePath = tabs.activePath
    val activeEditor = activePath?.let { remember(it) { AgentDocumentEditorRegistry.forFile(File(it)) } }
    val activeEditorMode = activePath?.let { path -> activeEditor?.let { state.modeOf(path, it) } }
    val effectiveRevealRequest = state.revealRequest(revealRequest)
    agentEditorCommandEffects(
        state = state,
        activePath = activePath,
        activeEditorMode = activeEditorMode,
        searchCommand = searchCommand,
        onSearchCommandHandled = onSearchCommandHandled,
        navigationCommand = navigationCommand,
        onNavigationCommandHandled = onNavigationCommandHandled,
        formatRequest = formatRequest,
        onFormatRequestHandled = onFormatRequestHandled,
        onFindAvailabilityChange = onFindAvailabilityChange,
        onFormatAvailabilityChange = onFormatAvailabilityChange,
    )
    agentEditorModeEffects(
        state = state,
        tabPaths = tabs.paths,
        activePath = activePath,
        activeEditor = activeEditor,
        activeEditorMode = activeEditorMode,
        revealRequest = effectiveRevealRequest,
        markdownPreviewToggleRequest = markdownPreviewToggleRequest,
        onMarkdownPreviewToggleHandled = onMarkdownPreviewToggleHandled,
        onMarkdownPreviewAvailabilityChange = onMarkdownPreviewAvailabilityChange,
        onCursorChange = onCursorChange,
    )
    val tabActions = AgentEditorTabActions(
        state = state,
        tabs = tabs,
        onSelectTab = onSelectTab,
        onCloseTab = onCloseTab,
        onCloseOthers = onCloseOthers,
        onCloseToLeft = onCloseToLeft,
        onCloseToRight = onCloseToRight,
        onCloseAll = onCloseAll,
    )

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(AppColors.contentSurfaceColor())
            .onPreviewKeyEvent { event ->
                event.type == KeyEventType.KeyDown &&
                    KeyMapManager.handleKeyEvent(event) == AppShortcut.TOGGLE_MARKDOWN_PREVIEW &&
                    state.toggleMode(activePath, activeEditor)
            },
    ) {
        if (tabs.paths.isNotEmpty()) {
            agentEditorTabStrip(
                workDir = workDir,
                tabs = tabs,
                vcsSnapshot = vcsSnapshot,
                listState = listState,
                state = state,
                actions = tabActions,
                activeEditor = activeEditor,
                activeEditorMode = activeEditorMode,
            )
        }

        if (activePath == null) {
            agentEditorEmptyState(
                onFindAvailabilityChange = onFindAvailabilityChange,
                onFormatAvailabilityChange = onFormatAvailabilityChange,
            )
        } else {
            val editor = activeEditor ?: error("No document editor registered for ${File(activePath).extension}")
            agentActiveDocument(
                document = AgentActiveDocument(
                    path = activePath,
                    displayPath = agentEditorDisplayPath(File(activePath), workDir),
                    editor = editor,
                    mode = state.modeOf(activePath, editor),
                ),
                vcs = vcs,
                vcsSnapshot = vcsSnapshot,
                state = state,
                stateHolder = stateHolder,
                hooks = AgentActiveDocumentHooks(
                    onCursorChange = onCursorChange,
                    revealRequest = effectiveRevealRequest,
                    onRevealHandled = onRevealHandled,
                    changesRequest = changesRequest,
                    onChangesRequestHandled = onChangesRequestHandled,
                    onAddSelectionToAgent = onAddSelectionToAgent,
                    onAddFileToAgent = onAddFileToAgent,
                    onAddPatchToAgent = onAddPatchToAgent,
                    canAddPatchToAgent = canAddPatchToAgent,
                    canAddFileToAgent = canAddFileToAgent,
                    onOpenTerminal = onOpenTerminal,
                    navigationCommand = navigationCommand,
                    onNavigationCommandHandled = onNavigationCommandHandled,
                    formatRequest = formatRequest,
                    onFormatRequestHandled = onFormatRequestHandled,
                    onNavigate = onNavigate,
                    onPreviewDefinition = onPreviewDefinition,
                    onRunTarget = onRunTarget,
                    onDebugTarget = onDebugTarget,
                    breakpointStore = breakpointStore,
                    executionPoint = executionPoint,
                    agentChanges = agentChanges,
                    onShowAgentChangeDiff = onShowAgentChangeDiff,
                ),
                onFindAvailabilityChange = onFindAvailabilityChange,
                onFormatAvailabilityChange = onFormatAvailabilityChange,
            )
        }
        state.gitDialog.visibleRequest(activePath)?.let { dialog ->
            agentEditorGitDialog(
                dialog = dialog,
                vcs = vcs,
                vcsSnapshot = vcsSnapshot,
                state = state,
                canAddPatchToAgent = canAddPatchToAgent,
                onAddPatchToAgent = onAddPatchToAgent,
                onRunInTerminal = onRunInTerminal,
            )
        }
        state.pendingRevert?.let { request -> agentEditorRevertDialog(request, state) }
    }
}

/**
 * Hands the caller's find, navigation and format commands to the active editor, dropping those it cannot take, and
 * clears the caller's Find and Format availability when the editor leaves.
 */
@Composable
private fun agentEditorCommandEffects(
    state: AgentWorkspaceEditorState,
    activePath: String?,
    activeEditorMode: AgentDocumentEditorMode?,
    searchCommand: AgentEditorSearchCommand?,
    onSearchCommandHandled: (Long) -> Unit,
    navigationCommand: AgentEditorNavigationCommand?,
    onNavigationCommandHandled: (Long) -> Unit,
    formatRequest: Long?,
    onFormatRequestHandled: (Long) -> Unit,
    onFindAvailabilityChange: (Boolean) -> Unit,
    onFormatAvailabilityChange: (Boolean) -> Unit,
) {
    LaunchedEffect(activePath) { state.onActivePathChanged(activePath) }
    LaunchedEffect(searchCommand?.id) {
        if (searchCommand != null) {
            onSearchCommandHandled(searchCommand.id)
            activePath?.let { state.requestSearch(it, searchCommand.request) }
        }
    }
    // Code navigation needs the caret, which only the text editor has; elsewhere the command is dropped.
    LaunchedEffect(navigationCommand?.id, activeEditorMode) {
        if (navigationCommand != null && activeEditorMode != AgentDocumentEditorMode.EDIT) {
            onNavigationCommandHandled(navigationCommand.id)
        }
    }
    // Formatting also needs the text editor; elsewhere the request is dropped.
    LaunchedEffect(formatRequest, activeEditorMode) {
        if (formatRequest != null && activeEditorMode != AgentDocumentEditorMode.EDIT) {
            onFormatRequestHandled(formatRequest)
        }
    }
    val currentOnFindAvailabilityChange by rememberUpdatedState(onFindAvailabilityChange)
    val currentOnFormatAvailabilityChange by rememberUpdatedState(onFormatAvailabilityChange)
    DisposableEffect(Unit) {
        onDispose {
            currentOnFindAvailabilityChange(false)
            currentOnFormatAvailabilityChange(false)
        }
    }
}

/**
 * Keeps the editor modes in step: reports whether the active editor can toggle Markdown preview and toggles it on
 * request, clears the cursor outside the text editor, switches to the text editor for a line to reveal, and forgets
 * closed tabs.
 */
@Composable
private fun agentEditorModeEffects(
    state: AgentWorkspaceEditorState,
    tabPaths: List<String>,
    activePath: String?,
    activeEditor: AgentDocumentEditor?,
    activeEditorMode: AgentDocumentEditorMode?,
    revealRequest: AgentEditorRevealRequest?,
    markdownPreviewToggleRequest: Long?,
    onMarkdownPreviewToggleHandled: (Long) -> Unit,
    onMarkdownPreviewAvailabilityChange: (Boolean) -> Unit,
    onCursorChange: (AgentEditorCursor?) -> Unit,
) {
    val canToggleEditorMode = activeEditor != null && activeEditor.modes.size > 1
    val currentOnMarkdownPreviewAvailabilityChange by rememberUpdatedState(onMarkdownPreviewAvailabilityChange)
    LaunchedEffect(canToggleEditorMode) { currentOnMarkdownPreviewAvailabilityChange(canToggleEditorMode) }
    DisposableEffect(Unit) {
        onDispose { currentOnMarkdownPreviewAvailabilityChange(false) }
    }
    LaunchedEffect(markdownPreviewToggleRequest) {
        if (markdownPreviewToggleRequest != null) {
            onMarkdownPreviewToggleHandled(markdownPreviewToggleRequest)
            state.toggleMode(activePath, activeEditor)
        }
    }
    LaunchedEffect(activePath, activeEditorMode) {
        if (activeEditorMode != AgentDocumentEditorMode.EDIT) onCursorChange(null)
    }
    // A search result can only be selected in the text editor, so a Markdown preview switches to Edit.
    val pendingRevealPath = revealRequest?.run { path.takeIf { it == activePath } }
    LaunchedEffect(revealRequest?.id, pendingRevealPath) {
        pendingRevealPath?.let { state.showTextEditorFor(it, activeEditor) }
    }
    LaunchedEffect(tabPaths) { state.forgetClosedTabs(tabPaths) }
}

@Composable
private fun agentEditorEmptyState(
    onFindAvailabilityChange: (Boolean) -> Unit,
    onFormatAvailabilityChange: (Boolean) -> Unit,
) {
    val currentOnFindAvailabilityChange by rememberUpdatedState(onFindAvailabilityChange)
    val currentOnFormatAvailabilityChange by rememberUpdatedState(onFormatAvailabilityChange)
    LaunchedEffect(Unit) {
        currentOnFindAvailabilityChange(false)
        currentOnFormatAvailabilityChange(false)
    }
    Box(
        modifier = Modifier.fillMaxSize(),
        contentAlignment = Alignment.Center,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(
                Icons.AutoMirrored.Filled.InsertDriveFile,
                contentDescription = null,
                modifier = Modifier.size(32.dp),
                tint = AppColors.tertiaryIconColor(),
            )
            Spacer(Modifier.size(Spacing.small))
            Text(
                text = stringResource("agents.editor.empty"),
                style = AppTextStyles.caption,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/** The active tab: its file, the path shown for it, its editor and the mode that editor shows. */
private class AgentActiveDocument(
    val path: String,
    val displayPath: String,
    val editor: AgentDocumentEditor,
    val mode: AgentDocumentEditorMode,
) {
    val file = File(path)
}

/** What the caller passes through to the active document's editor. */
private class AgentActiveDocumentHooks(
    val onCursorChange: (AgentEditorCursor?) -> Unit,
    val revealRequest: AgentEditorRevealRequest?,
    val onRevealHandled: (Long, Boolean) -> Unit,
    val changesRequest: AgentEditorChangesRequest?,
    val onChangesRequestHandled: (Long) -> Unit,
    val onAddSelectionToAgent: ((AgentEditorSelection) -> Unit)?,
    val onAddFileToAgent: ((File) -> Unit)?,
    val onAddPatchToAgent: ((AgentAttachment) -> Boolean)?,
    val canAddPatchToAgent: (String) -> Boolean,
    val canAddFileToAgent: Boolean,
    val onOpenTerminal: ((File) -> Unit)?,
    val navigationCommand: AgentEditorNavigationCommand?,
    val onNavigationCommandHandled: (Long) -> Unit,
    val formatRequest: Long?,
    val onFormatRequestHandled: (Long) -> Unit,
    val onNavigate: ((AgentEditorNavigationAction, AgentEditorNavigationTarget) -> Unit)?,
    val onPreviewDefinition: (suspend (AgentEditorNavigationTarget) -> DefinitionPreview)?,
    val onRunTarget: ((File, Int?) -> Unit)?,
    val onDebugTarget: ((File, Int?) -> Unit)?,
    val breakpointStore: BreakpointStore?,
    val executionPoint: StateFlow<ExecutionPoint?>?,
    val agentChanges: AgentChangeReview?,
    val onShowAgentChangeDiff: (String) -> Unit,
)

/**
 * The active tab's editor, with its Git diff, blame and actions. Reports whether Find and Format are available: a file
 * too large to edit opens in a read-only preview without them.
 */
@Composable
private fun agentActiveDocument(
    document: AgentActiveDocument,
    vcs: WorkspaceVcsStatusProvider,
    vcsSnapshot: VcsStatusSnapshot,
    state: AgentWorkspaceEditorState,
    stateHolder: SaveableStateHolder,
    hooks: AgentActiveDocumentHooks,
    onFindAvailabilityChange: (Boolean) -> Unit,
    onFormatAvailabilityChange: (Boolean) -> Unit,
) {
    val path = document.path
    val currentOnFindAvailabilityChange by rememberUpdatedState(onFindAvailabilityChange)
    val currentOnFormatAvailabilityChange by rememberUpdatedState(onFormatAvailabilityChange)
    val isFormattable = remember(path) { CodeLanguage.fromFileName(document.file.name)?.isFormattable == true }
    val documentSession = remember(path) { AgentWorkspaceDocumentSessions.get(path) }
    val activeDocument by documentSession.state.collectAsState()
    val canFind = activeDocument.isLoaded && activeDocument.isEditable && activeDocument.loadError == null
    LaunchedEffect(canFind) { currentOnFindAvailabilityChange(canFind) }
    val canFormat = canFind && document.mode == AgentDocumentEditorMode.EDIT && isFormattable
    LaunchedEffect(canFormat) { currentOnFormatAvailabilityChange(canFormat) }
    val isSaved = activeDocument.isLoaded && !activeDocument.isDirty && !activeDocument.isSaving
    LaunchedEffect(vcs, path, activeDocument.text, activeDocument.isLoaded, activeDocument.isDirty, activeDocument.isSaving) {
        if (isSaved) vcs.markStale(listOf(document.file.toPath()))
    }
    val gitDiff = rememberGitFileDiff(
        vcs = vcs,
        snapshot = vcsSnapshot,
        path = path,
        displayPath = document.displayPath,
        text = activeDocument.text,
        isDirty = activeDocument.isDirty || activeDocument.isSaving,
    )
    val agentDiff = hooks.agentChanges?.let { review ->
        rememberAgentInlineDiff(review, document.file, activeDocument.text, activeDocument.isLoaded)
    }
    val agentHunks = (agentDiff as? AgentInlineDiff.Ready)?.hunks
    val agentHunkActions = hooks.agentChanges?.let { review ->
        agentHunks?.let { hunks -> rememberAgentHunkActions(review, document.file, hunks, activeDocument.text, isSaved) }
    }
    LaunchedEffect(path, agentHunks?.isNotEmpty()) {
        val first = agentHunks?.firstOrNull()
        if (first != null && hooks.revealRequest?.path != path) state.revealFirstAgentChangeOnce(path, first.change.startLine + 1)
    }
    val git = AgentEditorGitActions(
        path = path,
        displayPath = document.displayPath,
        session = documentSession,
        gitDiff = gitDiff,
        historyRepoRoot = gitHistoryRepo(document.file, vcs, vcsSnapshot)?.root,
        state = state,
    )
    hooks.changesRequest?.takeIf { it.path == path }?.let { request ->
        agentEditorChangesRequestEffect(
            request = request,
            outcome = agentGitChangesOutcome(gitDiff, activeDocument.isLoaded, activeDocument.text),
            onOpen = git::openChanges,
            onHandled = hooks.onChangesRequestHandled,
        )
    }
    val isGitBlameEnabled = state.isGitBlameEnabled(path)
    val gitBlame = rememberGitBlame(
        vcs = vcs,
        snapshot = vcsSnapshot,
        path = path,
        contents = activeDocument.text,
        enabled = isGitBlameEnabled,
    )
    val context = AgentDocumentEditorContext(
        path = path,
        displayName = document.displayPath,
        session = documentSession,
        mode = document.mode,
        searchRequest = state.searchRequestFor(path),
        onSearchRequestHandled = state::onSearchRequestHandled,
        onCursorChange = hooks.onCursorChange,
        onAddSelectionToAgent = hooks.onAddSelectionToAgent,
        onAddFileToAgent = hooks.onAddFileToAgent?.let { addFile -> { addFile(document.file) } },
        canAddFileToAgent = hooks.canAddFileToAgent,
        onOpenTerminal = hooks.onOpenTerminal?.let { openTerminal -> { document.file.parentFile?.let(openTerminal) } },
        lineChanges = agentHunks?.map { it.change } ?: gitDiff.lineChanges,
        shouldHighlightLineChanges = agentHunks != null,
        agentHunkActions = agentHunkActions,
        isGitBlameEnabled = isGitBlameEnabled,
        gitBlame = gitBlame,
        onToggleGitBlame = { state.toggleGitBlame(path) }.takeUnless { vcs === NoOpWorkspaceVcsStatusProvider },
        onOpenGitCommit = git::openCommit,
        onShowGitHistory = git.showHistory,
        onCompareWithHead = git.compareWithHead,
        onRevertToHead = git.revertToHead,
        onAddDiffToAgent = git.addDiffToAgent(hooks.onAddPatchToAgent),
        canAddDiffToAgent = hooks.canAddPatchToAgent(document.displayPath),
        revealRequest = hooks.revealRequest?.takeIf { it.path == path },
        onRevealHandled = { id, isRevealed -> state.onRevealHandled(id, isRevealed, hooks.onRevealHandled) },
        onOpenSearch = { request -> state.requestSearch(path, request) },
        navigationCommand = hooks.navigationCommand,
        onNavigationCommandHandled = hooks.onNavigationCommandHandled,
        formatRequest = hooks.formatRequest,
        onFormatRequestHandled = hooks.onFormatRequestHandled,
        onNavigate = hooks.onNavigate,
        onPreviewDefinition = hooks.onPreviewDefinition,
        onRunTarget = hooks.onRunTarget,
        onDebugTarget = hooks.onDebugTarget,
        breakpoints = hooks.breakpointStore,
        executionPoint = hooks.executionPoint,
    )
    stateHolder.SaveableStateProvider(path) {
        Column(modifier = Modifier.fillMaxSize()) {
            hooks.agentChanges?.let { review ->
                agentPendingChangeBar(
                    review = review,
                    file = document.file,
                    onShowDiff = hooks.onShowAgentChangeDiff,
                    diff = agentDiff,
                    onRevealLine = { line -> state.revealAgentChange(path, line) },
                )
            }
            document.editor.content(context = context, modifier = Modifier.fillMaxWidth().weight(1f))
        }
    }
}

@Composable
private fun agentEditorGitDialog(
    dialog: AgentGitDialogRequest,
    vcs: WorkspaceVcsStatusProvider,
    vcsSnapshot: VcsStatusSnapshot,
    state: AgentWorkspaceEditorState,
    canAddPatchToAgent: (String) -> Boolean,
    onAddPatchToAgent: ((AgentAttachment) -> Boolean)?,
    onRunInTerminal: (directory: File, command: String, title: String) -> Unit,
) {
    agentGitDialog(
        request = dialog,
        vcs = vcs,
        headOid = dialog.repoRoot?.let { vcsSnapshot.repos[it]?.headOid },
        canAddToAgent = canAddPatchToAgent(dialog.displayPath),
        onAddToAgent = { changes -> state.addDialogChangesToAgent(dialog, changes, onAddPatchToAgent) },
        onRequestRevert = { changes -> state.requestRevertFromDialog(dialog, changes) },
        onOpenLine = state.gitDialog::openLine,
        onOpenCommitInTerminal = { repoRoot, commit -> state.openCommitInTerminal(repoRoot, commit, onRunInTerminal) },
        onOpenHistoryInTerminal = { state.openHistoryInTerminal(dialog, onRunInTerminal) }
            .takeUnless { vcs === NoOpWorkspaceVcsStatusProvider },
        onDismiss = state.gitDialog::close,
    )
}

@Composable
private fun agentEditorRevertDialog(
    request: AgentGitRevertRequest,
    state: AgentWorkspaceEditorState,
) {
    val document by request.session.state.collectAsState()
    val isConflict = document.hasExternalChanges || request.isConflicted
    agentGitRevertConfirmationDialog(
        filePath = request.filePath,
        isExternalChange = isConflict,
        onConfirm = { state.confirmRevert(request, isConflict) },
        onDismiss = state::dismissRevert,
    )
}

private val GIT_NO_HISTORY_STATUSES = setOf(VcsFileStatus.UNTRACKED, VcsFileStatus.ADDED)

/** The repository whose history [file] has: null for an untracked or newly added file, or a repository without commits. */
private fun gitHistoryRepo(
    file: File,
    vcs: WorkspaceVcsStatusProvider,
    snapshot: VcsStatusSnapshot,
): VcsRepoInfo? {
    if (vcs === NoOpWorkspaceVcsStatusProvider) return null

    val path = file.toPath().toAbsolutePath().normalize()
    if (snapshot.statusOf(path) in GIT_NO_HISTORY_STATUSES) return null
    return snapshot.repos.values
        .filter { path.startsWith(it.root) }
        .maxByOrNull { it.root.nameCount }
        ?.takeIf { it.headOid != null }
}
