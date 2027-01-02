/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.view

import androidx.compose.foundation.VerticalScrollbar
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.InsertDriveFile
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CreateNewFolder
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.MyLocation
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.askimo.core.agent.service.WorkspaceWatcher
import io.askimo.core.logging.currentFileLogger
import io.askimo.core.vcs.NoOpWorkspaceVcsRepository
import io.askimo.core.vcs.VcsRepoInfo
import io.askimo.core.vcs.VcsStatusSnapshot
import io.askimo.core.vcs.WorkspaceVcsRepository
import io.askimo.core.vcs.WorkspaceVcsStatusProvider
import io.askimo.ui.agent.git.state.AgentGitRepoDialogRequest
import io.askimo.ui.agent.git.view.WorkspaceGitMenuTarget
import io.askimo.ui.common.components.dangerButton
import io.askimo.ui.common.components.primaryButton
import io.askimo.ui.common.components.secondaryButton
import io.askimo.ui.common.i18n.stringResource
import io.askimo.ui.common.keymap.KeyMapManager
import io.askimo.ui.common.keymap.onImeAwarePreviewKeyEvent
import io.askimo.ui.common.theme.AppColors
import io.askimo.ui.common.theme.AppComponents
import io.askimo.ui.common.theme.AppComponents.dropdownMenu
import io.askimo.ui.common.theme.AppTextStyles
import io.askimo.ui.common.theme.Spacing
import io.askimo.ui.common.ui.filePreviewPane
import io.askimo.ui.common.ui.themedTooltip
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import java.awt.Desktop
import java.io.File
import java.nio.file.Path
import kotlin.time.Duration.Companion.milliseconds

private val log = currentFileLogger()

/** The callbacks the panel's caller supplies, bundled so the parts of the panel take one parameter. */
@Immutable
internal data class WorkspaceFilesCallbacks(
    val onOpenFile: ((File) -> Unit)?,
    val onQuickOpenFile: (() -> Unit)?,
    val onRevealOpenFile: (() -> Unit)?,
    val onFileRenamed: ((File, File) -> Unit)?,
    val onFileDeleted: ((File) -> Unit)?,
    val onOpenTerminal: (File) -> Unit,
    val onFindInFolder: ((File) -> Unit)?,
    val onOpenGitRepository: ((AgentGitRepoDialogRequest) -> Unit)?,
    val onShowGitBranchLog: ((repoRoot: Path) -> Unit)?,
    val onRunTarget: ((File) -> Unit)?,
    val onDebugTarget: ((File) -> Unit)?,
)

// ── Public entry point ────────────────────────────────────────────────────────

/**
 * File tree panel for the workspace directory used during a skill run.
 *
 * @param workDir          Root directory to display.
 * @param vcs              Supplies the VCS status shown for visible tree entries.
 * @param refreshKey       Increment to force a full reload (e.g. after a new run).
 * @param onOpenFile       If provided, opens clicked files in the caller's editor pane.
 * @param onQuickOpenFile  If provided, shows a quick-open button in the header.
 * @param openFilePath     Absolute path of the active editor file, highlighted in the tree.
 * @param revealOpenFileRequestKey Incremented to reveal the active editor file in the tree.
 * @param onRevealOpenFile Requests revealing the active editor file.
 * @param onFileRenamed    Called with the old and new file after a rename in the tree.
 * @param onFileDeleted    Called with each file deleted from the tree.
 * @param onOpenTerminal   Opens a terminal in the given directory.
 * @param onFindInFolder   If provided, adds a "Find in folder" menu item that searches the given folder.
 * @param onOpenGitRepository If provided, folders inside a repository get a `Git ▸` submenu, and a
 *   click on a branch chip opens the Repository dialog.
 * @param onShowGitBranchLog If provided, the `Git ▸` submenu offers the branch log of the given
 *   repository root in a terminal.
 * @param onRunTarget      If provided, a file's menu offers Run for its primary target when it has one and a build,
 *   and a test folder's menu offers Run Tests to run every test under it.
 * @param onDebugTarget    If provided, a file's menu also offers Debug for that target when its language can debug.
 */
