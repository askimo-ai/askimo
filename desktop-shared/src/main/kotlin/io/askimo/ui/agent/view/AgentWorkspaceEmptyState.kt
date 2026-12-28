/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.view

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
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
import io.askimo.ui.common.components.primaryButton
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

/** "Open a workspace": shown by an Agent host with no workspace. Lists recent workspaces and offers a folder chooser. */
@Composable
internal fun agentWorkspaceEmptyState(
    onSelectWorkspace: (File) -> Unit,
    modifier: Modifier = Modifier,
) {
    val chooseFolderTitle = stringResource("agents.view.empty.choose.folder")
    var recentWorkspaces by remember { mutableStateOf<List<Workspace>>(emptyList()) }
    LaunchedEffect(Unit) {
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
            primaryButton(
                onClick = {
                    val start = recentWorkspaces.firstOrNull()?.path ?: AskimoHome.skillsWorkspaceDir().toString()
                    chooseWorkspaceDirectory(start, chooseFolderTitle)?.let(onSelectWorkspace)
                },
            ) {
                Icon(Icons.Default.FolderOpen, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(Spacing.extraSmall))
                Text(chooseFolderTitle)
            }
            if (recentWorkspaces.isNotEmpty()) {
                Text(
                    text = stringResource("agents.view.empty.recent"),
                    style = AppTextStyles.sectionTitle,
                    modifier = Modifier.fillMaxWidth().padding(top = Spacing.large),
                )
                recentWorkspaces.forEach { workspace ->
                    recentWorkspaceRow(workspace = workspace, onClick = { onSelectWorkspace(File(workspace.path)) })
                }
            }
        }
    }
}

@Composable
private fun recentWorkspaceRow(workspace: Workspace, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .clickable(onClick = onClick)
            .pointerHoverIcon(PointerIcon.Hand)
            .padding(horizontal = Spacing.medium, vertical = Spacing.small)
            .testTag("agent-empty-state-workspace-${workspace.id}"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Spacing.medium),
    ) {
        Icon(Icons.Default.Folder, contentDescription = null, tint = AppColors.secondaryIconColor(), modifier = Modifier.size(20.dp))
        Column(modifier = Modifier.weight(1f)) {
            overflowTooltipText(workspace.name, style = AppTextStyles.itemTitle, maxLines = 1, overflow = TextOverflow.Ellipsis)
            overflowTooltipText(workspace.path, style = AppTextStyles.caption, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}
