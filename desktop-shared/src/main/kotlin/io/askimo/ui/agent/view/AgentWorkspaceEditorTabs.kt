/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.view

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.PointerMatcher
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.onClick
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.ChevronLeft
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerButton
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.askimo.core.vcs.VcsFileStatus
import io.askimo.core.vcs.VcsStatusSnapshot
import io.askimo.ui.agent.common.state.AgentWorkspaceDocumentSessions
import io.askimo.ui.agent.common.state.AgentWorkspaceDocumentState
import io.askimo.ui.agent.common.view.AGENT_COLUMN_HEADER_HEIGHT
import io.askimo.ui.agent.git.view.gitStatusColor
import io.askimo.ui.agent.git.view.workspaceGitStatusBadge
import io.askimo.ui.agent.model.AgentWorkspaceTabs
import io.askimo.ui.agent.model.agentEditorDisplayPath
import io.askimo.ui.common.components.fileTypeIcon
import io.askimo.ui.common.i18n.stringResource
import io.askimo.ui.common.theme.AppColors
import io.askimo.ui.common.theme.AppComponents
import io.askimo.ui.common.theme.AppTextStyles
import io.askimo.ui.common.theme.Spacing
import io.askimo.ui.common.ui.overflowTooltipText
import io.askimo.ui.common.ui.themedTooltip
import java.io.File

/** The open-tabs menu filters its list only when more tabs than this are open. */
private const val OPEN_TABS_FILTER_THRESHOLD = 8

/**
 * The editor's tab strip: one tab per open file, scrolled to the active one; arrows and an open-tabs menu when the tabs
 * overflow; and the active editor's mode buttons (Markdown source ↔ preview).
 */
@Composable
internal fun agentEditorTabStrip(
    workDir: File,
    tabs: AgentWorkspaceTabs,
    vcsSnapshot: VcsStatusSnapshot,
    listState: LazyListState,
    state: AgentWorkspaceEditorState,
    actions: AgentEditorTabActions,
    activeEditor: AgentDocumentEditor?,
    activeEditorMode: AgentDocumentEditorMode?,
) {
    val activePath = tabs.activePath
    LaunchedEffect(activePath, tabs.paths) {
        val activeIndex = tabs.paths.indexOf(activePath)
        if (activeIndex >= 0) listState.animateScrollToItem(activeIndex)
    }
    val hasOverflow by remember(listState) {
        derivedStateOf { listState.canScrollBackward || listState.canScrollForward }
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(AppColors.contentSurfaceColor()),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().height(AGENT_COLUMN_HEADER_HEIGHT),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            LazyRow(
                modifier = Modifier.weight(1f).fillMaxHeight(),
                state = listState,
                userScrollEnabled = false,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                itemsIndexed(tabs.paths, key = { _, path -> path }) { index, path ->
                    agentEditorTab(
                        path = path,
                        title = editorTabTitle(path, tabs.paths),
                        isActive = path == activePath,
                        gitStatus = vcsSnapshot.statusOf(File(path).toPath().toAbsolutePath().normalize()),
                        showDivider = index < tabs.paths.lastIndex,
                        isContextMenuOpen = state.contextMenuPath == path,
                        actions = actions,
                    )
                }
            }
            if (hasOverflow) {
                agentEditorTabOverflowControls(
                    workDir = workDir,
                    tabs = tabs,
                    vcsSnapshot = vcsSnapshot,
                    listState = listState,
                    state = state,
                    actions = actions,
                )
            }
            agentEditorModeButtons(
                editor = activeEditor,
                activeMode = activeEditorMode,
                onSelectMode = { mode -> activePath?.let { state.selectMode(it, mode) } },
            )
        }
        HorizontalDivider(color = AppColors.codeBlockBorderColor())
    }
}

