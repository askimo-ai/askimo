/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.view

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.automirrored.filled.ViewList
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DriveFileRenameOutline
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.OpenInNew
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Sort
import androidx.compose.material.icons.outlined.PushPin
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import io.askimo.core.agent.domain.Workspace
import io.askimo.core.db.DatabaseManager
import io.askimo.ui.agent.model.MAX_RECENT_WORKSPACES
import io.askimo.ui.agent.model.WorkspaceEntry
import io.askimo.ui.agent.run.state.AgentRunManager
import io.askimo.ui.common.components.primaryButton
import io.askimo.ui.common.components.secondaryButton
import io.askimo.ui.common.dialog.chooseWorkspaceDirectory
import io.askimo.ui.common.i18n.stringResource
import io.askimo.ui.common.theme.AppColors
import io.askimo.ui.common.theme.AppComponents
import io.askimo.ui.common.theme.AppComponents.dropdownMenu
import io.askimo.ui.common.theme.AppTextStyles
import io.askimo.ui.common.theme.Spacing
import io.askimo.ui.common.ui.TooltipPlacement
import io.askimo.ui.common.ui.themedTooltip
import io.askimo.ui.common.window.LocalAgentWindowLauncher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.awt.Desktop
import java.io.File

/**
 * The workspace picker in the Agent header. A [showAllRequestKey] above zero that changes opens the gallery,
 * as File > Switch Workspace > All Workspaces… does. [onWorkspacesChanged] runs after a workspace is added,
 * cloned, renamed, pinned or removed here. The New button adds a folder, or clones a Git repository and opens it.
 */