@Composable
internal fun workspaceFilesPanel(
    workDir: File,
    vcs: WorkspaceVcsStatusProvider,
    refreshKey: Int = 0,
    onOpenFile: ((File) -> Unit)? = null,
    onQuickOpenFile: (() -> Unit)? = null,
    openFilePath: String? = null,
    revealOpenFileRequestKey: Int = 0,
    onRevealOpenFile: (() -> Unit)? = null,
    onFileRenamed: ((File, File) -> Unit)? = null,
    onFileDeleted: ((File) -> Unit)? = null,
    onOpenTerminal: (File) -> Unit = {},
    onFindInFolder: ((File) -> Unit)? = null,
    onOpenGitRepository: ((AgentGitRepoDialogRequest) -> Unit)? = null,
    onShowGitBranchLog: ((repoRoot: Path) -> Unit)? = null,
    onRunTarget: ((File) -> Unit)? = null,
    onDebugTarget: ((File) -> Unit)? = null,
) {
    val callbacks = WorkspaceFilesCallbacks(
        onOpenFile = onOpenFile,
        onQuickOpenFile = onQuickOpenFile,
        onRevealOpenFile = onRevealOpenFile,
        onFileRenamed = onFileRenamed,
        onFileDeleted = onFileDeleted,
        onOpenTerminal = onOpenTerminal,
        onFindInFolder = onFindInFolder,
        onOpenGitRepository = onOpenGitRepository,
        onShowGitBranchLog = onShowGitBranchLog,
        onRunTarget = onRunTarget,
        onDebugTarget = onDebugTarget,
    )
    val currentVcs = rememberUpdatedState(vcs)
    val state = remember(workDir) { WorkspaceFilesState(workDir, WorkspaceWatcher(workDir)) { currentVcs.value } }
    val listState = rememberLazyListState()
    val openFileNioPath = remember(openFilePath) { openFilePath?.let(::normalizedWorkspacePath) }

    workspaceLifecycleEffects(state, vcs, refreshKey, openFilePath)
    workspaceLoadEffects(state, refreshKey)
    workspaceWatcherEffect(state)
    workspaceRevealEffect(state, listState, revealOpenFileRequestKey, openFilePath, openFileNioPath)
    workspaceDeleteConfirmDialog(state, onFileDeleted)
    workspaceNewItemDialog(state)

    Column(modifier = Modifier.fillMaxSize()) {
        // ── Top panel: File tree ───────────────────────────────────────────
        Column(
            modifier = Modifier
                .weight(if (state.selectedFile != null && onOpenFile == null) 0.4f else 1f)
                .fillMaxWidth(),
        ) {
            if (state.selectedCount > 1) {
                workspaceSelectionBar(state)
            } else {
                workspaceHeader(state, callbacks, canReveal = canRevealWorkspaceFile(state.normalizedWorkDirPath, openFileNioPath))
            }
            HorizontalDivider(color = AppColors.codeBlockBorderColor())
            // Watcher reloads are frequent (Windows reports a folder as modified when it is merely listed), so
            // only the first load replaces the tree; replacing it later would dispose the rows and their open menus.
            if (!state.hasLoaded) {
                workspaceLoadingIndicator()
            } else {
                workspaceTreeList(state, vcs, listState, openFilePath, callbacks)
            }
        }

        // ── Bottom panel: File viewer ──────────────────────────────────────
        workspaceFilePreview(state, hasEditor = onOpenFile != null)
    }
}

// ── Effects ───────────────────────────────────────────────────────────────────

@Composable
private fun workspaceLifecycleEffects(
    state: WorkspaceFilesState,
    vcs: WorkspaceVcsStatusProvider,
    refreshKey: Int,
    openFilePath: String?,
) {
    DisposableEffect(state.watcher) {
        onDispose { state.watcher.close() }
    }

    // The provider is owned by agentsView so its snapshot remains available while this tree is collapsed.
    DisposableEffect(vcs) {
        onDispose { vcs.setVisible(emptyList(), emptyList()) }
    }
    val isWindowFocused = LocalWindowInfo.current.isWindowFocused
    LaunchedEffect(vcs, isWindowFocused, refreshKey) {
        // Catch changes made while the window was in the background, or by a finished agent run.
        if (isWindowFocused) vcs.invalidateVisible()
    }
    LaunchedEffect(openFilePath) { state.selectedRowPath = null }
}

@Composable
private fun workspaceLoadEffects(state: WorkspaceFilesState, refreshKey: Int) {
    LaunchedEffect(state, refreshKey, state.reloadCount) { state.reload() }
    LaunchedEffect(refreshKey, state.reloadCount) { state.reconcileSelection() }
}

