/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.view

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ChevronLeft
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material3.Card
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.askimo.core.search.workspace.SearchMatch
import io.askimo.core.vcs.WorkspaceVcsStatusProvider
import io.askimo.ui.agent.common.model.WorkspaceSearchFileResult
import io.askimo.ui.agent.common.view.AGENT_COLUMN_HEADER_HEIGHT
import io.askimo.ui.agent.git.state.AgentGitRepoDialogRequest
import io.askimo.ui.agent.navigation.state.CodeNavigationController
import io.askimo.ui.agent.navigation.view.codeUsagesPanel
import io.askimo.ui.agent.search.state.WorkspaceSearchController
import io.askimo.ui.agent.search.view.workspaceSearchPanel
import io.askimo.ui.common.i18n.stringResource
import io.askimo.ui.common.keymap.KeyMapManager
import io.askimo.ui.common.theme.AppColors
import io.askimo.ui.common.theme.AppTextStyles
import io.askimo.ui.common.theme.Spacing
import io.askimo.ui.common.ui.TooltipPlacement
import io.askimo.ui.common.ui.themedTooltip
import java.awt.Cursor
import java.io.File
import java.nio.file.Path

@Composable
internal fun agenticWorkspacePanel(
    workDir: File,
    vcs: WorkspaceVcsStatusProvider,
    workDirRefreshKey: Int,
    panelWidth: Dp,
    isExpanded: Boolean,
    activePath: String?,
    revealOpenFileRequestKey: Int,
    onRevealOpenFile: () -> Unit,
    onExpandedChange: (Boolean) -> Unit,
    onPanelWidthChange: (Dp) -> Unit,
    onPanelWidthChangeEnd: () -> Unit,
    onOpenFile: (File) -> Unit,
    onOpenTerminal: (File) -> Unit,
    onQuickOpenFile: () -> Unit,
    onFileRenamed: (File, File) -> Unit,
    onFileDeleted: (File) -> Unit,
    searchController: WorkspaceSearchController,
    onOpenSearchMatch: (WorkspaceSearchFileResult, SearchMatch) -> Unit,
    onFindInFolder: (File) -> Unit,
    navigationController: CodeNavigationController,
    onOpenUsage: (WorkspaceSearchFileResult, SearchMatch) -> Unit,
    onOpenGitRepository: ((AgentGitRepoDialogRequest) -> Unit)? = null,
    onShowGitBranchLog: ((repoRoot: Path) -> Unit)? = null,
    onRunTarget: ((File) -> Unit)? = null,
    onDebugTarget: ((File) -> Unit)? = null,
) {
    LaunchedEffect(workDirRefreshKey) {
        if (workDirRefreshKey > 0 && !isExpanded) onExpandedChange(true)
    }
    val currentOnPanelWidthChange by rememberUpdatedState(onPanelWidthChange)
    val currentOnPanelWidthChangeEnd by rememberUpdatedState(onPanelWidthChangeEnd)

    val mode = when {
        navigationController.isUsagesVisible && navigationController.hasUsages -> WorkspacePanelMode.USAGES
        searchController.isVisible -> WorkspacePanelMode.SEARCH
        else -> WorkspacePanelMode.FILES
    }

    val targetWidth = if (isExpanded) panelWidth else 56.dp
    Card(
        modifier = Modifier.width(targetWidth).fillMaxHeight(),
        shape = RectangleShape,
        colors = AppColors.sidebarCardColors(),
    ) {
        Row(modifier = Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(0.dp)) {
            if (isExpanded) {
                Column(modifier = Modifier.weight(1f).fillMaxHeight()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(AGENT_COLUMN_HEADER_HEIGHT)
                            .background(AppColors.sidebarSurfaceColor())
                            .padding(start = Spacing.small, end = Spacing.extraSmall),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(Spacing.extraSmall),
                    ) {
                        Row(
                            modifier = Modifier.weight(1f),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(Spacing.micro),
                        ) {
                            workspacePanelModeTab(
                                label = stringResource("agents.search.mode.files"),
                                isSelected = mode == WorkspacePanelMode.FILES,
                                onClick = {
                                    navigationController.hideUsages()
                                    searchController.hide()
                                },
                            )
                            themedTooltip(
                                text = "${stringResource("shortcut.find.in.files")} · ${KeyMapManager.AppShortcut.FIND_IN_FILES.getDisplayString()}",
                                placement = TooltipPlacement.BOTTOM,
                            ) {
                                workspacePanelModeTab(
                                    label = stringResource("agents.search.mode.search"),
                                    isSelected = mode == WorkspacePanelMode.SEARCH,
                                    onClick = {
                                        navigationController.hideUsages()
                                        searchController.show()
                                    },
                                )
                            }
                            if (navigationController.hasUsages) {
                                themedTooltip(
                                    text = "${stringResource("shortcut.find.usages")} · ${KeyMapManager.AppShortcut.FIND_USAGES.getDisplayString()}",
                                    placement = TooltipPlacement.BOTTOM,
                                ) {
                                    workspacePanelModeTab(
                                        label = stringResource("agents.search.mode.usages"),
                                        isSelected = mode == WorkspacePanelMode.USAGES,
                                        onClick = navigationController::showUsages,
                                    )
                                }
                            }
                        }
                        themedTooltip(
                            text = stringResource("agents.view.panel.collapse"),
                            placement = TooltipPlacement.RIGHT,
                        ) {
                            IconButton(
                                onClick = { onExpandedChange(false) },
                                modifier = Modifier.size(28.dp).pointerHoverIcon(PointerIcon.Hand),
                            ) {
                                Icon(
                                    Icons.Default.ChevronLeft,
                                    contentDescription = stringResource("agents.view.panel.collapse"),
                                    modifier = Modifier.size(16.dp),
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                    HorizontalDivider(color = AppColors.codeBlockBorderColor())
                    // The file tree stays composed while Search or Usages shows, so its expanded folders and scroll survive.
                    Layout(
                        modifier = Modifier.weight(1f).fillMaxWidth(),
                        content = {
                            Box(modifier = Modifier.fillMaxSize()) {
                                workspaceFilesPanel(
                                    workDir = workDir,
                                    vcs = vcs,
                                    refreshKey = workDirRefreshKey,
                                    onOpenFile = onOpenFile,
                                    onOpenTerminal = onOpenTerminal,
                                    onQuickOpenFile = onQuickOpenFile,
                                    openFilePath = activePath,
                                    revealOpenFileRequestKey = revealOpenFileRequestKey,
                                    onRevealOpenFile = onRevealOpenFile,
                                    onFileRenamed = onFileRenamed,
                                    onFileDeleted = onFileDeleted,
                                    onFindInFolder = onFindInFolder,
                                    onOpenGitRepository = onOpenGitRepository,
                                    onShowGitBranchLog = onShowGitBranchLog,
                                    onRunTarget = onRunTarget,
                                    onDebugTarget = onDebugTarget,
                                )
                            }
                            when (mode) {
                                WorkspacePanelMode.FILES -> Unit

                                WorkspacePanelMode.SEARCH -> workspaceSearchPanel(
                                    controller = searchController,
                                    onOpenMatch = onOpenSearchMatch,
                                )

                                WorkspacePanelMode.USAGES -> codeUsagesPanel(
                                    controller = navigationController,
                                    onOpenMatch = onOpenUsage,
                                )
                            }
                        },
                    ) { measurables, constraints ->
                        val placeable = measurables.last().measure(constraints)
                        layout(constraints.maxWidth, constraints.maxHeight) { placeable.place(0, 0) }
                    }
                }
                Box(
                    modifier = Modifier
                        .width(4.dp)
                        .fillMaxHeight()
                        .background(MaterialTheme.colorScheme.outlineVariant)
                        .pointerHoverIcon(PointerIcon(Cursor.getPredefinedCursor(Cursor.E_RESIZE_CURSOR)))
                        .pointerInput(Unit) {
                            detectDragGestures(
                                onDrag = { change, dragAmount ->
                                    change.consume()
                                    currentOnPanelWidthChange(dragAmount.x.toDp())
                                },
                                onDragEnd = { currentOnPanelWidthChangeEnd() },
                            )
                        },
                )
            } else {
                themedTooltip(
                    text = stringResource("agents.view.panel.expand"),
                    placement = TooltipPlacement.RIGHT,
                    modifier = Modifier.weight(1f),
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(AppColors.sidebarSurfaceColor())
                            .pointerHoverIcon(PointerIcon.Hand)
                            .padding(vertical = Spacing.large),
                        contentAlignment = Alignment.TopCenter,
                    ) {
                        IconButton(
                            onClick = { onExpandedChange(true) },
                            modifier = Modifier.size(32.dp),
                        ) {
                            Icon(
                                Icons.Default.FolderOpen,
                                contentDescription = stringResource("agents.view.panel.expand"),
                                modifier = Modifier.size(20.dp),
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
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
}

/** What the workspace panel shows below its header; Usages wins over Search while both are open. */
private enum class WorkspacePanelMode { FILES, SEARCH, USAGES }

@Composable
private fun workspacePanelModeTab(
    label: String,
    isSelected: Boolean,
    onClick: () -> Unit,
) {
    Text(
        text = label,
        style = AppTextStyles.fieldLabel,
        fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
        color = if (isSelected) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier
            .clip(RoundedCornerShape(4.dp))
            .background(if (isSelected) AppColors.surfaceColor(AppColors.Elevation.SELECTED) else Color.Transparent)
            .selectable(selected = isSelected, role = Role.Tab, onClick = onClick)
            .pointerHoverIcon(PointerIcon.Hand)
            .padding(horizontal = Spacing.small, vertical = Spacing.micro)
            .testTag("workspace-panel-mode:$label"),
    )
}