@Composable
internal fun agentWorkspaceSwitcher(
    currentWorkspace: Workspace,
    onSelectWorkspace: (File) -> Unit,
    modifier: Modifier = Modifier,
    showAllRequestKey: Int = 0,
    onWorkspacesChanged: () -> Unit = {},
) {
    val scope = rememberCoroutineScope()
    val workspaceRepository = remember { DatabaseManager.getInstance().getWorkspaceRepository() }
    val addWorkspaceDialogTitle = stringResource("agents.view.workspace.switcher.add")
    var workspaces by remember { mutableStateOf<List<WorkspaceEntry>>(emptyList()) }
    var refreshKey by remember { mutableStateOf(0) }
    var isWorkspaceMenuVisible by remember { mutableStateOf(false) }
    var isGalleryVisible by remember { mutableStateOf(false) }
    var isCloneDialogVisible by remember { mutableStateOf(false) }
    var renameTarget by remember { mutableStateOf<Workspace?>(null) }
    var renameText by remember { mutableStateOf("") }
    var removeTarget by remember { mutableStateOf<Workspace?>(null) }
    var searchText by remember { mutableStateOf("") }
    var isShowingPinnedOnly by remember { mutableStateOf(false) }
    var isSortedByName by remember { mutableStateOf(false) }
    var isSortMenuExpanded by remember { mutableStateOf(false) }

    val currentOnWorkspacesChanged by rememberUpdatedState(onWorkspacesChanged)
    LaunchedEffect(refreshKey, currentWorkspace.id) {
        workspaces = withContext(Dispatchers.IO) {
            workspaceRepository.findAll().map { workspace ->
                WorkspaceEntry(workspace, File(workspace.path).isDirectory)
            }
        }
        if (refreshKey > 0) currentOnWorkspacesChanged()
    }

    fun selectWorkspace(workspace: Workspace) {
        if (workspace.id != currentWorkspace.id) onSelectWorkspace(File(workspace.path))
        isWorkspaceMenuVisible = false
        isGalleryVisible = false
    }

    fun openGallery() {
        isWorkspaceMenuVisible = false
        searchText = ""
        isShowingPinnedOnly = false
        isGalleryVisible = true
    }

    LaunchedEffect(showAllRequestKey) {
        if (showAllRequestKey > 0) openGallery()
    }

    fun addWorkspace() {
        chooseWorkspaceDirectory(currentWorkspace.path, addWorkspaceDialogTitle)?.let { directory ->
            onSelectWorkspace(directory)
            isGalleryVisible = false
            refreshKey++
        }
    }

    fun openCloneDialog() {
        isCloneDialogVisible = true
    }

    val recentWorkspaces = remember(workspaces, currentWorkspace.id) {
        workspaces
            .filterNot { it.workspace.id == currentWorkspace.id }
            .sortedByDescending { it.workspace.lastUsedAt }
            .take(MAX_RECENT_WORKSPACES)
    }
    BoxWithConstraints(modifier = modifier) {
        val isCompact = maxWidth < 580.dp
        val currentWorkspaceWidth = minOf(maxWidth * if (isCompact) 0.58f else 0.38f, 300.dp)

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Spacing.small),
        ) {
            Box {
                currentWorkspaceHeader(
                    workspace = currentWorkspace,
                    isRunning = AgentRunManager.isWorkspaceRunning(currentWorkspace.id),
                    isDirectory = File(currentWorkspace.path).isDirectory,
                    expanded = isWorkspaceMenuVisible,
                    onClick = { isWorkspaceMenuVisible = true },
                    modifier = Modifier.width(currentWorkspaceWidth),
                )
                workspaceMenu(
                    expanded = isWorkspaceMenuVisible,
                    recentWorkspaces = recentWorkspaces,
                    totalCount = workspaces.size,
                    width = currentWorkspaceWidth,
                    onDismiss = { isWorkspaceMenuVisible = false },
                    onSelect = ::selectWorkspace,
                    onRemove = { workspace ->
                        isWorkspaceMenuVisible = false
                        removeTarget = workspace
                    },
                    onShowAll = ::openGallery,
                )
            }
            Row(
                modifier = Modifier.weight(1f),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Spacing.extraSmall),
            ) {
                newWorkspaceButton(
                    onAddFolder = ::addWorkspace,
                    onCloneRepository = ::openCloneDialog,
                    isCompact = isCompact,
                )
                Spacer(Modifier.weight(1f))
            }
        }
    }

    if (isGalleryVisible) {
        val filteredWorkspaces = remember(workspaces, searchText, isShowingPinnedOnly, isSortedByName) {
            val filtered = workspaces.filter { entry ->
                (!isShowingPinnedOnly || entry.workspace.isPinned) &&
                    (
                        searchText.isBlank() ||
                            entry.workspace.name.contains(searchText, ignoreCase = true) ||
                            entry.workspace.path.contains(searchText, ignoreCase = true)
                        )
            }
            if (isSortedByName) {
                filtered.sortedWith(
                    compareByDescending<WorkspaceEntry> { it.workspace.isPinned }
                        .thenBy { it.workspace.name.lowercase() },
                )
            } else {
                filtered
            }
        }
        AppComponents.scaffoldDialogLazyColumn(
            onDismissRequest = { isGalleryVisible = false },
            modifier = Modifier.allWorkspacesDialogSize(),
            width = ALL_WORKSPACES_DIALOG_MAX_WIDTH,
            properties = DialogProperties(),
            itemSpacing = Spacing.extraSmall,
            title = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(stringResource("agents.view.workspace.switcher.all", workspaces.size.toString()))
                        Text(
                            currentWorkspace.path,
                            style = AppTextStyles.hint,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    newWorkspaceButton(
                        onAddFolder = ::addWorkspace,
                        onCloneRepository = ::openCloneDialog,
                    )
                }
            },
            stickyHeader = {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(Spacing.small),
                ) {
                    OutlinedTextField(
                        value = searchText,
                        onValueChange = { searchText = it },
                        modifier = Modifier.weight(1f),
                        singleLine = true,
                        placeholder = { Text(stringResource("agents.view.workspace.switcher.search")) },
                        leadingIcon = { Icon(Icons.Default.Search, null) },
                        colors = AppColors.outlinedTextFieldColors(),
                    )
                    AppComponents.filterChip(
                        label = stringResource("agents.view.workspace.switcher.filter.all"),
                        selected = !isShowingPinnedOnly,
                        onClick = { isShowingPinnedOnly = false },
                    )
                    AppComponents.filterChip(
                        label = stringResource("agents.view.workspace.switcher.section.pinned"),
                        selected = isShowingPinnedOnly,
                        onClick = { isShowingPinnedOnly = true },
                    )
                    Box {
                        TextButton(
                            onClick = { isSortMenuExpanded = true },
                            modifier = Modifier.pointerHoverIcon(PointerIcon.Hand),
                            contentPadding = PaddingValues(horizontal = Spacing.small, vertical = Spacing.extraSmall),
                        ) {
                            Icon(Icons.Default.Sort, null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(Spacing.extraSmall))
                            Text(
                                stringResource(
                                    "agents.view.workspace.switcher.sort",
                                    stringResource(
                                        if (isSortedByName) {
                                            "agents.view.workspace.switcher.sort.name"
                                        } else {
                                            "agents.view.workspace.switcher.sort.recent"
                                        },
                                    ),
                                ),
                            )
                        }
                        dropdownMenu(
                            expanded = isSortMenuExpanded,
                            onDismissRequest = { isSortMenuExpanded = false },
                        ) {
                            DropdownMenuItem(
                                text = { Text(stringResource("agents.view.workspace.switcher.sort.recent")) },
                                onClick = {
                                    isSortedByName = false
                                    isSortMenuExpanded = false
                                },
                            )
                            DropdownMenuItem(
                                text = { Text(stringResource("agents.view.workspace.switcher.sort.name")) },
                                onClick = {
                                    isSortedByName = true
                                    isSortMenuExpanded = false
                                },
                            )
                        }
                    }
                }
            },
        ) {
            if (filteredWorkspaces.isEmpty()) {
                item {
                    Box(
                        modifier = Modifier.fillMaxWidth().height(160.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            stringResource("agents.view.workspace.switcher.empty"),
                            style = AppTextStyles.body,
                            color = AppColors.tertiaryIconColor(),
                        )
                    }
                }
            } else {
                workspaceListItems(
                    entries = filteredWorkspaces,
                    currentWorkspaceId = currentWorkspace.id,
                    onSelect = ::selectWorkspace,
                    onPin = { workspace ->
                        scope.launch {
                            withContext(Dispatchers.IO) {
                                workspaceRepository.setPinned(workspace.id, !workspace.isPinned)
                            }
                            refreshKey++
                        }
                    },
                    onRename = { workspace ->
                        renameText = workspace.name
                        renameTarget = workspace
                    },
                    onReveal = { workspace -> Desktop.getDesktop().open(File(workspace.path)) },
                    onRemove = { workspace -> removeTarget = workspace },
                )
            }
        }
    }

    if (isCloneDialogVisible) {
        agentCloneRepositoryDialog(
            workspacePath = currentWorkspace.path,
            onCloned = { directory ->
                isCloneDialogVisible = false
                isGalleryVisible = false
                onSelectWorkspace(directory)
                refreshKey++
            },
            onDismiss = { isCloneDialogVisible = false },
        )
    }

    renameTarget?.let { target ->
        val focusRequester = remember { FocusRequester() }
        AppComponents.alertDialog(
            onDismissRequest = { renameTarget = null },
            confirmButton = {
                primaryButton(
                    enabled = renameText.isNotBlank(),
                    onClick = {
                        val renamed = renameText.trim()
                        scope.launch {
                            check(withContext(Dispatchers.IO) { workspaceRepository.rename(target.id, renamed) }) {
                                "Workspace could not be renamed: ${target.id}"
                            }
                            renameTarget = null
                            refreshKey++
                        }
                    },
                ) { Text(stringResource("action.rename")) }
            },
            dismissButton = {
                secondaryButton(onClick = { renameTarget = null }) { Text(stringResource("action.cancel")) }
            },
            title = { Text(stringResource("agents.view.workspace.switcher.rename")) },
            text = {
                OutlinedTextField(
                    value = renameText,
                    onValueChange = { renameText = it },
                    singleLine = true,
                    colors = AppColors.outlinedTextFieldColors(),
                    modifier = Modifier.fillMaxWidth().focusRequester(focusRequester),
                )
            },
        )
        LaunchedEffect(Unit) { focusRequester.requestFocus() }
    }

    removeTarget?.let { target ->
        removeWorkspaceDialog(
            workspace = target,
            onRemoved = {
                removeTarget = null
                refreshKey++
            },
            onDismiss = { removeTarget = null },
        )
    }
}

