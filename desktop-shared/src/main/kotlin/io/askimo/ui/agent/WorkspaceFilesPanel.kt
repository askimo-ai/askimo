/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.PointerMatcher
import androidx.compose.foundation.VerticalScrollbar
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.onClick
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.InsertDriveFile
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.CreateNewFolder
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DriveFileRenameOutline
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.MyLocation
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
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
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.pointer.PointerButton
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.isCtrlPressed
import androidx.compose.ui.input.pointer.isMetaPressed
import androidx.compose.ui.input.pointer.isPrimaryPressed
import androidx.compose.ui.input.pointer.isShiftPressed
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import io.askimo.core.logging.currentFileLogger
import io.askimo.core.util.suspendRunCatching
import io.askimo.core.vcs.VcsFileStatus
import io.askimo.core.vcs.VcsStatusSnapshot
import io.askimo.core.vcs.WorkspaceVcsStatusProvider
import io.askimo.ui.common.components.dangerButton
import io.askimo.ui.common.components.fileTypeIcon
import io.askimo.ui.common.components.secondaryButton
import io.askimo.ui.common.i18n.stringResource
import io.askimo.ui.common.keymap.KeyMapManager
import io.askimo.ui.common.theme.AppColors
import io.askimo.ui.common.theme.AppComponents
import io.askimo.ui.common.theme.AppComponents.dropdownMenu
import io.askimo.ui.common.theme.AppTextStyles
import io.askimo.ui.common.theme.Spacing
import io.askimo.ui.common.ui.filePreviewPane
import io.askimo.ui.common.ui.themedTooltip
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext
import java.awt.Desktop
import java.awt.Toolkit
import java.awt.datatransfer.StringSelection
import java.io.File
import java.nio.file.ClosedWatchServiceException
import java.nio.file.FileSystems
import java.nio.file.Path
import java.nio.file.StandardWatchEventKinds
import java.nio.file.WatchKey
import kotlin.time.Duration.Companion.milliseconds

private val log = currentFileLogger()

// ── Domain model ──────────────────────────────────────────────────────────────

private sealed interface WorkspaceNode {
    val file: File
    val displayName: String
}

private data class WorkspaceFolderNode(override val file: File) : WorkspaceNode {
    override val displayName: String = file.name.ifEmpty { file.path }
}

private data class WorkspaceFileNode(override val file: File) : WorkspaceNode {
    override val displayName: String = file.name
}