/** Reloads the tree when files change on disk, for example when an agent writes files. */
@Composable
private fun workspaceWatcherEffect(state: WorkspaceFilesState) {
    LaunchedEffect(state.watcher) {
        collectWorkspaceChanges(
            watch = { onChange -> state.watcher.run(onChange) },
            onChanges = state::onFilesChanged,
        )
    }
}

@Composable
private fun workspaceRevealEffect(
    state: WorkspaceFilesState,
    listState: LazyListState,
    requestKey: Int,
    openFilePath: String?,
    openFileNioPath: Path?,
) {
    LaunchedEffect(requestKey, openFilePath, state.rootChildren, state.isLoading) {
        if (openFileNioPath != null && state.expandForReveal(requestKey, openFileNioPath)) {
            withFrameNanos { }
            val index = state.completeReveal(requestKey, openFileNioPath)
            if (index >= 0) listState.animateScrollToItem(index)
        }
    }
}

/** Tells the git provider which rows are on screen; collapsed or scrolled-away rows are never queried. */
@Composable
private fun workspaceVisibleRowsEffect(
    vcs: WorkspaceVcsStatusProvider,
    renderItems: List<WorkspaceRenderItem>,
    listState: LazyListState,
) {
    LaunchedEffect(vcs, renderItems) {
        val nodesByPath = renderItems.associate { it.node.file.absolutePath to it.node }
        snapshotFlow { listState.layoutInfo.visibleItemsInfo.mapNotNull { it.key as? String } }
            .distinctUntilChanged()
            .collectLatest { keys ->
                delay(150.milliseconds)
                val visible = keys.mapNotNull { nodesByPath[it] }
                vcs.setVisible(
                    files = visible.filterIsInstance<WorkspaceFileNode>().map { it.file.toPath() },
                    folders = visible.filterIsInstance<WorkspaceFolderNode>().map { it.file.toPath() },
                )
            }
    }
}

/** Debug bridge between the git snapshot and the rows: shows whether status paths match tree paths. */
@Composable
private fun workspaceGitDebugEffect(
    snapshot: VcsStatusSnapshot,
    renderItems: List<WorkspaceRenderItem>,
    rootNode: WorkspaceFolderNode,
) {
    LaunchedEffect(snapshot, renderItems) {
        if (snapshot !== VcsStatusSnapshot.EMPTY) logGitDecorationCoverage(snapshot, renderItems, rootNode)
    }
}

private fun logGitDecorationCoverage(
    snapshot: VcsStatusSnapshot,
    renderItems: List<WorkspaceRenderItem>,
    rootNode: WorkspaceFolderNode,
) {
    val decorated = renderItems.count { !snapshot.decorationFor(it.node, isWorkspaceRoot = it.node == rootNode).isEmpty }
    log.debug(
        "[git-status] tree: {} of {} rendered row(s) decorated (snapshot: {} changed file(s), {} dirty folder(s), {} repo(s))",
        decorated,
        renderItems.size,
        snapshot.files.size,
        snapshot.dirtyFolders.size,
        snapshot.repos.size,
    )
    if (decorated == 0 && snapshot.files.isNotEmpty()) {
        log.debug(
            "[git-status] tree: no row matched; snapshot paths e.g. {}, row paths e.g. {}",
            snapshot.files.keys.take(3),
            renderItems.take(3).map { it.node.file.toPath().toAbsolutePath().normalize() },
        )
    }
}

// ── Dialogs ───────────────────────────────────────────────────────────────────

@Composable
private fun workspaceDeleteConfirmDialog(state: WorkspaceFilesState, onFileDeleted: ((File) -> Unit)?) {
    val nodes = state.deleteConfirmNodes
    if (nodes.isNullOrEmpty()) return
    AppComponents.alertDialog(
        onDismissRequest = state::dismissDelete,
        title = {
            Text(
                if (nodes.size > 1) {
                    stringResource("agents.view.workspace.delete.confirm.title.multiple", nodes.size.toString())
                } else {
                    stringResource("agents.view.workspace.delete.confirm.title", nodes.first().displayName)
                },
            )
        },
        text = { Text(stringResource("agents.view.workspace.delete.confirm.message")) },
        confirmButton = {
            dangerButton(onClick = {
                state.deleteNodes(nodes, onFileDeleted)
                state.dismissDelete()
            }) {
                Text(stringResource("action.delete"))
            }
        },
        dismissButton = {
            secondaryButton(onClick = state::dismissDelete) {
                Text(stringResource("action.cancel"))
            }
        },
    )
}