@Composable
private fun agentEditorTab(
    path: String,
    title: String,
    isActive: Boolean,
    gitStatus: VcsFileStatus?,
    showDivider: Boolean,
    isContextMenuOpen: Boolean,
    actions: AgentEditorTabActions,
) {
    val interactionSource = remember(path) { MutableInteractionSource() }
    val isHovered by interactionSource.collectIsHoveredAsState()
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box {
            themedTooltip(text = File(path).absolutePath) {
                agentEditorTabBody(
                    path = path,
                    title = title,
                    isActive = isActive,
                    gitStatus = gitStatus,
                    showCloseButton = isActive || isHovered,
                    interactionSource = interactionSource,
                    actions = actions,
                )
            }
            agentEditorTabContextMenu(path = path, expanded = isContextMenuOpen, actions = actions)
        }
        if (showDivider) {
            Box(
                modifier = Modifier
                    .width(1.dp)
                    .height(20.dp)
                    .background(MaterialTheme.colorScheme.outlineVariant),
            )
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun agentEditorTabBody(
    path: String,
    title: String,
    isActive: Boolean,
    gitStatus: VcsFileStatus?,
    showCloseButton: Boolean,
    interactionSource: MutableInteractionSource,
    actions: AgentEditorTabActions,
) {
    val background = if (isActive) AppColors.contentSurfaceColor() else AppColors.surfaceColor(AppColors.Elevation.RAISED)
    val indicatorColor = if (isActive) MaterialTheme.colorScheme.primary else Color.Transparent
    Column(
        modifier = Modifier
            .widthIn(min = 104.dp, max = 240.dp)
            .height(AGENT_COLUMN_HEADER_HEIGHT)
            .background(background)
            .hoverable(interactionSource)
            .onClick(
                matcher = PointerMatcher.mouse(PointerButton.Primary),
                onClick = { actions.select(path) },
            )
            .onClick(
                matcher = PointerMatcher.mouse(PointerButton.Secondary),
                onClick = { actions.openContextMenu(path) },
            )
            .onClick(
                matcher = PointerMatcher.mouse(PointerButton.Tertiary),
                onClick = { actions.close(AgentTabCloseScope.TAB, path) },
            )
            .pointerHoverIcon(PointerIcon.Hand),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        agentEditorTabLabel(
            path = path,
            title = title,
            isActive = isActive,
            gitStatus = gitStatus,
            showCloseButton = showCloseButton,
            onClose = { actions.close(AgentTabCloseScope.TAB, path) },
            modifier = Modifier
                .weight(1f)
                .padding(start = Spacing.small, end = Spacing.extraSmall),
        )
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(2.dp)
                .background(indicatorColor),
        )
    }
}

@Composable
private fun agentEditorTabLabel(
    path: String,
    title: String,
    isActive: Boolean,
    gitStatus: VcsFileStatus?,
    showCloseButton: Boolean,
    onClose: () -> Unit,
    modifier: Modifier,
) {
    val defaultColor = if (isActive) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant
    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Spacing.extraSmall),
    ) {
        fileTypeIcon(
            fileName = File(path).name,
            size = 14.dp,
        )
        Text(
            text = title,
            style = AppTextStyles.caption,
            color = gitStatusColor(gitStatus) ?: defaultColor,
            fontWeight = if (isActive) FontWeight.Medium else FontWeight.Normal,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        if (gitStatus != null) workspaceGitStatusBadge(gitStatus)
        agentEditorTabUnsavedMark(path)
        if (showCloseButton) {
            agentEditorTabCloseButton(onClose)
        } else {
            Spacer(Modifier.size(24.dp))
        }
    }
}

/** A dot with a tooltip while [path] has unsaved changes. */
@Composable
private fun agentEditorTabUnsavedMark(path: String) {
    val documentSession = remember(path) { AgentWorkspaceDocumentSessions.get(path) }
    val document by documentSession.state.collectAsState()
    if (showsUnsavedMark(document)) {
        themedTooltip(text = stringResource("agents.editor.unsaved")) {
            agentEditorUnsavedDot(document)
        }
    }
}

/** Whether a tab shows the unsaved-changes dot: while it has unsaved edits or is being saved. */
internal fun showsUnsavedMark(document: AgentWorkspaceDocumentState): Boolean = document.isDirty || document.isSaving

