/* SPDX-License-Identifier: AGPLv3
 *
 * Copyright (c) 2026 Askimo
 */
package io.askimo.ui.agent.view

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalWindowInfo
import io.askimo.core.db.DatabaseManager
import io.askimo.ui.agent.model.AgentMenuWorkspace
import io.askimo.ui.agent.model.recentAgentMenuWorkspaces
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * The recent workspaces for File > Switch Workspace, without [currentWorkspaceId]. Reloaded when the window regains
 * focus, since another window may have opened or renamed one meanwhile, and when [refreshKey] changes.
 */
@Composable
internal fun rememberRecentAgentMenuWorkspaces(currentWorkspaceId: String?, refreshKey: Int): List<AgentMenuWorkspace> {
    var workspaces by remember { mutableStateOf(emptyList<AgentMenuWorkspace>()) }
    val isWindowFocused = LocalWindowInfo.current.isWindowFocused
    LaunchedEffect(currentWorkspaceId, refreshKey, isWindowFocused) {
        if (isWindowFocused) {
            workspaces = withContext(Dispatchers.IO) {
                val all = DatabaseManager.getInstance().getWorkspaceRepository().findAll()
                recentAgentMenuWorkspaces(all, currentWorkspaceId, isDirectory = { File(it).isDirectory })
            }
        }
    }
    return workspaces
}
