/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DriveFileRenameOutline
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.OpenInNew
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Sort
import androidx.compose.material.icons.outlined.PushPin
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import io.askimo.core.AppConstants.DOMAIN
import io.askimo.core.agent.domain.Workspace
import io.askimo.core.db.DatabaseManager
import io.askimo.ui.agent.state.WorkspaceStateStore
import io.askimo.ui.common.components.dangerButton
import io.askimo.ui.common.components.primaryButton
import io.askimo.ui.common.components.secondaryButton
import io.askimo.ui.common.i18n.stringResource
import io.askimo.ui.common.theme.AppColors
import io.askimo.ui.common.theme.AppComponents
import io.askimo.ui.common.theme.AppComponents.dropdownMenu
import io.askimo.ui.common.theme.AppTextStyles
import io.askimo.ui.common.theme.Spacing
import io.askimo.ui.common.ui.themedTooltip
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.awt.Desktop
import java.io.File
import java.net.URI
import javax.swing.JFileChooser

private data class WorkspaceEntry(val workspace: Workspace, val isDirectory: Boolean)

private const val MAX_RECENT_WORKSPACES = 5

private fun chooseWorkspaceDirectory(currentPath: String, dialogTitle: String): File? {
    val chooser = JFileChooser().apply {
        fileSelectionMode = JFileChooser.DIRECTORIES_ONLY
        currentDirectory = File(currentPath)
        this.dialogTitle = dialogTitle
    }
    return if (chooser.showOpenDialog(null) == JFileChooser.APPROVE_OPTION) chooser.selectedFile else null
}