/** Test tags of the New button in [newWorkspaceButton] and of the two items of its menu. */
internal const val NEW_WORKSPACE_BUTTON_TAG = "agent.workspace.new"
internal const val NEW_WORKSPACE_FOLDER_TAG = "agent.workspace.new.folder"
internal const val NEW_WORKSPACE_CLONE_TAG = "agent.workspace.new.clone"

/**
 * The folder that the Clone dialog starts in: the one that holds the workspace at [workspacePath], where its sibling
 * projects usually are, or the user's home folder when that one is gone.
 */
internal fun cloneStartFolder(workspacePath: String): String = File(workspacePath).parentFile?.takeIf(File::isDirectory)?.path
    ?: System.getProperty("user.home")

/**
 * **New**: a button that opens a menu with the two ways to get a workspace, **Workspace from existing sources…**
 * ([onAddFolder]) and **Clone a Git repository…** ([onCloneRepository]). With [isCompact] the button shows only its
 * icon, and its name in a tooltip.
 */
@Composable
internal fun newWorkspaceButton(
    onAddFolder: () -> Unit,
    onCloneRepository: () -> Unit,
    modifier: Modifier = Modifier,
    isCompact: Boolean = false,
) {
    var isMenuVisible by remember { mutableStateOf(false) }
    val title = stringResource("agents.view.workspace.switcher.new.title")
    Box(modifier = modifier) {
        themedTooltip(text = if (isCompact) title else "") {
            primaryButton(onClick = { isMenuVisible = true }, modifier = Modifier.testTag(NEW_WORKSPACE_BUTTON_TAG)) {
                Icon(Icons.Default.Add, contentDescription = title, modifier = Modifier.size(18.dp))
                if (!isCompact) {
                    Spacer(Modifier.width(Spacing.extraSmall))
                    Text(stringResource("agents.view.workspace.switcher.new"), style = AppTextStyles.caption, maxLines = 1)
                }
                Icon(Icons.Default.ArrowDropDown, contentDescription = null, modifier = Modifier.size(18.dp))
            }
        }
        dropdownMenu(expanded = isMenuVisible, onDismissRequest = { isMenuVisible = false }) {
            DropdownMenuItem(
                text = { Text(stringResource("agents.view.workspace.switcher.new.folder")) },
                leadingIcon = { Icon(Icons.Default.FolderOpen, contentDescription = null, modifier = Modifier.size(18.dp)) },
                onClick = {
                    isMenuVisible = false
                    onAddFolder()
                },
                modifier = Modifier.pointerHoverIcon(PointerIcon.Hand).testTag(NEW_WORKSPACE_FOLDER_TAG),
            )
            DropdownMenuItem(
                text = { Text(stringResource("agents.view.workspace.switcher.new.clone")) },
                leadingIcon = { Icon(Icons.Default.CloudDownload, contentDescription = null, modifier = Modifier.size(18.dp)) },
                onClick = {
                    isMenuVisible = false
                    onCloneRepository()
                },
                modifier = Modifier.pointerHoverIcon(PointerIcon.Hand).testTag(NEW_WORKSPACE_CLONE_TAG),
            )
        }
    }
}