/** The unsaved-changes dot: the error color when the file changed on disk or failed to save. */
@Composable
internal fun agentEditorUnsavedDot(document: AgentWorkspaceDocumentState, modifier: Modifier = Modifier) {
    val color = if (document.hasExternalChanges || document.saveError != null) {
        MaterialTheme.colorScheme.error
    } else {
        MaterialTheme.colorScheme.primary
    }
    Box(
        modifier = modifier
            .size(6.dp)
            .background(color, CircleShape),
    )
}

@Composable
private fun agentEditorTabCloseButton(onClose: () -> Unit) {
    themedTooltip(text = stringResource("action.close")) {
        IconButton(
            onClick = onClose,
            modifier = Modifier.size(24.dp).pointerHoverIcon(PointerIcon.Hand),
        ) {
            Icon(
                Icons.Default.Close,
                contentDescription = stringResource("action.close"),
                modifier = Modifier.size(14.dp),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun agentEditorTabContextMenu(
    path: String,
    expanded: Boolean,
    actions: AgentEditorTabActions,
) {
    AppComponents.dropdownMenu(
        expanded = expanded,
        onDismissRequest = actions::dismissContextMenu,
    ) {
        AgentTabCloseScope.entries.forEach { closeScope ->
            AppComponents.menuItem(
                text = { Text(stringResource(closeScope.labelKey)) },
                onClick = { actions.closeFromContextMenu(closeScope, path) },
                enabled = actions.canClose(closeScope, path),
                colors = AppColors.menuItemColors(),
            )
        }
    }
}

@Composable
private fun agentEditorTabOverflowControls(
    workDir: File,
    tabs: AgentWorkspaceTabs,
    vcsSnapshot: VcsStatusSnapshot,
    listState: LazyListState,
    state: AgentWorkspaceEditorState,
    actions: AgentEditorTabActions,
) {
    tabStripNavButton(
        icon = Icons.Default.ChevronLeft,
        label = stringResource("agents.editor.tabs.scroll.left"),
        enabled = listState.canScrollBackward,
        onClick = { state.scrollTabStrip(listState, direction = -1) },
    )
    tabStripNavButton(
        icon = Icons.Default.ChevronRight,
        label = stringResource("agents.editor.tabs.scroll.right"),
        enabled = listState.canScrollForward,
        onClick = { state.scrollTabStrip(listState, direction = 1) },
    )
    Box {
        IconButton(
            onClick = state::showOpenTabsMenu,
            modifier = Modifier.size(32.dp).pointerHoverIcon(PointerIcon.Hand),
        ) {
            Icon(
                Icons.Default.MoreVert,
                contentDescription = stringResource("agents.editor.tabs.open"),
                modifier = Modifier.size(18.dp),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        AppComponents.dropdownMenu(
            expanded = state.isOpenTabsMenuExpanded,
            onDismissRequest = state::dismissOpenTabsMenu,
            modifier = Modifier.width(360.dp),
        ) {
            agentEditorOpenTabsMenu(
                workDir = workDir,
                tabs = tabs,
                vcsSnapshot = vcsSnapshot,
                state = state,
                actions = actions,
            )
        }
    }
}

@Composable
private fun agentEditorOpenTabsMenu(
    workDir: File,
    tabs: AgentWorkspaceTabs,
    vcsSnapshot: VcsStatusSnapshot,
    state: AgentWorkspaceEditorState,
    actions: AgentEditorTabActions,
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Text(
            text = stringResource("agents.editor.tabs.open"),
            style = AppTextStyles.fieldLabel,
            modifier = Modifier.padding(horizontal = Spacing.medium, vertical = Spacing.small),
        )
        if (tabs.paths.size > OPEN_TABS_FILTER_THRESHOLD) {
            OutlinedTextField(
                value = state.openTabsFilter,
                onValueChange = { state.openTabsFilter = it },
                placeholder = { Text(stringResource("agents.editor.tabs.filter")) },
                leadingIcon = {
                    Icon(Icons.Default.Search, contentDescription = null)
                },
                singleLine = true,
                colors = AppColors.outlinedTextFieldColors(),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = Spacing.small, vertical = Spacing.extraSmall),
            )
        }
        val filteredPaths = openTabsMatching(tabs.paths, workDir, state.openTabsFilter)
        if (filteredPaths.isEmpty()) {
            Text(
                text = stringResource("agents.editor.tabs.no.results"),
                style = AppTextStyles.caption,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(Spacing.medium),
            )
        } else {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 320.dp)
                    .verticalScroll(rememberScrollState()),
            ) {
                filteredPaths.forEach { path ->
                    key(path) {
                        agentEditorOpenTabsMenuItem(
                            path = path,
                            relativePath = agentEditorDisplayPath(File(path), workDir),
                            isActive = path == tabs.activePath,
                            gitStatus = vcsSnapshot.statusOf(File(path).toPath().toAbsolutePath().normalize()),
                            onClick = { actions.selectFromOpenTabsMenu(path) },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun agentEditorOpenTabsMenuItem(
    path: String,
    relativePath: String,
    isActive: Boolean,
    gitStatus: VcsFileStatus?,
    onClick: () -> Unit,
) {
    val fileName = File(path).name
    val documentSession = remember(path) { AgentWorkspaceDocumentSessions.get(path) }
    val document by documentSession.state.collectAsState()
    val background = if (isActive) MaterialTheme.colorScheme.primaryContainer else Color.Transparent
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(4.dp))
            .background(background)
            .clickable(onClick = onClick)
            .padding(horizontal = Spacing.small, vertical = Spacing.extraSmall),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Spacing.small),
    ) {
        fileTypeIcon(fileName = fileName, size = 14.dp)
        Column(modifier = Modifier.weight(1f)) {
            overflowTooltipText(
                text = fileName,
                color = gitStatusColor(gitStatus) ?: MaterialTheme.colorScheme.onSurface,
                fontWeight = if (isActive) FontWeight.SemiBold else FontWeight.Normal,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            overflowTooltipText(
                text = relativePath,
                style = AppTextStyles.hint,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (gitStatus != null) workspaceGitStatusBadge(gitStatus)
        when {
            showsUnsavedMark(document) -> agentEditorUnsavedDot(document)

            isActive -> Icon(
                Icons.Default.Check,
                contentDescription = null,
                modifier = Modifier.size(14.dp),
                tint = MaterialTheme.colorScheme.primary,
            )
        }
    }
}

/** One button per mode when the active editor has more than one (Markdown source ↔ preview). */
@Composable
private fun agentEditorModeButtons(
    editor: AgentDocumentEditor?,
    activeMode: AgentDocumentEditorMode?,
    onSelectMode: (AgentDocumentEditorMode) -> Unit,
) {
    if (editor == null || editor.modes.size <= 1 || activeMode == null) return
    editor.modes.forEach { mode ->
        editorModeButton(
            mode = mode,
            isSelected = mode == activeMode,
            onClick = { onSelectMode(mode) },
        )
    }
}

@Composable
private fun editorModeButton(
    mode: AgentDocumentEditorMode,
    isSelected: Boolean,
    onClick: () -> Unit,
) {
    val label = stringResource(mode.labelKey)
    themedTooltip(text = label) {
        IconButton(
            onClick = onClick,
            modifier = Modifier
                .size(32.dp)
                .pointerHoverIcon(PointerIcon.Hand)
                .semantics { selected = isSelected },
        ) {
            Icon(
                imageVector = mode.icon,
                contentDescription = label,
                modifier = Modifier.size(18.dp),
                tint = if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun tabStripNavButton(
    icon: ImageVector,
    label: String,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    themedTooltip(text = label) {
        IconButton(
            onClick = onClick,
            enabled = enabled,
            modifier = Modifier.size(28.dp).pointerHoverIcon(PointerIcon.Hand),
        ) {
            Icon(
                icon,
                contentDescription = label,
                modifier = Modifier.size(18.dp),
                tint = if (enabled) {
                    MaterialTheme.colorScheme.onSurfaceVariant
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.38f)
                },
            )
        }
    }
}
