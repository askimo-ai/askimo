/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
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
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.askimo.core.vcs.WorkspaceVcsStatusProvider
import io.askimo.ui.common.i18n.stringResource
import io.askimo.ui.common.theme.AppColors
import io.askimo.ui.common.theme.AppTextStyles
import io.askimo.ui.common.theme.Spacing
import io.askimo.ui.common.ui.TooltipPlacement
import io.askimo.ui.common.ui.themedTooltip
import java.awt.Cursor
import java.io.File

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
) {
    LaunchedEffect(workDirRefreshKey) {
        if (workDirRefreshKey > 0 && !isExpanded) onExpandedChange(true)
    }
    val currentOnPanelWidthChange by rememberUpdatedState(onPanelWidthChange)
    val currentOnPanelWidthChangeEnd by rememberUpdatedState(onPanelWidthChangeEnd)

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
                            .background(AppColors.sidebarSurfaceColor())
                            .padding(start = Spacing.small, end = Spacing.extraSmall, top = Spacing.extraSmall, bottom = Spacing.extraSmall),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(Spacing.extraSmall),
                    ) {
                        Text(
                            text = stringResource("agents.view.tab.workspace"),
                            style = AppTextStyles.fieldLabel,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.weight(1f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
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
                    Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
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
                        )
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