private data class WorkspaceRenderItem(val node: WorkspaceNode, val depth: Int)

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
) {
    var rootChildren by remember(workDir, refreshKey) { mutableStateOf<List<WorkspaceNode>>(emptyList()) }
    var isLoading by remember(workDir, refreshKey) { mutableStateOf(true) }
    val expandedPaths = remember(workDir) { mutableStateMapOf(workDir.absolutePath to true) }
    val rootNode = remember(workDir) { WorkspaceFolderNode(workDir) }
    val rootPath = rootNode.file.absolutePath
    val workspaceWatcher = remember(workDir) { WorkspaceWatcher(workDir) }
    DisposableEffect(workspaceWatcher) {
        onDispose { workspaceWatcher.close() }
    }

    // The provider is owned by agentsView so its snapshot remains available while this tree is collapsed.
    DisposableEffect(vcs) {
        onDispose { vcs.setVisible(emptyList(), emptyList()) }
    }
    val vcsSnapshot by vcs.snapshot.collectAsState()
    val currentVcs by rememberUpdatedState(vcs)
    val isWindowFocused = LocalWindowInfo.current.isWindowFocused
    LaunchedEffect(vcs, isWindowFocused, refreshKey) {
        // Catch changes made while the window was in the background, or by a finished agent run.
        if (isWindowFocused) vcs.invalidateVisible()
    }
    var selectedFile by remember { mutableStateOf<File?>(null) }
    var internalRefreshKey by remember { mutableStateOf(0) }

    // ── Mutation state ────────────────────────────────────────────────────────
    var renamingPath by remember { mutableStateOf<String?>(null) }
    var renameText by remember { mutableStateOf("") }
    var deleteConfirmNodes by remember { mutableStateOf<List<WorkspaceNode>?>(null) }
    // Pair(parentDir, isFolder)
    var newItemTarget by remember { mutableStateOf<Pair<File, Boolean>?>(null) }
    var newItemName by remember { mutableStateOf("") }
    var isHeaderMenuExpanded by remember { mutableStateOf(false) }

    // ── Multi-selection state ─────────────────────────────────────────────────
    val selectedPaths = remember(workDir) { mutableStateMapOf<String, Boolean>() }
    var lastSelectedPath by remember(workDir) { mutableStateOf<String?>(null) }
    var selectedRowPath by remember(workDir) { mutableStateOf<String?>(null) }
    LaunchedEffect(openFilePath) { selectedRowPath = null }
    val selectedCount = selectedPaths.values.count { it }

    LaunchedEffect(workDir, refreshKey, internalRefreshKey) {
        isLoading = true
        rootChildren = withContext(Dispatchers.IO) { loadWorkspaceChildren(workDir) }
        isLoading = false
    }

    // Reconcile selection state with the refreshed tree. Files renamed/deleted externally
    // (or nested deep inside a collapsed folder, so `rootChildren` itself doesn't change)
    // otherwise leave `selectedPaths`/`lastSelectedPath`/`selectedFile` pointing at paths that
    // no longer exist — inflating `selectedCount` and letting the bulk-delete handlers below
    // filter down to an empty `deleteConfirmNodes` list, which crashes the confirm dialog on
    // `nodes.first()`.
    LaunchedEffect(refreshKey, internalRefreshKey) {
        val stalePaths = withContext(Dispatchers.IO) { selectedPaths.keys.filterNot { File(it).exists() } }
        stalePaths.forEach { selectedPaths.remove(it) }
        lastSelectedPath?.let { path -> if (!File(path).exists()) lastSelectedPath = null }
        selectedFile?.let { file -> if (!file.exists()) selectedFile = null }
        selectedRowPath?.let { path -> if (!File(path).exists()) selectedRowPath = null }
    }

    // ── Auto-refresh on filesystem changes (e.g. agent writing files) ─────────
    LaunchedEffect(workspaceWatcher) {
        val changeEvents = Channel<List<Path>>(Channel.UNLIMITED)
        val watcherJob = launch(Dispatchers.IO) {
            suspendRunCatching {
                runInterruptible(Dispatchers.IO) {
                    workspaceWatcher.run { paths -> changeEvents.trySend(paths) }
                }
            }
        }
        try {
            for (first in changeEvents) {
                // Debounce bursts of events (e.g. an agent writing many files at once).
                delay(400.milliseconds)
                val changed = LinkedHashSet(first)
                while (true) {
                    changed += changeEvents.tryReceive().getOrNull() ?: break
                }
                currentVcs.markStale(changed)
                internalRefreshKey++
            }
        } finally {
            watcherJob.cancel()
        }
    }

    // ── Mutation helpers ──────────────────────────────────────────────────────

    fun refresh() {
        vcs.invalidateVisible()
        internalRefreshKey++
    }

    fun toggleExpand(path: String) {
        val isExpanding = expandedPaths[path] != true
        expandedPaths[path] = isExpanding
        val nioPath = File(path).toPath()
        if (isExpanding) {
            workspaceWatcher.register(nioPath)
        } else if (path != rootPath) {
            workspaceWatcher.unregister(nioPath)
        }
    }

    fun startRename(node: WorkspaceNode) {
        renamingPath = node.file.absolutePath
        renameText = node.displayName
    }

    fun confirmRename(node: WorkspaceNode) {
        val trimmed = renameText.trim()
        if (trimmed.isNotBlank() && trimmed != node.displayName) {
            val dest = File(node.file.parentFile, trimmed)
            if (node.file.renameTo(dest)) {
                if (selectedFile?.absolutePath == node.file.absolutePath) selectedFile = dest
                if (selectedRowPath == node.file.absolutePath) selectedRowPath = dest.absolutePath
                onFileRenamed?.invoke(node.file, dest)
            }
        }
        renamingPath = null
        refresh()
    }

    fun cancelRename() {
        renamingPath = null
    }

    fun deleteNodes(nodes: List<WorkspaceNode>) {
        nodes.filterNot { it.file.absolutePath == rootPath }.forEach { node ->
            if (selectedFile?.absolutePath == node.file.absolutePath ||
                selectedFile?.absolutePath?.startsWith(node.file.absolutePath + File.separator) == true
            ) {
                selectedFile = null
            }
            if (selectedRowPath == node.file.absolutePath ||
                selectedRowPath?.startsWith(node.file.absolutePath + File.separator) == true
            ) {
                selectedRowPath = null
            }
            val wasDeleted = node.file.deleteRecursively()
            if (wasDeleted) onFileDeleted?.invoke(node.file)
            selectedPaths.remove(node.file.absolutePath)
        }
        refresh()
    }

    fun clearSelection() {
        selectedPaths.clear()
        lastSelectedPath = null
    }

    fun duplicateFile(file: File) {
        val baseName = file.nameWithoutExtension
        val ext = if (file.extension.isNotEmpty()) ".${file.extension}" else ""
        var dest = File(file.parentFile, "$baseName copy$ext")
        var i = 2
        while (dest.exists()) {
            dest = File(file.parentFile, "$baseName copy $i$ext")
            i++
        }
        file.copyTo(dest)
        refresh()
    }

    fun createNewItem(parentDir: File, name: String, isFolder: Boolean) {
        val f = File(parentDir, name.trim())
        if (isFolder) {
            f.mkdirs()
        } else {
            f.parentFile?.mkdirs()
            f.createNewFile()
        }
        refresh()
    }

    val listState = rememberLazyListState()
    var lastRevealedRequestKey by remember(workDir) { mutableIntStateOf(0) }
    val normalizedWorkDirPath = remember(workDir) { workDir.toPath().toAbsolutePath().normalize() }
    val normalizedOpenFilePath = remember(openFilePath) {
        openFilePath?.let { File(it).toPath().toAbsolutePath().normalize() }
    }
    val canRevealOpenFile = normalizedOpenFilePath != null &&
        normalizedOpenFilePath != normalizedWorkDirPath &&
        normalizedOpenFilePath.startsWith(normalizedWorkDirPath) &&
        normalizedOpenFilePath.toFile().isFile

    LaunchedEffect(revealOpenFileRequestKey, openFilePath, rootChildren, isLoading) {
        val isRevealPending = revealOpenFileRequestKey != 0 && revealOpenFileRequestKey != lastRevealedRequestKey && !isLoading
        val targetPath = normalizedOpenFilePath
        if (isRevealPending && targetPath != null && canRevealOpenFile) {
            expandedPaths[rootPath] = true
            val parentPaths = mutableListOf<File>()
            var parent = targetPath.parent?.toFile()
            while (parent != null && parent.toPath().toAbsolutePath().normalize() != normalizedWorkDirPath) {
                parentPaths += parent
                parent = parent.parentFile
            }
            if (parent?.toPath()?.toAbsolutePath()?.normalize() == normalizedWorkDirPath) {
                parentPaths.asReversed().forEach { directory ->
                    expandedPaths[directory.absolutePath] = true
                    workspaceWatcher.register(directory.toPath())
                }
                withFrameNanos { }

                val renderItems = buildWorkspaceTree(rootNode, rootChildren, expandedPaths)
                val targetIndex = renderItems.indexOfFirst { item ->
                    item.node is WorkspaceFileNode &&
                        item.node.file.toPath().toAbsolutePath().normalize() == targetPath
                }
                if (targetIndex >= 0) {
                    lastRevealedRequestKey = revealOpenFileRequestKey
                    listState.animateScrollToItem(targetIndex)
                }
            }
        }
    }

    // ── Delete confirmation dialog ────────────────────────────────────────────
    deleteConfirmNodes?.takeIf { it.isNotEmpty() }?.let { nodes ->
        val isMultiple = nodes.size > 1
        AppComponents.alertDialog(
            onDismissRequest = { deleteConfirmNodes = null },
            title = {
                Text(
                    if (isMultiple) {
                        stringResource("agents.view.workspace.delete.confirm.title.multiple", nodes.size.toString())
                    } else {
                        stringResource("agents.view.workspace.delete.confirm.title", nodes.first().displayName)
                    },
                )
            },
            text = { Text(stringResource("agents.view.workspace.delete.confirm.message")) },
            confirmButton = {
                dangerButton(onClick = {
                    deleteNodes(nodes)
                    deleteConfirmNodes = null
                }) {
                    Text(stringResource("action.delete"))
                }
            },
            dismissButton = {
                secondaryButton(onClick = { deleteConfirmNodes = null }) {
                    Text(stringResource("action.cancel"))
                }
            },
        )
    }

    // ── New item dialog ───────────────────────────────────────────────────────
    newItemTarget?.let { (parentDir, isFolder) ->
        val focusRequester = remember { FocusRequester() }
        AppComponents.alertDialog(
            onDismissRequest = {
                newItemTarget = null
                newItemName = ""
            },
            title = {
                Text(
                    if (isFolder) {
                        stringResource("agents.view.workspace.new.folder")
                    } else {
                        stringResource("agents.view.workspace.new.file")
                    },
                )
            },
            text = {
                OutlinedTextField(
                    value = newItemName,
                    onValueChange = { newItemName = it },
                    placeholder = { Text(stringResource("agents.view.workspace.name.placeholder")) },
                    singleLine = true,
                    colors = AppColors.outlinedTextFieldColors(),
                    modifier = Modifier.fillMaxWidth().focusRequester(focusRequester).onKeyEvent { event ->
                        if (event.key == Key.Enter && newItemName.trim().isNotBlank()) {
                            createNewItem(parentDir, newItemName, isFolder)
                            newItemTarget = null
                            newItemName = ""
                            true
                        } else if (event.key == Key.Escape) {
                            newItemTarget = null
                            newItemName = ""
                            true
                        } else {
                            false
                        }
                    },
                )
            },
            confirmButton = {
                TextButton(
                    enabled = newItemName.trim().isNotBlank(),
                    onClick = {
                        createNewItem(parentDir, newItemName, isFolder)
                        newItemTarget = null
                        newItemName = ""
                    },
                ) { Text(stringResource("action.create")) }
            },
            dismissButton = {
                TextButton(onClick = {
                    newItemTarget = null
                    newItemName = ""
                }) {
                    Text(stringResource("action.cancel"))
                }
            },
        )
        LaunchedEffect(Unit) { focusRequester.requestFocus() }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        // ── Top panel: File tree ───────────────────────────────────────────
        Column(
            modifier = Modifier
                .weight(if (selectedFile != null && onOpenFile == null) 0.4f else 1f)
                .fillMaxWidth(),
        ) {
            // Header row
            if (selectedCount > 1) {
                // ── Multi-selection action bar ───────────────────────────
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = Spacing.small, end = Spacing.extraSmall, top = Spacing.small, bottom = Spacing.extraSmall),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(Spacing.small),
                ) {
                    Text(
                        stringResource("agents.view.workspace.selection.count", selectedCount.toString()),
                        style = AppTextStyles.fieldLabel,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.weight(1f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    themedTooltip(text = stringResource("action.delete")) {
                        IconButton(
                            onClick = {
                                deleteConfirmNodes = buildWorkspaceTree(rootNode, rootChildren, expandedPaths)
                                    .map { it.node }
                                    .filter { it != rootNode && selectedPaths[it.file.absolutePath] == true }
                                    .takeIf { it.isNotEmpty() }
                            },
                            modifier = Modifier.size(24.dp).pointerHoverIcon(PointerIcon.Hand),
                        ) {
                            Icon(
                                Icons.Default.Delete,
                                contentDescription = stringResource("action.delete"),
                                modifier = Modifier.size(14.dp),
                                tint = AppColors.destructiveIconColor(),
                            )
                        }
                    }
                    themedTooltip(text = stringResource("agents.view.workspace.selection.clear")) {
                        IconButton(
                            onClick = { clearSelection() },
                            modifier = Modifier.size(24.dp).pointerHoverIcon(PointerIcon.Hand),
                        ) {
                            Icon(
                                Icons.Default.Close,
                                contentDescription = stringResource("agents.view.workspace.selection.clear"),
                                modifier = Modifier.size(14.dp),
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            } else {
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
                        workDir.name.ifEmpty { workDir.path },
                        style = AppTextStyles.fieldLabel,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.weight(1f).padding(start = Spacing.extraSmall),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )

                    if (onQuickOpenFile != null) {
                        themedTooltip(text = stringResource("agents.quick.open.title")) {
                            IconButton(
                                onClick = onQuickOpenFile,
                                modifier = Modifier.size(24.dp).pointerHoverIcon(PointerIcon.Hand),
                            ) {
                                Icon(
                                    Icons.Default.Search,
                                    contentDescription = stringResource("agents.quick.open.title"),
                                    modifier = Modifier.size(14.dp),
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }

                    if (onRevealOpenFile != null) {
                        val revealTooltip = stringResource("agents.view.workspace.reveal.open.file")
                        themedTooltip(
                            text = "$revealTooltip · ${KeyMapManager.AppShortcut.REVEAL_OPEN_AGENT_FILE.getDisplayString()}",
                        ) {
                            IconButton(
                                onClick = onRevealOpenFile,
                                enabled = canRevealOpenFile,
                                modifier = Modifier.size(24.dp).pointerHoverIcon(PointerIcon.Hand),
                            ) {
                                Icon(
                                    Icons.Default.MyLocation,
                                    contentDescription = revealTooltip,
                                    modifier = Modifier.size(14.dp),
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }

                    // ── + New button ───────────────────────────────────────────
                    Box {
                        themedTooltip(text = stringResource("agents.view.workspace.new")) {
                            IconButton(
                                onClick = { isHeaderMenuExpanded = true },
                                modifier = Modifier.size(24.dp).pointerHoverIcon(PointerIcon.Hand),
                            ) {
                                Icon(
                                    Icons.Default.Add,
                                    contentDescription = null,
                                    modifier = Modifier.size(14.dp),
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                        dropdownMenu(expanded = isHeaderMenuExpanded, onDismissRequest = { isHeaderMenuExpanded = false }) {
                            DropdownMenuItem(
                                text = { Text(stringResource("agents.view.workspace.new.folder")) },
                                leadingIcon = { Icon(Icons.Default.CreateNewFolder, null, modifier = Modifier.size(16.dp)) },
                                onClick = {
                                    newItemTarget = Pair(workDir, true)
                                    newItemName = ""
                                    isHeaderMenuExpanded = false
                                },
                                modifier = Modifier.pointerHoverIcon(PointerIcon.Hand),
                            )
                            DropdownMenuItem(
                                text = { Text(stringResource("agents.view.workspace.new.file")) },
                                leadingIcon = { Icon(Icons.AutoMirrored.Filled.InsertDriveFile, null, modifier = Modifier.size(16.dp)) },
                                onClick = {
                                    newItemTarget = Pair(workDir, false)
                                    newItemName = ""
                                    isHeaderMenuExpanded = false
                                },
                                modifier = Modifier.pointerHoverIcon(PointerIcon.Hand),
                            )
                        }
                    } // closes Box

                    // ── Manual refresh ───────────────────────────────────────────
                    themedTooltip(text = stringResource("action.refresh")) {
                        IconButton(
                            onClick = { refresh() },
                            modifier = Modifier.size(24.dp).pointerHoverIcon(PointerIcon.Hand),
                        ) {
                            Icon(
                                Icons.Default.Refresh,
                                contentDescription = stringResource("action.refresh"),
                                modifier = Modifier.size(14.dp),
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }

                    // ── Open workdir in Finder/Explorer ─────────────────────────
                    themedTooltip(text = stringResource("agents.view.workdir.open")) {
                        IconButton(
                            onClick = { runCatching { Desktop.getDesktop().open(workDir.apply { mkdirs() }) } },
                            modifier = Modifier.size(24.dp).pointerHoverIcon(PointerIcon.Hand),
                        ) {
                            Icon(
                                Icons.Default.FolderOpen,
                                contentDescription = null,
                                modifier = Modifier.size(14.dp),
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            } // closes else (normal header)

            HorizontalDivider(color = AppColors.codeBlockBorderColor())

            when {
                isLoading -> Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text(
                        "...",
                        style = AppTextStyles.caption,
                        color = AppColors.tertiaryIconColor(),
                    )
                }

                else -> {
                    // Expanded folders are listed while building, so rebuild on every reload even when the
                    // root listing is unchanged (e.g. a file deleted inside an expanded folder).
                    val renderItems = remember(
                        rootNode,
                        rootChildren,
                        internalRefreshKey,
                        expandedPaths.keys.toSet(),
                        expandedPaths.values.toList(),
                    ) {
                        buildWorkspaceTree(rootNode, rootChildren, expandedPaths)
                    }
                    // Tell the git provider which rows are on screen; collapsed or scrolled-away rows are never queried.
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
                    // Debug bridge between the git snapshot and the rows: shows whether status paths match tree paths.
                    LaunchedEffect(vcsSnapshot, renderItems) {
                        if (vcsSnapshot !== VcsStatusSnapshot.EMPTY) {
                            val decorated = renderItems.count { !vcsSnapshot.decorationFor(it.node).isEmpty }
                            log.debug(
                                "[git-status] tree: {} of {} rendered row(s) decorated (snapshot: {} changed file(s), {} dirty folder(s), {} repo(s))",
                                decorated,
                                renderItems.size,
                                vcsSnapshot.files.size,
                                vcsSnapshot.dirtyFolders.size,
                                vcsSnapshot.repos.size,
                            )
                            if (decorated == 0 && vcsSnapshot.files.isNotEmpty()) {
                                log.debug(
                                    "[git-status] tree: no row matched; snapshot paths e.g. {}, row paths e.g. {}",
                                    vcsSnapshot.files.keys.take(3),
                                    renderItems.take(3).map { it.node.file.toPath().toAbsolutePath().normalize() },
                                )
                            }
                        }
                    }
                    Box(modifier = Modifier.fillMaxSize()) {
                        LazyColumn(state = listState, modifier = Modifier.fillMaxSize().padding(vertical = Spacing.extraSmall)) {
                            items(renderItems, key = { it.node.file.absolutePath }) { item ->
                                val path = item.node.file.absolutePath
                                workspaceNodeRow(
                                    node = item.node,
                                    depth = item.depth,
                                    isExpanded = expandedPaths[path] == true,
                                    isWorkspaceRoot = item.node == rootNode,
                                    isSelected = if (selectedRowPath != null) {
                                        selectedRowPath == path
                                    } else {
                                        item.node is WorkspaceFileNode &&
                                            (openFilePath?.let { File(it).absoluteFile.normalize().path } ?: selectedFile?.absolutePath) ==
                                            File(path).absoluteFile.normalize().path
                                    },
                                    isMultiSelected = selectedPaths[path] == true,
                                    selectedCount = selectedCount,
                                    isRenaming = renamingPath == path,
                                    renameText = renameText,
                                    onRenameTextChange = { renameText = it },
                                    onToggleExpand = ::toggleExpand,
                                    onPress = { node ->
                                        selectedRowPath = node.file.absolutePath
                                        selectedPaths.clear()
                                    },
                                    onSelectFile = { node, kind ->
                                        if (kind == WorkspaceClickKind.SINGLE) {
                                            selectedRowPath = node.file.absolutePath
                                        }
                                        handleWorkspaceClick(
                                            node = node,
                                            kind = kind,
                                            renderItems = renderItems,
                                            selectedPaths = selectedPaths,
                                            lastSelectedPath = lastSelectedPath,
                                            onLastSelectedPathChange = { lastSelectedPath = it },
                                            onSelectSingleFile = { file ->
                                                if (file != null && onOpenFile != null) {
                                                    onOpenFile(file)
                                                } else {
                                                    selectedFile = file
                                                }
                                            },
                                        )
                                        selectedPaths.remove(rootPath)
                                    },
                                    onStartRename = ::startRename,
                                    onConfirmRename = ::confirmRename,
                                    onCancelRename = ::cancelRename,
                                    onRequestDelete = { node ->
                                        val nodePath = node.file.absolutePath
                                        deleteConfirmNodes = if (selectedPaths[nodePath] == true && selectedCount > 1) {
                                            renderItems.filter { selectedPaths[it.node.file.absolutePath] == true }
                                                .map { it.node }
                                                .takeIf { it.isNotEmpty() }
                                                ?: listOf(node)
                                        } else {
                                            listOf(node)
                                        }
                                    },
                                    onDuplicate = { duplicateFile(it.file) },
                                    onNewFileHere = { dir ->
                                        newItemTarget = Pair(dir, false)
                                        newItemName = ""
                                    },
                                    onNewSubfolderHere = { dir ->
                                        newItemTarget = Pair(dir, true)
                                        newItemName = ""
                                    },
                                    onOpenTerminal = onOpenTerminal,
                                    onFindInFolder = onFindInFolder,
                                    gitDecoration = vcsSnapshot.decorationFor(item.node),
                                )
                            }
                            if (rootChildren.isEmpty() && expandedPaths[rootPath] == true) {
                                item(key = "workspace-empty") {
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
                            }
                        }
                        VerticalScrollbar(
                            adapter = rememberScrollbarAdapter(listState),
                            modifier = Modifier.align(Alignment.CenterEnd).fillMaxHeight().padding(end = Spacing.micro),
                            style = AppComponents.scrollbarStyle(),
                        )
                    }
                }
            }
        }

        // ── Bottom panel: File viewer ──────────────────────────────────────
        val previewFile = selectedFile
        if (previewFile != null && onOpenFile == null) {
            Box(modifier = Modifier.weight(0.6f).fillMaxWidth()) {
                filePreviewPane(
                    path = previewFile.absolutePath,
                    displayName = previewFile.name,
                    onClose = { selectedFile = null },
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }
    }
}

// ── Node row ──────────────────────────────────────────────────────────────────

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun workspaceNodeRow(
    node: WorkspaceNode,
    depth: Int,
    isExpanded: Boolean,
    isWorkspaceRoot: Boolean = false,
    isSelected: Boolean = false,
    isMultiSelected: Boolean = false,
    selectedCount: Int = 0,
    isRenaming: Boolean = false,
    renameText: String = "",
    onRenameTextChange: (String) -> Unit = {},
    onToggleExpand: (String) -> Unit,
    onSelectFile: (WorkspaceNode, WorkspaceClickKind) -> Unit = { _, _ -> },
    onPress: (WorkspaceNode) -> Unit = {},
    onStartRename: (WorkspaceNode) -> Unit = {},
    onConfirmRename: (WorkspaceNode) -> Unit = {},
    onCancelRename: () -> Unit = {},
    onRequestDelete: (WorkspaceNode) -> Unit = {},
    onDuplicate: (WorkspaceFileNode) -> Unit = {},
    onNewFileHere: (File) -> Unit = {},
    onNewSubfolderHere: (File) -> Unit = {},
    onOpenTerminal: (File) -> Unit = {},
    onFindInFolder: ((File) -> Unit)? = null,
    gitDecoration: WorkspaceGitDecoration = WorkspaceGitDecoration.NONE,
) {
    var isContextMenuVisible by remember { mutableStateOf(false) }
    val renameFocusRequester = remember { FocusRequester() }
    val currentOnPress by rememberUpdatedState(onPress)
    // Shared and remembered: without an explicit source, `Modifier.onClick` resets its gesture
    // detector on every recomposition, dropping a click whose press already changed selection.
    val rowInteractionSource = remember { MutableInteractionSource() }

    LaunchedEffect(isRenaming) {
        if (isRenaming) renameFocusRequester.requestFocus()
    }

    Box(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(
                    if (isSelected || isMultiSelected) {
                        AppColors.surfaceColor(AppColors.Elevation.SELECTED)
                    } else {
                        Color.Transparent
                    },
                    RoundedCornerShape(4.dp),
                )
                .then(
                    if (!isRenaming) {
                        // Highlight on press, like VS Code/IntelliJ; the click below still runs on release.
                        Modifier.pointerInput(node) {
                            awaitPointerEventScope {
                                while (true) {
                                    val event = awaitPointerEvent(PointerEventPass.Initial)
                                    val modifiers = event.keyboardModifiers
                                    if (event.type == PointerEventType.Press &&
                                        event.buttons.isPrimaryPressed &&
                                        !modifiers.isCtrlPressed &&
                                        !modifiers.isMetaPressed &&
                                        !modifiers.isShiftPressed
                                    ) {
                                        currentOnPress(node)
                                    }
                                }
                            }
                        }
                    } else {
                        Modifier
                    },
                )
                .then(
                    if (!isRenaming) {
                        // Plain click: select a single item, clearing multi-selection; folders also expand/collapse.
                        Modifier.onClick(
                            interactionSource = rowInteractionSource,
                            matcher = PointerMatcher.mouse(PointerButton.Primary),
                            keyboardModifiers = { !isCtrlPressed && !isMetaPressed && !isShiftPressed },
                            onClick = {
                                onSelectFile(node, WorkspaceClickKind.SINGLE)
                                if (node is WorkspaceFolderNode) onToggleExpand(node.file.absolutePath)
                            },
                        )
                    } else {
                        Modifier
                    },
                )
                .then(
                    if (!isRenaming) {
                        // Cmd/Ctrl+Click: toggle this item in/out of the multi-selection.
                        Modifier.onClick(
                            interactionSource = rowInteractionSource,
                            matcher = PointerMatcher.mouse(PointerButton.Primary),
                            keyboardModifiers = { isCtrlPressed || isMetaPressed },
                            onClick = { onSelectFile(node, WorkspaceClickKind.TOGGLE) },
                        )
                    } else {
                        Modifier
                    },
                )
                .then(
                    if (!isRenaming) {
                        // Shift+Click: select the range between the last-selected item and this one.
                        Modifier.onClick(
                            interactionSource = rowInteractionSource,
                            matcher = PointerMatcher.mouse(PointerButton.Primary),
                            keyboardModifiers = { isShiftPressed },
                            onClick = { onSelectFile(node, WorkspaceClickKind.RANGE) },
                        )
                    } else {
                        Modifier
                    },
                )
                .then(
                    if (!isRenaming) {
                        Modifier.onClick(
                            interactionSource = rowInteractionSource,
                            matcher = PointerMatcher.mouse(PointerButton.Secondary),
                            onClick = { isContextMenuVisible = true },
                        )
                    } else {
                        Modifier
                    },
                )
                .padding(start = (depth * 14 + 8).dp, top = Spacing.micro, bottom = Spacing.micro, end = Spacing.small)
                .pointerHoverIcon(PointerIcon.Hand)
                .semantics { selected = isSelected || isMultiSelected }
                .testTag("workspace-node:${node.file.absolutePath}"),

            horizontalArrangement = Arrangement.spacedBy(Spacing.extraSmall),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            when (node) {
                is WorkspaceFolderNode -> {
                    Icon(
                        if (isExpanded) Icons.Default.KeyboardArrowDown else Icons.AutoMirrored.Filled.KeyboardArrowRight,
                        contentDescription = null,
                        tint = AppColors.secondaryIconColor(),
                        modifier = Modifier.size(14.dp),
                    )
                    Icon(
                        if (isExpanded) Icons.Default.FolderOpen else Icons.Default.Folder,
                        contentDescription = null,
                        tint = AppColors.secondaryIconColor(),
                        modifier = Modifier.size(16.dp),
                    )
                }

                is WorkspaceFileNode -> {
                    Spacer(Modifier.size(14.dp))
                    fileTypeIcon(
                        fileName = node.file.name,
                        size = 14.dp,
                    )
                }
            }

            if (isRenaming) {
                // ── Inline rename field ────────────────────────────────
                BasicTextField(
                    value = renameText,
                    onValueChange = onRenameTextChange,
                    singleLine = true,
                    textStyle = AppTextStyles.caption.copy(
                        color = MaterialTheme.colorScheme.onSurface,
                        fontWeight = if (node is WorkspaceFolderNode) FontWeight.SemiBold else FontWeight.Normal,
                    ),
                    cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                    modifier = Modifier
                        .weight(1f)
                        .background(
                            AppColors.surfaceColor(AppColors.Elevation.EMPHASIS),
                            RoundedCornerShape(3.dp),
                        )
                        .padding(horizontal = Spacing.extraSmall, vertical = Spacing.micro)
                        .focusRequester(renameFocusRequester)
                        .onKeyEvent { event ->
                            when (event.key) {
                                Key.Enter -> {
                                    onConfirmRename(node)
                                    true
                                }

                                Key.Escape -> {
                                    onCancelRename()
                                    true
                                }

                                else -> false
                            }
                        },
                )
                // Confirm / cancel micro-buttons
                IconButton(
                    onClick = { onConfirmRename(node) },
                    modifier = Modifier.size(20.dp).pointerHoverIcon(PointerIcon.Hand),
                ) {
                    Icon(
                        Icons.Default.DriveFileRenameOutline,
                        contentDescription = stringResource("action.rename"),
                        tint = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.size(13.dp),
                    )
                }
                IconButton(
                    onClick = onCancelRename,
                    modifier = Modifier.size(20.dp).pointerHoverIcon(PointerIcon.Hand),
                ) {
                    Icon(
                        Icons.Default.Close,
                        contentDescription = stringResource("action.cancel"),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(12.dp),
                    )
                }
            } else {
                workspaceGitRowLabel(
                    decoration = gitDecoration,
                    modifier = Modifier.weight(1f),
                ) {
                    Text(
                        text = node.displayName,
                        style = AppTextStyles.caption,
                        fontWeight = if (node is WorkspaceFolderNode) FontWeight.SemiBold else FontWeight.Normal,
                        color = gitNameColor(gitDecoration) ?: MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }

        // ── Context menu ───────────────────────────────────────────────
        dropdownMenu(
            expanded = isContextMenuVisible && !isRenaming,
            onDismissRequest = { isContextMenuVisible = false },
            offset = DpOffset(x = 0.dp, y = 0.dp),
        ) {
            if (isMultiSelected && selectedCount > 1) {
                // ── Bulk action menu for the active multi-selection ─────
                DropdownMenuItem(
                    text = { Text(stringResource("agents.view.workspace.delete.selected", selectedCount.toString()), color = MaterialTheme.colorScheme.error) },
                    leadingIcon = { Icon(Icons.Default.Delete, null, modifier = Modifier.size(16.dp), tint = MaterialTheme.colorScheme.error) },
                    onClick = {
                        onRequestDelete(node)
                        isContextMenuVisible = false
                    },
                    modifier = Modifier.pointerHoverIcon(PointerIcon.Hand),
                )
            } else {
                when (node) {
                    is WorkspaceFolderNode -> {
                        DropdownMenuItem(
                            text = { Text(stringResource("agents.view.workspace.new.file.here")) },
                            leadingIcon = { Icon(Icons.AutoMirrored.Filled.InsertDriveFile, null, modifier = Modifier.size(16.dp)) },
                            onClick = {
                                onNewFileHere(node.file)
                                isContextMenuVisible = false
                            },
                            modifier = Modifier.pointerHoverIcon(PointerIcon.Hand),
                        )
                        DropdownMenuItem(
                            text = { Text(stringResource("agents.view.workspace.new.subfolder")) },
                            leadingIcon = { Icon(Icons.Default.CreateNewFolder, null, modifier = Modifier.size(16.dp)) },
                            onClick = {
                                onNewSubfolderHere(node.file)
                                isContextMenuVisible = false
                            },
                            modifier = Modifier.pointerHoverIcon(PointerIcon.Hand),
                        )
                        HorizontalDivider()
                        if (!isWorkspaceRoot) {
                            DropdownMenuItem(
                                text = { Text(stringResource("action.rename")) },
                                leadingIcon = { Icon(Icons.Default.DriveFileRenameOutline, null, modifier = Modifier.size(16.dp)) },
                                onClick = {
                                    onStartRename(node)
                                    isContextMenuVisible = false
                                },
                                modifier = Modifier.pointerHoverIcon(PointerIcon.Hand),
                            )
                        }
                        DropdownMenuItem(
                            text = { Text(stringResource("agents.view.workdir.open")) },
                            leadingIcon = { Icon(Icons.Default.FolderOpen, null, modifier = Modifier.size(16.dp)) },
                            onClick = {
                                runCatching { Desktop.getDesktop().open(node.file) }
                                isContextMenuVisible = false
                            },
                            modifier = Modifier.pointerHoverIcon(PointerIcon.Hand),
                        )
                        DropdownMenuItem(
                            text = { Text(stringResource("agents.view.workspace.open.terminal")) },
                            leadingIcon = { Icon(Icons.Default.Terminal, null, modifier = Modifier.size(16.dp)) },
                            onClick = {
                                onOpenTerminal(node.file)
                                isContextMenuVisible = false
                            },
                            modifier = Modifier.pointerHoverIcon(PointerIcon.Hand),
                        )
                        DropdownMenuItem(
                            text = { Text(stringResource("agents.view.workspace.copy.path")) },
                            leadingIcon = { Icon(Icons.Default.ContentCopy, null, modifier = Modifier.size(16.dp)) },
                            onClick = {
                                workspaceCopyToClipboard(node.file.absolutePath)
                                isContextMenuVisible = false
                            },
                            modifier = Modifier.pointerHoverIcon(PointerIcon.Hand),
                        )
                        if (onFindInFolder != null) {
                            DropdownMenuItem(
                                text = { Text(stringResource("agents.search.findInFolder")) },
                                leadingIcon = { Icon(Icons.Default.Search, null, modifier = Modifier.size(16.dp)) },
                                onClick = {
                                    onFindInFolder(node.file)
                                    isContextMenuVisible = false
                                },
                                modifier = Modifier.pointerHoverIcon(PointerIcon.Hand),
                            )
                        }
                        if (!isWorkspaceRoot) {
                            HorizontalDivider()
                            DropdownMenuItem(
                                text = { Text(stringResource("action.delete"), color = MaterialTheme.colorScheme.error) },
                                leadingIcon = { Icon(Icons.Default.Delete, null, modifier = Modifier.size(16.dp), tint = MaterialTheme.colorScheme.error) },
                                onClick = {
                                    onRequestDelete(node)
                                    isContextMenuVisible = false
                                },
                                modifier = Modifier.pointerHoverIcon(PointerIcon.Hand),
                            )
                        }
                    }

                    is WorkspaceFileNode -> {
                        DropdownMenuItem(
                            text = { Text(stringResource("action.rename")) },
                            leadingIcon = { Icon(Icons.Default.DriveFileRenameOutline, null, modifier = Modifier.size(16.dp)) },
                            onClick = {
                                onStartRename(node)
                                isContextMenuVisible = false
                            },
                            modifier = Modifier.pointerHoverIcon(PointerIcon.Hand),
                        )
                        DropdownMenuItem(
                            text = { Text(stringResource("agents.view.workspace.duplicate")) },
                            leadingIcon = { Icon(Icons.Default.ContentCopy, null, modifier = Modifier.size(16.dp)) },
                            onClick = {
                                onDuplicate(node)
                                isContextMenuVisible = false
                            },
                            modifier = Modifier.pointerHoverIcon(PointerIcon.Hand),
                        )
                        HorizontalDivider()
                        DropdownMenuItem(
                            text = { Text(stringResource("agents.view.workspace.open.file")) },
                            leadingIcon = { Icon(Icons.AutoMirrored.Filled.InsertDriveFile, null, modifier = Modifier.size(16.dp)) },
                            onClick = {
                                runCatching { Desktop.getDesktop().open(node.file) }
                                isContextMenuVisible = false
                            },
                            modifier = Modifier.pointerHoverIcon(PointerIcon.Hand),
                        )
                        DropdownMenuItem(
                            text = { Text(stringResource("agents.view.workspace.open.folder")) },
                            leadingIcon = { Icon(Icons.Default.FolderOpen, null, modifier = Modifier.size(16.dp)) },
                            onClick = {
                                runCatching { Desktop.getDesktop().open(node.file.parentFile) }
                                isContextMenuVisible = false
                            },
                            modifier = Modifier.pointerHoverIcon(PointerIcon.Hand),
                        )
                        DropdownMenuItem(
                            text = { Text(stringResource("agents.view.workspace.open.terminal")) },
                            leadingIcon = { Icon(Icons.Default.Terminal, null, modifier = Modifier.size(16.dp)) },
                            onClick = {
                                node.file.parentFile?.let(onOpenTerminal)
                                isContextMenuVisible = false
                            },
                            modifier = Modifier.pointerHoverIcon(PointerIcon.Hand),
                        )
                        DropdownMenuItem(
                            text = { Text(stringResource("agents.view.workspace.copy.path")) },
                            leadingIcon = { Icon(Icons.Default.ContentCopy, null, modifier = Modifier.size(16.dp)) },
                            onClick = {
                                workspaceCopyToClipboard(node.file.absolutePath)
                                isContextMenuVisible = false
                            },
                            modifier = Modifier.pointerHoverIcon(PointerIcon.Hand),
                        )
                        HorizontalDivider()
                        DropdownMenuItem(
                            text = { Text(stringResource("action.delete"), color = MaterialTheme.colorScheme.error) },
                            leadingIcon = { Icon(Icons.Default.Delete, null, modifier = Modifier.size(16.dp), tint = MaterialTheme.colorScheme.error) },
                            onClick = {
                                onRequestDelete(node)
                                isContextMenuVisible = false
                            },
                            modifier = Modifier.pointerHoverIcon(PointerIcon.Hand),
                        )
                    }
                }
            }
        }
    }
}

// ── Multi-selection helpers ───────────────────────────────────────────────────

/** Describes how a click on a workspace row should affect the selection. */
private enum class WorkspaceClickKind { SINGLE, TOGGLE, RANGE }

/**
 * Applies the effect of a click on [node] to the selection state.
 *
 * - [WorkspaceClickKind.SINGLE]: clears the multi-selection; opens the file preview if [node]
 *   is a file (folders only toggle expansion, handled by the caller).
 * - [WorkspaceClickKind.TOGGLE] (Cmd/Ctrl+Click): adds/removes [node] from the multi-selection.
 * - [WorkspaceClickKind.RANGE] (Shift+Click): selects every visible row between the last
 *   selected/toggled row and [node].
 */
private fun handleWorkspaceClick(
    node: WorkspaceNode,
    kind: WorkspaceClickKind,
    renderItems: List<WorkspaceRenderItem>,
    selectedPaths: MutableMap<String, Boolean>,
    lastSelectedPath: String?,
    onLastSelectedPathChange: (String) -> Unit,
    onSelectSingleFile: (File?) -> Unit,
) {
    val path = node.file.absolutePath
    when (kind) {
        WorkspaceClickKind.SINGLE -> {
            selectedPaths.clear()
            onLastSelectedPathChange(path)
            if (node is WorkspaceFileNode) onSelectSingleFile(node.file)
        }

        WorkspaceClickKind.TOGGLE -> {
            if (selectedPaths[path] == true) {
                selectedPaths.remove(path)
            } else {
                selectedPaths[path] = true
            }
            onLastSelectedPathChange(path)
        }

        WorkspaceClickKind.RANGE -> {
            val anchorIndex = lastSelectedPath?.let { anchor -> renderItems.indexOfFirst { it.node.file.absolutePath == anchor } } ?: -1
            val targetIndex = renderItems.indexOfFirst { it.node.file.absolutePath == path }
            if (anchorIndex < 0 || targetIndex < 0) {
                selectedPaths[path] = true
            } else {
                val range = if (anchorIndex <= targetIndex) anchorIndex..targetIndex else targetIndex..anchorIndex
                range.forEach { i -> selectedPaths[renderItems[i].node.file.absolutePath] = true }
            }
            onLastSelectedPathChange(path)
        }
    }
}

// ── Render list builder ───────────────────────────────────────────────────────

private fun buildWorkspaceRenderList(
    nodes: List<WorkspaceNode>,
    depth: Int,
    expandedPaths: Map<String, Boolean>,
): List<WorkspaceRenderItem> {
    val result = mutableListOf<WorkspaceRenderItem>()
    for (node in nodes) {
        result += WorkspaceRenderItem(node, depth)
        if (node is WorkspaceFolderNode && expandedPaths[node.file.absolutePath] == true) {
            result += buildWorkspaceRenderList(loadWorkspaceChildren(node.file), depth + 1, expandedPaths)
        }
    }
    return result
}

/** Adds the workspace folder itself as the top row, with its contents nested underneath. */
private fun buildWorkspaceTree(
    root: WorkspaceFolderNode,
    rootChildren: List<WorkspaceNode>,
    expandedPaths: Map<String, Boolean>,
): List<WorkspaceRenderItem> = buildList {
    add(WorkspaceRenderItem(root, depth = 0))
    if (expandedPaths[root.file.absolutePath] == true) {
        addAll(buildWorkspaceRenderList(rootChildren, depth = 1, expandedPaths = expandedPaths))
    }
}

// ── File system helpers ───────────────────────────────────────────────────────

private fun loadWorkspaceChildren(dir: File): List<WorkspaceNode> {
    if (!dir.exists() || !dir.isDirectory) return emptyList()
    val files = dir.listFiles() ?: return emptyList()
    return files
        .sortedWith(compareBy<File> { !it.isDirectory }.thenBy { it.name.lowercase() })
        .map { if (it.isDirectory) WorkspaceFolderNode(it) else WorkspaceFileNode(it) }
}

/**
 * Lazily watches only the directories the user has expanded in the workspace tree (plus the
 * root), mirroring `expandedPaths` — registering a native watch on expand, cancelling it on
 * collapse. Keeps watch resources proportional to what's visible, instead of the whole tree
 * (which for real projects can mean tens of thousands of dirs under `node_modules`, `.git`, etc.).
 *
 * [register]/[unregister] run on the UI thread while [run] drives the blocking event loop on
 * an IO thread, so both maps are [java.util.concurrent.ConcurrentHashMap] — they're genuinely
 * mutated from both.
 */
private class WorkspaceWatcher(root: File) {
    private val watchService = FileSystems.getDefault().newWatchService()
    private val keysByPath = java.util.concurrent.ConcurrentHashMap<Path, WatchKey>()
    private val pathsByKey = java.util.concurrent.ConcurrentHashMap<WatchKey, Path>()

    init {
        register(root.toPath())
    }

    /** Starts watching [path] for create/delete/modify events, if not already watched. No-op if [path] no longer exists or the watch service is closed. */
    fun register(path: Path) {
        if (keysByPath.containsKey(path)) return
        runCatching {
            val key = path.register(
                watchService,
                StandardWatchEventKinds.ENTRY_CREATE,
                StandardWatchEventKinds.ENTRY_DELETE,
                StandardWatchEventKinds.ENTRY_MODIFY,
            )
            keysByPath[path] = key
            pathsByKey[key] = path
        }.onFailure { e ->
            log.warn("Failed to register workspace file watch for {}: {}", path, e.message)
        }
    }

    /** Stops watching [path] (e.g. the folder was just collapsed in the UI). No-op if it wasn't registered. */
    fun unregister(path: Path) {
        keysByPath.remove(path)?.let { key ->
            key.cancel()
            pathsByKey.remove(key)
        }
    }

    /**
     * Blocks the calling thread, invoking [onChange] with the changed paths whenever events
     * arrive for any currently-registered directory (the directory itself after an overflow). Intended to be called via
     * `runInterruptible` on an IO dispatcher so cancellation interrupts the blocking
     * [java.nio.file.WatchService.take] call and stops watching cleanly.
     */
    fun run(onChange: (List<Path>) -> Unit) {
        try {
            while (true) {
                val key = watchService.take()
                val folder = pathsByKey[key]
                val events = key.pollEvents()
                if (folder != null) {
                    val changed = events.mapNotNull { event ->
                        // On overflow the individual events are lost, so report the whole folder.
                        if (event.kind() == StandardWatchEventKinds.OVERFLOW) folder else (event.context() as? Path)?.let(folder::resolve)
                    }
                    if (changed.isNotEmpty()) onChange(changed)
                }
                if (!key.reset()) {
                    pathsByKey.remove(key)?.let { keysByPath.remove(it) }
                }
            }
        } catch (_: InterruptedException) {
            // Expected when the watching coroutine is cancelled.
        } catch (_: ClosedWatchServiceException) {
            // Expected when close() runs concurrently.
        } catch (e: Exception) {
            log.warn("Workspace watcher stopped unexpectedly", e)
        }
    }

    /** Closes the underlying watch service, unblocking any in-progress [run] call. Safe to call more than once. */
    fun close() {
        runCatching { watchService.close() }
    }
}

private fun workspaceCopyToClipboard(text: String) {
    runCatching { Toolkit.getDefaultToolkit().systemClipboard.setContents(StringSelection(text), null) }
}

private fun VcsStatusSnapshot.decorationFor(node: WorkspaceNode): WorkspaceGitDecoration {
    if (this === VcsStatusSnapshot.EMPTY) return WorkspaceGitDecoration.NONE
    val path = node.file.toPath().toAbsolutePath().normalize()
    return when (node) {
        is WorkspaceFileNode -> statusOf(path)?.let { WorkspaceGitDecoration(status = it) } ?: WorkspaceGitDecoration.NONE

        is WorkspaceFolderNode -> WorkspaceGitDecoration(
            status = statusOf(path)?.takeIf { it == VcsFileStatus.UNTRACKED },
            hasFolderChanges = isDirtyFolder(path),
            repo = repos[path],
        )
    }
}