@Composable
private fun currentWorkspaceHeader(
    workspace: Workspace,
    isRunning: Boolean,
    isDirectory: Boolean,
    expanded: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val shape = RoundedCornerShape(12.dp)
    themedTooltip(text = stringResource("agents.view.workspace.switcher.title")) {
        Surface(
            modifier = modifier
                .height(46.dp)
                .clip(shape)
                .clickable(onClick = onClick)
                .pointerHoverIcon(PointerIcon.Hand),
            shape = shape,
            color = MaterialTheme.colorScheme.primaryContainer,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.55f)),
        ) {
            Row(
                modifier = Modifier.padding(horizontal = Spacing.small),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Spacing.small),
            ) {
                workspaceAvatarWithStatus(
                    workspace = workspace,
                    isRunning = isRunning,
                    isDirectory = isDirectory,
                    size = 30.dp,
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        workspace.name,
                        style = AppTextStyles.body,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        workspace.path,
                        style = AppTextStyles.hint,
                        color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.8f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (workspace.isPinned) {
                    Icon(
                        Icons.Default.PushPin,
                        contentDescription = stringResource("agents.view.workspace.switcher.pin"),
                        modifier = Modifier.size(14.dp),
                        tint = MaterialTheme.colorScheme.onPrimaryContainer,
                    )
                }
                Icon(
                    Icons.Default.ArrowDropDown,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onPrimaryContainer,
                    modifier = Modifier.rotate(if (expanded) 180f else 0f),
                )
            }
        }
    }
}

