/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.view

import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import io.askimo.core.agent.domain.Workspace
import io.askimo.core.db.DatabaseManager
import io.askimo.ui.agent.run.state.AgentRunManager
import io.askimo.ui.common.components.dangerButton
import io.askimo.ui.common.components.secondaryButton
import io.askimo.ui.common.i18n.stringResource
import io.askimo.ui.common.theme.AppColors
import io.askimo.ui.common.theme.AppComponents
import io.askimo.ui.common.ui.themedTooltip
import io.askimo.ui.common.workspace.WorkspaceStateStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Asks whether to remove [workspace] from the workspaces list, and removes it with its conversation history when
 * confirmed. The folder and its files are not deleted. [onRemoved] runs once it is gone, so the caller reloads its
 * list; [onDismiss] runs when the user cancels.
 */
@Composable
internal fun removeWorkspaceDialog(
    workspace: Workspace,
    onRemoved: () -> Unit,
    onDismiss: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val workspaceRepository = remember { DatabaseManager.getInstance().getWorkspaceRepository() }
    AppComponents.alertDialog(
        onDismissRequest = onDismiss,
        confirmButton = {
            dangerButton(
                onClick = {
                    scope.launch {
                        withContext(Dispatchers.IO) { workspaceRepository.deleteWithHistory(workspace.id) }
                        WorkspaceStateStore.shared.forget(workspace.id)
                        AgentRunManager.closeAgentRun(workspace.id)
                        onRemoved()
                    }
                },
                modifier = Modifier.testTag(REMOVE_WORKSPACE_CONFIRM_TAG),
            ) {
                Text(stringResource("action.remove"))
            }
        },
        dismissButton = {
            secondaryButton(onClick = onDismiss) { Text(stringResource("action.cancel")) }
        },
        title = { Text(stringResource("agents.view.workspace.switcher.remove.title", workspace.name)) },
        text = { Text(stringResource("agents.view.workspace.switcher.remove.message")) },
    )
}

/** Test tag of the confirm button of [removeWorkspaceDialog]. */
internal const val REMOVE_WORKSPACE_CONFIRM_TAG = "agent.workspace.remove.confirm"

/** A small trash button for a workspace row, disabled with an explanation while the workspace's agent [isRunning]. */
@Composable
internal fun workspaceRemoveButton(
    tag: String,
    isRunning: Boolean,
    onRemove: () -> Unit,
) {
    val label = stringResource("action.remove")
    themedTooltip(
        text = if (isRunning) stringResource("agents.view.workspace.switcher.remove.running.disabled") else label,
    ) {
        IconButton(
            onClick = onRemove,
            enabled = !isRunning,
            modifier = Modifier.size(24.dp).testTag(tag).pointerHoverIcon(PointerIcon.Hand),
        ) {
            Icon(
                Icons.Default.Delete,
                contentDescription = label,
                modifier = Modifier.size(16.dp),
                tint = if (isRunning) AppColors.tertiaryIconColor() else AppColors.destructiveIconColor(),
            )
        }
    }
}
