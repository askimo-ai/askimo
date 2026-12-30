/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.view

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
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.askimo.core.agent.domain.Workspace
import io.askimo.core.db.DatabaseManager
import io.askimo.core.util.AskimoHome
import io.askimo.ui.agent.run.state.AgentRunManager
import io.askimo.ui.common.components.primaryButton
import io.askimo.ui.common.components.secondaryButton
import io.askimo.ui.common.dialog.chooseWorkspaceDirectory
import io.askimo.ui.common.i18n.stringResource
import io.askimo.ui.common.theme.AppColors
import io.askimo.ui.common.theme.AppTextStyles
import io.askimo.ui.common.theme.Spacing
import io.askimo.ui.common.ui.overflowTooltipText
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

private const val MAX_EMPTY_STATE_WORKSPACES = 8

internal const val EMPTY_STATE_FOLDER_TAG = "agent-empty-state-folder"
internal const val EMPTY_STATE_CLONE_TAG = "agent-empty-state-clone"

/** Test tag of the remove button on a recent workspace row of [agentWorkspaceEmptyState]. */
internal fun emptyStateRemoveTag(workspace: Workspace) = "agent-empty-state-remove-${workspace.id}"

/** Test tag of a recent workspace row of [agentWorkspaceEmptyState]. */
internal fun emptyStateWorkspaceTag(workspace: Workspace) = "agent-empty-state-workspace-${workspace.id}"

/**
 * "Open a workspace": shown by an Agent host with no workspace. Lists recent workspaces and offers a folder chooser and
 * [onCloneRepository], which the host answers with the Clone Git repository dialog. Hovering a recent workspace shows a
 * remove button, which asks first and is off while that workspace's agent runs; [onWorkspacesChanged] runs after one is
 * removed, so the host can refresh the lists it keeps of them.
 */
@Composable
internal fun agentWorkspaceEmptyState(
    onSelectWorkspace: (File) -> Unit,
    onCloneRepository: () -> Unit,
    modifier: Modifier = Modifier,
    onWorkspacesChanged: () -> Unit = {},
    isWorkspaceRunning: (workspaceId: String) -> Boolean = AgentRunManager::isWorkspaceRunning,
) {
    val chooseFolderTitle = stringResource("agents.view.empty.choose.folder")
    var recentWorkspaces by remember { mutableStateOf<List<Workspace>>(emptyList()) }
    var removeTarget by remember { mutableStateOf<Workspace?>(null) }
    var refreshKey by remember { mutableIntStateOf(0) }
    LaunchedEffect(refreshKey) {
        recentWorkspaces = withContext(Dispatchers.IO) {
            DatabaseManager.getInstance().getWorkspaceRepository().findAll()
                .filter { File(it.path).isDirectory }
                .sortedByDescending { it.lastUsedAt }
                .take(MAX_EMPTY_STATE_WORKSPACES)
        }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(AppColors.contentSurfaceColor())
            .testTag("agent-workspace-empty-state"),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            modifier = Modifier
                .widthIn(max = 480.dp)
                .padding(Spacing.extraLarge)
                .verticalScroll(rememberScrollState()),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(Spacing.medium),
        ) {
            Text(stringResource("agents.view.empty.title"), style = AppTextStyles.pageTitle)
            Text(stringResource("agents.view.empty.description"), style = AppTextStyles.bodySecondary)
            Row(horizontalArrangement = Arrangement.spacedBy(Spacing.small), verticalAlignment = Alignment.CenterVertically) {
                primaryButton(
                    onClick = {
                        val start = recentWorkspaces.firstOrNull()?.path ?: AskimoHome.skillsWorkspaceDir().toString()
                        chooseWorkspaceDirectory(start, chooseFolderTitle)?.let(onSelectWorkspace)
                    },
                    modifier = Modifier.testTag(EMPTY_STATE_FOLDER_TAG),
                ) {
                    Icon(Icons.Default.FolderOpen, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(Spacing.extraSmall))
                    Text(chooseFolderTitle)
                }
                secondaryButton(onClick = onCloneRepository, modifier = Modifier.testTag(EMPTY_STATE_CLONE_TAG)) {
                    Icon(Icons.Default.CloudDownload, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(Spacing.extraSmall))
                    Text(stringResource("agents.view.workspace.switcher.new.clone"))
                }
            }
            if (recentWorkspaces.isNotEmpty()) {
                Text(
                    text = stringResource("agents.view.empty.recent"),
                    style = AppTextStyles.sectionTitle,
                    modifier = Modifier.fillMaxWidth().padding(top = Spacing.large),
                )
                recentWorkspaces.forEach { workspace ->
                    recentWorkspaceRow(
                        workspace = workspace,
                        isRunning = isWorkspaceRunning(workspace.id),
                        onClick = { onSelectWorkspace(File(workspace.path)) },
                        onRemove = { removeTarget = workspace },
                    )
                }
            }
        }
    }

    removeTarget?.let { target ->
        removeWorkspaceDialog(
            workspace = target,
            onRemoved = {
                removeTarget = null
                refreshKey++
                onWorkspacesChanged()
            },
            onDismiss = { removeTarget = null },
        )
    }
}

@Composable
private fun recentWorkspaceRow(
    workspace: Workspace,
    isRunning: Boolean,
    onClick: () -> Unit,
    onRemove: () -> Unit,
) {
    val hoverSource = remember { MutableInteractionSource() }
    val isHovered by hoverSource.collectIsHoveredAsState()
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .hoverable(hoverSource)
            .clickable(onClick = onClick)
            .pointerHoverIcon(PointerIcon.Hand)
            .padding(horizontal = Spacing.medium, vertical = Spacing.small)
            .testTag(emptyStateWorkspaceTag(workspace)),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Spacing.medium),
    ) {
        Icon(Icons.Default.Folder, contentDescription = null, tint = AppColors.secondaryIconColor(), modifier = Modifier.size(20.dp))
        Column(modifier = Modifier.weight(1f)) {
            overflowTooltipText(workspace.name, style = AppTextStyles.itemTitle, maxLines = 1, overflow = TextOverflow.Ellipsis)
            overflowTooltipText(workspace.path, style = AppTextStyles.caption, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        // Fixed size so the row doesn't reflow when the remove button appears.
        Box(modifier = Modifier.size(24.dp), contentAlignment = Alignment.Center) {
            if (isHovered) {
                workspaceRemoveButton(tag = emptyStateRemoveTag(workspace), isRunning = isRunning, onRemove = onRemove)
            }
        }
    }
}