/** Test tag of the remove button on a recent workspace row in [workspaceMenu]. */
internal fun workspaceMenuRemoveTag(workspace: Workspace) = "agent.workspace.menu.remove.${workspace.id}"

/**
 * The workspace dropdown: recent workspaces (excluding the current one) and "All workspaces".
 * Hovering a recent row shows its full path in a tooltip (the row cuts long paths off) and a remove
 * button, disabled while that workspace's agent is running.
 * [onRemove] should ask for confirmation before removing.
 *
 * @param expanded whether the menu is shown.
 * @param recentWorkspaces recent workspaces to list, excluding the current one.
 * @param totalCount number of workspaces shown in the "All workspaces" item.
 * @param width width of the menu.
 * @param onDismiss called when the menu is dismissed.
 * @param onSelect called with the workspace chosen from the recent list.
 * @param onRemove called with the workspace whose remove button was clicked.
 * @param onShowAll called when "All workspaces" is chosen.
 * @param isWorkspaceRunning whether an agent run is in progress in the workspace with the given id.
 */
@Composable
internal fun workspaceMenu(
    expanded: Boolean,
    recentWorkspaces: List<WorkspaceEntry>,
    totalCount: Int,
    width: androidx.compose.ui.unit.Dp,
    onDismiss: () -> Unit,
    onSelect: (Workspace) -> Unit,
    onRemove: (Workspace) -> Unit,
    onShowAll: () -> Unit,
    isWorkspaceRunning: (workspaceId: String) -> Boolean = AgentRunManager::isWorkspaceRunning,
) {
    dropdownMenu(
        expanded = expanded,
        onDismissRequest = onDismiss,
        modifier = Modifier.width(width),
    ) {
        if (recentWorkspaces.isNotEmpty()) {
            Text(
                stringResource("agents.view.workspace.switcher.sort.recent"),
                modifier = Modifier.padding(horizontal = Spacing.medium, vertical = Spacing.extraSmall),
                style = AppTextStyles.hint,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            recentWorkspaces.forEach { entry ->
                val isRunning = isWorkspaceRunning(entry.workspace.id)
                val isMissing = !entry.isDirectory && !isRunning
                val hoverSource = remember { MutableInteractionSource() }
                val isHovered by hoverSource.collectIsHoveredAsState()
                // Anchored to the whole row so the tooltip sits beside the menu, clear of the remove button.
                // The path is cut off when long, and hidden while running or missing.
                themedTooltip(text = entry.workspace.path, placement = TooltipPlacement.RIGHT) {
                    DropdownMenuItem(
                        text = {
                            Column {
                                Text(
                                    entry.workspace.name,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    when {
                                        isRunning -> stringResource("agents.view.workspace.switcher.running")
                                        isMissing -> stringResource("agents.view.workspace.switcher.missing")
                                        else -> entry.workspace.path
                                    },
                                    style = AppTextStyles.hint,
                                    color = if (isMissing) {
                                        MaterialTheme.colorScheme.error
                                    } else {
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                    },
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        },
                        leadingIcon = {
                            workspaceAvatarWithStatus(
                                workspace = entry.workspace,
                                isRunning = isRunning,
                                isDirectory = entry.isDirectory,
                                size = 24.dp,
                            )
                        },
                        trailingIcon = {
                            // Fixed size so the row doesn't reflow when the remove button appears.
                            Box(modifier = Modifier.size(24.dp), contentAlignment = Alignment.Center) {
                                if (isHovered) {
                                    workspaceRemoveButton(
                                        tag = workspaceMenuRemoveTag(entry.workspace),
                                        isRunning = isRunning,
                                        onRemove = { onRemove(entry.workspace) },
                                    )
                                } else if (entry.workspace.isPinned) {
                                    Icon(
                                        Icons.Default.PushPin,
                                        contentDescription = null,
                                        modifier = Modifier.size(14.dp),
                                    )
                                }
                            }
                        },
                        onClick = { onSelect(entry.workspace) },
                        modifier = Modifier.hoverable(hoverSource).pointerHoverIcon(PointerIcon.Hand),
                    )
                }
            }
            HorizontalDivider(modifier = Modifier.padding(vertical = Spacing.extraSmall))
        }
        DropdownMenuItem(
            text = {
                Text(stringResource("agents.view.workspace.switcher.all", totalCount.toString()))
            },
            leadingIcon = {
                Icon(Icons.AutoMirrored.Filled.ViewList, contentDescription = null, modifier = Modifier.size(18.dp))
            },
            onClick = onShowAll,
            modifier = Modifier.pointerHoverIcon(PointerIcon.Hand),
        )
    }
}

/**
 * Size of the All workspaces dialog: fills the window width up to 640.dp, keeping a margin in narrow
 * windows, and at most 520.dp tall.
 */
@Composable
internal fun Modifier.allWorkspacesDialogSize(): Modifier = this
    .padding(horizontal = Spacing.large)
    .widthIn(max = ALL_WORKSPACES_DIALOG_MAX_WIDTH)
    .fillMaxWidth()
    .heightIn(max = 520.dp)

private val ALL_WORKSPACES_DIALOG_MAX_WIDTH = 640.dp

/** Test tag of a workspace row in [workspaceList]. */
internal fun workspaceListRowTag(workspace: Workspace) = "agent.workspace.list.row.${workspace.id}"

/**
 * The All workspaces list: one row per workspace with its name, path (full path in a tooltip), status
 * and a ⋮ menu to pin, rename, reveal or remove it. The current workspace is highlighted. Neither it nor
 * a workspace whose agent is running can be removed.
 *
 * @param entries workspaces to list.
 * @param currentWorkspaceId id of the current workspace, which is highlighted and cannot be removed.
 * @param onSelect called with the clicked workspace.
 * @param onPin called with the workspace to pin or unpin.
 * @param onRename called with the workspace to rename.
 * @param onReveal called with the workspace to reveal in the file manager.
 * @param onRemove called with the workspace to remove.
 * @param modifier modifier applied to the list.
 * @param isWorkspaceRunning whether an agent run is in progress in the workspace with the given id.
 */
@Composable
internal fun workspaceList(
    entries: List<WorkspaceEntry>,
    currentWorkspaceId: String,
    onSelect: (Workspace) -> Unit,
    onPin: (Workspace) -> Unit,
    onRename: (Workspace) -> Unit,
    onReveal: (Workspace) -> Unit,
    onRemove: (Workspace) -> Unit,
    modifier: Modifier = Modifier,
    isWorkspaceRunning: (workspaceId: String) -> Boolean = AgentRunManager::isWorkspaceRunning,
) {
    LazyColumn(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(Spacing.extraSmall),
    ) {
        workspaceListItems(entries, currentWorkspaceId, onSelect, onPin, onRename, onReveal, onRemove, isWorkspaceRunning)
    }
}

/** The rows of [workspaceList], for hosting them in another lazy list. */
internal fun LazyListScope.workspaceListItems(
    entries: List<WorkspaceEntry>,
    currentWorkspaceId: String,
    onSelect: (Workspace) -> Unit,
    onPin: (Workspace) -> Unit,
    onRename: (Workspace) -> Unit,
    onReveal: (Workspace) -> Unit,
    onRemove: (Workspace) -> Unit,
    isWorkspaceRunning: (workspaceId: String) -> Boolean = AgentRunManager::isWorkspaceRunning,
) {
    items(entries, key = { it.workspace.id }) { entry ->
        val isCurrent = entry.workspace.id == currentWorkspaceId
        val isRunning = isWorkspaceRunning(entry.workspace.id)
        workspaceListRow(
            entry = entry,
            selected = isCurrent,
            isRunning = isRunning,
            canRemove = !isCurrent && !isRunning,
            removeDisabledReason = when {
                isCurrent -> stringResource("agents.view.workspace.switcher.remove.current.disabled")
                isRunning -> stringResource("agents.view.workspace.switcher.remove.running.disabled")
                else -> ""
            },
            onSelect = { onSelect(entry.workspace) },
            onPin = { onPin(entry.workspace) },
            onRename = { onRename(entry.workspace) },
            onReveal = { onReveal(entry.workspace) },
            onRemove = { onRemove(entry.workspace) },
        )
    }
}

@Composable
private fun workspaceListRow(
    entry: WorkspaceEntry,
    selected: Boolean,
    isRunning: Boolean,
    canRemove: Boolean,
    removeDisabledReason: String,
    onSelect: () -> Unit,
    onPin: () -> Unit,
    onRename: () -> Unit,
    onReveal: () -> Unit,
    onRemove: () -> Unit,
) {
    val hoverSource = remember { MutableInteractionSource() }
    val isHovered by hoverSource.collectIsHoveredAsState()
    val tier = if (selected) AppColors.Elevation.SELECTED else AppColors.Elevation.RAISED
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .testTag(workspaceListRowTag(entry.workspace))
            .clip(MaterialTheme.shapes.medium)
            .background(if (selected || isHovered) AppColors.surfaceColor(tier) else Color.Transparent)
            .hoverable(hoverSource)
            .clickable(onClick = onSelect)
            .pointerHoverIcon(PointerIcon.Hand)
            .padding(horizontal = Spacing.medium, vertical = Spacing.small),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Spacing.small),
    ) {
        workspaceAvatar(entry.workspace, size = 32.dp)
        themedTooltip(text = entry.workspace.path, modifier = Modifier.weight(1f)) {
            Column {
                Text(
                    entry.workspace.name,
                    style = AppTextStyles.bodyCompact,
                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                    color = if (selected) AppColors.contentColorFor(tier) else MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    entry.workspace.path,
                    style = AppTextStyles.hint,
                    color = if (selected) {
                        AppColors.secondaryContentColorFor(tier)
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (isRunning) {
            Text(
                stringResource("agents.view.workspace.switcher.running"),
                style = AppTextStyles.hint,
                color = MaterialTheme.colorScheme.primary,
            )
        } else if (!entry.isDirectory) {
            Text(
                stringResource("agents.view.workspace.switcher.missing"),
                style = AppTextStyles.hint,
                color = MaterialTheme.colorScheme.error,
            )
        }
        if (entry.workspace.isPinned) {
            Icon(
                Icons.Default.PushPin,
                contentDescription = null,
                modifier = Modifier.size(14.dp),
                tint = AppColors.secondaryIconColor(),
            )
        }
        workspaceOverflowMenu(
            workspace = entry.workspace,
            canRemove = canRemove,
            onPin = onPin,
            onRename = onRename,
            onReveal = onReveal,
            onRemove = onRemove,
            removeDisabledReason = removeDisabledReason,
        )
    }
}

@Composable
private fun workspaceAvatar(workspace: Workspace, size: androidx.compose.ui.unit.Dp = 22.dp) {
    val avatarColors = AppColors.categoricalColors(AppColors.CategoricalHue.forKey(workspace.id))
    Surface(
        modifier = Modifier.size(size),
        shape = CircleShape,
        color = avatarColors.fill,
    ) {
        Box(contentAlignment = Alignment.Center) {
            Text(
                workspace.name.firstOrNull()?.uppercase() ?: "W",
                style = AppTextStyles.hint,
                fontWeight = FontWeight.SemiBold,
                color = avatarColors.onFill,
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun workspaceAvatarWithStatus(
    workspace: Workspace,
    isRunning: Boolean,
    isDirectory: Boolean,
    size: androidx.compose.ui.unit.Dp,
) {
    Box {
        workspaceAvatar(workspace, size)
        if (isRunning || !isDirectory) {
            Surface(
                modifier = Modifier.align(Alignment.BottomEnd).size(8.dp),
                shape = CircleShape,
                color = if (isRunning) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.surfaceVariant),
            ) {}
        }
    }
}

@Composable
private fun workspaceOverflowMenu(
    workspace: Workspace,
    canRemove: Boolean,
    onPin: () -> Unit,
    onRename: () -> Unit,
    onReveal: () -> Unit,
    onRemove: () -> Unit,
    removeDisabledReason: String,
) {
    var isExpanded by remember { mutableStateOf(false) }
    val windowLauncher = LocalAgentWindowLauncher.current
    Box {
        IconButton(
            onClick = { isExpanded = true },
            modifier = Modifier.size(24.dp).pointerHoverIcon(PointerIcon.Hand),
        ) {
            Icon(
                Icons.Default.MoreVert,
                contentDescription = stringResource("agents.view.workspace.switcher.title"),
                modifier = Modifier.size(16.dp),
            )
        }
        dropdownMenu(expanded = isExpanded, onDismissRequest = { isExpanded = false }) {
            DropdownMenuItem(
                text = {
                    Text(
                        stringResource(
                            if (workspace.isPinned) {
                                "agents.view.workspace.switcher.unpin"
                            } else {
                                "agents.view.workspace.switcher.pin"
                            },
                        ),
                    )
                },
                leadingIcon = {
                    Icon(
                        if (workspace.isPinned) Icons.Outlined.PushPin else Icons.Default.PushPin,
                        contentDescription = null,
                    )
                },
                onClick = {
                    isExpanded = false
                    onPin()
                },
                modifier = Modifier.pointerHoverIcon(PointerIcon.Hand),
            )
            DropdownMenuItem(
                text = { Text(stringResource("action.rename")) },
                leadingIcon = { Icon(Icons.Default.DriveFileRenameOutline, null) },
                onClick = {
                    isExpanded = false
                    onRename()
                },
                modifier = Modifier.pointerHoverIcon(PointerIcon.Hand),
            )
            DropdownMenuItem(
                text = { Text(stringResource("action.open")) },
                leadingIcon = { Icon(Icons.Default.OpenInNew, null) },
                onClick = {
                    isExpanded = false
                    onReveal()
                },
                enabled = File(workspace.path).isDirectory,
                modifier = Modifier.pointerHoverIcon(PointerIcon.Hand),
            )
            windowLauncher?.let { launcher ->
                DropdownMenuItem(
                    text = { Text(stringResource("agents.view.new.window")) },
                    leadingIcon = { Icon(Icons.AutoMirrored.Filled.OpenInNew, null) },
                    onClick = {
                        isExpanded = false
                        launcher.openInNewWindow(workspace)
                    },
                    enabled = File(workspace.path).isDirectory,
                    modifier = Modifier.pointerHoverIcon(PointerIcon.Hand),
                )
            }
            themedTooltip(text = removeDisabledReason) {
                DropdownMenuItem(
                    text = { Text(stringResource("action.remove")) },
                    leadingIcon = { Icon(Icons.Default.Delete, null, tint = AppColors.destructiveIconColor()) },
                    onClick = {
                        isExpanded = false
                        onRemove()
                    },
                    enabled = canRemove,
                    modifier = Modifier.pointerHoverIcon(PointerIcon.Hand),
                )
            }
        }
    }
}