/** Asks for the name of a new file or folder; Enter creates it when the name is not blank, Escape cancels. */
@Composable
private fun workspaceNewItemDialog(state: WorkspaceFilesState) {
    val target = state.newItemTarget ?: return
    val focusRequester = remember { FocusRequester() }
    val canCreate = state.newItemName.trim().isNotBlank()
    AppComponents.alertDialog(
        onDismissRequest = state::dismissNewItem,
        title = {
            Text(
                stringResource(if (target.isFolder) "agents.view.workspace.new.folder" else "agents.view.workspace.new.file"),
            )
        },
        text = {
            OutlinedTextField(
                value = state.newItemNameValue,
                onValueChange = { state.newItemNameValue = it },
                placeholder = { Text(stringResource("agents.view.workspace.name.placeholder")) },
                singleLine = true,
                colors = AppColors.outlinedTextFieldColors(),
                modifier = Modifier.fillMaxWidth().focusRequester(focusRequester).onImeAwarePreviewKeyEvent(
                    state.newItemNameValue.composition,
                ) { event ->
                    when {
                        event.type != KeyEventType.KeyDown -> false

                        event.key == Key.Enter && canCreate -> {
                            state.submitNewItem(target)
                            true
                        }

                        event.key == Key.Escape -> {
                            state.dismissNewItem()
                            true
                        }

                        else -> false
                    }
                },
            )
        },
        confirmButton = {
            primaryButton(enabled = canCreate, onClick = { state.submitNewItem(target) }) {
                Text(stringResource("action.create"))
            }
        },
        dismissButton = {
            secondaryButton(onClick = state::dismissNewItem) {
                Text(stringResource("action.cancel"))
            }
        },
    )
    LaunchedEffect(Unit) { focusRequester.requestFocus() }
}

// ── Header ────────────────────────────────────────────────────────────────────

@Composable
private fun workspaceHeaderButton(
    tooltip: String,
    icon: ImageVector,
    contentDescription: String?,
    onClick: () -> Unit,
    enabled: Boolean = true,
    tint: Color = MaterialTheme.colorScheme.onSurfaceVariant,
) {
    themedTooltip(text = tooltip) {
        IconButton(
            onClick = onClick,
            enabled = enabled,
            modifier = Modifier.size(24.dp).pointerHoverIcon(PointerIcon.Hand),
        ) {
            Icon(
                icon,
                contentDescription = contentDescription,
                modifier = Modifier.size(14.dp),
                tint = tint,
            )
        }
    }
}

/** Replaces the header while two or more rows are selected. */
@Composable
private fun workspaceSelectionBar(state: WorkspaceFilesState) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = Spacing.small, end = Spacing.extraSmall, top = Spacing.small, bottom = Spacing.extraSmall),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Spacing.small),
    ) {
        Text(
            stringResource("agents.view.workspace.selection.count", state.selectedCount.toString()),
            style = AppTextStyles.fieldLabel,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.weight(1f),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        workspaceHeaderButton(
            tooltip = stringResource("action.delete"),
            icon = Icons.Default.Delete,
            contentDescription = stringResource("action.delete"),
            onClick = state::requestDeleteSelection,
            tint = AppColors.destructiveIconColor(),
        )
        workspaceHeaderButton(
            tooltip = stringResource("agents.view.workspace.selection.clear"),
            icon = Icons.Default.Close,
            contentDescription = stringResource("agents.view.workspace.selection.clear"),
            onClick = state::clearSelection,
        )
    }
}

@Composable
private fun workspaceHeader(state: WorkspaceFilesState, callbacks: WorkspaceFilesCallbacks, canReveal: Boolean) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = Spacing.small, end = Spacing.extraSmall, top = Spacing.small, bottom = Spacing.extraSmall),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Spacing.micro),
    ) {
        Icon(
            Icons.Default.FolderOpen,
            contentDescription = null,
            modifier = Modifier.size(14.dp),
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
            state.workDir.name.ifEmpty { state.workDir.path },
            style = AppTextStyles.fieldLabel,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.weight(1f).padding(start = Spacing.extraSmall),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )

        callbacks.onQuickOpenFile?.let { quickOpen ->
            val title = stringResource("agents.quick.open.title")
            workspaceHeaderButton(title, Icons.Default.Search, contentDescription = title, onClick = quickOpen)
        }
        callbacks.onRevealOpenFile?.let { reveal ->
            val title = stringResource("agents.view.workspace.reveal.open.file")
            workspaceHeaderButton(
                tooltip = "$title · ${KeyMapManager.AppShortcut.REVEAL_OPEN_AGENT_FILE.getDisplayString()}",
                icon = Icons.Default.MyLocation,
                contentDescription = title,
                onClick = reveal,
                enabled = canReveal,
            )
        }
        workspaceNewMenu(state)
        val refreshLabel = stringResource("action.refresh")
        workspaceHeaderButton(refreshLabel, Icons.Default.Refresh, contentDescription = refreshLabel, onClick = state::refresh)
        workspaceHeaderButton(
            tooltip = stringResource("agents.view.workdir.open"),
            icon = Icons.Default.FolderOpen,
            contentDescription = null,
            onClick = { val _ = runCatching { Desktop.getDesktop().open(state.workDir.apply { mkdirs() }) } },
        )
    }
}