@Composable
internal fun agentWorkspaceSwitcher(
    currentWorkspace: Workspace,
    onSelectWorkspace: (File) -> Unit,
    onNavigateToSkillsSettings: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val scope = rememberCoroutineScope()
    val workspaceRepository = remember { DatabaseManager.getInstance().getWorkspaceRepository() }
    val addWorkspaceDialogTitle = stringResource("agents.view.workspace.switcher.add")
    var workspaces by remember { mutableStateOf<List<WorkspaceEntry>>(emptyList()) }
    var refreshKey by remember { mutableStateOf(0) }
    var showWorkspaceMenu by remember { mutableStateOf(false) }
    var showGallery by remember { mutableStateOf(false) }
    var renameTarget by remember { mutableStateOf<Workspace?>(null) }
    var renameText by remember { mutableStateOf("") }
    var removeTarget by remember { mutableStateOf<Workspace?>(null) }
    var searchText by remember { mutableStateOf("") }
    var showPinnedOnly by remember { mutableStateOf(false) }
    var sortByName by remember { mutableStateOf(false) }
    var sortMenuExpanded by remember { mutableStateOf(false) }

    LaunchedEffect(refreshKey, currentWorkspace.id) {
        workspaces = withContext(Dispatchers.IO) {
            workspaceRepository.findAll().map { workspace ->
                WorkspaceEntry(workspace, File(workspace.path).isDirectory)
            }
        }
    }

    fun selectWorkspace(workspace: Workspace) {
        if (workspace.id != currentWorkspace.id) onSelectWorkspace(File(workspace.path))
        showWorkspaceMenu = false
        showGallery = false
    }

    fun openGallery() {
        showWorkspaceMenu = false
        searchText = ""
        showPinnedOnly = false
        showGallery = true
    }

    fun addWorkspace() {
        chooseWorkspaceDirectory(currentWorkspace.path, addWorkspaceDialogTitle)?.let { directory ->
            onSelectWorkspace(directory)
            showGallery = false
            refreshKey++
        }
    }

    val recentWorkspaces = remember(workspaces, currentWorkspace.id) {
        workspaces
            .filterNot { it.workspace.id == currentWorkspace.id }
            .sortedByDescending { it.workspace.lastUsedAt }
            .take(MAX_RECENT_WORKSPACES)
    }
    BoxWithConstraints(modifier = modifier) {
        val compact = maxWidth < 580.dp
        val currentWorkspaceWidth = minOf(maxWidth * if (compact) 0.58f else 0.38f, 300.dp)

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
                    expanded = showWorkspaceMenu,
                    onClick = { showWorkspaceMenu = true },
                    modifier = Modifier.width(currentWorkspaceWidth),
                )
                workspaceMenu(
                    expanded = showWorkspaceMenu,
                    recentWorkspaces = recentWorkspaces,
                    totalCount = workspaces.size,
                    width = currentWorkspaceWidth,
                    onDismiss = { showWorkspaceMenu = false },
                    onSelect = ::selectWorkspace,
                    onShowAll = ::openGallery,
                )
            }
            Row(
                modifier = Modifier.weight(1f),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Spacing.extraSmall),
            ) {
                themedTooltip(text = if (compact) addWorkspaceDialogTitle else "") {
                    primaryButton(onClick = ::addWorkspace) {
                        Icon(
                            Icons.Default.Add,
                            contentDescription = addWorkspaceDialogTitle,
                            modifier = Modifier.size(18.dp),
                        )
                        if (!compact) {
                            Spacer(Modifier.width(Spacing.extraSmall))
                            Text(addWorkspaceDialogTitle, maxLines = 1)
                        }
                    }
                }
                Spacer(Modifier.weight(1f))
                themedTooltip(text = stringResource("agents.view.docs.tooltip")) {
                    IconButton(
                        onClick = {
                            runCatching { Desktop.getDesktop().browse(URI("https://$DOMAIN/docs/desktop/skills/")) }
                        },
                        modifier = Modifier.size(36.dp).pointerHoverIcon(PointerIcon.Hand),
                    ) {
                        Icon(
                            Icons.Default.Info,
                            contentDescription = stringResource("agents.view.docs.tooltip"),
                            tint = AppColors.sidebarHeaderContentColor(),
                        )
                    }
                }
                TextButton(
                    onClick = onNavigateToSkillsSettings,
                    modifier = Modifier.pointerHoverIcon(PointerIcon.Hand),
                ) {
                    Text(
                        stringResource("agents.view.manage"),
                        color = AppColors.sidebarHeaderContentColor(),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }

    if (showGallery) {
        val filteredWorkspaces = remember(workspaces, searchText, showPinnedOnly, sortByName) {
            val filtered = workspaces.filter { entry ->
                (!showPinnedOnly || entry.workspace.pinned) &&
                    (
                        searchText.isBlank() ||
                            entry.workspace.name.contains(searchText, ignoreCase = true) ||
                            entry.workspace.path.contains(searchText, ignoreCase = true)
                        )
            }
            if (sortByName) {
                filtered.sortedWith(
                    compareByDescending<WorkspaceEntry> { it.workspace.pinned }
                        .thenBy { it.workspace.name.lowercase() },
                )
            } else {
                filtered
            }
        }
        Dialog(
            onDismissRequest = { showGallery = false },
            properties = DialogProperties(usePlatformDefaultWidth = false),
        ) {
            Surface(
                modifier = Modifier
                    .fillMaxWidth(0.75f)
                    .widthIn(max = 640.dp)
                    .heightIn(max = 520.dp),
                shape = MaterialTheme.shapes.extraLarge,
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(1.dp, AppColors.codeBlockBorderColor()),
                tonalElevation = 6.dp,
            ) {
                Column(modifier = Modifier.fillMaxWidth().padding(Spacing.medium)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                stringResource("agents.view.workspace.switcher.all", workspaces.size.toString()),
                                style = AppTextStyles.sectionTitle,
                            )
                            Text(
                                currentWorkspace.path,
                                style = AppTextStyles.hint,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        TextButton(
                            onClick = ::addWorkspace,
                            modifier = Modifier.pointerHoverIcon(PointerIcon.Hand),
                        ) {
                            Icon(Icons.Default.Add, null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(Spacing.extraSmall))
                            Text(stringResource("agents.view.workspace.switcher.add"))
                        }
                        IconButton(
                            onClick = { showGallery = false },
                            modifier = Modifier.pointerHoverIcon(PointerIcon.Hand),
                        ) {
                            Icon(Icons.Default.Close, contentDescription = stringResource("action.close"))
                        }
                    }
                    Spacer(Modifier.height(Spacing.medium))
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
                            selected = !showPinnedOnly,
                            onClick = { showPinnedOnly = false },
                        )
                        AppComponents.filterChip(
                            label = stringResource("agents.view.workspace.switcher.section.pinned"),
                            selected = showPinnedOnly,
                            onClick = { showPinnedOnly = true },
                        )
                        Box {
                            TextButton(
                                onClick = { sortMenuExpanded = true },
                                modifier = Modifier.pointerHoverIcon(PointerIcon.Hand),
                                contentPadding = PaddingValues(horizontal = Spacing.small, vertical = Spacing.extraSmall),
                            ) {
                                Icon(Icons.Default.Sort, null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(Spacing.extraSmall))
                                Text(
                                    stringResource(
                                        "agents.view.workspace.switcher.sort",
                                        stringResource(
                                            if (sortByName) {
                                                "agents.view.workspace.switcher.sort.name"
                                            } else {
                                                "agents.view.workspace.switcher.sort.recent"
                                            },
                                        ),
                                    ),
                                )
                            }
                            dropdownMenu(
                                expanded = sortMenuExpanded,
                                onDismissRequest = { sortMenuExpanded = false },
                            ) {
                                DropdownMenuItem(
                                    text = { Text(stringResource("agents.view.workspace.switcher.sort.recent")) },
                                    onClick = {
                                        sortByName = false
                                        sortMenuExpanded = false
                                    },
                                )
                                DropdownMenuItem(
                                    text = { Text(stringResource("agents.view.workspace.switcher.sort.name")) },
                                    onClick = {
                                        sortByName = true
                                        sortMenuExpanded = false
                                    },
                                )
                            }
                        }
                    }
                    Spacer(Modifier.height(Spacing.medium))
                    if (filteredWorkspaces.isEmpty()) {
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
                    } else {
                        LazyVerticalGrid(
                            columns = GridCells.Adaptive(minSize = 200.dp),
                            modifier = Modifier.weight(1f, fill = false).fillMaxWidth(),
                            contentPadding = PaddingValues(Spacing.extraSmall),
                            horizontalArrangement = Arrangement.spacedBy(Spacing.medium),
                            verticalArrangement = Arrangement.spacedBy(Spacing.medium),
                        ) {
                            items(filteredWorkspaces, key = { it.workspace.id }) { entry ->
                                val isCurrent = entry.workspace.id == currentWorkspace.id
                                val isRunning = AgentRunManager.isWorkspaceRunning(entry.workspace.id)
                                workspaceGalleryCard(
                                    entry = entry,
                                    selected = isCurrent,
                                    isRunning = isRunning,
                                    canRemove = !isCurrent && !isRunning,
                                    removeDisabledReason = if (isCurrent) {
                                        stringResource("agents.view.workspace.switcher.remove.current.disabled")
                                    } else if (isRunning) {
                                        stringResource("agents.view.workspace.switcher.remove.running.disabled")
                                    } else {
                                        ""
                                    },
                                    onSelect = { selectWorkspace(entry.workspace) },
                                    onPin = {
                                        scope.launch {
                                            withContext(Dispatchers.IO) {
                                                workspaceRepository.setPinned(entry.workspace.id, !entry.workspace.pinned)
                                            }
                                            refreshKey++
                                        }
                                    },
                                    onRename = {
                                        renameText = entry.workspace.name
                                        renameTarget = entry.workspace
                                    },
                                    onReveal = { Desktop.getDesktop().open(File(entry.workspace.path)) },
                                    onRemove = { removeTarget = entry.workspace },
                                )
                            }
                            item(key = "add-workspace") {
                                workspaceAddCard(onClick = ::addWorkspace)
                            }
                        }
                    }
                }
            }
        }
    }

    renameTarget?.let { target ->
        val focusRequester = remember { FocusRequester() }
        AlertDialog(
            onDismissRequest = { renameTarget = null },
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
            confirmButton = {
                TextButton(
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
                TextButton(onClick = { renameTarget = null }) { Text(stringResource("action.cancel")) }
            },
        )
        LaunchedEffect(Unit) { focusRequester.requestFocus() }
    }

    removeTarget?.let { target ->
        AlertDialog(
            onDismissRequest = { removeTarget = null },
            title = { Text(stringResource("agents.view.workspace.switcher.remove.title", target.name)) },
            text = { Text(stringResource("agents.view.workspace.switcher.remove.message")) },
            confirmButton = {
                dangerButton(
                    onClick = {
                        scope.launch {
                            withContext(Dispatchers.IO) { workspaceRepository.deleteWithHistory(target.id) }
                            WorkspaceStateStore.shared.forget(target.id)
                            AgentRunManager.closeAgentRun(target.id)
                            removeTarget = null
                            refreshKey++
                        }
                    },
                ) {
                    Text(stringResource("action.remove"))
                }
            },
            dismissButton = {
                secondaryButton(onClick = { removeTarget = null }) { Text(stringResource("action.cancel")) }
            },
        )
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
                if (workspace.pinned) {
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

@Composable
private fun workspaceMenu(
    expanded: Boolean,
    recentWorkspaces: List<WorkspaceEntry>,
    totalCount: Int,
    width: androidx.compose.ui.unit.Dp,
    onDismiss: () -> Unit,
    onSelect: (Workspace) -> Unit,
    onShowAll: () -> Unit,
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
                val isRunning = AgentRunManager.isWorkspaceRunning(entry.workspace.id)
                val isMissing = !entry.isDirectory && !isRunning
                DropdownMenuItem(
                    text = {
                        Column {
                            Text(
                                entry.workspace.name,
                                style = AppTextStyles.body,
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
                    trailingIcon = if (entry.workspace.pinned) {
                        {
                            Icon(
                                Icons.Default.PushPin,
                                contentDescription = null,
                                modifier = Modifier.size(14.dp),
                            )
                        }
                    } else {
                        null
                    },
                    onClick = { onSelect(entry.workspace) },
                    modifier = Modifier.pointerHoverIcon(PointerIcon.Hand),
                )
            }
            HorizontalDivider(modifier = Modifier.padding(vertical = Spacing.extraSmall))
        }
        DropdownMenuItem(
            text = {
                Text(stringResource("agents.view.workspace.switcher.all", totalCount.toString()))
            },
            leadingIcon = {
                Icon(Icons.Default.GridView, contentDescription = null, modifier = Modifier.size(18.dp))
            },
            onClick = onShowAll,
            modifier = Modifier.pointerHoverIcon(PointerIcon.Hand),
        )
    }
}

@Composable
private fun workspaceGalleryCard(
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
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .height(112.dp)
            .clip(MaterialTheme.shapes.medium)
            .clickable(onClick = onSelect)
            .pointerHoverIcon(PointerIcon.Hand),
        shape = MaterialTheme.shapes.medium,
        colors = AppColors.cardColors(if (selected) AppColors.Elevation.SELECTED else AppColors.Elevation.RAISED),
        border = BorderStroke(
            if (selected) 2.dp else 1.dp,
            if (selected) MaterialTheme.colorScheme.primary else AppColors.codeBlockBorderColor(),
        ),
    ) {
        Column(
            modifier = Modifier.fillMaxSize().padding(Spacing.medium),
            verticalArrangement = Arrangement.spacedBy(Spacing.extraSmall),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                workspaceAvatar(entry.workspace, size = 32.dp)
                Spacer(Modifier.width(Spacing.small))
                Text(
                    entry.workspace.name,
                    modifier = Modifier.weight(1f),
                    style = AppTextStyles.body,
                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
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
            Text(
                entry.workspace.path,
                style = AppTextStyles.hint,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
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
        }
    }
}

@Composable
private fun workspaceAddCard(onClick: () -> Unit) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .height(112.dp)
            .clip(MaterialTheme.shapes.medium)
            .clickable(onClick = onClick)
            .pointerHoverIcon(PointerIcon.Hand),
        shape = MaterialTheme.shapes.medium,
        colors = AppColors.cardColors(AppColors.Elevation.RAISED),
        border = BorderStroke(1.dp, AppColors.codeBlockBorderColor()),
    ) {
        Column(
            modifier = Modifier.fillMaxSize().padding(Spacing.medium),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            Icon(Icons.Default.Add, null, tint = MaterialTheme.colorScheme.primary)
            Spacer(Modifier.height(Spacing.extraSmall))
            Text(
                stringResource("agents.view.workspace.switcher.add"),
                style = AppTextStyles.body,
                color = MaterialTheme.colorScheme.primary,
            )
        }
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
    var expanded by remember { mutableStateOf(false) }
    Box {
        IconButton(
            onClick = { expanded = true },
            modifier = Modifier.size(24.dp).pointerHoverIcon(PointerIcon.Hand),
        ) {
            Icon(
                Icons.Default.MoreVert,
                contentDescription = stringResource("agents.view.workspace.switcher.title"),
                modifier = Modifier.size(16.dp),
            )
        }
        dropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            DropdownMenuItem(
                text = {
                    Text(
                        stringResource(
                            if (workspace.pinned) {
                                "agents.view.workspace.switcher.unpin"
                            } else {
                                "agents.view.workspace.switcher.pin"
                            },
                        ),
                    )
                },
                leadingIcon = {
                    Icon(
                        if (workspace.pinned) Icons.Outlined.PushPin else Icons.Default.PushPin,
                        contentDescription = null,
                    )
                },
                onClick = {
                    expanded = false
                    onPin()
                },
                modifier = Modifier.pointerHoverIcon(PointerIcon.Hand),
            )
            DropdownMenuItem(
                text = { Text(stringResource("action.rename")) },
                leadingIcon = { Icon(Icons.Default.DriveFileRenameOutline, null) },
                onClick = {
                    expanded = false
                    onRename()
                },
                modifier = Modifier.pointerHoverIcon(PointerIcon.Hand),
            )
            DropdownMenuItem(
                text = { Text(stringResource("action.open")) },
                leadingIcon = { Icon(Icons.Default.OpenInNew, null) },
                onClick = {
                    expanded = false
                    onReveal()
                },
                enabled = File(workspace.path).isDirectory,
                modifier = Modifier.pointerHoverIcon(PointerIcon.Hand),
            )
            themedTooltip(text = removeDisabledReason) {
                DropdownMenuItem(
                    text = { Text(stringResource("action.remove")) },
                    leadingIcon = { Icon(Icons.Default.Delete, null, tint = AppColors.destructiveIconColor()) },
                    onClick = {
                        expanded = false
                        onRemove()
                    },
                    enabled = canRemove,
                    modifier = Modifier.pointerHoverIcon(PointerIcon.Hand),
                )
            }
        }
    }
}