/** The header's `+` button, with a menu that creates a file or folder in the workspace folder. */
@Composable
private fun workspaceNewMenu(state: WorkspaceFilesState) {
    var isExpanded by remember { mutableStateOf(false) }
    Box {
        workspaceHeaderButton(
            tooltip = stringResource("agents.view.workspace.new"),
            icon = Icons.Default.Add,
            contentDescription = null,
            onClick = { isExpanded = true },
        )
        dropdownMenu(expanded = isExpanded, onDismissRequest = { isExpanded = false }) {
            workspaceNewMenuItem("agents.view.workspace.new.folder", Icons.Default.CreateNewFolder) {
                state.requestNewItem(state.workDir, isFolder = true)
                isExpanded = false
            }
            workspaceNewMenuItem("agents.view.workspace.new.file", Icons.AutoMirrored.Filled.InsertDriveFile) {
                state.requestNewItem(state.workDir, isFolder = false)
                isExpanded = false
            }
        }
    }
}

@Composable
private fun workspaceNewMenuItem(labelKey: String, icon: ImageVector, onClick: () -> Unit) {
    AppComponents.menuItem(
        text = { AppComponents.menuItemLabel(stringResource(labelKey)) },
        leadingIcon = { Icon(icon, null, modifier = Modifier.size(16.dp)) },
        onClick = onClick,
    )
}

// ── Tree ──────────────────────────────────────────────────────────────────────

@Composable
private fun workspaceLoadingIndicator() {
    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Text(
            "...",
            style = AppTextStyles.caption,
            color = AppColors.tertiaryIconColor(),
        )
    }
}

@Composable
private fun workspaceTreeList(
    state: WorkspaceFilesState,
    vcs: WorkspaceVcsStatusProvider,
    listState: LazyListState,
    openFilePath: String?,
    callbacks: WorkspaceFilesCallbacks,
) {
    val vcsSnapshot by vcs.snapshot.collectAsState()
    // Expanded folders are listed while building, so rebuild on every reload even when the
    // root listing is unchanged (e.g. a file deleted inside an expanded folder).
    val renderItems = remember(
        state.rootNode,
        state.rootChildren,
        state.reloadCount,
        state.expandedPaths.keys.toSet(),
        state.expandedPaths.values.toList(),
    ) {
        buildWorkspaceTree(state.rootNode, state.rootChildren, state.expandedPaths)
    }
    workspaceVisibleRowsEffect(vcs, renderItems, listState)
    workspaceGitDebugEffect(vcsSnapshot, renderItems, state.rootNode)

    val actions = remember(state, renderItems, callbacks) { workspaceRowActions(state, renderItems, callbacks) }
    val gitRepository = vcs.repository.takeIf { callbacks.onOpenGitRepository != null && it !== NoOpWorkspaceVcsRepository }
    val selectedCount = state.selectedCount
    Box(modifier = Modifier.fillMaxSize()) {
        LazyColumn(state = listState, modifier = Modifier.fillMaxSize().padding(vertical = Spacing.extraSmall)) {
            items(renderItems, key = { it.node.file.absolutePath }) { item ->
                val gitMenu = workspaceGitMenuFor(item.node, vcsSnapshot, gitRepository, callbacks)
                workspaceNodeRow(workspaceRowModel(state, item, openFilePath, selectedCount, vcsSnapshot, gitMenu), actions)
            }
            if (state.rootChildren.isEmpty() && state.expandedPaths[state.rootPath] == true) {
                item(key = "workspace-empty") { workspaceEmptyMessage() }
            }
        }
        VerticalScrollbar(
            adapter = rememberScrollbarAdapter(listState),
            modifier = Modifier.align(Alignment.CenterEnd).fillMaxHeight().padding(end = Spacing.micro),
            style = AppComponents.scrollbarStyle(),
        )
    }
}

@Composable
private fun workspaceEmptyMessage() {
    Text(
        stringResource("agents.view.workspace.empty"),
        style = AppTextStyles.caption,
        color = AppColors.tertiaryIconColor(),
        modifier = Modifier.padding(
            start = 36.dp,
            top = Spacing.extraSmall,
            bottom = Spacing.extraSmall,
        ),
    )
}

private fun workspaceRowModel(
    state: WorkspaceFilesState,
    item: WorkspaceRenderItem,
    openFilePath: String?,
    selectedCount: Int,
    snapshot: VcsStatusSnapshot,
    gitMenu: WorkspaceGitMenuTarget?,
): WorkspaceRowModel {
    val node = item.node
    val path = node.file.absolutePath
    val isWorkspaceRoot = node == state.rootNode
    val isRenaming = state.renamingPath == path
    return WorkspaceRowModel(
        node = node,
        depth = item.depth,
        isInsideHiddenFolder = item.isInsideHiddenFolder,
        isExpanded = state.expandedPaths[path] == true,
        isWorkspaceRoot = isWorkspaceRoot,
        isSelected = state.isRowSelected(node, openFilePath),
        isMultiSelected = state.selectedPaths[path] == true,
        selectedCount = selectedCount,
        isRenaming = isRenaming,
        renameField = state.renameField.takeIf { isRenaming },
        gitDecoration = snapshot.decorationFor(node, isWorkspaceRoot),
        gitMenu = gitMenu,
    )
}

/** The `Git ▸` submenu of a folder, when the caller handles repository requests and the workspace is under version control. */
private fun workspaceGitMenuFor(
    node: WorkspaceNode,
    snapshot: VcsStatusSnapshot,
    repository: WorkspaceVcsRepository?,
    callbacks: WorkspaceFilesCallbacks,
): WorkspaceGitMenuTarget? {
    val onOpenRepository = callbacks.onOpenGitRepository
    if (repository == null || onOpenRepository == null || node !is WorkspaceFolderNode) return null
    val folder = node.file.toPath().toAbsolutePath().normalize()
    return WorkspaceGitMenuTarget(
        folder = folder,
        repo = snapshot.repoContaining(folder),
        repository = repository,
        onOpenRepository = onOpenRepository,
        onShowBranchLog = callbacks.onShowGitBranchLog,
    )
}

private fun workspaceRowActions(
    state: WorkspaceFilesState,
    renderItems: List<WorkspaceRenderItem>,
    callbacks: WorkspaceFilesCallbacks,
) = WorkspaceRowActions(
    onToggleExpand = state::toggleExpand,
    onPress = state::pressNode,
    onSelect = { node, kind -> state.selectNode(node, kind, renderItems, callbacks.onOpenFile) },
    onStartRename = state::startRename,
    onConfirmRename = { node -> state.confirmRename(node, callbacks.onFileRenamed) },
    onCancelRename = state::cancelRename,
    onRequestDelete = { node -> state.requestDelete(node, renderItems) },
    onDuplicate = { node -> state.duplicate(node.file) },
    onNewFileHere = { dir -> state.requestNewItem(dir, isFolder = false) },
    onNewSubfolderHere = { dir -> state.requestNewItem(dir, isFolder = true) },
    onOpenTerminal = callbacks.onOpenTerminal,
    onFindInFolder = callbacks.onFindInFolder,
    onRunTarget = callbacks.onRunTarget,
    onDebugTarget = callbacks.onDebugTarget,
    onBranchClick = callbacks.onOpenGitRepository?.let { open -> { repo: VcsRepoInfo -> open(AgentGitRepoDialogRequest(repo.root)) } },
)

/** The built-in preview of the selected file, shown below the tree only when the caller has no editor of its own. */
@Composable
private fun ColumnScope.workspaceFilePreview(state: WorkspaceFilesState, hasEditor: Boolean) {
    val previewFile = state.selectedFile
    if (previewFile == null || hasEditor) return
    Box(modifier = Modifier.weight(0.6f).fillMaxWidth()) {
        filePreviewPane(
            path = previewFile.absolutePath,
            displayName = previewFile.name,
            onClose = state::closePreview,
            modifier = Modifier.fillMaxSize(),
        )
    }
}
